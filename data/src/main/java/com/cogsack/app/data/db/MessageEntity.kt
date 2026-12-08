package com.cogsack.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * FK CASCADE is what makes "delete a conversation" remove its messages; do not
 * drop it without also deleting from [MessageDao] explicitly.
 */
@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val conversationId: Long,
    /** "user" | "assistant" | "system" | "tool" — see MessageRole. */
    val role: String,
    /** Raw markdown; rendering happens in :app. */
    val content: String,
    val toolCallsJson: String? = null,
    val createdAt: Long
)
