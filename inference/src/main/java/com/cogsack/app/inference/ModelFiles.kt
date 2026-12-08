package com.cogsack.app.inference

import android.net.Uri
import java.io.File

/**
 * Outcome of importing a document into the models directory.
 *
 * A typed result instead of a nullable [ModelMetadata] because the screen has to
 * tell "already installed", "not a GGUF" and "no space" apart — and a silent
 * overwrite of a multi-gigabyte file is unacceptable.
 */
sealed interface ImportOutcome {
    data class Success(val metadata: ModelMetadata, val replacedExisting: Boolean) : ImportOutcome

    /** A file with the same name is already installed. */
    data object Exists : ImportOutcome
    data class Failed(val reason: String) : ImportOutcome
}

/**
 * Filesystem face of [ModelManager] used by the Models screen: install, delete and
 * list. An interface so the screen's ViewModel can be unit-tested on the JVM.
 */
interface ModelFiles {

    /** Directory every model (and `.part` download) lives in. */
    fun modelsDir(): File

    fun listModels(): List<ModelMetadata>

    /**
     * Copies [uri] into the models directory, reporting copied/total bytes.
     *
     * [displayName] comes from `OpenableColumns.DISPLAY_NAME` (the SAF document id
     * in `lastPathSegment` is not a filename). [sizeHint] is the provider's
     * `OpenableColumns.SIZE`, used for the free-space check when present.
     */
    suspend fun importModel(
        uri: Uri,
        displayName: String?,
        sizeHint: Long?,
        overwrite: Boolean,
        onProgress: (copied: Long, total: Long) -> Unit
    ): ImportOutcome

    fun deleteModel(path: String): Boolean
}
