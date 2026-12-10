package com.cogsack.app.tools.web

import com.cogsack.app.core.model.SearchHit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scriptable [SearchProvider] fake; records how often it was called. */
private class FakeSearchProvider(
    override val name: String,
    private val reply: SearchReply,
) : SearchProvider {
    var callCount: Int = 0
        private set

    override suspend fun search(query: String, maxResults: Int): SearchReply {
        callCount++
        return reply
    }
}

class SearchProviderFactoryTest {

    private val tavilyHit = SearchHit("Tavily Hit", "https://a.example", "snippet", PROVIDER_TAVILY)
    private val ddgHit = SearchHit("DDG Hit", "https://b.example", "snippet", PROVIDER_DUCKDUCKGO)

    private fun factory(
        tavilyReply: SearchReply,
        ddgReply: SearchReply,
        withKey: Boolean,
    ): Triple<SearchProviderFactory, FakeSearchProvider, FakeSearchProvider> {
        val tavily = FakeSearchProvider(PROVIDER_TAVILY, tavilyReply)
        val ddg = FakeSearchProvider(PROVIDER_DUCKDUCKGO, ddgReply)
        val store = FakeApiKeyStore(
            if (withKey) mapOf(PROVIDER_TAVILY to "tvly-key") else emptyMap(),
        )
        return Triple(SearchProviderFactory(tavily, ddg, store), tavily, ddg)
    }

    @Test
    fun keyPresentAndTavilySucceeds_cleanResultNoNotice() = runTest {
        val (factory, tavily, ddg) = factory(
            tavilyReply = SearchReply.Hits(listOf(tavilyHit)),
            ddgReply = SearchReply.Hits(listOf(ddgHit)),
            withKey = true,
        )
        val outcome = factory.search("q", 5)
        assertEquals(listOf(tavilyHit), outcome.hits)
        assertEquals(SearchProviderFactory.DISPLAY_TAVILY, outcome.providerUsed)
        assertNull(outcome.notice)
        assertNull(outcome.failure)
        assertEquals(1, tavily.callCount)
        assertEquals(0, ddg.callCount)
    }

    @Test
    fun keyPresentQuotaReached_fallsBackToDuckDuckGoWithVisibleNotice() = runTest {
        val (factory, _, ddg) = factory(
            tavilyReply = SearchReply.Failed(SearchError.RateLimited),
            ddgReply = SearchReply.Hits(listOf(ddgHit)),
            withKey = true,
        )
        val outcome = factory.search("q", 5)
        assertEquals(listOf(ddgHit), outcome.hits)
        assertEquals(SearchProviderFactory.DISPLAY_DUCKDUCKGO_KEYLESS, outcome.providerUsed)
        assertEquals(SearchProviderFactory.NOTICE_QUOTA_REACHED, outcome.notice)
        assertNull(outcome.failure)
        assertEquals(1, ddg.callCount)
    }

    @Test
    fun keyPresentInvalidKey_fallsBackWithInvalidKeyNotice() = runTest {
        val (factory, _, _) = factory(
            tavilyReply = SearchReply.Failed(SearchError.InvalidKey),
            ddgReply = SearchReply.Hits(listOf(ddgHit)),
            withKey = true,
        )
        val outcome = factory.search("q", 5)
        assertEquals(SearchProviderFactory.NOTICE_INVALID_KEY, outcome.notice)
        assertEquals(listOf(ddgHit), outcome.hits)
    }

    @Test
    fun keyPresentNetworkError_fallsBackWithUnreachableNotice() = runTest {
        val (factory, _, _) = factory(
            tavilyReply = SearchReply.Failed(SearchError.NetworkError),
            ddgReply = SearchReply.Hits(listOf(ddgHit)),
            withKey = true,
        )
        val outcome = factory.search("q", 5)
        assertEquals(SearchProviderFactory.NOTICE_UNREACHABLE, outcome.notice)
    }

    @Test
    fun noKey_goesStraightToDuckDuckGoWithNoKeyNotice() = runTest {
        val (factory, tavily, ddg) = factory(
            tavilyReply = SearchReply.Hits(listOf(tavilyHit)),
            ddgReply = SearchReply.Hits(listOf(ddgHit)),
            withKey = false,
        )
        val outcome = factory.search("q", 5)
        assertEquals(listOf(ddgHit), outcome.hits)
        assertEquals(SearchProviderFactory.NOTICE_NO_KEY, outcome.notice)
        assertEquals(0, tavily.callCount)
        assertEquals(1, ddg.callCount)
    }

    @Test
    fun bothProvidersFail_emptyHitsTypedFailureAndCombinedNotice() = runTest {
        val (factory, _, _) = factory(
            tavilyReply = SearchReply.Failed(SearchError.RateLimited),
            ddgReply = SearchReply.Failed(SearchError.BotChallenge),
            withKey = true,
        )
        val outcome = factory.search("q", 5)
        assertTrue(outcome.hits.isEmpty())
        assertEquals(SearchError.BotChallenge, outcome.failure)
        assertEquals(
            SearchProviderFactory.NOTICE_QUOTA_REACHED + SearchProviderFactory.NOTICE_FALLBACK_UNAVAILABLE,
            outcome.notice,
        )
    }

    @Test
    fun tavilyLegitEmptyResult_isCleanEmptyNotFailure() = runTest {
        val (factory, _, ddg) = factory(
            tavilyReply = SearchReply.Hits(emptyList()),
            ddgReply = SearchReply.Hits(listOf(ddgHit)),
            withKey = true,
        )
        val outcome = factory.search("q", 5)
        assertTrue(outcome.hits.isEmpty())
        assertNull(outcome.notice)
        assertNull(outcome.failure)
        assertEquals(0, ddg.callCount)
    }
}
