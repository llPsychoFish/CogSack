package com.cogsack.app.inference

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SamplerParams(
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.1f,
    val seed: Int = -1,
    val maxTokens: Int = 512,
    val jsonSchema: String? = null,
    val gbnfGrammar: String? = null
)

data class GenerationStats(
    val promptMs: Double = 0.0,
    val tokensPerSec: Double = 0.0,
    val nTokens: Int = 0,
    val nPrompt: Int = 0
)

data class ModelInfo(
    val path: String,
    val nCtx: Int = 2048,
    val nThreads: Int = 4
)

sealed class EngineState {
    data object Idle : EngineState()
    data object Loading : EngineState()
    data class Loaded(val modelPath: String) : EngineState()
    data object Generating : EngineState()
    data class Error(val message: String) : EngineState()
}

/**
 * @param native injected so streaming and error handling are unit-testable; the
 * default is the real JNI bridge. Native model state is process-global, which is
 * why the DI graph binds this class as a singleton.
 */
class LlamaEngine(private val native: NativeApi = NativeBridgeApi) {

    private var isLoaded: Boolean = false
    private var currentModelPath: String? = null

    val state: EngineState
        get() = if (isLoaded) EngineState.Loaded(currentModelPath ?: "") else EngineState.Idle

    suspend fun loadModel(model: ModelInfo): Boolean = withContext(Dispatchers.IO) {
        val result = native.loadModel(model.path, model.nCtx)
        if (result) {
            isLoaded = true
            currentModelPath = model.path
        }
        result
    }

    fun generate(prompt: String, params: SamplerParams = SamplerParams()): Flow<String> = flow<String> {
        if (!isLoaded) return@flow

        val grammar = resolveGrammar(params)
        val output = if (grammar.isNotEmpty()) {
            native.generateWithGrammar(prompt, params.maxTokens, grammar)
        } else {
            native.generate(prompt, params.maxTokens)
        }
        val err = native.nativeLastError()
        if (err != 0) {
            emit("ERROR: native generate failed (code=$err)")
        } else if (output.isNotEmpty()) {
            emit(output)
        }
    }.flowOn(Dispatchers.IO)

    fun generateWithGrammar(prompt: String, grammar: String, params: SamplerParams = SamplerParams()): Flow<String> = flow<String> {
        if (!isLoaded) return@flow

        val output = native.generateWithGrammar(prompt, params.maxTokens, grammar)
        val err = native.nativeLastError()
        if (err != 0) {
            emit("ERROR: native generateWithGrammar failed (code=$err)")
        } else if (output.isNotEmpty()) {
            emit(output)
        }
    }.flowOn(Dispatchers.IO)

    fun generateWithJsonSchema(prompt: String, params: SamplerParams = SamplerParams()): Flow<String> = flow<String> {
        if (!isLoaded) return@flow
        if (params.jsonSchema.isNullOrBlank()) return@flow

        val gbnf = JsonSchemaToGbnf().convert(params.jsonSchema)
        val output = native.generateWithGrammar(prompt, params.maxTokens, gbnf)
        val err = native.nativeLastError()
        if (err != 0) {
            emit("ERROR: native generateWithJsonSchema failed (code=$err)")
        } else if (output.isNotEmpty()) {
            emit(output)
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Emits pieces as llama.cpp produces them.
     *
     * The native call is blocking and pushes into a Kotlin callback, so it runs in
     * a child coroutine: that keeps [awaitClose] reachable, which is what turns
     * "collector cancelled" into a real native cancel instead of a thread that
     * keeps decoding into a dead channel.
     */
    fun generateStreaming(prompt: String, params: SamplerParams = SamplerParams()): Flow<String> =
        callbackFlow {
            if (!isLoaded) {
                close()
                return@callbackFlow
            }

            val grammar = resolveGrammar(params)
            val worker = launch(Dispatchers.IO) {
                val result = try {
                    native.generateStreaming(prompt, params.maxTokens, grammar) { piece ->
                        trySend(piece)
                    }
                } catch (t: Throwable) {
                    close(t)
                    return@launch
                }
                if (result != 0) {
                    close(IOException("native generateStreaming failed (code=$result)"))
                } else {
                    close()
                }
            }

            awaitClose {
                native.cancel()
                worker.cancel()
            }
        }.flowOn(Dispatchers.IO)

    fun cancel() {
        native.cancel()
    }

    /** Maps native error codes to user-friendly messages. */
    fun errorMessage(code: Int): String = when (code) {
        1 -> "No KV cache slot available. Try a shorter prompt."
        2 -> "Generation was aborted."
        -1 -> "Invalid batch or fatal decode error."
        -2 -> "Prompt does not fit in context window. Try a shorter prompt."
        -3 -> "Prompt plus max tokens exceeds context window."
        -4 -> "No model is loaded. Please load a model first."
        -5 -> "Not enough available RAM to load model safely."
        else -> "Generation failed (code=$code)."
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        native.unload()
        isLoaded = false
        currentModelPath = null
    }

    fun stats(): GenerationStats {
        val json = native.stats()
        return parseStats(json)
    }

    fun isModelLoaded(): Boolean = isLoaded

    private fun resolveGrammar(params: SamplerParams): String {
        return when {
            params.gbnfGrammar != null && params.gbnfGrammar.isNotBlank() -> params.gbnfGrammar!!
            params.jsonSchema != null && params.jsonSchema.isNotBlank() -> JsonSchemaToGbnf().convert(params.jsonSchema!!)
            else -> ""
        }
    }

    private fun parseStats(json: String): GenerationStats {
        // Simple JSON parsing without external library
        return try {
            val promptMs = extractJsonDouble(json, "prompt_ms")
            val tps = extractJsonDouble(json, "tokens_per_sec")
            val nTokens = extractJsonInt(json, "n_tokens")
            val nPrompt = extractJsonInt(json, "n_prompt")
            GenerationStats(promptMs, tps, nTokens, nPrompt)
        } catch (e: Exception) {
            GenerationStats()
        }
    }

    private fun extractJsonDouble(json: String, key: String): Double {
        val pattern = "\"$key\":([0-9.]+)".toRegex()
        return pattern.find(json)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
    }

    private fun extractJsonInt(json: String, key: String): Int {
        val pattern = "\"$key\":([0-9]+)".toRegex()
        return pattern.find(json)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
}
