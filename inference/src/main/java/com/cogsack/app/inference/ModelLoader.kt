package com.cogsack.app.inference

import kotlinx.coroutines.flow.StateFlow

/**
 * Central model-loading policy shared by Chat, Ask, and Models screens.
 *
 * Ensures every load attempt selects an appropriate context length for the
 * device's current memory, rechecks memory immediately before native allocation,
 * and surfaces structured [LoadResult] diagnostics instead of a plain Boolean.
 */
interface ModelLoader {
    val state: EngineState
    val stateFlow: StateFlow<EngineState>
    suspend fun loadModel(model: ModelMetadata): LoadResult
    suspend fun unload()
}

class DefaultModelLoader(
    private val engine: LlamaEngine,
    private val catalog: ModelCatalog
) : ModelLoader {

    override val state: EngineState
        get() = engine.state

    override val stateFlow: StateFlow<EngineState>
        get() = engine.stateFlow

    override suspend fun loadModel(model: ModelMetadata): LoadResult {
        val loaded = engine.state as? EngineState.Loaded
        if (loaded?.modelPath == model.path) {
            return LoadResult.Success(
                modelPath = model.path,
                selectedCtx = model.nCtx
            )
        }
        if (loaded != null) {
            engine.unload()
        }

        // 1. Preflight: select the largest viable context length for current memory.
        val selection = catalog.selectContextAndEstimate(model)
        if (!selection.estimate.fits) {
            val reason = if (selection.estimate.lowMemory) {
                LoadFailureReason.LOW_MEMORY_STATE
            } else {
                LoadFailureReason.INSUFFICIENT_MEMORY
            }
            return LoadResult.Failure(
                reason = reason,
                message = buildMemoryFailureMessage(selection.selectedCtx, selection.estimate),
                selectedCtx = selection.selectedCtx,
                estimate = selection.estimate
            )
        }

        // 2. Recheck memory immediately before native allocation.
        val recheck = catalog.estimateRamFit(model, selection.selectedCtx)
        if (!recheck.fits) {
            val reason = if (recheck.lowMemory) {
                LoadFailureReason.LOW_MEMORY_STATE
            } else {
                LoadFailureReason.INSUFFICIENT_MEMORY
            }
            return LoadResult.Failure(
                reason = reason,
                message = buildMemoryFailureMessage(selection.selectedCtx, recheck),
                selectedCtx = selection.selectedCtx,
                estimate = recheck
            )
        }

        // 3. Native load with the exact selectedCtx used in the estimate.
        return when (
            val result = engine.loadModelWithResult(
                ModelInfo(
                    path = model.path,
                    nCtx = selection.selectedCtx,
                    nThreads = model.nThreads
                )
            )
        ) {
            is LoadResult.Success -> result.copy(estimate = recheck)
            is LoadResult.Failure -> result.copy(
                selectedCtx = selection.selectedCtx,
                estimate = recheck
            )
        }
    }

    override suspend fun unload() {
        engine.unload()
    }

    private fun buildMemoryFailureMessage(selectedCtx: Int, estimate: RamFitEstimate): String {
        if (estimate.lowMemory) {
            return "Android is currently in a low-memory state (ctx=$selectedCtx). Close other apps and try again."
        }
        return "Not enough available memory to load this model (ctx=$selectedCtx, " +
            "needs ${ModelManager.formatBytes(estimate.estimatedRamBytes)}, " +
            "available ${ModelManager.formatBytes(estimate.availableRamBytes)})."
    }
}
