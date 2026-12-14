package com.cogsack.app.tools.web

import com.cogsack.app.core.model.FetchResult
import com.cogsack.app.core.model.UntrustedContent
import com.cogsack.app.core.time.Clock
import java.io.IOException
import java.net.InetAddress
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
 *
 * SSRF PROTECTION: validates that the final URL (after redirects) does not
 * resolve to loopback, link-local, or private IP ranges.
 */
interface Fetcher {
    suspend fun fetch(url: String): Result<FetchResult>
}

class HttpFetcher(
    private val httpClient: OkHttpClient,
    private val cleaner: HtmlCleaner,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: Clock,
    /** When true (test mode), skips SSRF IP-range validation. Default false. */
    private val skipIpValidation: Boolean = false,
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
                    // SSRF check: validate the final URL after redirects
                    val finalUrl = response.request.url.toString()
                    if (!skipIpValidation && !isAllowedHost(finalUrl)) {
                        return@use Result.failure(FetchException("Blocked unsafe URL: $finalUrl"))
                    }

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

    /**
     * Validates that the URL's host does not resolve to a disallowed IP range.
     * Checks loopback, link-local, and private IPv4/IPv6 ranges.
     */
    private fun isAllowedHost(url: String): Boolean {
        val host = try {
            URI(url).host
        } catch (e: Exception) {
            return false
        }
        if (host == null || host.isBlank()) return false

        try {
            val addresses = InetAddress.getAllByName(host)
            for (addr in addresses) {
                if (isDisallowedAddress(addr)) {
                    return false
                }
            }
            return true
        } catch (e: Exception) {
            // DNS resolution failed — treat as disallowed for safety
            return false
        }
    }

    private fun isDisallowedAddress(addr: InetAddress): Boolean {
        val ip = addr.hostAddress
        // IPv4 checks
        if (addr is java.net.Inet4Address) {
            val parts = ip.split(".").map { it.toIntOrNull() ?: return true }
            // Loopback: 127.0.0.0/8
            if (parts[0] == 127) return true
            // Link-local: 169.254.0.0/16
            if (parts[0] == 169 && parts[1] == 254) return true
            // Private: 10.0.0.0/8
            if (parts[0] == 10) return true
            // Private: 172.16.0.0/12
            if (parts[0] == 172 && parts[1] in 16..31) return true
            // Private: 192.168.0.0/16
            if (parts[0] == 192 && parts[1] == 168) return true
        }
        // IPv6 checks
        if (addr is java.net.Inet6Address) {
            val canonical = addr.canonicalHostName.lowercase()
            // Loopback: ::1/128
            if (canonical == "::1" || canonical == "0:0:0:0:0:0:0:1") return true
            // Link-local: fe80::/10
            if (canonical.startsWith("fe80:")) return true
            // Private/ULA: fc00::/7 (fc00::/8 and fd00::/8)
            if (canonical.startsWith("fc00:") || canonical.startsWith("fd00:")) return true
        }
        return false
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
