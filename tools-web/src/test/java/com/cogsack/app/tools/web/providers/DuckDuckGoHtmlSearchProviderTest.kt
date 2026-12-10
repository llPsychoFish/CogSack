package com.cogsack.app.tools.web.providers

import com.cogsack.app.tools.web.PROVIDER_DUCKDUCKGO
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

class DuckDuckGoHtmlSearchProviderTest {

    private val resultsHtml = """
        <html><body>
          <div class="result results_links">
            <h2 class="result__title">
              <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Ffirst&amp;rut=abc123">First Title</a>
            </h2>
            <a class="result__snippet" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Ffirst&amp;rut=abc123">First snippet text here.</a>
          </div>
          <div class="result results_links">
            <h2 class="result__title">
              <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fblog.example.org%2Fsecond&amp;rut=def456">Second Title</a>
            </h2>
            <a class="result__snippet" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fblog.example.org%2Fsecond&amp;rut=def456">Second snippet text.</a>
          </div>
        </body></html>
    """.trimIndent()

    private val challengeHtml = """
        <html><body>
          <form id="challenge-form" action="//duckduckgo.com/anomaly-challenge/" method="post">
            <p>Select all squares containing a duck</p>
          </form>
        </body></html>
    """.trimIndent()

    private fun provider(server: MockWebServer) = DuckDuckGoHtmlSearchProvider(
        httpClient = OkHttpClient(),
        ioDispatcher = Dispatchers.IO,
        baseUrl = server.url("/html/").toString(),
    )

    @Test
    fun search_parsesResultsAndDecodesUddgTargets() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setBody(resultsHtml),
            )
            val reply = provider(server).search("example query", 5)
            val hits = (reply as SearchReply.Hits).hits
            assertEquals(2, hits.size)
            assertEquals("First Title", hits[0].title)
            assertEquals("https://example.com/first", hits[0].url)
            assertEquals("First snippet text here.", hits[0].snippet)
            assertEquals(PROVIDER_DUCKDUCKGO, hits[0].source)
            assertEquals("https://blog.example.org/second", hits[1].url)
        }
    }

    @Test
    fun search_challengePage_isBotChallengeNotGarbage() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setBody(challengeHtml),
            )
            val reply = provider(server).search("q", 5)
            assertEquals(SearchReply.Failed(SearchError.BotChallenge), reply)
        }
    }

    @Test
    fun search_http202_isBotChallenge() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(202).setBody(challengeHtml))
            val reply = provider(server).search("q", 5)
            assertEquals(SearchReply.Failed(SearchError.BotChallenge), reply)
        }
    }

    @Test
    fun search_emptyResultsPage_returnsEmptyHitsNotFailure() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setBody("<html><body><p>No results found.</p></body></html>"),
            )
            val reply = provider(server).search("q", 5)
            assertTrue(reply is SearchReply.Hits && reply.hits.isEmpty())
        }
    }

    @Test
    fun search_capsResultsAtMaxResults() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setBody(resultsHtml),
            )
            val reply = provider(server).search("q", 1)
            assertEquals(1, (reply as SearchReply.Hits).hits.size)
        }
    }
}
