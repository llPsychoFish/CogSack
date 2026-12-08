package com.cogsack.app.inference

/** Receives each decoded piece from native streaming generation. */
fun interface TokenCallback {
    fun onToken(token: String)
}

object NativeBridge {
    init {
        System.loadLibrary("cogsack")
    }

    @JvmStatic
    external fun nativeVersion(): String

    @JvmStatic
    external fun nativeLastError(): Int

    @JvmStatic
    external fun loadModel(path: String, nCtx: Int): Boolean

    @JvmStatic
    external fun generate(prompt: String, maxTokens: Int): String

    @JvmStatic
    external fun generateWithGrammar(prompt: String, maxTokens: Int, grammar: String): String

    /**
     * Blocking streaming generate: pushes each piece to [onToken] on this thread
     * and returns the native error code (0 = success). Cancel via [cancel].
     */
    @JvmStatic
    external fun generateStreaming(
        prompt: String,
        maxTokens: Int,
        grammar: String,
        onToken: TokenCallback
    ): Int

    @JvmStatic
    external fun cancel()

    @JvmStatic
    external fun unload()

    @JvmStatic
    external fun stats(): String
}