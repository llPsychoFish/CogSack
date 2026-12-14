package com.cogsack.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {

    /** Most recently used first; never-used models fall back to import order. */
    @Query("SELECT * FROM models ORDER BY lastUsedAt DESC, addedAt DESC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models ORDER BY lastUsedAt DESC, addedAt DESC")
    suspend fun getAll(): List<ModelEntity>

    @Query("SELECT * FROM models WHERE path = :path")
    suspend fun get(path: String): ModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: ModelEntity)

    @Query("DELETE FROM models WHERE path = :path")
    suspend fun delete(path: String)

    @Query("UPDATE models SET lastUsedAt = :at WHERE path = :path")
    suspend fun markUsed(path: String, at: Long)

    @Query(
        "UPDATE models SET downloadStatus = :status, downloadedBytes = :downloaded, " +
            "totalBytes = :total, downloadError = :error WHERE path = :path"
    )
    suspend fun updateDownload(
        path: String,
        status: String,
        downloaded: Long,
        total: Long,
        error: String?
    )
}
