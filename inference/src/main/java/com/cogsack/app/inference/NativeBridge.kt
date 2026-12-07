package com.cogsack.app.inference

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

    @JvmStatic
    external fun cancel()

    @JvmStatic
    external fun unload()

    @JvmStatic
    external fun stats(): String
}