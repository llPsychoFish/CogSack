package com.cogsack.app.data.repository

import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.db.ConversationDao
import com.cogsack.app.data.db.ConversationEntity
import com.cogsack.app.data.db.ConversationWithPreview
import com.cogsack.app.data.model.ConversationMode
import com.cogsack.app.data.model.ConversationUiModel
import com.cogsack.app.data.model.previewOf
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class ConversationRepositoryImpl @Inject constructor(
    private val dao: ConversationDao,
    private val clock: Clock
) : ConversationRepository {

    override fun observeAll(): Flow<List<ConversationUiModel>> =
        dao.observeAllWithPreview().map { rows -> rows.map { it.toUiModel() } }

    override fun observe(id: Long): Flow<ConversationUiModel?> =
        dao.observeById(id).map { entity -> entity?.toUiModel(lastMessagePreview = null) }

    override suspend fun create(title: String, mode: ConversationMode, modelId: String): Long {
        val now = clock.nowMillis()
        return dao.insert(
            ConversationEntity(
                title = title,
                mode = mode.storage,
                modelId = modelId,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    override suspend fun rename(id: Long, title: String) {
        dao.rename(id, title, clock.nowMillis())
    }

    override suspend fun touch(id: Long) {
        dao.touch(id, clock.nowMillis())
    }

    override suspend fun delete(id: Long) {
        dao.deleteById(id)
    }

    override suspend fun getById(id: Long): ConversationUiModel? =
        dao.getById(id)?.toUiModel(lastMessagePreview = null)

    private fun ConversationWithPreview.toUiModel(): ConversationUiModel =
        conversation.toUiModel(previewOf(lastMessagePreview))

    private fun ConversationEntity.toUiModel(lastMessagePreview: String?): ConversationUiModel =
        ConversationUiModel(
            id = id,
            title = title,
            mode = ConversationMode.fromStorage(mode),
            modelId = modelId,
            lastMessagePreview = lastMessagePreview,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
}
