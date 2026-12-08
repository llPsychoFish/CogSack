package com.cogsack.app.download

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Starts transfers; an interface so the Models ViewModel is JVM-testable. */
interface DownloadStarter {
    fun start(url: String, destinationPath: String, expectedSha256: String?)

    /** Stops the transfer for [destinationPath] and deletes its partial file. */
    fun cancel(destinationPath: String)
}

/**
 * Hands a transfer to [DownloadService]. `startForegroundService` on API 26+ — the
 * service must post its notification immediately or the system throws.
 */
@Singleton
class DownloadController @Inject constructor(
    @ApplicationContext private val context: Context
) : DownloadStarter {

    override fun start(url: String, destinationPath: String, expectedSha256: String?) {
        // minSdk 26, so the foreground-service variant always exists.
        context.startForegroundService(
            DownloadService.startIntent(context, url, destinationPath, expectedSha256)
        )
    }

    override fun cancel(destinationPath: String) {
        context.startService(DownloadService.cancelIntent(context, destinationPath))
    }
}
