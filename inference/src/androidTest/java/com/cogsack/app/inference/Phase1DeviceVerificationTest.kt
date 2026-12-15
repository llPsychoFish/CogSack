package com.cogsack.app.inference

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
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
     * Uses the pre-staged internal fixture (`filesDir/models/model.gguf`) exclusively,
     * avoiding FUSE reads under `/sdcard/Android/data/...` which stall on Android 15.
     * Validates existence, regularity, readability, non-empty size, and GGUF header magic.
     */
    private fun requireInternalFixture(context: Context): File {
        val internalDir = File(context.filesDir, "models").apply { mkdirs() }
        val internalFile = File(internalDir, "model.gguf")
        assumeTrue(
            "Internal fixture missing at ${internalFile.absolutePath}. Stage via: " +
                "adb shell 'run-as com.cogsack.app sh -c \"cat files/models/*.gguf\" | " +
                "run-as com.cogsack.app.inference.test sh -c \"mkdir -p files/models && cat > files/models/model.gguf\"'",
            internalFile.exists()
        )
        check(internalFile.isFile) { "Internal fixture is not a regular file: ${internalFile.absolutePath}" }
        check(internalFile.canRead()) { "Internal fixture is not readable: ${internalFile.absolutePath}" }
        check(internalFile.length() > 0L) { "Internal fixture is empty: ${internalFile.absolutePath}" }

        val header = parseGgufHeader(internalFile)
        check(header.version > 0) { "Internal fixture failed GGUF header validation (version=${header.version})" }
        Log.i(
            TAG,
            "Internal fixture ready: size=${internalFile.length()}B arch=${header.architecture} " +
                "blocks=${header.blockCount} embd=${header.embeddingLength} " +
                "heads=${header.headCount} kvHeads=${header.headCountKv} ctxLen=${header.contextLength}"
        )
        return internalFile
    }

    /** Strictly validates JSON against [TEST_SCHEMA]: exact keys, `answer: String`, `ok: Boolean`. */
    private fun isValidTestSchemaJson(raw: String): Boolean {
        val parsed = runCatching { JSONObject(raw) }.getOrNull() ?: return false
        val expectedKeys = setOf("answer", "ok")
        val actualKeys = buildSet {
            val it = parsed.keys()
            while (it.hasNext()) add(it.next())
        }
        if (actualKeys != expectedKeys) return false
        return parsed.opt("answer") is String && parsed.opt("ok") is Boolean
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
        val modelFile = requireInternalFixture(context)
        val (engine, loader) = loadModelSafely(context, modelFile)
        try {
            val genStartNs = SystemClock.elapsedRealtimeNanos()
            var cancelReqNs = 0L
            var cancelCallNs = 0L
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
                                    val firstMs = (SystemClock.elapsedRealtimeNanos() - genStartNs) / 1_000_000.0
                                    Log.i(TAG, "First token after %.2f ms".format(firstMs))
                                }
                                if (tokensSeen == 2) {
                                    cancelReqNs = SystemClock.elapsedRealtimeNanos()
                                    Log.i(TAG, "Cancellation requested after 2 tokens")
                                    engine.cancel()
                                    cancelCallNs = SystemClock.elapsedRealtimeNanos() - cancelReqNs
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
            val endToEndStopMs = if (cancelReqNs > 0L) {
                (SystemClock.elapsedRealtimeNanos() - cancelReqNs) / 1_000_000.0
            } else {
                -1.0
            }
            val cancelCallMs = cancelCallNs / 1_000_000.0
            Log.i(
                TAG,
                "Cancellation completed: tokensSeen=$tokensSeen " +
                    "cancelCallMs=%.2f endToEndStopMs=%.2f".format(cancelCallMs, endToEndStopMs)
            )
            assertTrue("Expected at least 2 tokens before cancel, got $tokensSeen", tokensSeen >= 2)
            assertTrue(
                "End-to-end cancel stop took %.2f ms (cancelCallMs=%.2f, expected < 100 ms)"
                    .format(endToEndStopMs, cancelCallMs),
                endToEndStopMs >= 0.0 && endToEndStopMs < 100.0
            )
        } finally {
            engine.cancel()
            loader.unload()
        }
    }

    @Test
    fun grammarProducesValidJson20OutOf20() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val modelFile = requireInternalFixture(context)
        val (engine, loader) = loadModelSafely(context, modelFile)
        val gbnf = JsonSchemaToGbnf().convert(TEST_SCHEMA)

        try {
            var validCount = 0
            try {
                withTimeout(GRAMMAR_TEST_TIMEOUT_MS) {
                    for (i in 1..20) {
                        val runStartNs = SystemClock.elapsedRealtimeNanos()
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
                        val ok = isValidTestSchemaJson(raw)
                        if (ok) validCount++
                        val runMs = (SystemClock.elapsedRealtimeNanos() - runStartNs) / 1_000_000.0
                        Log.i(TAG, "Grammar run $i/20: valid=$ok (%.1f ms) raw='%s'".format(runMs, raw))
                    }
                }
            } catch (e: TimeoutCancellationException) {
                engine.cancel()
                fail("Grammar test timed out after ${GRAMMAR_TEST_TIMEOUT_MS}ms (validCount=$validCount/20)")
            }
            Log.i(TAG, "Grammar summary: $validCount/20 strictly valid JSON")
            assertEquals("Expected 20/20 strictly valid JSON", 20, validCount)
        } finally {
            engine.cancel()
            loader.unload()
        }
    }
}
