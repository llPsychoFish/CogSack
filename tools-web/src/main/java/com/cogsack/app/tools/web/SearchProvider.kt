package com.cogsack.app.tools.web

import com.cogsack.app.core.model.SearchHit

/**
 * Typed search failures. The factory maps these to user-visible notices
 * (ADR-0007): a quota/invalid-key failure must never fail silently, or Ask
 * mode looks broken instead of degraded.
 */
sealed interface SearchError {
    /** 401/403 — the configured API key was rejected. */
    data object InvalidKey : SearchError

    /** 429 — rate limited or free-tier credits exhausted. */
    data object RateLimited : SearchError

    /** Transport failure (DNS, timeout, connection reset). */
    data object NetworkError : SearchError

    /** Keyless endpoint served an anti-bot challenge page instead of results. */
    data object BotChallenge : SearchError

    /** Unexpected HTTP status. */
    data class HttpError(val code: Int) : SearchError

    /** Response body could not be understood. */
    data class MalformedResponse(val detail: String) : SearchError
}

/** Reply from a single [SearchProvider]: hits, or a typed failure. */
sealed interface SearchReply {
    data class Hits(val hits: List<SearchHit>) : SearchReply
    data class Failed(val error: SearchError) : SearchReply
}

/**
 * A web search backend. Implementations: keyed Tavily (primary) and keyless
 * DuckDuckGo HTML scraping (fallback). Callers in `:app` should normally go
 * through [SearchProviderFactory], which applies key selection and fallback.
 */
interface SearchProvider {
    /** Stable provider id, also used as the [com.cogsack.app.core.security.ApiKeyStore] key. */
    val name: String

    suspend fun search(query: String, maxResults: Int): SearchReply
}

/** Provider id for the Tavily keyed provider / its stored API key. */
const val PROVIDER_TAVILY: String = "tavily"

/** Provider id for the keyless DuckDuckGo fallback (no key is ever stored). */
const val PROVIDER_DUCKDUCKGO: String = "duckduckgo"

/**
 * User-facing result of a factory search.
 *
 * @property hits results to cite; empty when [failure] is non-null or when a
 *   provider legitimately found nothing.
 * @property providerUsed display name of the provider that served [hits].
 * @property notice non-null when results are degraded (keyless fallback,
 *   quota reached, …). Must be shown to the user — never fail silently.
 * @property failure non-null only when no provider could serve results.
 */
data class SearchOutcome(
    val hits: List<SearchHit>,
    val providerUsed: String,
    val notice: String?,
    val failure: SearchError?,
)
