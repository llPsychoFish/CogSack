package com.cogsack.app.inference

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelLoaderTest {

    private class FakeNative(
        var loadResult: Boolean = true,
        var lastError: Int = 0
    ) : NativeApi {
        val loadedCtxs = mutableListOf<Int>()
        var unloadCalls = 0

        override fun loadModel(path: String, nCtx: Int): Boolean {
            loadedCtxs += nCtx
            return loadResult
        }

        override fun generate(prompt: String, maxTokens: Int) = ""
        override fun generateWithGrammar(prompt: String, maxTokens: Int, grammar: String) = ""
        override fun generateStreaming(prompt: String, maxTokens: Int, grammar: String, onToken: (String) -> Unit) = 0
        override fun cancel() {}
        override fun unload() { unloadCalls++ }
        override fun stats() = "{}"
        override fun nativeLastError() = lastError
    }

    private class FakeCatalog(
        var availableBytes: Long,
        var lowMemory: Boolean = false,
        var recheckAvailableBytes: Long? = null
    ) : ModelCatalog {
        private var calls = 0

        override fun listModels(): List<ModelMetadata> = emptyList()

        override fun estimateRamFit(metadata: ModelMetadata): RamFitEstimate =
            selectContextAndEstimate(metadata).estimate

        override fun estimateRamFit(metadata: ModelMetadata, nCtx: Int): RamFitEstimate {
            calls++
            val avail = recheckAvailableBytes ?: availableBytes
            return ModelManager.estimateRamFit(metadata, avail, lowMemory, nCtx)
        }

        override fun selectContextAndEstimate(metadata: ModelMetadata): ContextFitSelection =
            ModelManager.selectContextAndEstimate(metadata, availableBytes, lowMemory)
    }

    private fun qwenMetadata(sizeBytes: Long = 675_710_816L) = ModelMetadata(
        path = "/models/qwen.gguf",
        name = "Qwen2.5-0.5B",
        sizeBytes = sizeBytes,
        blockCount = 24,
        contextLength = 32768,
        headCount = 14,
        headCountKv = 2,
        embeddingLength = 896
    )

    @Test
    fun selectsSmallerContextWhenMemoryIsTightAndPassesExactCtxToNative() = runBlocking {
        // 1,010.6 MB avail -> 85% safe budget is ~859.0 MB.
        // At ctx=512 (~854.0 MB) it fits, while ctx=1024 (~864.5 MB) and higher exceed the budget.
        val native = FakeNative(loadResult = true)
        val catalog = FakeCatalog(availableBytes = 1_010_600_000L)
        val loader = DefaultModelLoader(LlamaEngine(native), catalog)

        val result = loader.loadModel(qwenMetadata())

        assertTrue(result is LoadResult.Success)
        val success = result as LoadResult.Success
        assertEquals(512, success.selectedCtx)
        assertEquals(listOf(512), native.loadedCtxs)
    }

    @Test
    fun rejectsWhenModelDoesNotFitEvenAtSmallestContext() = runBlocking {
        val native = FakeNative(loadResult = true)
        val catalog = FakeCatalog(availableBytes = 600L * 1024 * 1024)
        val loader = DefaultModelLoader(LlamaEngine(native), catalog)

        val result = loader.loadModel(qwenMetadata())

        assertTrue(result is LoadResult.Failure)
        val failure = result as LoadResult.Failure
        assertEquals(LoadFailureReason.INSUFFICIENT_MEMORY, failure.reason)
        assertEquals(512, failure.selectedCtx)
        assertTrue(native.loadedCtxs.isEmpty())
    }

    @Test
    fun rejectsWhenAndroidReportsLowMemory() = runBlocking {
        val native = FakeNative(loadResult = true)
        val catalog = FakeCatalog(availableBytes = 4_000_000_000L, lowMemory = true)
        val loader = DefaultModelLoader(LlamaEngine(native), catalog)

        val result = loader.loadModel(qwenMetadata())

        assertTrue(result is LoadResult.Failure)
        assertEquals(LoadFailureReason.LOW_MEMORY_STATE, (result as LoadResult.Failure).reason)
        assertTrue(native.loadedCtxs.isEmpty())
    }

    @Test
    fun catchesMemoryDropBetweenPreflightAndNativeRecheck() = runBlocking {
        val native = FakeNative(loadResult = true)
        val catalog = FakeCatalog(
            availableBytes = 2_000_000_000L,
            recheckAvailableBytes = 500_000_000L
        )
        val loader = DefaultModelLoader(LlamaEngine(native), catalog)

        val result = loader.loadModel(qwenMetadata())

        assertTrue(result is LoadResult.Failure)
        assertEquals(LoadFailureReason.INSUFFICIENT_MEMORY, (result as LoadResult.Failure).reason)
        assertTrue(native.loadedCtxs.isEmpty())
    }

    @Test
    fun mapsAllNativeLoadErrorCodesAccurately() = runBlocking {
        val cases = mapOf(
            -5 to LoadFailureReason.INSUFFICIENT_MEMORY,
            -6 to LoadFailureReason.INVALID_FILE,
            -7 to LoadFailureReason.GENERATION_IN_FLIGHT,
            -8 to LoadFailureReason.MODEL_ALLOCATION_FAILED,
            -9 to LoadFailureReason.CONTEXT_INIT_FAILED,
            -10 to LoadFailureReason.SAMPLER_INIT_FAILED
        )

        for ((code, expectedReason) in cases) {
            val native = FakeNative(loadResult = false, lastError = code)
            val catalog = FakeCatalog(availableBytes = 4_000_000_000L)
            val loader = DefaultModelLoader(LlamaEngine(native), catalog)

            val result = loader.loadModel(qwenMetadata())
            assertTrue("Expected failure for code $code", result is LoadResult.Failure)
            val failure = result as LoadResult.Failure
            assertEquals("Mismatch for code $code", expectedReason, failure.reason)
            assertEquals(code, failure.nativeErrorCode)
        }
    }
}
