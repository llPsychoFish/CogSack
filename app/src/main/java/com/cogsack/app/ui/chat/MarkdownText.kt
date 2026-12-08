package com.cogsack.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
 */
@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier) {
    val state = rememberMarkdownState(markdown, retainState = true)
    Markdown(
        state,
        modifier = modifier,
        colors = markdownColor(),
        typography = markdownTypography(),
        components = markdownComponents(
            codeBlock = highlightedCodeBlock,
            codeFence = highlightedCodeFence
        )
    )
}
