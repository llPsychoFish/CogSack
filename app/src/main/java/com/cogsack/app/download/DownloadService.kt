package com.cogsack.app.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.cogsack.app.R
import com.cogsack.app.data.model.ModelStatus
import com.cogsack.app.data.repository.ModelRepository
import com.cogsack.app.inference.ModelFiles
import com.cogsack.app.inference.ModelMetadata
import com.cogsack.app.ui.models.toEntity
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Foreground (`dataSync`) service that owns model transfers.
 *
 * Why a service at all: a 1–4 GB download must survive the app leaving the
 * foreground, and Android may kill a plain background coroutine. The typed
 * `dataSync` FGS is the supported way to keep writing to disk, and it is stopped
 * as soon as the queue drains so the user is not charged a lingering notification.
 *
 * Resume lives in the `.part` file ([DownloadEngine]); the service only has to
 * re-open the same URL, which makes recovery after process death automatic once
 * the user starts the transfer again.
 */
@AndroidEntryPoint
class DownloadService : Service() {

    @Inject
    lateinit var models: ModelFiles

    @Inject
    lateinit var repository: ModelRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ArrayDeque<Spec>()
    private var runner: Job? = null
    private val transport = OkHttpDownloadTransport()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val spec = Spec.from(intent)
                if (spec == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildProgress(spec, 0, spec.totalBytes))
                enqueue(spec)
            }
            ACTION_CANCEL -> {
                val path = intent.getStringExtra(EXTRA_PATH)
                runner?.cancel()
                if (path != null) scope.launch { removePartials(path) }
                if (runner == null) stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun enqueue(spec: Spec) {
        synchronized(queue) { queue.addLast(spec) }
        if (runner == null) drain()
    }

    private fun drain() {
        runner = scope.launch {
            try {
                while (true) {
                    val spec = synchronized(queue) { queue.removeFirstOrNull() } ?: break
                    transfer(spec)
                }
            } finally {
                withContext(Dispatchers.Main) {
                    ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
                    stopSelf()
                }
                runner = null
            }
        }
    }

    private suspend fun transfer(spec: Spec) {
        val destination = File(spec.destinationPath)
        val part = File(spec.destinationPath + PART_SUFFIX)
        var downloaded = part.length()
        var total = spec.totalBytes

        repository.updateDownload(spec.destinationPath, ModelStatus.DOWNLOADING, downloaded, total, null)
        val ticker = CoroutineScope(coroutineContext).launch {
            while (isActive) {
                delay(PROGRESS_UPDATE_MS)
                repository.updateDownload(
                    spec.destinationPath,
                    ModelStatus.DOWNLOADING,
                    downloaded,
                    total,
                    null
                )
                notify(buildProgress(spec, downloaded, total))
            }
        }

        try {
            DownloadEngine(transport).download(
                url = spec.url,
                partFile = part,
                expectedSha256 = spec.expectedSha256
            ) { done, bytesTotal ->
                downloaded = done
                if (bytesTotal > 0) total = bytesTotal
            }
            ticker.cancel()

            if (destination.exists() && !destination.delete()) {
                throw IOException("Could not replace the existing model file.")
            }
            if (!part.renameTo(destination)) {
                throw IOException("Could not finish writing the model file.")
            }

            val metadata = models.listModels().firstOrNull { it.path == destination.absolutePath }
            repository.put(
                metadata?.toEntity(now = System.currentTimeMillis(), downloadUrl = spec.url)
                    ?: placeholderEntity(spec, destination, ModelStatus.FAILED)
            )
            notify(buildComplete(spec))
            withContext(Dispatchers.Main) {
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
            }
        } catch (c: CancellationException) {
            ticker.cancel()
            repository.updateDownload(
                spec.destinationPath,
                ModelStatus.PAUSED,
                part.length(),
                total,
                null
            )
            notify(buildFailed(spec, "Download paused."))
            withContext(Dispatchers.Main) {
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
            }
        } catch (e: IOException) {
            ticker.cancel()
            repository.updateDownload(
                spec.destinationPath,
                ModelStatus.FAILED,
                part.length(),
                total,
                e.message
            )
            notify(buildFailed(spec, e.message ?: "Download failed."))
            withContext(Dispatchers.Main) {
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
            }
        }
    }

    private suspend fun removePartials(path: String) {
        File(path + PART_SUFFIX).delete()
        // Cancelling discards the transfer entirely: no partial model is kept and
        // the row stops advertising a resumable download.
        repository.remove(path)
    }

    /** A row for a model whose metadata could not be read after the transfer. */
    private fun placeholderEntity(
        spec: Spec,
        file: File,
        status: ModelStatus
    ): com.cogsack.app.data.db.ModelEntity = ModelMetadata(
        path = file.absolutePath,
        name = file.nameWithoutExtension,
        sizeBytes = file.length()
    ).toEntity(now = System.currentTimeMillis(), downloadUrl = spec.url, status = status)

    private fun buildProgress(spec: Spec, downloaded: Long, total: Long): Notification {
        val max = 100
        val percent = if (total > 0) ((downloaded * 100) / total).toInt() else 0
        val indeterminate = total <= 0
        return base(spec)
            .setContentTitle("Downloading ${spec.displayName}")
            .setContentText(
                if (indeterminate) formatBytes(downloaded)
                else "${formatBytes(downloaded)} of ${formatBytes(total)}"
            )
            .setProgress(max, percent, indeterminate)
            .setOngoing(true)
            .addAction(
                0,
                "Cancel",
                PendingIntent.getService(
                    this,
                    NOTIFICATION_ID,
                    cancelIntent(this, spec.destinationPath),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()
    }

    private fun buildComplete(spec: Spec): Notification = base(spec)
        .setContentTitle("Download complete")
        .setContentText(spec.displayName)
        .setOngoing(false)
        .setAutoCancel(true)
        .setProgress(0, 0, false)
        .build()

    private fun buildFailed(spec: Spec, reason: String): Notification = base(spec)
        .setContentTitle("Download stopped")
        .setContentText(reason)
        .setOngoing(false)
        .setAutoCancel(true)
        .setProgress(0, 0, false)
        .build()

    private fun base(spec: Spec): NotificationCompat.Builder =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)

    private fun notify(notification: Notification) {
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS denied on API 33+: the transfer still runs.
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    /** Values needed to run one transfer; carried in the start intent. */
    data class Spec(
        val url: String,
        val destinationPath: String,
        val displayName: String,
        val expectedSha256: String?,
        val totalBytes: Long
    ) {
        companion object {
            fun from(intent: Intent): Spec? {
                val url = intent.getStringExtra(EXTRA_URL) ?: return null
                val path = intent.getStringExtra(EXTRA_PATH) ?: return null
                val name = File(path).nameWithoutExtension
                return Spec(
                    url = url,
                    destinationPath = path,
                    displayName = name,
                    expectedSha256 = intent.getStringExtra(EXTRA_SHA256),
                    totalBytes = intent.getLongExtra(EXTRA_TOTAL, 0L)
                )
            }
        }
    }

    companion object {
        const val ACTION_START = "com.cogsack.app.download.START"
        const val ACTION_CANCEL = "com.cogsack.app.download.CANCEL"
        private const val EXTRA_URL = "url"
        private const val EXTRA_PATH = "path"
        private const val EXTRA_SHA256 = "sha256"
        private const val EXTRA_TOTAL = "total"
        private const val CHANNEL_ID = "model_downloads"
        private const val NOTIFICATION_ID = 42
        private const val PROGRESS_UPDATE_MS = 500L
        const val PART_SUFFIX = ".part"

        fun startIntent(
            context: Context,
            url: String,
            destinationPath: String,
            expectedSha256: String?
        ): Intent = Intent(context, DownloadService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_URL, url)
            putExtra(EXTRA_PATH, destinationPath)
            putExtra(EXTRA_SHA256, expectedSha256)
        }

        fun cancelIntent(context: Context, destinationPath: String): Intent =
            Intent(context, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_PATH, destinationPath)
            }

        fun formatBytes(bytes: Long): String {
            val mb = bytes / (1024.0 * 1024.0)
            return if (mb >= 1024) "%.1f GB".format(mb / 1024) else "%d MB".format(mb.toLong())
        }
    }
}
