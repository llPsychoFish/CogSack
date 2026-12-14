package com.cogsack.app.tools.web.providers

import com.cogsack.app.core.model.SearchHit
import com.cogsack.app.core.security.ApiKeyStore
import com.cogsack.app.tools.web.PROVIDER_TAVILY
import com.cogsack.app.tools.web.SearchError
import com.cogsack.app.tools.web.SearchProvider
import com.cogsack.app.tools.web.SearchReply
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Keyed Tavily search (ADR-0007). Free tier: 1,000 credits/month, no card;
 * basic search = 1 credit. When no key is configured the provider sends
 * Tavily's keyless-eval header instead; the factory normally routes the
 * no-key case to DuckDuckGo first (see [com.cogsack.app.tools.web.SearchProviderFactory]).
 *
 * Failures are typed ([SearchError]) so the factory can degrade visibly:
 * HTTP 401/403 → [SearchError.InvalidKey], 429 → [SearchError.RateLimited]
 * (covers both rate limiting and exhausted free credits).
 */
class TavilySearchProvider(
    private val apiKeyStore: ApiKeyStore,
    private val httpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val baseUrl: String = DEFAULT_BASE_URL,
) : SearchProvider {

    override val name: String = PROVIDER_TAVILY

    override suspend fun search(query: String, maxResults: Int): SearchReply {
        val apiKey = apiKeyStore.getKey(PROVIDER_TAVILY)
        val request = buildRequest(query, maxResults, apiKey)
        return try {
            withContext(ioDispatcher) {
                httpClient.newCall(request).execute().use { response ->
                    when (response.code) {
                        HTTP_OK -> {
                            val body = response.body?.string()
                            if (body == null) {
                                SearchReply.Failed(SearchError.MalformedResponse("empty response body"))
                            } else {
                                parseResults(body, maxResults)
                            }
                        }
                        HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> SearchReply.Failed(SearchError.InvalidKey)
                        HTTP_TOO_MANY_REQUESTS -> SearchReply.Failed(SearchError.RateLimited)
                        else -> SearchReply.Failed(SearchError.HttpError(response.code))
                    }
                }
            }
        } catch (e: IOException) {
            SearchReply.Failed(SearchError.NetworkError)
        }
    }

    private fun buildRequest(query: String, maxResults: Int, apiKey: String?): okhttp3.Request {
        val body = buildJsonObject {
            put("query", query)
            put("search_depth", "basic")
            put("max_results", maxResults)
            put("include_answer", false)
        }.toString()
        val builder = Request.Builder()
            .url(searchUrl(baseUrl))
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
        if (apiKey.isNullOrBlank()) {
            builder.header("X-Tavily-Access-Mode", "keyless")
        } else {
            builder.header("Authorization", "Bearer $apiKey")
        }
        return builder.build()
    }

    private fun parseResults(body: String, maxResults: Int): SearchReply = try {
        val root = Json.parseToJsonElement(body) as? JsonObject
            ?: return SearchReply.Failed(SearchError.MalformedResponse("response is not a JSON object"))
        val results = root["results"] as? kotlinx.serialization.json.JsonArray ?: return SearchReply.Hits(emptyList())
        val hits = results.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val title = (obj["title"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val url = (obj["url"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val content = (obj["content"] as? JsonPrimitive)?.content.orEmpty()
            SearchHit(
                title = title,
                url = url,
                snippet = content.take(SNIPPET_MAX_CHARS),
                source = PROVIDER_TAVILY,
            )
        }.take(maxResults)
        SearchReply.Hits(hits)
    } catch (e: Exception) {
        SearchReply.Failed(SearchError.MalformedResponse(e.message ?: "unparseable response"))
    }

    companion object {
        const val DEFAULT_BASE_URL: String = "https://api.tavily.com"
        private const val SNIPPET_MAX_CHARS = 500
        private const val HTTP_OK = 200
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        /** Search endpoint for [base]; tolerates a trailing slash in test base URLs. */
        private fun searchUrl(base: String): String = base.trimEnd('/') + "/search"
    }
}
