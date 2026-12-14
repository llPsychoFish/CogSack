package com.cogsack.app.tools.web.providers

import com.cogsack.app.core.model.SearchHit
import com.cogsack.app.tools.web.PROVIDER_DUCKDUCKGO
import com.cogsack.app.tools.web.SearchError
import com.cogsack.app.tools.web.SearchProvider
import com.cogsack.app.tools.web.SearchReply
import java.io.IOException
import java.net.URLDecoder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/**
 * Keyless DuckDuckGo HTML scraping (best-effort fallback, ADR-0007).
 *
 * DuckDuckGo publishes no search API; the HTML endpoint is unofficial and
 * serves bot-challenge pages (HTTP 202 with a CAPTCHA form) to automated
 * traffic — reliably on datacenter IPs, intermittently elsewhere. This
 * provider therefore detects the challenge and reports
 * [SearchError.BotChallenge] instead of returning garbage, and the factory
 * surfaces that as a visible notice rather than silent emptiness.
 */
class DuckDuckGoHtmlSearchProvider(
    private val httpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val baseUrl: String = DEFAULT_BASE_URL,
) : SearchProvider {

    override val name: String = PROVIDER_DUCKDUCKGO

    override suspend fun search(query: String, maxResults: Int): SearchReply {
        val url = baseUrl + "?q=" + java.net.URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        return try {
            withContext(ioDispatcher) {
                httpClient.newCall(request).execute().use { response ->
                    when {
                        response.code == HTTP_BOT_CHALLENGE ->
                            SearchReply.Failed(SearchError.BotChallenge)
                        response.code != HTTP_OK ->
                            SearchReply.Failed(SearchError.HttpError(response.code))
                        else -> {
                            val html = response.body?.string()
                            if (html == null) {
                                SearchReply.Failed(SearchError.MalformedResponse("empty response body"))
                            } else {
                                parseResults(html, baseUrl, maxResults)
                            }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            SearchReply.Failed(SearchError.NetworkError)
        }
    }

    private fun parseResults(html: String, baseUrl: String, maxResults: Int): SearchReply {
        val doc = Jsoup.parse(html, baseUrl)
        if (doc.selectFirst(CHALLENGE_SELECTOR) != null) {
            return SearchReply.Failed(SearchError.BotChallenge)
        }
        val links = doc.select(RESULT_LINK_SELECTOR)
        val hits = links.mapNotNull { link ->
            val title = link.text().trim()
            val href = link.attr("href")
            val target = resolveTargetUrl(href, link.absUrl("href"))
            if (title.isBlank() || target.isBlank()) return@mapNotNull null
            val snippet = link.closest(RESULT_CONTAINER_SELECTOR)
                ?.selectFirst(SNIPPET_SELECTOR)
                ?.text()
                ?.trim()
                .orEmpty()
            SearchHit(
                title = title,
                url = target,
                snippet = snippet.take(SNIPPET_MAX_CHARS),
                source = PROVIDER_DUCKDUCKGO,
            )
        }.take(maxResults)
        return SearchReply.Hits(hits)
    }

    /**
     * DuckDuckGo wraps result hrefs as `//duckduckgo.com/l/?uddg=<encoded>`
     * redirect links; decode the `uddg` parameter for the real target.
     * Falls back to jsoup's absolute URL when the parameter is absent.
     */
    private fun resolveTargetUrl(href: String, absoluteHref: String): String {
        val marker = "uddg="
        val idx = href.indexOf(marker)
        if (idx < 0) return absoluteHref
        val encoded = href.substring(idx + marker.length).substringBefore('&')
        return try {
            URLDecoder.decode(encoded, "UTF-8")
        } catch (e: Exception) {
            absoluteHref
        }
    }

    companion object {
        const val DEFAULT_BASE_URL: String = "https://html.duckduckgo.com/html/"
        const val USER_AGENT: String = "CogSack/1.0"

        private const val HTTP_OK = 200
        private const val HTTP_BOT_CHALLENGE = 202
        private const val SNIPPET_MAX_CHARS = 500
        private const val CHALLENGE_SELECTOR = "#challenge-form"
        private const val RESULT_LINK_SELECTOR = "a.result__a"
        private const val RESULT_CONTAINER_SELECTOR = ".result"
        private const val SNIPPET_SELECTOR = ".result__snippet"
    }
}
