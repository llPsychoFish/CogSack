package com.cogsack.app.data.repository

import com.cogsack.app.data.model.ConversationMode
import com.cogsack.app.data.model.ConversationUiModel
import kotlinx.coroutines.flow.Flow

interface ConversationRepository {

    /** Conversations ordered by most recently updated, with a last-message preview. */
    fun observeAll(): Flow<List<ConversationUiModel>>

    fun observe(id: Long): Flow<ConversationUiModel?>

    suspend fun create(title: String, mode: ConversationMode, modelId: String): Long

    suspend fun rename(id: Long, title: String)

    /** Bumps `updatedAt` so the conversation floats to the top of the list. */
    suspend fun touch(id: Long)

    suspend fun delete(id: Long)

    suspend fun getById(id: Long): ConversationUiModel?
}
