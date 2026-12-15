package com.cogsack.app.inference

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Real-device verification of Phase 1 acceptance criteria:
 * - Grammar schema conversion (no model load required)
 * - AC3: Cancel stops native generation within < 100 ms
 * - AC4: Grammar-constrained generation produces valid JSON 20/20 times
 *
 * Stages the fixture from external storage into internal `filesDir/models/` to match
 * the real app's ext4/f2fs storage path (avoiding FUSE stalls), validates readability,
 * logs detailed timing/memory diagnostics, and enforces explicit timeouts.
 */
@RunWith(AndroidJUnit4::class)
class Phase1DeviceVerificationTest {

    private companion object {
        const val TAG = "Phase1Verify"
        const val LOAD_TIMEOUT_MS = 90_000L
        const val CANCEL_TEST_TIMEOUT_MS = 30_000L
        const val GRAMMAR_TEST_TIMEOUT_MS = 180_000L

        val TEST_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "answer": { "type": "string" },
                "ok": { "type": "boolean" }
              },
              "required": ["answer", "ok"]
            }
        """.trimIndent()
    }

    private fun logMemory(context: Context, phase: String) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        Log.i(
            TAG,
            "[$phase] availMem=${info.availMem / (1024 * 1024)}MB " +
                "totalMem=${info.totalMem / (1024 * 1024)}MB lowMemory=${info.lowMemory}"
        )
    }

    /**
     * Copies the external fixture into internal storage (`filesDir/models/model.gguf`)
     * if missing or size-mismatched, then validates existence, readability, and GGUF magic.
     */
    private fun stageModelInternally(context: Context): File {
        val externalFile = File(context.getExternalFilesDir(null), "model.gguf")
        val internalDir = File(context.filesDir, "models").apply { mkdirs() }
        val internalFile = File(internalDir, "model.gguf")

        if (externalFile.exists() && externalFile.length() > 0L) {
            if (!internalFile.exists() || internalFile.length() != externalFile.length()) {
                val partFile = File(internalDir, "model.gguf.part")
                partFile.delete()
                val copyStart = System.currentTimeMillis()
                Log.i(TAG, "Staging fixture (${externalFile.length()} bytes) -> ${internalFile.absolutePath}")
                externalFile.inputStream().use { input ->
                    partFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 256 * 1024)
                    }
                }
                if (internalFile.exists()) internalFile.delete()
                check(partFile.renameTo(internalFile)) { "Failed to rename staged model into place" }
                val copyMs = System.currentTimeMillis() - copyStart
                Log.i(TAG, "Staged model in ${copyMs}ms (${internalFile.length()} bytes)")
            } else {
                Log.i(TAG, "Reusing internal staged model (${internalFile.length()} bytes)")
            }
        }

        assumeTrue("Missing fixture at ${internalFile.absolutePath} and ${externalFile.absolutePath}", internalFile.exists())
        check(internalFile.isFile) { "Staged model is not a regular file: ${internalFile.absolutePath}" }
        check(internalFile.canRead()) { "Staged model is not readable: ${internalFile.absolutePath}" }
        check(internalFile.length() > 0L) { "Staged model is empty: ${internalFile.absolutePath}" }

        val header = parseGgufHeader(internalFile)
        check(header.version > 0) { "Staged model failed GGUF header validation (version=${header.version})" }
        Log.i(
            TAG,
            "Fixture ready: size=${internalFile.length()}B arch=${header.architecture} " +
                "blocks=${header.blockCount} embd=${header.embeddingLength} " +
                "heads=${header.headCount} kvHeads=${header.headCountKv} ctxLen=${header.contextLength}"
        )
        return internalFile
    }

    private suspend fun loadModelSafely(context: Context, modelFile: File): Pair<LlamaEngine, ModelLoader> {
        logMemory(context, "before-load")
        val header = parseGgufHeader(modelFile)
        val metadata = ModelMetadata(
            path = modelFile.absolutePath,
            name = modelFile.nameWithoutExtension,
            sizeBytes = modelFile.length(),
            architecture = header.architecture,
            modelName = header.modelName,
            fileType = header.fileType,
            blockCount = header.blockCount,
            contextLength = header.contextLength,
            headCount = header.headCount,
            headCountKv = header.headCountKv,
            embeddingLength = header.embeddingLength
        )

        val engine = LlamaEngine()
        val manager = ModelManager(context)
        val loader = DefaultModelLoader(engine, manager)
        val preflight = manager.selectContextAndEstimate(metadata)
        Log.i(
            TAG,
            "Preflight: selectedCtx=${preflight.selectedCtx} fits=${preflight.estimate.fits} " +
                "est=${preflight.estimate.estimatedRamBytes / (1024 * 1024)}MB " +
                "avail=${preflight.estimate.availableRamBytes / (1024 * 1024)}MB " +
                "rec='${preflight.estimate.recommendation}'"
        )

        val loadStart = System.currentTimeMillis()
        val result = try {
            withTimeout(LOAD_TIMEOUT_MS) { loader.loadModel(metadata) }
        } catch (e: TimeoutCancellationException) {
            fail("Model load timed out after ${LOAD_TIMEOUT_MS}ms (selectedCtx=${preflight.selectedCtx})")
            error("unreachable")
        }
        val loadMs = System.currentTimeMillis() - loadStart
        logMemory(context, "after-load")

        when (result) {
            is LoadResult.Success -> {
                Log.i(TAG, "Model loaded in ${loadMs}ms (selectedCtx=${result.selectedCtx})")
                return engine to loader
            }
            is LoadResult.Failure -> {
                Log.w(
                    TAG,
                    "Model load failed in ${loadMs}ms: reason=${result.reason} " +
                        "code=${result.nativeErrorCode} ctx=${result.selectedCtx} msg='${result.message}'"
                )
                assumeTrue("Skipping: ${result.message}", false)
                error("unreachable")
            }
        }
    }

    @Test
    fun grammarSchemaConvertsToValidGbnf() {
        val gbnf = JsonSchemaToGbnf().convert(TEST_SCHEMA)
        Log.i(TAG, "Converted GBNF (${gbnf.length} chars):\n$gbnf")
        assertTrue("Expected root rule in GBNF", gbnf.startsWith("root ::="))
        assertTrue("Expected 'answer' property in GBNF", gbnf.contains("answer"))
        assertTrue("Expected 'ok' property in GBNF", gbnf.contains("ok"))
    }

    @Test
    fun cancelStopsGenerationPromptly() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val modelFile = stageModelInternally(context)
        val (engine, loader) = loadModelSafely(context, modelFile)
        try {
            var genStartMs = System.currentTimeMillis()
            var cancelAtMs = 0L
            var tokensSeen = 0
            Log.i(TAG, "Generation started for cancel test")
            try {
                withTimeout(CANCEL_TEST_TIMEOUT_MS) {
                    engine.generateStreaming("Count from 1 to 200 slowly:", SamplerParams(maxTokens = 128))
                        .take(128)
                        .collect { piece ->
                            if (!piece.startsWith("ERROR:")) {
                                tokensSeen++
                                if (tokensSeen == 1) {
                                    Log.i(TAG, "First token after ${System.currentTimeMillis() - genStartMs}ms")
                                }
                                if (tokensSeen == 2) {
                                    cancelAtMs = System.currentTimeMillis()
                                    Log.i(TAG, "Cancellation requested after 2 tokens")
                                    engine.cancel()
                                }
                            } else {
                                Log.e(TAG, "Stream error during cancel test: $piece")
                            }
                        }
                }
            } catch (e: TimeoutCancellationException) {
                engine.cancel()
                fail("Cancel test timed out after ${CANCEL_TEST_TIMEOUT_MS}ms (tokensSeen=$tokensSeen)")
            }
            val elapsedMs = if (cancelAtMs > 0L) System.currentTimeMillis() - cancelAtMs else -1L
            Log.i(TAG, "Cancellation completed: tokensSeen=$tokensSeen elapsedMs=${elapsedMs}ms")
            assertTrue("Expected at least 2 tokens before cancel, got $tokensSeen", tokensSeen >= 2)
            assertTrue("Cancel took ${elapsedMs}ms (expected < 100ms)", elapsedMs in 0..99)
        } finally {
            engine.cancel()
            loader.unload()
        }
    }

    @Test
    fun grammarProducesValidJson20OutOf20() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val modelFile = stageModelInternally(context)
        val (engine, loader) = loadModelSafely(context, modelFile)
        val gbnf = JsonSchemaToGbnf().convert(TEST_SCHEMA)

        try {
            var validCount = 0
            try {
                withTimeout(GRAMMAR_TEST_TIMEOUT_MS) {
                    for (i in 1..20) {
                        val runStart = System.currentTimeMillis()
                        val sb = StringBuilder()
                        engine.generateWithGrammar(
                            prompt = "Return JSON with answer and ok=true for item $i:",
                            grammar = gbnf,
                            params = SamplerParams(maxTokens = 64)
                        ).collect { piece ->
                            if (!piece.startsWith("ERROR:")) sb.append(piece)
                            else Log.e(TAG, "Run $i error: $piece")
                        }
                        val raw = sb.toString().trim()
                        val parsed = runCatching { JSONObject(raw) }.getOrNull()
                        val ok = parsed != null && parsed.has("answer") && parsed.has("ok")
                        if (ok) validCount++
                        Log.i(TAG, "Grammar run $i/20: valid=$ok (${System.currentTimeMillis() - runStart}ms) raw='$raw'")
                    }
                }
            } catch (e: TimeoutCancellationException) {
                engine.cancel()
                fail("Grammar test timed out after ${GRAMMAR_TEST_TIMEOUT_MS}ms (validCount=$validCount/20)")
            }
            Log.i(TAG, "Grammar summary: $validCount/20 valid JSON")
            assertEquals("Expected 20/20 valid JSON", 20, validCount)
        } finally {
            engine.cancel()
            loader.unload()
        }
    }
}
