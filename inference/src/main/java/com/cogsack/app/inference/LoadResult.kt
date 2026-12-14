package com.cogsack.app.inference

/**
 * KV-cache element data type configured on the native llama_context.
 * `llama_context_default_params()` uses FP16 (2 bytes per element) for both K and V.
 */
enum class KvCacheType(val bytesPerElement: Double) {
    FP16(2.0),
    F32(4.0),
    Q8_0(1.0),
    Q4_0(0.5)
}

/** Distinct reasons a model load can fail across preflight and native allocation. */
enum class LoadFailureReason {
    INVALID_FILE,
    INSUFFICIENT_MEMORY,
    LOW_MEMORY_STATE,
    GENERATION_IN_FLIGHT,
    MODEL_ALLOCATION_FAILED,
    CONTEXT_INIT_FAILED,
    SAMPLER_INIT_FAILED,
    UNKNOWN
}

/** Structured outcome of a model load attempt. */
sealed interface LoadResult {
    data class Success(
        val modelPath: String,
        val selectedCtx: Int,
        val estimate: RamFitEstimate? = null
    ) : LoadResult

    data class Failure(
        val reason: LoadFailureReason,
        val message: String,
        val selectedCtx: Int? = null,
        val estimate: RamFitEstimate? = null,
        val nativeErrorCode: Int? = null
    ) : LoadResult
}
