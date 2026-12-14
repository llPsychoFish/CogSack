package com.cogsack.app.inference

/**
 * The read-only slice of [ModelManager] the chat screen needs: what is installed
 * and whether a model fits in RAM.
 *
 * It exists so [ChatUiState][com.cogsack.app.ui.chat.ChatUiState]-driving code can
 * be unit-tested on the JVM — `ActivityManager` (and therefore
 * `ModelManager.getAvailableRam()`) is not available there.
 */
data class ContextFitSelection(
    val selectedCtx: Int,
    val estimate: RamFitEstimate
)

interface ModelCatalog {

    fun listModels(): List<ModelMetadata>

    /** RAM-fit estimate against the device's currently available memory. */
    fun estimateRamFit(metadata: ModelMetadata): RamFitEstimate

    /** RAM-fit estimate for a specific runtime context length [nCtx]. */
    fun estimateRamFit(metadata: ModelMetadata, nCtx: Int): RamFitEstimate =
        estimateRamFit(metadata)

    /** Selects the largest viable context length for current memory, or the smallest candidate if none fit. */
    fun selectContextAndEstimate(metadata: ModelMetadata): ContextFitSelection =
        ContextFitSelection(
            selectedCtx = metadata.nCtx,
            estimate = estimateRamFit(metadata)
        )
}
