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
 *
 * GNU tar and bsdtar emit `L`/`K` (long name / long link) and `x`/`g` (PAX)
 * metadata headers that describe the *next* entry. Those are consumed here and
 * carried into that entry, rather than being treated as entries themselves.
 */
object RootfsExtractor {

    private const val BLOCK = 512

    /** Upper bound for a single long-name/PAX metadata payload. */
    private const val MAX_METADATA_PAYLOAD = 1L * 1024 * 1024

    @Throws(IOException::class)
    fun extract(tarball: File, destDir: File) {
        val root = destDir.canonicalFile
        root.mkdirs()

        // Pending metadata from a preceding L/K/x header.
        var pendingName: String? = null
        var pendingLinkName: String? = null

        GZIPInputStream(FileInputStream(tarball)).use { gzip ->
            val input = BufferedInputStream(gzip)
            val header = ByteArray(BLOCK)
            while (true) {
                if (!readBlock(input, header)) break
                if (header.all { it == 0.toByte() }) break

                val rawName = ascii(header, 0, 100)
                val size = octal(header, 124, 12)
                val mode = octal(header, 100, 8)
                val type = header[156].toInt().toChar()
                val rawLinkName = ascii(header, 157, 100)

                // Metadata headers describe the next entry: read their payload
                // (which consumes it plus padding) and continue the loop.
                when (type) {
                    'L' -> {
                        pendingName = readPayloadString(input, size)
                        continue
                    }
                    'K' -> {
                        pendingLinkName = readPayloadString(input, size)
                        continue
                    }
                    'x' -> {
                        val pax = parsePaxRecords(readPayload(input, size))
                        pax["path"]?.let { pendingName = it }
                        pax["linkpath"]?.let { pendingLinkName = it }
                        continue
                    }
                    'g' -> {
                        // Global PAX header: no per-entry effect here.
                        readPayload(input, size)
                        continue
                    }
                }

                // ustar prefix field extends the name without an L/x header.
                val prefix = ascii(header, 345, 155)
                val name = pendingName ?: if (prefix.isEmpty()) rawName else "$prefix/$rawName"
                val linkName = pendingLinkName ?: rawLinkName
                pendingName = null
                pendingLinkName = null

                val target = File(root, name).canonicalFile
                checkPathSafe(root, target, name)

                when (type) {
                    '5' -> {
                        target.mkdirs()
                        skip(input, size)
                    }
                    '2' -> {
                        // Symlink: create parent dirs first, allow overwrite.
                        target.parentFile?.mkdirs()
                        if (target.exists()) target.delete()
                        Files.createSymbolicLink(target.toPath(), Paths.get(linkName))
                        skip(input, size)
                    }
                    '1' -> {
                        // Hardlink: resolve linkName relative to root.
                        val linkTarget = File(root, linkName).canonicalFile
                        checkPathSafe(root, linkTarget, linkName)
                        target.parentFile?.mkdirs()
                        if (target.exists()) target.delete()
                        Files.createLink(target.toPath(), linkTarget.toPath())
                        skip(input, size)
                    }
                    '0', '\u0000', '7' -> {
                        target.parentFile?.mkdirs()
                        if (target.exists()) target.delete()
                        FileOutputStream(target).use { output -> copy(input, output, size) }
                        if (mode and 0b111_000.toLong() != 0L) target.setExecutable(true, false)
                    }
                    else -> skip(input, size)
                }
                // Data blocks are padded to a BLOCK boundary — exactly once.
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

    /** Read a metadata payload (long name/link or PAX records) and its padding. */
    private fun readPayload(input: InputStream, size: Long): ByteArray {
        if (size < 0 || size > MAX_METADATA_PAYLOAD) {
            throw IOException("implausible tar metadata payload size: $size")
        }
        val bytes = ByteArray(size.toInt())
        var read = 0
        while (read < bytes.size) {
            val r = input.read(bytes, read, bytes.size - read)
            if (r < 0) throw IOException("truncated tar metadata payload")
            read += r
        }
        skipPadding(input, size)
        return bytes
    }

    /** GNU `L`/`K` payload: NUL-padded UTF-8 name. */
    private fun readPayloadString(input: InputStream, size: Long): String {
        val bytes = readPayload(input, size)
        var end = bytes.size
        while (end > 0 && bytes[end - 1] <= 0x20.toByte()) end--
        return String(bytes, 0, end, Charsets.UTF_8)
    }

    /**
     * PAX extended header records: "<len> <key>=<value>\n", where <len> is the
     * byte length of the whole record including the length field itself.
     */
    private fun parsePaxRecords(payload: ByteArray): Map<String, String> {
        val records = mutableMapOf<String, String>()
        var offset = 0
        while (offset < payload.size) {
            var space = offset
            while (space < payload.size && payload[space] != ' '.code.toByte()) space++
            if (space >= payload.size) break

            val length = String(payload, offset, space - offset, Charsets.US_ASCII).toIntOrNull()
                ?: break
            val recordEnd = offset + length
            if (length <= 0 || recordEnd > payload.size) break

            var valueEnd = recordEnd
            if (valueEnd > space + 1 && payload[valueEnd - 1] == '\n'.code.toByte()) valueEnd--

            val record = String(payload, space + 1, valueEnd - space - 1, Charsets.UTF_8)
            val eq = record.indexOf('=')
            if (eq > 0) {
                records[record.substring(0, eq)] = record.substring(eq + 1)
            }
            offset = recordEnd
        }
        return records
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
