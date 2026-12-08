package com.cogsack.app.data.model

/** Lifecycle of a model file, stored as a string in [ModelEntity.downloadStatus]. */
enum class ModelStatus(val storage: String) {
    /** Fully on disk and usable. */
    COMPLETE("complete"),
    DOWNLOADING("downloading"),
    PAUSED("paused"),
    FAILED("failed");

    companion object {
        fun fromStorage(value: String): ModelStatus =
            entries.firstOrNull { it.storage == value } ?: COMPLETE
    }
}
