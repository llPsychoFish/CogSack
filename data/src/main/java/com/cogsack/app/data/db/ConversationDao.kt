package com.cogsack.app.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A conversation row plus its newest message, for the conversation list. */
data class ConversationWithPreview(
    @Embedded val conversation: ConversationEntity,
    val lastMessagePreview: String?
)

@Dao
interface ConversationDao {

    @Insert
    suspend fun insert(conversation: ConversationEntity): Long

    @Query(
        """
        SELECT c.*,
               (SELECT m.content FROM messages m
                WHERE m.conversationId = c.id
                ORDER BY m.id DESC LIMIT 1) AS lastMessagePreview
        FROM conversations c
        ORDER BY c.updatedAt DESC
        """
    )
    fun observeAllWithPreview(): Flow<List<ConversationWithPreview>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeById(id: Long): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getById(id: Long): ConversationEntity?

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: Long, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()
}
