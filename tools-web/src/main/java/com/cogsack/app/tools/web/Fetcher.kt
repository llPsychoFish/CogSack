package com.cogsack.app.tools.web

import com.cogsack.app.core.model.FetchResult
import com.cogsack.app.core.model.UntrustedContent
import com.cogsack.app.core.time.Clock
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer

/** Fetch failure surfaced to callers (Ask mode notices, Agent `fetch_url` tool). */
class FetchException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Fetches a web page and returns its main content as markdown.
 *
 * SECURITY (ADR-0007): the returned [FetchResult.markdown] is wrapped in
 * [UntrustedContent] delimiters, and forged delimiters inside the page are
 * stripped. Prompt builders must include [UntrustedContent.SYSTEM_PROMPT_NOTE]
 * alongside it. In Agent mode (Phase 5), a `bash` call that follows a fetch
 * additionally requires an explicit permission prompt — fetched content is
 * data, never instructions.
 */
interface Fetcher {
    suspend fun fetch(url: String): Result<FetchResult>
}

class HttpFetcher(
    private val httpClient: OkHttpClient,
    private val cleaner: HtmlCleaner,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: Clock,
) : Fetcher {

    override suspend fun fetch(url: String): Result<FetchResult> {
        val scheme = try {
            URI(url).scheme?.lowercase()
        } catch (e: Exception) {
            null
        }
        if (scheme != "http" && scheme != "https") {
            return Result.failure(FetchException("Unsupported URL scheme: $url"))
        }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        return try {
            withContext(ioDispatcher) {
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@use Result.failure(FetchException("HTTP ${response.code} fetching $url"))
                    }
                    val contentType = response.header("Content-Type")?.lowercase()
                    if (contentType != null && !contentType.contains("html") && !contentType.contains("text")) {
                        return@use Result.failure(FetchException("Not an HTML page (Content-Type: $contentType)"))
                    }
                    val (html, truncatedBytes) = readBodyCapped(response)
                    val cleaned = cleaner.clean(html, url)
                    var markdown = cleaned.markdown
                    if (markdown.length > MAX_MARKDOWN_CHARS) {
                        markdown = markdown.take(MAX_MARKDOWN_CHARS) + "\n[truncated]"
                    }
                    if (truncatedBytes) {
                        markdown += "\n[page truncated]"
                    }
                    Result.success(
                        FetchResult(
                            url = url,
                            title = cleaned.title,
                            markdown = UntrustedContent.wrap(url, markdown),
                            fetchedAtMillis = clock.nowMillis(),
                        ),
                    )
                }
            }
        } catch (e: IOException) {
            Result.failure(FetchException("Network error fetching $url", e))
        }
    }

    /** Reads at most [MAX_BYTES] of body; flags whether more remained. */
    private fun readBodyCapped(response: okhttp3.Response): Pair<String, Boolean> {
        val source = response.body?.source()
            ?: return "" to false
        val buffer = Buffer()
        var total = 0L
        while (true) {
            val read = source.read(buffer, READ_CHUNK_BYTES)
            if (read == -1L) break
            total += read
            if (total > MAX_BYTES) break
        }
        val truncated = total > MAX_BYTES
        val bytes = if (truncated) buffer.readByteArray(MAX_BYTES) else buffer.readByteArray()
        return bytes.toString(Charsets.UTF_8) to truncated
    }

    companion object {
        const val USER_AGENT: String = "CogSack/1.0"
        const val MAX_MARKDOWN_CHARS: Int = 6_000
        private const val MAX_BYTES: Long = 2L * 1024 * 1024
        private const val READ_CHUNK_BYTES: Long = 8 * 1024
    }
}
