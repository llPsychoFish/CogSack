package com.cogsack.app.inference

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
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

class LlamaEngine(private val context: Context) {

    private var isLoaded: Boolean = false
    private var currentModelPath: String? = null

    val state: EngineState
        get() = if (isLoaded) EngineState.Loaded(currentModelPath ?: "") else EngineState.Idle

    suspend fun loadModel(model: ModelInfo): Boolean = withContext(Dispatchers.IO) {
        val result = NativeBridge.loadModel(model.path, model.nCtx)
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
            NativeBridge.generateWithGrammar(prompt, params.maxTokens, grammar)
        } else {
            NativeBridge.generate(prompt, params.maxTokens)
        }
        val err = NativeBridge.nativeLastError()
        if (err != 0) {
            emit("ERROR: native generate failed (code=$err)")
        } else if (output.isNotEmpty()) {
            emit(output)
        }
    }.flowOn(Dispatchers.IO)

    fun generateWithGrammar(prompt: String, grammar: String, params: SamplerParams = SamplerParams()): Flow<String> = flow<String> {
        if (!isLoaded) return@flow

        val output = NativeBridge.generateWithGrammar(prompt, params.maxTokens, grammar)
        val err = NativeBridge.nativeLastError()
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
        val output = NativeBridge.generateWithGrammar(prompt, params.maxTokens, gbnf)
        val err = NativeBridge.nativeLastError()
        if (err != 0) {
            emit("ERROR: native generateWithJsonSchema failed (code=$err)")
        } else if (output.isNotEmpty()) {
            emit(output)
        }
    }.flowOn(Dispatchers.IO)

    fun generateStreaming(prompt: String, params: SamplerParams = SamplerParams()): Flow<String> = flow<String> {
        if (!isLoaded) return@flow

        // For now, generate full output and emit as single chunk
        // TODO: implement token-by-token streaming in JNI bridge
        val output = NativeBridge.generate(prompt, params.maxTokens)
        val err = NativeBridge.nativeLastError()
        if (err != 0) {
            emit("ERROR: native generateStreaming failed (code=$err)")
        } else if (output.isNotEmpty()) {
            emit(output)
        }
    }.flowOn(Dispatchers.IO)

    fun cancel() {
        NativeBridge.cancel()
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        NativeBridge.unload()
        isLoaded = false
        currentModelPath = null
    }

    fun stats(): GenerationStats {
        val json = NativeBridge.stats()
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