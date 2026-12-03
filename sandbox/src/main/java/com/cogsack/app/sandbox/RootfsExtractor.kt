package com.cogsack.app.sandbox

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.GZIPInputStream

/**
 * Minimal gzip + ustar extractor for the Alpine minirootfs.
 *
 * The device's system toybox tar refuses the rootfs's absolute symlinks when
 * extracting into app-private storage, and the prebuilt Termux busybox is not
 * runnable on every arm64 device (SIGILL on the Infinix X6728B). Keeping the
 * extraction in Kotlin avoids both problems and keeps app code Kotlin-only.
 */
object RootfsExtractor {

    private const val BLOCK = 512

    @Throws(IOException::class)
    fun extract(tarball: File, destDir: File) {
        val root = destDir.canonicalFile
        root.mkdirs()
        GZIPInputStream(FileInputStream(tarball)).use { gzip ->
            val input = BufferedInputStream(gzip)
            val header = ByteArray(BLOCK)
            while (true) {
                if (!readBlock(input, header)) break
                if (header.all { it == 0.toByte() }) break

                val name = ascii(header, 0, 100)
                val size = octal(header, 124, 12)
                val mode = octal(header, 100, 8)
                val type = header[156].toInt().toChar()
                val linkName = ascii(header, 157, 100)
                val target = File(root, name).canonicalFile
                require(target.toPath().startsWith(root.toPath())) { "unsafe tar entry: $name" }

                when (type) {
                    '5' -> target.mkdirs()
                    '2' -> Files.createSymbolicLink(target.toPath(), Paths.get(linkName))
                    '0', '\u0000', '7' -> {
                        target.parentFile.mkdirs()
                        FileOutputStream(target).use { output -> copy(input, output, size) }
                        if (mode and 0b111_000.toLong() != 0L) target.setExecutable(true, false)
                    }
                    else -> skip(input, size)
                }
                skip(input, (BLOCK - size % BLOCK) % BLOCK)
            }
        }
    }

    private fun readBlock(input: InputStream, block: ByteArray): Boolean {
        var offset = 0
        while (offset < block.size) {
            val read = input.read(block, offset, block.size - offset)
            if (read < 0) {
                if (offset == 0) return false
                throw IOException("truncated tar header")
            }
            offset += read
        }
        return true
    }

    private fun ascii(header: ByteArray, start: Int, length: Int): String {
        val end = (start until start + length).firstOrNull { header[it] == 0.toByte() }
            ?: (start + length)
        return String(header, start, end - start, Charsets.UTF_8)
    }

    private fun octal(header: ByteArray, start: Int, length: Int): Long {
        val text = ascii(header, start, length).trim().trim('\u0000')
        if (text.isEmpty()) return 0L
        return text.toLong(8)
    }

    private fun copy(input: InputStream, output: FileOutputStream, size: Long) {
        val buffer = ByteArray(8192)
        var remaining = size
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(remaining.toInt(), buffer.size))
            if (read < 0) throw IOException("truncated tar entry")
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun skip(input: InputStream, count: Long) {
        var remaining = count
        val buffer = ByteArray(8192)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(remaining.toInt(), buffer.size))
            if (read < 0) throw IOException("truncated tar entry")
            remaining -= read
        }
    }
}
