package com.cogsack.app.data.repository

import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.db.ConversationDao
import com.cogsack.app.data.db.MessageDao
import com.cogsack.app.data.db.MessageEntity
import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.data.model.MessageUiModel
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class MessageRepositoryImpl @Inject constructor(
    private val messageDao: MessageDao,
    private val conversationDao: ConversationDao,
    private val clock: Clock
) : MessageRepository {

    override fun observeByConversation(conversationId: Long): Flow<List<MessageUiModel>> =
        messageDao.observeByConversation(conversationId).map { rows -> rows.map { it.toUiModel() } }

    override suspend fun append(
        conversationId: Long,
        role: MessageRole,
        content: String,
        toolCallsJson: String?
    ): Long {
        val now = clock.nowMillis()
        val id = messageDao.insert(
            MessageEntity(
                conversationId = conversationId,
                role = role.storage,
                content = content,
                toolCallsJson = toolCallsJson,
                createdAt = now
            )
        )
        // Keeps the conversation list ordered by real activity.
        conversationDao.touch(conversationId, now)
        return id
    }

    override suspend fun updateContent(messageId: Long, content: String) {
        messageDao.updateContent(messageId, content)
    }

    override suspend fun latest(conversationId: Long): MessageUiModel? =
        messageDao.latest(conversationId)?.toUiModel()

    override suspend fun count(conversationId: Long): Int =
        messageDao.count(conversationId)

    override suspend fun deleteAllForConversation(conversationId: Long) {
        messageDao.deleteForConversation(conversationId)
    }

    private fun MessageEntity.toUiModel(): MessageUiModel =
        MessageUiModel(
            id = id,
            conversationId = conversationId,
            role = MessageRole.fromStorage(role),
            content = content,
            toolCallsJson = toolCallsJson,
            createdAt = createdAt
        )
}
