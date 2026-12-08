package com.cogsack.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    /** "chat" | "agent" — see [com.cogsack.app.data.model.ConversationMode]. */
    val mode: String,
    /** Model path (or identifier) this conversation was created with. */
    val modelId: String,
    val createdAt: Long,
    val updatedAt: Long
)
