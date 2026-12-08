package com.cogsack.app.data.repository

import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.db.ModelDao
import com.cogsack.app.data.db.ModelEntity
import com.cogsack.app.data.model.ModelStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class ModelRepositoryImpl @Inject constructor(
    private val modelDao: ModelDao,
    private val clock: Clock
) : ModelRepository {

    override fun observeAll(): Flow<List<ModelEntity>> = modelDao.observeAll()

    override suspend fun all(): List<ModelEntity> = modelDao.getAll()

    override suspend fun get(path: String): ModelEntity? = modelDao.get(path)

    override suspend fun put(model: ModelEntity) = modelDao.upsert(model)

    override suspend fun remove(path: String) = modelDao.delete(path)

    override suspend fun markUsed(path: String) = modelDao.markUsed(path, clock.nowMillis())

    override suspend fun updateDownload(
        path: String,
        status: ModelStatus,
        downloadedBytes: Long,
        totalBytes: Long,
        error: String?
    ) = modelDao.updateDownload(
        path = path,
        status = status.storage,
        downloaded = downloadedBytes,
        total = totalBytes,
        error = error
    )
}
