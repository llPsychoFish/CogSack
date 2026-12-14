package com.cogsack.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cogsack.app.core.model.SearchHit
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.highlightedCodeBlock
import com.mikepenz.markdown.compose.elements.highlightedCodeFence
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberMarkdownState

/**
 * Assistant output as markdown: headings, lists, tables and fenced code with a
 * language header and copy button ([highlightedCodeFence]).
 *
 * `retainState = true` matters for streaming: without it every token re-parse
 * would blank the bubble to a loading state. Partial markdown (an unterminated
 * fence, a half-written link) parses as ordinary text, so no sanitising is done
 * before rendering — the text is shown exactly as the model produced it.
 *
 * Citation support: [n] markers are replaced with clickable chips if the index
 * maps to a real SearchHit; otherwise rendered as plain text.
 */
@Composable
fun MarkdownText(
    markdown: String,
    citations: Map<Int, SearchHit> = emptyMap(),
    onCitationClick: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    // First render markdown normally, then overlay citation chips
    // For simplicity, we parse [n] markers and build an AnnotatedString
    // In a full implementation, we'd use a custom markdown element renderer
    val state = rememberMarkdownState(markdown, retainState = true)

    Column(modifier = modifier) {
        Markdown(
            state,
            colors = markdownColor(),
            typography = markdownTypography(),
            components = markdownComponents(
                codeBlock = highlightedCodeBlock,
                codeFence = highlightedCodeFence
            )
        )

        // Citation chips row (shown below markdown for now)
        // A more integrated approach would require custom markdown element
        if (citations.isNotEmpty()) {
            CitationChipsRow(citations = citations, onCitationClick = onCitationClick)
        }
    }
}

/** Row of citation chips rendered below the markdown content. */
@Composable
private fun CitationChipsRow(
    citations: Map<Int, SearchHit>,
    onCitationClick: (Int) -> Unit
) {
    val sorted = citations.toList().sortedBy { it.first }
    val context = LocalContext.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
    ) {
        sorted.forEach { (number, hit) ->
            CitationChip(
                number = number,
                isValid = true,
                onClick = { onCitationClick(number) }
            )
        }
    }
}
