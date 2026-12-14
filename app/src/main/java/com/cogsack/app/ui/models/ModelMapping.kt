package com.cogsack.app.ui.models

import com.cogsack.app.data.db.ModelEntity
import com.cogsack.app.data.model.ModelStatus
import com.cogsack.app.inference.ModelMetadata

/**
 * Bridges the two representations: `:inference` reads the file, `:data` stores the
 * row. Room deliberately stores no RAM verdict (it depends on free memory now).
 */
internal fun ModelMetadata.toEntity(
    now: Long,
    downloadUrl: String? = null,
    status: ModelStatus = ModelStatus.COMPLETE
): ModelEntity = ModelEntity(
    path = path,
    name = name,
    sizeBytes = sizeBytes,
    architecture = architecture,
    modelName = modelName,
    fileType = fileType,
    blockCount = blockCount,
    contextLength = contextLength,
    headCount = headCount,
    headCountKv = headCountKv,
    embeddingLength = embeddingLength,
    nCtx = nCtx,
    nThreads = nThreads,
    addedAt = now,
    downloadUrl = downloadUrl,
    downloadStatus = status.storage,
    downloadedBytes = if (status == ModelStatus.COMPLETE) sizeBytes else 0L,
    totalBytes = sizeBytes
)

internal fun ModelEntity.toMetadata(): ModelMetadata = ModelMetadata(
    path = path,
    name = name,
    sizeBytes = sizeBytes,
    architecture = architecture,
    modelName = modelName,
    fileType = fileType,
    blockCount = blockCount,
    contextLength = contextLength,
    headCount = headCount,
    headCountKv = headCountKv,
    embeddingLength = embeddingLength,
    nCtx = nCtx,
    nThreads = nThreads
)
