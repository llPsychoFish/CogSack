package com.cogsack.app.download

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Resumable single-file HTTP download.
 *
 * Progress is the `.part` file's length, so a killed process resumes from disk
 * with no extra bookkeeping: [download] opens the URL at that offset and appends.
 * Nothing is buffered in memory.
 */
class DownloadEngine(private val transport: DownloadTransport) {

    data class Result(val bytesWritten: Long, val sha256: String?)

    /**
     * @param partFile the `.part` file; its current length is the resume offset.
     * @param expectedSha256 when set, verified against the finished file.
     */
    suspend fun download(
        url: String,
        partFile: File,
        expectedSha256: String? = null,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> }
    ): Result = withContext(Dispatchers.IO) {
        var offset = if (partFile.exists()) partFile.length() else 0L
        val response = transport.open(url, offset)

        // A server that ignores Range answers 200 with the whole file; appending
        // would corrupt it, so start over.
        if (offset > 0 && !response.rangeApplied) {
            offset = 0L
            partFile.delete()
        }

        val total = response.totalBytes.takeIf { it > 0 } ?: (offset + response.contentLength)
        var written = offset
        try {
            response.stream.use { input ->
                FileOutputStream(partFile, /* append = */ offset > 0).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        onProgress(written, total)
                    }
                    output.fd.sync()
                }
            }
        } catch (t: CancellationException) {
            throw t
        } catch (e: IOException) {
            throw IOException(e.message ?: "Download interrupted.", e)
        }

        if (expectedSha256 != null) {
            val actual = sha256(partFile)
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                throw IOException("Checksum mismatch: the downloaded file is corrupt.")
            }
        }
        Result(written, expectedSha256)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
