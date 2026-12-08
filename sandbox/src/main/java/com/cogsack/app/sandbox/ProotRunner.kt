package com.cogsack.app.sandbox

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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
 * Android's `java.lang.Process` has no API-26-safe descendant enumeration, so
 * descendants are read from `/proc/<pid>/task/<tid>/children` and killed
 * individually. The previous `kill -9 -<pid>` form targeted a process *group*:
 * children started here inherit the app's group and are not group leaders, so
 * that command either failed or, worse, matched an unrelated group.
 */
internal fun destroyProcessTree(process: Process) {
    val rootPid = processPid(process)
    if (rootPid > 1) {
        for (pid in descendantsOf(rootPid).asReversed()) {
            killPid(pid)
        }
        killPid(rootPid)
    }
    process.destroyForcibly()
}

private fun processPid(process: Process): Int = try {
    val pidField = process.javaClass.getDeclaredField("pid")
    pidField.isAccessible = true
    pidField.getInt(process)
} catch (e: Exception) {
    0
}

/** All descendant PIDs of [rootPid], discovered by walking procfs. */
internal fun descendantsOf(rootPid: Int): List<Int> {
    if (rootPid <= 1) return emptyList()
    val result = mutableListOf<Int>()
    val queue = ArrayDeque<Int>()
    queue.add(rootPid)
    val seen = mutableSetOf(rootPid)
    while (queue.isNotEmpty()) {
        for (child in childPids(queue.removeFirst())) {
            if (seen.add(child)) {
                result.add(child)
                queue.add(child)
            }
        }
    }
    return result
}

private fun childPids(pid: Int): List<Int> {
    val taskDir = File("/proc/$pid/task")
    val tids = taskDir.list() ?: return emptyList()
    val children = mutableListOf<Int>()
    for (tid in tids) {
        val text = try {
            File(taskDir, "$tid/children").readText()
        } catch (e: Exception) {
            continue
        }
        for (token in text.split(' ', '\n')) {
            val child = token.toIntOrNull() ?: continue
            if (child > 1) children.add(child)
        }
    }
    return children
}

private fun killPid(pid: Int) {
    if (pid <= 1) return
    try {
        Runtime.getRuntime().exec(arrayOf("kill", "-9", pid.toString())).waitFor()
    } catch (e: Exception) {
        // Best effort only; destroyForcibly() on the parent is the fallback.
    }
}

/** Mapping from the library file name as packaged in jniLibs to the SONAME
 * under which it must be staged for the dynamic linker. AGP only packages
 * `lib<name>.so`, so SONAME-versioned files (e.g. `libtalloc.so.2`) are
 * copied at runtime under their SONAME name. `libbusybox.so.1.38.0` is not
 * packaged at all (it does not end in `.so`); the loader-ready file is
 * `libbusybox.so`. */
internal val SONAME_MAP: Map<String, String> = mapOf(
    "libtalloc.so" to "libtalloc.so.2",
    "libbusybox.so" to "libbusybox.so.1",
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

/** Copy src to dst atomically (write temp file, then rename) and set executable.
 * Throws if the staged file cannot be made executable or moved into place, so a
 * half-written library is never presented as ready. */
internal fun copyFileAtomic(src: File, dst: File) {
    dst.parentFile.mkdirs()
    val temp = File(dst.parentFile, dst.name + ".tmp.${System.currentTimeMillis()}")
    try {
        FileInputStream(src).use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output) }
        }
        temp.setExecutable(true, false)
        if (!temp.canExecute()) {
            throw IOException("failed to mark staged library executable: $temp")
        }
        if (!temp.renameTo(dst)) {
            // Non-atomic filesystems can refuse rename(2) onto an existing path;
            // replace explicitly so a stale copy never survives.
            Files.move(temp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        if (temp.exists()) temp.delete()
    }
}

/** Returns true if the staged copy differs from the packaged source.
 * Content hash is authoritative; copy time is intentionally not compared
 * because staging never preserves the installed mtime. */
internal fun isStale(src: File, dst: File): Boolean {
    if (!dst.exists()) return true
    if (src.length() != dst.length()) return true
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
     * Idempotent; [exec] calls it so callers cannot forget it. */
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
        prepareSandbox()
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
     * or set the environment; [exec] stages them. */
    @Deprecated("Use exec() with a fully-formed command list instead", level = DeprecationLevel.WARNING)
    fun prootCommand(rootfs: File, vararg guestCommand: String): List<String> {
        val proot = File(nativeLibraryDir, "libproot.so")
        return listOf(proot.absolutePath, "-r", rootfs.absolutePath, "-0") + guestCommand.toList()
    }

    /** Extract a tarball into [destDir] using RootfsExtractor.
     * Replaces the broken toybox-tar path.
     *
     * [expectedSha256] is the expected digest of the tarball; pass null to skip
     * verification for a locally built or otherwise trusted rootfs. */
    suspend fun extractRootfs(
        tarballPath: String,
        destDir: String,
        expectedSha256: String? = RootfsVerifier.ALPINE_SHA256
    ) = withContext(Dispatchers.IO) {
        val tarball = File(tarballPath)
        val dest = File(destDir)
        dest.mkdirs()
        if (!tarball.isFile) {
            throw IOException("rootfs tarball missing: $tarballPath")
        }
        if (expectedSha256 != null && !sha256(tarball).equals(expectedSha256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch — refusing to extract an unverified rootfs: $tarballPath")
        }
        RootfsExtractor.extract(tarball, dest)
    }
}
