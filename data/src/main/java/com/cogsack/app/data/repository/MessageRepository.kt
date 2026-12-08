package com.cogsack.app.data.repository

import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.data.model.MessageUiModel
import kotlinx.coroutines.flow.Flow

interface MessageRepository {

    fun observeByConversation(conversationId: Long): Flow<List<MessageUiModel>>

    /**
     * Appends a message and returns its row id. Streaming generation persists the
     * assistant row once, then rewrites it by id via [updateContent] — no
     * "replace the last row" race with concurrent writes.
     */
    suspend fun append(
        conversationId: Long,
        role: MessageRole,
        content: String,
        toolCallsJson: String? = null
    ): Long

    suspend fun updateContent(messageId: Long, content: String)

    suspend fun latest(conversationId: Long): MessageUiModel?

    suspend fun count(conversationId: Long): Int

    suspend fun deleteAllForConversation(conversationId: Long)
}
