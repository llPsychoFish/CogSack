package com.cogsack.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Room behaviour (schema, correlated preview query, FK CASCADE) that a fake
 * DAO cannot prove. Requires a device: `:data:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class AppDatabaseTest {

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        ).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun conversationRoundTrip() = runBlocking {
        val dao = database.conversationDao()

        val id = dao.insert(conversation())

        assertEquals("Chat", dao.getById(id)?.title)
        assertEquals(1, dao.observeAllWithPreview().first().size)
    }

    @Test
    fun deletingConversationCascadesToMessages() = runBlocking {
        val conversationDao = database.conversationDao()
        val messageDao = database.messageDao()
        val id = conversationDao.insert(conversation())
        messageDao.insert(message(id, "hi"))
        messageDao.insert(message(id, "there"))
        assertEquals(2, messageDao.count(id))

        conversationDao.deleteById(id)

        assertEquals(0, messageDao.count(id))
    }

    @Test
    fun observeAllWithPreviewUsesNewestMessage() = runBlocking {
        val conversationDao = database.conversationDao()
        val messageDao = database.messageDao()
        val id = conversationDao.insert(conversation())
        messageDao.insert(message(id, "first"))
        messageDao.insert(message(id, "last"))

        val row = conversationDao.observeAllWithPreview().first().single()

        assertEquals("last", row.lastMessagePreview)
    }

    @Test
    fun previewIsNullForConversationWithoutMessages() = runBlocking {
        database.conversationDao().insert(conversation())

        assertNull(database.conversationDao().observeAllWithPreview().first().single().lastMessagePreview)
    }

    private fun conversation() = ConversationEntity(
        title = "Chat",
        mode = "chat",
        modelId = "model.gguf",
        createdAt = 1L,
        updatedAt = 1L
    )

    private fun message(conversationId: Long, content: String) = MessageEntity(
        conversationId = conversationId,
        role = "user",
        content = content,
        createdAt = 1L
    )
}
