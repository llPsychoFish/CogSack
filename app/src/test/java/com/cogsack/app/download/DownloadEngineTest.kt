package com.cogsack.app.download

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadEngineTest {

    @get:Rule
    val temp = TemporaryFolder()

    /**
     * Replays a byte script, honouring `Range` the way a CDN does — or ignoring it
     * when [honourRange] is false, like a misconfigured server.
     */
    private class FakeTransport(
        private val bytes: ByteArray,
        private val honourRange: Boolean = true
    ) : DownloadTransport {
        val offsets = mutableListOf<Long>()

        override fun open(url: String, offset: Long): DownloadResponse {
            offsets += offset
            val start = if (honourRange) offset.toInt() else 0
            val applied = honourRange && offset > 0
            return DownloadResponse(
                stream = ByteArrayInputStream(bytes.copyOfRange(start, bytes.size)),
                contentLength = (bytes.size - start).toLong(),
                totalBytes = bytes.size.toLong(),
                rangeApplied = applied
            )
        }
    }

    private fun payload(size: Int = 64): ByteArray = ByteArray(size) { (it % 251).toByte() }

    @Test
    fun resumesFromThePartialFile() = runTest {
        val bytes = payload()
        val transport = FakeTransport(bytes)
        val part = File(temp.root, "model.gguf.part")
        part.writeBytes(bytes.copyOfRange(0, 10))

        val progress = mutableListOf<Pair<Long, Long>>()
        val result = DownloadEngine(transport).download(transport.partUrl(), part) { done, total ->
            progress += done to total
        }

        assertEquals(listOf(10L), transport.offsets)
        assertArrayEquals(bytes, part.readBytes())
        assertEquals(bytes.size.toLong(), result.bytesWritten)
        assertEquals(progress.last(), bytes.size.toLong() to bytes.size.toLong())
    }

    @Test
    fun restartsWhenTheServerIgnoresTheRangeHeader() = runTest {
        val bytes = payload()
        val transport = FakeTransport(bytes, honourRange = false)
        val part = File(temp.root, "model.gguf.part")
        part.writeBytes(ByteArray(10) { 0x7F })

        DownloadEngine(transport).download(transport.partUrl(), part)

        // Appending a 200 response onto the old bytes would corrupt the model.
        assertArrayEquals(bytes, part.readBytes())
    }

    @Test
    fun verifiesTheChecksumWhenOneIsGiven() = runTest {
        val bytes = payload()
        val part = File(temp.root, "model.gguf.part")
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

        val result = DownloadEngine(FakeTransport(bytes))
            .download("https://example.com/model.gguf", part, expectedSha256 = digest)

        assertEquals(digest, result.sha256)
    }

    @Test
    fun rejectsACorruptDownload() = runTest {
        val part = File(temp.root, "model.gguf.part")

        val error = assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                DownloadEngine(FakeTransport(payload()))
                    .download("https://example.com/model.gguf", part, expectedSha256 = "0".repeat(64))
            }
        }

        assertEquals("Checksum mismatch: the downloaded file is corrupt.", error.message)
    }

    @Test
    fun progressIsReportedWhileWriting() = runTest {
        val bytes = payload(size = 8 * 1024)
        val part = File(temp.root, "model.gguf.part")
        var updates = 0

        DownloadEngine(FakeTransport(bytes)).download("https://example.com/m.gguf", part) { _, _ ->
            updates++
        }

        assertEquals(true, updates > 0)
    }

    private fun FakeTransport.partUrl() = "https://example.com/model.gguf"
}
