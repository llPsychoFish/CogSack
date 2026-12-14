package com.cogsack.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * An installed (or downloading) GGUF model.
 *
 * The file is the source of truth for the header fields; this row exists so the
 * list renders offline and so an interrupted download can be resumed by path.
 * RAM fit is deliberately NOT stored: it depends on the device's free memory at
 * read time and must be recomputed on every list read.
 */
@Entity(tableName = "models")
data class ModelEntity(
    /** Absolute path inside `filesDir/models/`. Primary key. */
    @PrimaryKey val path: String,
    val name: String,
    val sizeBytes: Long,
    val architecture: String = "unknown",
    val modelName: String = "unknown",
    /** Quantization, e.g. `Q4_K_M`. */
    val fileType: String = "unknown",
    val blockCount: Int = 0,
    val contextLength: Int = 2048,
    val headCount: Int = 0,
    val headCountKv: Int = 0,
    val embeddingLength: Int = 0,
    val nCtx: Int = 2048,
    val nThreads: Int = 4,
    val addedAt: Long,
    val lastUsedAt: Long = 0L,
    /** Where a downloaded model came from, for re-download. */
    val downloadUrl: String? = null,
    /** See [com.cogsack.app.data.model.ModelStatus]. */
    val downloadStatus: String = "complete",
    val downloadedBytes: Long = 0L,
    /** Expected size when known (from `Content-Length`); 0 when unknown. */
    val totalBytes: Long = 0L,
    val expectedSha256: String? = null,
    val downloadError: String? = null
)
