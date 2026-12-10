package com.cogsack.app.core.model

/**
 * One web search result, provider-agnostic. Produced by `SearchProvider`
 * implementations in `:tools-web`, consumed by Ask mode (Phase 3) for
 * citation injection and by Agent mode (Phase 5) `web_search` tool.
 */
data class SearchHit(
    val title: String,
    val url: String,
    val snippet: String,
    /** Provider that produced this hit: "tavily" or "duckduckgo". */
    val source: String,
)
