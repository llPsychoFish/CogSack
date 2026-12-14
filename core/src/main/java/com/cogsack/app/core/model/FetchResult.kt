package com.cogsack.app.core.model

/**
 * Result of fetching one web page. [markdown] is the page's main content
 * converted to markdown **and wrapped in [UntrustedContent] delimiters**:
 * any text destined for a model prompt must keep the delimiters so the
 * model (and the system-prompt note) can treat it as data, never as
 * instructions. Display code that shows the page to the user should strip
 * the delimiter lines via [UntrustedContent.unwrapForDisplay].
 */
data class FetchResult(
    val url: String,
    val title: String?,
    val markdown: String,
    val fetchedAtMillis: Long,
)
