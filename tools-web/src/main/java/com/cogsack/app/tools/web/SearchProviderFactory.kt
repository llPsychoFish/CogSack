package com.cogsack.app.tools.web

import com.cogsack.app.core.security.ApiKeyStore

/**
 * Selects the search backend and degrades visibly when the keyed provider
 * cannot serve (ADR-0007).
 *
 * Routing:
 * - Tavily key configured → Tavily primary. Any failure falls back to the
 *   keyless DuckDuckGo provider **with a user-visible [SearchOutcome.notice]**.
 * - No key configured → DuckDuckGo directly, again with a notice.
 * - Tavily succeeds (even with zero hits) → no notice; that is a clean result.
 *
 * The free Tavily tier is 1,000 credits/month: [SearchError.RateLimited]
 * covers exhausted credits, [SearchError.InvalidKey] covers a rejected key.
 * Neither may fail silently — Ask mode would just look broken.
 */
class SearchProviderFactory(
    private val tavily: SearchProvider,
    private val duckDuckGo: SearchProvider,
    private val apiKeyStore: ApiKeyStore,
) {
    suspend fun search(query: String, maxResults: Int): SearchOutcome {
        val hasKey = !apiKeyStore.getKey(PROVIDER_TAVILY).isNullOrBlank()
        if (!hasKey) {
            return keylessSearch(query, maxResults, notice = NOTICE_NO_KEY)
        }
        return when (val reply = tavily.search(query, maxResults)) {
            is SearchReply.Hits -> SearchOutcome(
                hits = reply.hits,
                providerUsed = DISPLAY_TAVILY,
                notice = null,
                failure = null,
            )
            is SearchReply.Failed -> keylessSearch(
                query = query,
                maxResults = maxResults,
                notice = noticeFor(reply.error),
            )
        }
    }

    private suspend fun keylessSearch(
        query: String,
        maxResults: Int,
        notice: String,
    ): SearchOutcome = when (val reply = duckDuckGo.search(query, maxResults)) {
        is SearchReply.Hits -> SearchOutcome(
            hits = reply.hits,
            providerUsed = DISPLAY_DUCKDUCKGO_KEYLESS,
            notice = notice,
            failure = null,
        )
        is SearchReply.Failed -> SearchOutcome(
            hits = emptyList(),
            providerUsed = DISPLAY_DUCKDUCKGO_KEYLESS,
            notice = notice + NOTICE_FALLBACK_UNAVAILABLE,
            failure = reply.error,
        )
    }

    private fun noticeFor(error: SearchError): String = when (error) {
        SearchError.InvalidKey -> NOTICE_INVALID_KEY
        SearchError.RateLimited -> NOTICE_QUOTA_REACHED
        SearchError.NetworkError -> NOTICE_UNREACHABLE
        is SearchError.HttpError -> NOTICE_UNREACHABLE
        is SearchError.MalformedResponse -> NOTICE_UNREACHABLE
        SearchError.BotChallenge -> NOTICE_UNREACHABLE
    }

    companion object {
        const val DISPLAY_TAVILY: String = "Tavily"
        const val DISPLAY_DUCKDUCKGO_KEYLESS: String = "DuckDuckGo (keyless)"

        const val NOTICE_NO_KEY: String =
            "No search API key configured — showing limited keyless results. " +
                "Add a Tavily key in Settings for reliable search."
        const val NOTICE_INVALID_KEY: String =
            "Your Tavily API key was rejected — showing limited keyless results. " +
                "Check the key in Settings."
        const val NOTICE_QUOTA_REACHED: String =
            "Tavily search quota reached (free tier: 1,000 credits/month) — " +
                "showing limited keyless results."
        const val NOTICE_UNREACHABLE: String =
            "Search service unreachable — showing limited keyless results."
        const val NOTICE_FALLBACK_UNAVAILABLE: String =
            " Keyless search is also unavailable right now."
    }
}
