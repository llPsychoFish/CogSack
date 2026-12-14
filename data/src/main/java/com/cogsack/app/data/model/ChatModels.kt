package com.cogsack.app.data.model

/**
 * Modes from ARCHITECTURE.md §Data model. The entity stores the raw string so
 * the schema stays readable in sqlite; the UI always sees the enum.
 */
enum class ConversationMode(val storage: String) {
    CHAT("chat"),
    AGENT("agent");

    companion object {
        fun fromStorage(value: String): ConversationMode =
            entries.firstOrNull { it.storage == value } ?: CHAT
    }
}

enum class MessageRole(val storage: String) {
    USER("user"),
    ASSISTANT("assistant"),
    SYSTEM("system"),
    TOOL("tool");

    companion object {
        fun fromStorage(value: String): MessageRole =
            entries.firstOrNull { it.storage == value } ?: SYSTEM
    }
}

data class ConversationUiModel(
    val id: Long,
    val title: String,
    val mode: ConversationMode,
    val modelId: String,
    val lastMessagePreview: String?,
    val createdAt: Long,
    val updatedAt: Long
)

data class MessageUiModel(
    val id: Long,
    val conversationId: Long,
    val role: MessageRole,
    val content: String,
    val toolCallsJson: String?,
    val createdAt: Long
)

internal const val PREVIEW_MAX_CHARS = 140

private val WHITESPACE = Regex("\\s+")

/** Collapses whitespace and clips the newest message for the conversation list. */
internal fun previewOf(content: String?): String? =
    content
        ?.replace(WHITESPACE, " ")
        ?.trim()
        ?.take(PREVIEW_MAX_CHARS)
        ?.takeIf { it.isNotEmpty() }
