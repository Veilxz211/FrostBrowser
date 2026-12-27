package app.frost.browser.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import app.frost.browser.util.tr

/** Notification channels, named in the language Frost speaks. */
object Channels {
    const val MEDIA = "media"
    const val DOWNLOADS = "downloads"
    const val SITES = "sites"
    const val DEVICES = "devices"

    fun create(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(MEDIA, tr("Odtwarzanie"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                NotificationChannel(DOWNLOADS, tr("Pobieranie"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                NotificationChannel(SITES, tr("Powiadomienia stron"), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(DEVICES, tr("Karty z innych urządzeń"), NotificationManager.IMPORTANCE_DEFAULT),
            )
        )
    }
}
