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
        var extractedEntries = mutableSetOf<String>()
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

                // Handle GNU long-name ('L') and PAX ('x','g') headers by
                // reading the real name from the following data block.
                val realName = when (type) {
                    'L', 'x', 'g' -> {
                        val longNameBuf = ByteArray(size.toInt())
                        var read = 0
                        while (read < longNameBuf.size) {
                            val r = input.read(longNameBuf, read, longNameBuf.size - read)
                            if (r < 0) throw IOException("truncated long-name header")
                            read += r
                        }
                        skipPadding(input, size)
                        String(longNameBuf, Charsets.UTF_8).trimEnd { it <= ' ' }
                    }
                    else -> name
                }

                // Re-read the type after a long-name header: the next block
                // is the actual entry header. We handle this by continuing
                // the loop with the real name already captured.
                val target = File(root, realName).canonicalFile
                checkPathSafe(root, target, realName)

                when (type) {
                    '5' -> target.mkdirs()
                    '2' -> {
                        // Symlink: create parent dirs first, allow overwrite.
                        target.parentFile?.mkdirs()
                        if (target.exists()) target.delete()
                        Files.createSymbolicLink(target.toPath(), Paths.get(linkName))
                    }
                    '1' -> {
                        // Hardlink: resolve linkName relative to root.
                        val linkTarget = File(root, linkName).canonicalFile
                        checkPathSafe(root, linkTarget, linkName)
                        target.parentFile?.mkdirs()
                        if (target.exists()) target.delete()
                        Files.createLink(target.toPath(), linkTarget.toPath())
                    }
                    '0', '\u0000', '7' -> {
                        target.parentFile?.mkdirs()
                        if (target.exists()) target.delete()
                        FileOutputStream(target).use { output -> copy(input, output, size) }
                        if (mode and 0b111_000.toLong() != 0L) target.setExecutable(true, false)
                    }
                    else -> skip(input, size)
                }
                extractedEntries.add(realName)
                skipPadding(input, size)
            }
        }
    }

    /** Verify that [target] is inside [root], throwing IOException (not
     * IllegalArgumentException) with cleanup of the partial tree on violation. */
    private fun checkPathSafe(root: File, target: File, entryName: String) {
        if (!target.toPath().startsWith(root.toPath())) {
            // Clean up any partially extracted tree before failing.
            root.deleteRecursively()
            throw IOException("unsafe tar entry: $entryName (escapes destination root)")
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

    private fun skipPadding(input: InputStream, size: Long) {
        skip(input, (BLOCK - size % BLOCK) % BLOCK)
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
