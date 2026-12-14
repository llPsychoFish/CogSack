package com.cogsack.app.data.repository

import com.cogsack.app.data.db.ModelEntity
import com.cogsack.app.data.model.ModelStatus
import kotlinx.coroutines.flow.Flow

/**
 * Persistence for the model library.
 *
 * It knows nothing about the filesystem or `android.net.Uri`: `:data` must not
 * depend on `:inference` (see ARCHITECTURE.md), so the `:app` layer scans disk and
 * calls these methods to keep the rows honest.
 */
interface ModelRepository {

    fun observeAll(): Flow<List<ModelEntity>>

    suspend fun all(): List<ModelEntity>

    suspend fun get(path: String): ModelEntity?

    suspend fun put(model: ModelEntity)

    suspend fun remove(path: String)

    /** Bumps `lastUsedAt` so the last opened model leads the list. */
    suspend fun markUsed(path: String)

    suspend fun updateDownload(
        path: String,
        status: ModelStatus,
        downloadedBytes: Long,
        totalBytes: Long,
        error: String? = null
    )
}
