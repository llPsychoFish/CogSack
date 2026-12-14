package com.cogsack.app.data.repository

import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.db.ConversationEntity
import com.cogsack.app.data.fake.FakeConversationDao
import com.cogsack.app.data.model.ConversationMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationRepositoryImplTest {

    private val dao = FakeConversationDao()
    private var now = 1_000L
    private val repository = ConversationRepositoryImpl(dao, Clock { now })

    @Test
    fun createStoresModeAndTimestamps() = runTest {
        now = 42L

        val id = repository.create("New chat", ConversationMode.AGENT, "/models/a.gguf")

        val stored = dao.getById(id)
        assertEquals("New chat", stored?.title)
        assertEquals("agent", stored?.mode)
        assertEquals("/models/a.gguf", stored?.modelId)
        assertEquals(42L, stored?.createdAt)
        assertEquals(42L, stored?.updatedAt)
    }

    @Test
    fun observeAllExposesModeAndCollapsedPreview() = runTest {
        val id = repository.create("Chat", ConversationMode.CHAT, "model.gguf")
        dao.previews[id] = "  hello\n\nworld  "

        val conversation = repository.observeAll().first().single()

        assertEquals(ConversationMode.CHAT, conversation.mode)
        assertEquals("hello world", conversation.lastMessagePreview)
    }

    @Test
    fun previewIsNullWhenThereAreNoMessages() = runTest {
        repository.create("Empty", ConversationMode.CHAT, "model.gguf")

        assertNull(repository.observeAll().first().single().lastMessagePreview)
    }

    @Test
    fun observeAllOrdersByUpdatedAtDescending() = runTest {
        now = 1L
        repository.create("older", ConversationMode.CHAT, "model.gguf")
        now = 9L
        repository.create("newer", ConversationMode.CHAT, "model.gguf")

        assertEquals(listOf("newer", "older"), repository.observeAll().first().map { it.title })
    }

    @Test
    fun unknownStoredModeFallsBackToChat() = runTest {
        dao.insert(
            ConversationEntity(
                title = "legacy",
                mode = "bogus",
                modelId = "model.gguf",
                createdAt = 1L,
                updatedAt = 1L
            )
        )

        assertEquals(ConversationMode.CHAT, repository.observeAll().first().single().mode)
    }

    @Test
    fun renameUsesInjectedClock() = runTest {
        val id = repository.create("Chat", ConversationMode.CHAT, "model.gguf")
        now = 77L

        repository.rename(id, "Renamed")

        assertEquals("Renamed", dao.getById(id)?.title)
        assertEquals(77L, dao.getById(id)?.updatedAt)
    }

    @Test
    fun touchUsesInjectedClock() = runTest {
        val id = repository.create("Chat", ConversationMode.CHAT, "model.gguf")
        now = 88L

        repository.touch(id)

        assertEquals(88L, dao.getById(id)?.updatedAt)
    }

    @Test
    fun deleteDelegatesToDao() = runTest {
        val id = repository.create("Chat", ConversationMode.CHAT, "model.gguf")

        repository.delete(id)

        assertEquals(listOf(id), dao.deletedIds)
        assertNull(dao.getById(id))
    }

    @Test
    fun observeByIdEmitsNullForUnknownConversation() = runTest {
        assertNull(repository.observe(404L).first())
    }
}
