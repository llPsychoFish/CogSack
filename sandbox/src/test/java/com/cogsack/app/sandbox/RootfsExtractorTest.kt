package com.cogsack.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream

class RootfsExtractorTest {

    @Test
    fun testPathTraversalIsRejected() {
        val tempDir = File(createTempDir(), "dest")
        tempDir.mkdirs()
        val tarball = File(createTempDir(), "traversal.tar.gz")

        // Build a tar with a path traversal entry (../../../etc/passwd)
        FileOutputStream(tarball).use { os ->
            GZIPOutputStream(os).use { gz ->
                writePathTraversalEntry(gz)
                writeEndMarkers(gz)
            }
        }

        try {
            RootfsExtractor.extract(tarball, tempDir)
            assertFalse("Path traversal should throw IOException", true)
        } catch (e: IOException) {
            assertTrue("Should be path traversal error",
                e.message != null && e.message!!.contains("unsafe tar entry"))
        }
    }

    private fun writePathTraversalEntry(os: java.io.OutputStream) {
        val header = ByteArray(512)
        "../../../etc/passwd".toByteArray().copyInto(header, 0)
        val sizeStr = "%011o".format(0L).toByteArray()
        sizeStr.copyInto(header, 124)
        header[156] = '0'.code.toByte() // regular file
        "ustar\u0000".toByteArray().copyInto(header, 257)
        "        ".toByteArray().copyInto(header, 148)
        os.write(header)
    }

    @Test
    fun testReExtractionOverwrites() {
        val tempDir = File(createTempDir(), "dest")
        val tarball = File(createTempDir(), "reextract.tar.gz")

        createSimpleTarball(tarball, "hello.txt", "hello world")

        RootfsExtractor.extract(tarball, tempDir)
        val firstRead = File(tempDir, "hello.txt").readText()
        assertEquals("hello world", firstRead)

        createSimpleTarball(tarball, "hello.txt", "hello world v2")
        RootfsExtractor.extract(tarball, tempDir)
        val secondRead = File(tempDir, "hello.txt").readText()
        assertEquals("hello world v2", secondRead)
    }

    private fun createSimpleTarball(tarball: File, fileName: String, content: String) {
        val contentBytes = content.toByteArray()
        FileOutputStream(tarball).use { fos ->
            GZIPOutputStream(fos).use { gz ->
                writeTarEntry(gz, fileName, '0'.code.toByte(), contentBytes.size.toLong(), contentBytes)
                writeEndMarkers(gz)
            }
        }
    }

    private fun writeTarEntry(
        os: java.io.OutputStream,
        name: String,
        type: Byte,
        size: Long,
        content: ByteArray
    ) {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray()
        nameBytes.copyInto(header, 0, 0, minOf(nameBytes.size, 100))
        val sizeStr = "%011o\u0000".format(size).toByteArray()
        sizeStr.copyInto(header, 124, 0, minOf(sizeStr.size, 12))
        header[156] = type
        "ustar\u0000".toByteArray().copyInto(header, 257, 0, 6)
        var checksum = 0L
        for (b in header) checksum += b.toInt() and 0xFF
        val chkStr = "%06o\u0000".format(checksum).toByteArray()
        chkStr.copyInto(header, 148, 0, minOf(chkStr.size, 7))
        os.write(header)
        os.write(content)
        val padding = (512 - size % 512) % 512
        if (padding > 0) os.write(ByteArray(padding.toInt()))
    }

    private fun createTempDir(): File {
        val dir = File(java.io.File.createTempFile("extract-test", "").absolutePath + "-dir")
        dir.mkdirs()
        return dir
    }

    @Test
    fun testLongNameHeader() {
        val tempDir = File(createTempDir(), "dest")
        tempDir.mkdirs()
        val tarball = File(createTempDir(), "longname.tar.gz")

        val longName = "a-very-long-filename-that-exceeds-100-characters-in-the-tar-header.txt"
        val content = "long name content".toByteArray()

        FileOutputStream(tarball).use { fos ->
            GZIPOutputStream(fos).use { gz ->
                // Write 'L' (GNU long name) header
                val lHeader = ByteArray(512)
                "./@LongName".toByteArray().copyInto(lHeader, 0)
                val sizeStr = "%011o\u0000".format(longName.length.toLong()).toByteArray()
                sizeStr.copyInto(lHeader, 124, 0, minOf(sizeStr.size, 12))
                lHeader[156] = 'L'.code.toByte()
                "ustar\u0000".toByteArray().copyInto(lHeader, 257)
                gz.write(lHeader)
                gz.write(longName.toByteArray())
                val padding = (512 - longName.length % 512) % 512
                if (padding > 0) gz.write(ByteArray(padding.toInt()))

                // Write the actual file entry
                val fHeader = ByteArray(512)
                "".toByteArray().copyInto(fHeader, 0)
                val fSizeStr = "%011o\u0000".format(content.size.toLong()).toByteArray()
                fSizeStr.copyInto(fHeader, 124, 0, minOf(fSizeStr.size, 12))
                fHeader[156] = '0'.code.toByte()
                "ustar\u0000".toByteArray().copyInto(fHeader, 257)
                gz.write(fHeader)
                gz.write(content)
                val fPadding = (512 - content.size % 512) % 512
                if (fPadding > 0) gz.write(ByteArray(fPadding.toInt()))

                writeEndMarkers(gz)
            }
        }

        RootfsExtractor.extract(tarball, tempDir)

        val extracted = File(tempDir, longName)
        assertTrue("long-name entry must be extracted under its full name", extracted.isFile)
        assertEquals("long name content", extracted.readText())

        // The 'L' header is metadata, not an entry of its own.
        assertFalse("long-name metadata must not be extracted as an entry",
            File(tempDir, "./@LongName").exists())
    }

    @Test
    fun testPaxPathHeader() {
        val tempDir = File(createTempDir(), "dest")
        tempDir.mkdirs()
        val tarball = File(createTempDir(), "pax.tar.gz")

        val paxName = "dir/with/a/" + "nested-name-".repeat(10) + "file.txt"
        val content = "pax content".toByteArray()
        val record = "path=$paxName\n"

        // PAX record length covers the whole record, including its own digits.
        var length = record.length + 2
        while (length.toString().length + 1 + record.length != length) {
            length = length.toString().length + 1 + record.length
        }
        val paxPayload = "$length".toByteArray() + " ".toByteArray() + record.toByteArray()

        FileOutputStream(tarball).use { fos ->
            GZIPOutputStream(fos).use { gz ->
                writeTarEntry(gz, "PaxHeader", 'x'.code.toByte(), paxPayload.size.toLong(), paxPayload)
                writeTarEntry(gz, "short-name", '0'.code.toByte(), content.size.toLong(), content)
                writeEndMarkers(gz)
            }
        }

        RootfsExtractor.extract(tarball, tempDir)

        val extracted = File(tempDir, paxName)
        assertTrue("PAX path must be applied to the following entry", extracted.isFile)
        assertEquals("pax content", extracted.readText())
        assertFalse("PAX header must not create its own entry", File(tempDir, "PaxHeader").exists())
    }

    private fun writeEndMarkers(os: java.io.OutputStream) {
        os.write(ByteArray(1024))
    }

    private fun minOf(a: Int, b: Int): Int = if (a < b) a else b
}
