package com.cogsack.app.inference

import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaEngineStreamingTest {

    /** No native code: streaming, errors and cancel are all driven from here. */
    private class FakeNative(
        private val pieces: List<String> = emptyList(),
        private val result: Int = 0,
        private val blockUntilCancelled: Boolean = false
    ) : NativeApi {
        @Volatile
        var cancelCalled = false
        var loads = 0

        override fun loadModel(path: String, nCtx: Int): Boolean {
            loads++
            return true
        }

        override fun generate(prompt: String, maxTokens: Int): String = ""

        override fun generateWithGrammar(prompt: String, maxTokens: Int, grammar: String): String = ""

        override fun generateStreaming(
            prompt: String,
            maxTokens: Int,
            grammar: String,
            onToken: (String) -> Unit
        ): Int {
            if (blockUntilCancelled) {
                var index = 0
                while (!cancelCalled) {
                    onToken("tick$index")
                    index++
                    Thread.sleep(2)
                }
                return 0
            }
            pieces.forEach(onToken)
            return result
        }

        override fun cancel() {
            cancelCalled = true
        }

        override fun unload() = Unit

        override fun stats(): String = "{}"

        override fun nativeLastError(): Int = 0
    }

    @Test
    fun streamsPiecesInOrderAsTheyAreProduced() = runTest {
        val engine = LlamaEngine(FakeNative(pieces = listOf("Hel", "lo", " world")))
        engine.loadModel(ModelInfo("/models/test.gguf"))

        assertEquals(listOf("Hel", "lo", " world"), engine.generateStreaming("hi").toList())
    }

    @Test
    fun surfacesTheNativeErrorCode() = runTest {
        val engine = LlamaEngine(FakeNative(pieces = listOf("partial"), result = -4))
        engine.loadModel(ModelInfo("/models/test.gguf"))

        val error = assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking { engine.generateStreaming("hi").toList() }
        }

        assertTrue(error.message!!, error.message!!.contains("-4"))
    }

    @Test
    fun emitsNothingWhenNoModelIsLoaded() = runTest {
        val engine = LlamaEngine(FakeNative(pieces = listOf("a")))

        assertEquals(emptyList<String>(), engine.generateStreaming("hi").toList())
    }

    @Test
    fun cancellingTheCollectorCancelsNativeGeneration() = runTest {
        val native = FakeNative(blockUntilCancelled = true)
        val engine = LlamaEngine(native)
        engine.loadModel(ModelInfo("/models/test.gguf"))

        val firstPiece = engine.generateStreaming("hi").first()
        assertEquals("tick0", firstPiece)

        // awaitClose must reach the native cancel, otherwise a stopped chat keeps
        // burning battery on a channel nobody reads.
        withTimeout(5_000) {
            while (!native.cancelCalled) delay(10)
        }
        assertTrue(native.cancelCalled)
    }

    @Test
    fun cancelIsForwardedToNative() {
        val native = FakeNative()
        val engine = LlamaEngine(native)

        engine.cancel()

        assertTrue(native.cancelCalled)
    }
}
