package app.frost.browser.engine

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.text.format.Formatter
import app.frost.browser.BrowserApp
import app.frost.browser.MainActivity
import app.frost.browser.R
import app.frost.browser.util.tr

/** Keeps downloads going when Frost is not on screen, with one notification for all of them. */
class DownloadService : Service() {
    private lateinit var downloads: Downloads
    private var last = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        downloads = (application as BrowserApp).downloads
        Channels.create(this)
        downloads.onChange = { refresh() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ok = runCatching {
            val n = notification()
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        }.isSuccess
        if (!ok || running().isEmpty()) stopSelf()
        return START_NOT_STICKY
    }

    private fun running() = downloads.items.filter { it.state == DownloadState.Running }

    private fun refresh() {
        if (running().isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        val now = System.currentTimeMillis()
        if (now - last < 900) return   // the system drops faster updates anyway
        last = now
        getSystemService(NotificationManager::class.java).notify(ID, notification())
    }

    private fun notification(): Notification {
        val all = running()
        val done = all.sumOf { it.done }
        val total = if (all.any { it.total <= 0 }) 0L else all.sumOf { it.total }
        val speed = all.sumOf { it.speed }
        val open = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_DOWNLOADS)
        return Notification.Builder(this, Channels.DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (all.size == 1) (if (all[0].private) tr("Pobieranie") else all[0].name) else tr("Pobieram pliki: %d", all.size))
            .setContentText(
                (if (total > 0) tr("%s z %s", Formatter.formatShortFileSize(this, done), Formatter.formatShortFileSize(this, total)) else Formatter.formatShortFileSize(this, done)) +
                    if (speed > 0) " · ${Formatter.formatShortFileSize(this, speed)}/s" else ""
            )
            .setProgress(1000, if (total > 0) (done * 1000 / total).toInt().coerceIn(0, 1000) else 0, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
    }

    /** Android 15 limits this kind of service to a few hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        downloads.onChange = null
        super.onDestroy()
    }

    private companion object { const val ID = 43 }
}
