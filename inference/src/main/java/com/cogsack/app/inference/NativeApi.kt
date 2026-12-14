package com.cogsack.app.inference

/**
 * The native surface LlamaEngine talks to. Exists so streaming (and the rest of
 * the engine) can be unit-tested on the JVM with a fake instead of loading
 * llama.cpp, which needs a device.
 */
interface NativeApi {
    fun loadModel(path: String, nCtx: Int): Boolean
    fun generate(prompt: String, maxTokens: Int): String
    fun generateWithGrammar(prompt: String, maxTokens: Int, grammar: String): String

    /**
     * Streams pieces to [onToken] on the calling thread and returns the native
     * error code (0 = success). Blocks until generation finishes or is cancelled.
     */
    fun generateStreaming(prompt: String, maxTokens: Int, grammar: String, onToken: (String) -> Unit): Int

    fun cancel()
    fun unload()
    fun stats(): String
    fun nativeLastError(): Int
}

object NativeBridgeApi : NativeApi {
    override fun loadModel(path: String, nCtx: Int): Boolean = NativeBridge.loadModel(path, nCtx)

    override fun generate(prompt: String, maxTokens: Int): String =
        NativeBridge.generate(prompt, maxTokens)

    override fun generateWithGrammar(prompt: String, maxTokens: Int, grammar: String): String =
        NativeBridge.generateWithGrammar(prompt, maxTokens, grammar)

    override fun generateStreaming(
        prompt: String,
        maxTokens: Int,
        grammar: String,
        onToken: (String) -> Unit
    ): Int = NativeBridge.generateStreaming(prompt, maxTokens, grammar, TokenCallback(onToken))

    override fun cancel() = NativeBridge.cancel()

    override fun unload() = NativeBridge.unload()

    override fun stats(): String = NativeBridge.stats()

    override fun nativeLastError(): Int = NativeBridge.nativeLastError()
}
