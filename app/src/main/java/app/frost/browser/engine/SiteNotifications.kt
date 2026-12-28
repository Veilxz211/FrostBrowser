package app.frost.browser.engine

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.frost.browser.MainActivity
import app.frost.browser.R
import app.frost.browser.util.Urls
import org.mozilla.geckoview.WebNotification
import org.mozilla.geckoview.WebNotificationDelegate

/** Notifications from websites the user allowed (a new message, a finished job…). */
class SiteNotifications(private val context: Context, private val icons: SiteIcons) : WebNotificationDelegate {
    private val shown = HashMap<String, WebNotification>()
    private val nm = context.getSystemService(NotificationManager::class.java)

    private fun key(n: WebNotification) = (n.source ?: "") + "|" + n.tag

    // service workers call from their own thread
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onShowNotification(notification: WebNotification) { main.post { show(notification) } }

    @androidx.annotation.UiThread
    private fun show(notification: WebNotification) {
        Channels.create(context)
        val key = key(notification)
        shown[key] = notification
        val click = Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SITE_NOTIFICATION).putExtra(MainActivity.EXTRA_KEY, key)
        val gone = Intent(context, DismissReceiver::class.java).putExtra(MainActivity.EXTRA_KEY, key)
        val id = key.hashCode()
        val n = Notification.Builder(context, Channels.SITES)
            .setSmallIcon(R.drawable.ic_stat_frost)
            .setContentTitle(notification.title)
            .setContentText(notification.text)
            .setStyle(Notification.BigTextStyle().bigText(notification.text))
            .setSubText(Urls.displayHost(notification.source))
            .setAutoCancel(!notification.requireInteraction)
            .setLargeIcon(icons.cached(notification.source))
            .setContentIntent(PendingIntent.getActivity(context, id, click, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setDeleteIntent(PendingIntent.getBroadcast(context, id, gone, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        runCatching { nm.notify(key, SITE_ID, n) }
        notification.show()
    }

    override fun onCloseNotification(notification: WebNotification) {
        main.post {
            val key = key(notification)
            shown.remove(key)
            nm.cancel(key, SITE_ID)
        }
    }

    /** Tapped: the page decides what to do (usually focuses or opens its tab). False = no longer known. */
    fun clicked(key: String): Boolean {
        nm.cancel(key, SITE_ID)
        val n = shown.remove(key) ?: return false
        n.click()
        return true
    }

    fun dismissed(key: String) { shown.remove(key)?.dismiss() }

    class DismissReceiver : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val key = intent.getStringExtra(MainActivity.EXTRA_KEY) ?: return
            (context.applicationContext as app.frost.browser.BrowserApp).siteNotifications.dismissed(key)
        }
    }

    private companion object { const val SITE_ID = 42 }
}
