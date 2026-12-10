package com.cogsack.app.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cogsack.app.core.model.SearchHit
import com.cogsack.app.data.model.MessageRole
import com.cogsack.app.data.model.MessageUiModel

/**
 * One chat turn. User text is a filled bubble on the right; assistant text is
 * markdown on the left with no bubble, so tables and code blocks get the width.
 *
 * While [isStreaming], a block cursor is appended to the raw text so the user sees
 * the answer is still arriving (UI_SPEC "no blocking spinners").
 */
@Composable
fun MessageBubble(
    message: MessageUiModel,
    isStreaming: Boolean = false,
    citations: Map<Int, SearchHit> = emptyMap(),
    onCitationClick: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isUser = message.role == MessageRole.USER
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        if (isUser) {
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            )
        } else {
            Column(modifier = Modifier.widthIn(max = 560.dp)) {
                MarkdownText(
                    markdown = if (isStreaming) message.content + STREAMING_CURSOR else message.content,
                    citations = if (isStreaming) emptyMap() else citations,
                    onCitationClick = onCitationClick
                )
                if (!isStreaming && message.content.isNotBlank()) {
                    CopyButton(text = message.content)
                }
            }
        }
    }
}

@Composable
private fun CopyButton(text: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    IconButton(
        onClick = {
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("message", text))
        },
        modifier = modifier
            .size(48.dp)
            .semantics { contentDescription = "Copy message" }
    ) {
        Icon(
            imageVector = Icons.Filled.ContentCopy,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

internal const val STREAMING_CURSOR = "\u258C"
