package com.cogsack.app.download

import java.io.IOException
import java.io.InputStream
import okhttp3.OkHttpClient
import okhttp3.Request

/** One open HTTP body, described in a way the download loop can reason about. */
data class DownloadResponse(
    val stream: InputStream,
    /** Bytes in this response (a ranged response is shorter than the file). */
    val contentLength: Long,
    /** The whole file's size, 0 when the server does not say. */
    val totalBytes: Long,
    /** True when the server honoured `Range` and this body continues the file. */
    val rangeApplied: Boolean
)

/**
 * HTTP seam for [DownloadEngine]: unit tests replay a byte script instead of
 * hitting Hugging Face, and OkHttp stays in one small class.
 */
interface DownloadTransport {

    /** Opens [url] from byte [offset] (0 = whole file). Caller closes the stream. */
    fun open(url: String, offset: Long): DownloadResponse
}

/**
 * Hugging Face `resolve` URLs answer with a 302 to a CDN, so redirects must be
 * followed and the range header replayed by the client.
 */
class OkHttpDownloadTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) : DownloadTransport {

    override fun open(url: String, offset: Long): DownloadResponse {
        val request = Request.Builder()
            .url(url)
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }
            .build()
        val response = client.newCall(request).execute()
        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw IOException(httpMessage(code))
        }
        val body = response.body
        val ranged = response.code == 206
        // A 206 reports the file's size in Content-Range, not in this body.
        val total = if (ranged) {
            parseContentRangeTotal(response.header("Content-Range")) ?: body.contentLength()
        } else {
            body.contentLength()
        }
        return DownloadResponse(
            stream = body.byteStream(),
            contentLength = body.contentLength(),
            totalBytes = total.coerceAtLeast(0L),
            rangeApplied = ranged
        )
    }

    private fun httpMessage(code: Int): String = when (code) {
        401, 403 -> "This file needs a Hugging Face token (not supported yet)."
        404 -> "The download URL was not found."
        else -> "The server answered HTTP $code."
    }

    /** `bytes 100-999/1000` -> 1000; absent/unparseable -> null. */
    private fun parseContentRangeTotal(header: String?): Long? =
        header?.substringAfter('/', "")?.trim()?.toLongOrNull()
}
