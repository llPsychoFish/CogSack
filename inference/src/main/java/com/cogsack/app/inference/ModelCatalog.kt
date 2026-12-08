package com.cogsack.app.inference

/**
 * The read-only slice of [ModelManager] the chat screen needs: what is installed
 * and whether a model fits in RAM.
 *
 * It exists so [ChatUiState][com.cogsack.app.ui.chat.ChatUiState]-driving code can
 * be unit-tested on the JVM — `ActivityManager` (and therefore
 * `ModelManager.getAvailableRam()`) is not available there.
 */
interface ModelCatalog {

    fun listModels(): List<ModelMetadata>

    /** RAM-fit estimate against the device's currently available memory. */
    fun estimateRamFit(metadata: ModelMetadata): RamFitEstimate
}
