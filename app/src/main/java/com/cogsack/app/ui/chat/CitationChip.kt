package com.cogsack.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cogsack.app.core.model.SearchHit

/**
 * Citation chip rendered as [n] in assistant messages. Opens SourceSheet on tap.
 * Only renders as clickable if the citation index is valid (within citations map).
 */
@Composable
fun CitationChip(
    number: Int,
    isValid: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .background(
                if (isValid) colors.primaryContainer.copy(alpha = 0.8f) else colors.surfaceVariant,
                RoundedCornerShape(8.dp)
            )
            .semantics {
                contentDescription = if (isValid) "Citation $number, tap to view source" else "Citation $number (no source available)"
            }
            .clickable(enabled = isValid, onClick = onClick)
    ) {
        Text(
            text = "[$number]",
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Medium,
                color = if (isValid) colors.onPrimaryContainer else colors.onSurfaceVariant
            ),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

/**
 * Bottom sheet showing all citations with title, URL, and snippet.
 * Tap a citation to open its URL in the browser.
 */
@Composable
fun SourceSheet(
    citations: Map<Int, SearchHit>,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val context = LocalContext.current
    val sortedCitations = citations.toList().sortedBy { it.first }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sources", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(modifier = Modifier.padding(16.dp).fillMaxWidth()) {
                sortedCitations.forEach { (number, hit) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(8.dp))
                            .clickable(onClick = { onOpenUrl(hit.url) }),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Citation number badge
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
                                .padding(4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = number.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                        androidx.compose.foundation.layout.Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(
                                text = hit.title ?: hit.url,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                            androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = hit.snippet,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                            androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(4.dp))
                            Row {
                                Text(
                                    text = hit.url,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Filled.Launch,
                                    contentDescription = "Open in browser",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    if (number != sortedCitations.last().first) {
                        androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

/**
 * Extension to render citations inline in markdown text.
 * Replaces [n] markers with CitationChip where valid, plain text where invalid.
 */
@Composable
fun CitationAnnotatedString(
    markdown: String,
    citations: Map<Int, SearchHit>,
    onCitationClick: (Int) -> Unit
): AnnotatedString {
    return buildAnnotatedString {
        val citationRegex = Regex("\\[(\\d+)\\]")
        var lastIndex = 0
        for (match in citationRegex.findAll(markdown)) {
            val before = markdown.substring(lastIndex, match.range.start)
            if (before.isNotBlank()) {
                append(before)
            }
            val number = match.groupValues[1].toIntOrNull() ?: 0
            val hit = citations[number]
            val isValid = hit != null
            withStyle(
                SpanStyle(
                    color = if (isValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (isValid) FontWeight.Medium else FontWeight.Normal,
                    textDecoration = if (isValid) TextDecoration.Underline else TextDecoration.None
                )
            ) {
                append("[$number]")
            }
            if (isValid) {
                // Note: actual click handling would need touch delegation or
                // we use the CitationChip composable instead in MessageBubble
            }
            lastIndex = match.range.endInclusive + 1
        }
        if (lastIndex < markdown.length) {
            append(markdown.substring(lastIndex))
        }
    }
}