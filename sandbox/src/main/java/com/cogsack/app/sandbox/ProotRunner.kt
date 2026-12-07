package com.cogsack.app.sandbox

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ProotResult(
    val exitCode: Int,
    val stdout: String,
    val timedOut: Boolean,
    val truncated: Boolean = false
)

/**
 * Process execution shared by the Android runner and JVM unit tests.
 * Kept free of Android APIs so timeout/kill and output-cap behaviour can be
 * verified on the JVM without a device.
 */
internal fun execProcess(
    command: List<String>,
    env: Map<String, String> = emptyMap(),
    timeoutMs: Long = 30_000,
    maxOutputBytes: Int = 1024 * 1024
): ProotResult {
    require(maxOutputBytes > 0) { "maxOutputBytes must be positive" }

    val pb = ProcessBuilder(command)
    pb.environment().putAll(env)
    pb.redirectErrorStream(true)
    val process = pb.start()

    val output = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    val inputStream = process.inputStream
    val startTime = System.currentTimeMillis()
    var timedOut = false
    var truncated = false

    try {
        while (true) {
            if (System.currentTimeMillis() - startTime >= timeoutMs) {
                timedOut = true
                destroyProcessTree(process)
                break
            }
            val available = inputStream.available()
            if (available <= 0) {
                if (!process.isAlive && inputStream.available() <= 0) break
                Thread.sleep(10)
                continue
            }

            val read = inputStream.read(buffer, 0, minOf(available, buffer.size))
            if (read <= 0) continue

            if (output.size() + read > maxOutputBytes) {
                val remaining = maxOutputBytes - output.size()
                if (remaining > 0) output.write(buffer, 0, remaining)
                output.write(TRUNCATION_MARKER.toByteArray())
                truncated = true
                destroyProcessTree(process)
                break
            }
            output.write(buffer, 0, read)
        }
    } catch (e: InterruptedException) {
        destroyProcessTree(process)
        Thread.currentThread().interrupt()
    } finally {
        try {
            inputStream.close()
        } catch (e: IOException) {
            // Ignore
        }
    }

    val exitCode = try {
        process.waitFor()
    } catch (e: InterruptedException) {
        -1
    }

    return ProotResult(exitCode, output.toString("UTF-8"), timedOut, truncated)
}

internal const val TRUNCATION_MARKER = "[OUTPUT_TRUNCATED]"

/** Best-effort process-tree kill: descendants first, then the parent.
 *
 * Attempts to kill the entire process group (reaching grandchildren) via
 * `kill -9 -<pgid>`, falling back to `destroyForcibly()` on the parent.
 */
internal fun destroyProcessTree(process: Process) {
    try {
        val pidField = process.javaClass.getDeclaredField("pid")
        pidField.isAccessible = true
        val pid = pidField.getInt(process)
        if (pid > 0) {
            // Kill the whole process group so grandchildren are reached.
            Runtime.getRuntime().exec("kill -9 -$pid").waitFor()
        }
    } catch (e: Exception) {
        // Best effort only; destroyForcibly below is the reliable fallback.
    }
    process.destroyForcibly()
}

/** Mapping from the library file name as packaged in jniLibs to the SONAME
 * under which it must be staged for the dynamic linker. AGP only packages
 * `lib<name>.so`, so SONAME-versioned files (e.g. `libtalloc.so.2`) are
 * copied at runtime under their SONAME name. */
internal val SONAME_MAP: Map<String, String> = mapOf(
    "libtalloc.so" to "libtalloc.so.2",
    "libbusybox.so.1.38.0" to "libbusybox.so.1",
    "libproot.so" to "libproot.so",
    "libproot-loader.so" to "libproot-loader.so",
    "libandroid-shmem.so" to "libandroid-shmem.so",
    "libandroid-selinux.so" to "libandroid-selinux.so",
    "libpcre2-8.so" to "libpcre2-8.so"
)

/** Typed error thrown when a required packaged library is missing. */
class MissingLibraryException(lib: String) :
    IllegalStateException("Required packaged library missing from jniLibs: $lib")

/** SHA-256 of a file, used to detect stale staged copies. */
internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(8192)
    FileInputStream(file).use { input ->
        var read: Int
        while (input.read(buffer).also { read = it } != -1) {
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Copy src to dst atomically (write temp file then rename) and set executable. */
internal fun copyFileAtomic(src: File, dst: File) {
    dst.parentFile.mkdirs()
    val temp = File(dst.parentFile, dst.name + ".tmp.${
        System.currentTimeMillis()
    }")
    FileInputStream(src).use { input ->
        FileOutputStream(temp).use { output -> input.copyTo(output) }
    }
    temp.setExecutable(true, false)
    temp.renameTo(dst)
}

/** Returns true if the staged copy differs from the packaged source (size, lastModified, or hash). */
internal fun isStale(src: File, dst: File): Boolean {
    if (!dst.exists()) return true
    if (src.length() != dst.length()) return true
    if (Math.abs(src.lastModified() - dst.lastModified()) > 1000) return true
    return sha256(src) != sha256(dst)
}

class ProotRunner(private val context: Context) {

    private val nativeLibraryDir: String
        get() = context.applicationInfo.nativeLibraryDir

    private val sandboxDir: File
        get() = File(context.filesDir, "sandbox")

    private val libDir: File
        get() = File(sandboxDir, "lib")

    /**
     * Runtime copy of the packaged libraries, staged under their SONAMEs.
     * This path is NOT the one used by the device-verified spike (SpikeBTest
     * execs directly from nativeLibraryDir). W^X on targetSdk 29+ only
     * guarantees exec of apk_data_file in nativeLibraryDir; exec from filesDir
     * (app_data_file) remains unverified and is a Phase 4 hardening item.
     */
    private val requiredLibs: Map<String, String>
        get() = SONAME_MAP

    /** Initialise the sandbox: stage required libs under SONAMEs.
     * Must be called before exec(). Free of I/O in the constructor itself. */
    suspend fun prepareSandbox() = withContext(Dispatchers.Default) {
        libDir.mkdirs()
        requiredLibs.forEach { packagedName, soname ->
            val src = File(nativeLibraryDir, packagedName)
            if (!src.exists()) {
                throw MissingLibraryException(packagedName)
            }
            val dest = File(libDir, soname)
            if (isStale(src, dest)) {
                copyFileAtomic(src, dest)
            }
        }
    }

    /** Execute a command inside the sandbox. Suspends on the IO dispatcher. */
    suspend fun exec(
        command: List<String>,
        timeoutMs: Long = 30_000,
        maxOutputBytes: Int = 1024 * 1024
    ): ProotResult = withContext(Dispatchers.IO) {
        execProcess(
            command = command,
            env = mapOf(
                "PROOT_LOADER" to File(libDir, "libproot-loader.so").absolutePath,
                "LD_LIBRARY_PATH" to libDir.absolutePath,
                "TMPDIR" to (context.cacheDir ?: context.filesDir).absolutePath
            ),
            timeoutMs = timeoutMs,
            maxOutputBytes = maxOutputBytes
        )
    }

    /** Build a proot invocation for [rootfs] running [guestCommand].
     * @deprecated Use [exec] directly with a fully-formed command list.
     * This helper returns a self-contained invocation but does not stage libs
     * or set the environment; callers must ensure prepareSandbox() has run. */
    @Deprecated("Use exec() with a fully-formed command list instead", level = DeprecationLevel.WARNING)
    fun prootCommand(rootfs: File, vararg guestCommand: String): List<String> {
        val proot = File(nativeLibraryDir, "libproot.so")
        return listOf(proot.absolutePath, "-r", rootfs.absolutePath, "-0") + guestCommand.toList()
    }

    /** Extract a tarball into [destDir] using RootfsVerifier + RootfsExtractor.
     * Replaces the broken toybox-tar path. */
    suspend fun extractRootfs(tarballPath: String, destDir: String) = withContext(Dispatchers.IO) {
        val tarball = File(tarballPath)
        val dest = File(destDir)
        dest.mkdirs()
        RootfsVerifier().verify(tarball).let { verified ->
            if (!verified) {
                throw IOException("SHA-256 mismatch — refusing to extract an unverified rootfs: $tarballPath")
            }
        }
        RootfsExtractor.extract(tarball, dest)
    }
}
