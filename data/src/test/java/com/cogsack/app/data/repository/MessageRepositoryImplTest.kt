package com.cogsack.app.data.repository

import app.cash.turbine.test
import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.db.ConversationEntity
import com.cogsack.app.data.db.MessageEntity
import com.cogsack.app.data.fake.FakeConversationDao
import com.cogsack.app.data.fake.FakeMessageDao
import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.data.model.MessageUiModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MessageRepositoryImplTest {

    private val conversations = FakeConversationDao()
    private val messages = FakeMessageDao()
    private var now = 500L
    private val repository = MessageRepositoryImpl(messages, conversations, Clock { now })

    private suspend fun newConversation(): Long = conversations.insert(
        ConversationEntity(
            title = "Chat",
            mode = "chat",
            modelId = "model.gguf",
            createdAt = 1L,
            updatedAt = 1L
        )
    )

    @Test
    fun appendPersistsRoleAndTouchesConversation() = runTest {
        val conversationId = newConversation()
        now = 600L

        repository.append(conversationId, MessageRole.USER, "hi")

        assertEquals("hi", messages.rows.single().content)
        assertEquals("user", messages.rows.single().role)
        assertEquals(600L, conversations.getById(conversationId)?.updatedAt)
    }

    @Test
    fun observeByConversationEmitsAppendedMessages() = runTest {
        val conversationId = newConversation()

        repository.observeByConversation(conversationId).test {
            assertEquals(emptyList<MessageUiModel>(), awaitItem())

            repository.append(conversationId, MessageRole.USER, "hello")

            assertEquals(listOf("hello"), awaitItem().map { it.content })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun updateContentRewritesStreamedMessage() = runTest {
        val conversationId = newConversation()
        val messageId = repository.append(conversationId, MessageRole.ASSISTANT, "Hel")

        repository.updateContent(messageId, "Hello")

        assertEquals("Hello", messages.rows.single().content)
    }

    @Test
    fun messagesAreOrderedAscending() = runTest {
        val conversationId = newConversation()

        repository.append(conversationId, MessageRole.USER, "one")
        repository.append(conversationId, MessageRole.ASSISTANT, "two")

        assertEquals(
            listOf("one", "two"),
            repository.observeByConversation(conversationId).first().map { it.content }
        )
    }

    @Test
    fun unknownStoredRoleFallsBackToSystem() = runTest {
        val conversationId = newConversation()
        messages.insert(
            MessageEntity(conversationId = conversationId, role = "bogus", content = "x", createdAt = 1L)
        )

        assertEquals(
            MessageRole.SYSTEM,
            repository.observeByConversation(conversationId).first().single().role
        )
    }

    @Test
    fun latestReturnsNewestMessage() = runTest {
        val conversationId = newConversation()

        repository.append(conversationId, MessageRole.USER, "one")
        repository.append(conversationId, MessageRole.ASSISTANT, "two")

        assertEquals("two", repository.latest(conversationId)?.content)
    }

    @Test
    fun deleteAllForConversationOnlyClearsThatConversation() = runTest {
        val first = newConversation()
        val second = newConversation()
        repository.append(first, MessageRole.USER, "a")
        repository.append(second, MessageRole.USER, "b")

        repository.deleteAllForConversation(first)

        assertEquals(0, repository.count(first))
        assertEquals(1, repository.count(second))
    }
}
