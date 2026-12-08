package com.cogsack.app.data.fake

import com.cogsack.app.data.db.ConversationDao
import com.cogsack.app.data.db.ConversationEntity
import com.cogsack.app.data.db.ConversationWithPreview
import com.cogsack.app.data.db.MessageDao
import com.cogsack.app.data.db.MessageEntity
import com.cogsack.app.data.db.ModelDao
import com.cogsack.app.data.db.ModelEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * In-memory stand-ins for the Room DAOs. They implement the DAO interfaces (which
 * is why those are interfaces, not abstract classes) so repository logic can be
 * tested on the JVM without Robolectric.
 */
class FakeConversationDao : ConversationDao {

    private val state = MutableStateFlow<List<ConversationEntity>>(emptyList())
    private var nextId = 1L

    /** What the DAO's correlated subquery would return for each conversation. */
    val previews = mutableMapOf<Long, String?>()
    val deletedIds = mutableListOf<Long>()

    val rows: List<ConversationEntity> get() = state.value

    override suspend fun insert(conversation: ConversationEntity): Long {
        val id = if (conversation.id != 0L) conversation.id else nextId++
        state.value = state.value.filterNot { it.id == id } + conversation.copy(id = id)
        return id
    }

    override fun observeAllWithPreview(): Flow<List<ConversationWithPreview>> =
        state.map { rows ->
            rows.sortedByDescending { it.updatedAt }
                .map { ConversationWithPreview(it, previews[it.id]) }
        }

    override fun observeById(id: Long): Flow<ConversationEntity?> =
        state.map { rows -> rows.firstOrNull { it.id == id } }

    override suspend fun getById(id: Long): ConversationEntity? =
        state.value.firstOrNull { it.id == id }

    override suspend fun rename(id: Long, title: String, updatedAt: Long) {
        state.value = state.value.map {
            if (it.id == id) it.copy(title = title, updatedAt = updatedAt) else it
        }
    }

    override suspend fun touch(id: Long, updatedAt: Long) {
        state.value = state.value.map {
            if (it.id == id) it.copy(updatedAt = updatedAt) else it
        }
    }

    override suspend fun deleteById(id: Long) {
        deletedIds += id
        state.value = state.value.filterNot { it.id == id }
    }

    override suspend fun deleteAll() {
        state.value = emptyList()
    }
}

class FakeMessageDao : MessageDao {

    private val state = MutableStateFlow<List<MessageEntity>>(emptyList())
    private var nextId = 1L

    val rows: List<MessageEntity> get() = state.value

    override suspend fun insert(message: MessageEntity): Long {
        val id = nextId++
        state.value = state.value + message.copy(id = id)
        return id
    }

    override fun observeByConversation(conversationId: Long): Flow<List<MessageEntity>> =
        state.map { rows ->
            rows.filter { it.conversationId == conversationId }.sortedBy { it.id }
        }

    override suspend fun latest(conversationId: Long): MessageEntity? =
        state.value.filter { it.conversationId == conversationId }.maxByOrNull { it.id }

    override suspend fun updateContent(id: Long, content: String) {
        state.value = state.value.map { if (it.id == id) it.copy(content = content) else it }
    }

    override suspend fun count(conversationId: Long): Int =
        state.value.count { it.conversationId == conversationId }

    override suspend fun deleteForConversation(conversationId: Long) {
        state.value = state.value.filterNot { it.conversationId == conversationId }
    }
}

class FakeModelDao : ModelDao {

    private val state = MutableStateFlow<List<ModelEntity>>(emptyList())

    val rows: List<ModelEntity> get() = state.value

    override fun observeAll(): Flow<List<ModelEntity>> =
        state.map { rows -> rows.sortedWith(compareByDescending<ModelEntity> { it.lastUsedAt }.thenByDescending { it.addedAt }) }

    override suspend fun getAll(): List<ModelEntity> = observeAll().first()

    override suspend fun get(path: String): ModelEntity? = state.value.firstOrNull { it.path == path }

    override suspend fun upsert(model: ModelEntity) {
        state.value = state.value.filterNot { it.path == model.path } + model
    }

    override suspend fun delete(path: String) {
        state.value = state.value.filterNot { it.path == path }
    }

    override suspend fun markUsed(path: String, at: Long) {
        state.value = state.value.map { if (it.path == path) it.copy(lastUsedAt = at) else it }
    }

    override suspend fun updateDownload(
        path: String,
        status: String,
        downloaded: Long,
        total: Long,
        error: String?
    ) {
        state.value = state.value.map {
            if (it.path == path) {
                it.copy(
                    downloadStatus = status,
                    downloadedBytes = downloaded,
                    totalBytes = total,
                    downloadError = error
                )
            } else {
                it
            }
        }
    }
}
