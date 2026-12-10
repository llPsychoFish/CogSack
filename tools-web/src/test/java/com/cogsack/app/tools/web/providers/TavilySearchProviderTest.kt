package com.cogsack.app.tools.web.providers

import com.cogsack.app.tools.web.FakeApiKeyStore
import com.cogsack.app.tools.web.PROVIDER_TAVILY
import com.cogsack.app.tools.web.SearchError
import com.cogsack.app.tools.web.SearchReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TavilySearchProviderTest {

    private val resultsJson = """
        {"results":[
          {"title":"First Result","url":"https://a.example/1","content":"Snippet one content"},
          {"title":"Second Result","url":"https://b.example/2","content":"Snippet two content"}
        ]}
    """.trimIndent()

    private fun provider(server: MockWebServer, store: FakeApiKeyStore) = TavilySearchProvider(
        apiKeyStore = store,
        httpClient = OkHttpClient(),
        ioDispatcher = Dispatchers.IO,
        baseUrl = server.url("/").toString(),
    )

    @Test
    fun search_success_mapsResultsAndSendsBearerKey() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(resultsJson),
            )
            val store = FakeApiKeyStore(mapOf(PROVIDER_TAVILY to "tvly-test-key"))
            val reply = provider(server, store).search("kotlin android", 5)

            val hits = (reply as SearchReply.Hits).hits
            assertEquals(2, hits.size)
            assertEquals("First Result", hits[0].title)
            assertEquals("https://a.example/1", hits[0].url)
            assertEquals("Snippet one content", hits[0].snippet)
            assertEquals(PROVIDER_TAVILY, hits[0].source)

            val recorded = server.takeRequest()
            assertEquals("POST", recorded.method)
            assertEquals("/search", recorded.path)
            assertEquals("Bearer tvly-test-key", recorded.getHeader("Authorization"))
        }
    }

    @Test
    fun search_noKey_sendsKeylessHeader() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(resultsJson),
            )
            val reply = provider(server, FakeApiKeyStore()).search("q", 5)
            assertTrue((reply as SearchReply.Hits).hits.isNotEmpty())
            val recorded = server.takeRequest()
            assertEquals("keyless", recorded.getHeader("X-Tavily-Access-Mode"))
            assertEquals(null, recorded.getHeader("Authorization"))
        }
    }

    @Test
    fun search_401_isInvalidKey() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("{\"detail\":\"Unauthorized\"}"))
            val store = FakeApiKeyStore(mapOf(PROVIDER_TAVILY to "bad-key"))
            val reply = provider(server, store).search("q", 5)
            assertEquals(SearchReply.Failed(SearchError.InvalidKey), reply)
        }
    }

    @Test
    fun search_429_isRateLimited() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setBody("{\"detail\":\"quota\"}"))
            val store = FakeApiKeyStore(mapOf(PROVIDER_TAVILY to "tvly-test-key"))
            val reply = provider(server, store).search("q", 5)
            assertEquals(SearchReply.Failed(SearchError.RateLimited), reply)
        }
    }

    @Test
    fun search_500_isHttpError() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
            val reply = provider(server, FakeApiKeyStore()).search("q", 5)
            assertEquals(SearchReply.Failed(SearchError.HttpError(500)), reply)
        }
    }

    @Test
    fun search_malformedJson_isMalformedResponse() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("this is not json"),
            )
            val reply = provider(server, FakeApiKeyStore()).search("q", 5)
            assertTrue(reply is SearchReply.Failed && reply.error is SearchError.MalformedResponse)
        }
    }

    @Test
    fun search_capsResultsAtMaxResults() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(resultsJson),
            )
            val reply = provider(server, FakeApiKeyStore()).search("q", 1)
            assertEquals(1, (reply as SearchReply.Hits).hits.size)
        }
    }
}
