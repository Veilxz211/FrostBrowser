package app.frost.browser.engine

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import app.frost.browser.BrowserApp
import app.frost.browser.MainActivity
import app.frost.browser.R
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import org.mozilla.geckoview.MediaSession as PageMedia

/** Keeps Frost alive while a page plays, and shows the system's media controls for it. */
class MediaService : Service() {
    private lateinit var media: Media
    private lateinit var controls: MediaSession
    private var foreground = false

    /** Headphones pulled out: silence, like every player does. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = media.pause()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        media = (application as BrowserApp).media
        Channels.create(this)
        controls = MediaSession(this, "Frost").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = media.play()
                override fun onPause() = media.pause()
                override fun onStop() = media.pause()
                override fun onSkipToNext() = media.next()
                override fun onSkipToPrevious() = media.previous()
                override fun onSeekTo(pos: Long) = media.seekTo(pos / 1000.0)
            })
            isActive = true
        }
        ContextCompat.registerReceiver(this, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        media.onChange = { refresh() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            TOGGLE -> media.toggle()
            NEXT -> media.next()
            PREVIOUS -> media.previous()
        }
        // the system wants the notification within seconds of every start, playing or not
        show(forceForeground = !foreground)
        if (media.tab == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun refresh() {
        if (media.tab == null) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false; stopSelf(); return }
        show(forceForeground = media.playing && !foreground)
        if (!media.playing && foreground) {
            // paused: the notification stays (and can be swiped away), the process may be put to sleep
            stopForeground(STOP_FOREGROUND_DETACH)
            foreground = false
        }
    }

    private fun show(forceForeground: Boolean) {
        val hidden = media.private
        val title = if (hidden) tr("Karta prywatna") else media.label()
        val sub = if (hidden) "" else media.artist.ifBlank { Urls.displayHost(media.tab?.url) }
        val can = media::can
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        if (can(PageMedia.Feature.NEXT_TRACK)) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        if (can(PageMedia.Feature.PREVIOUS_TRACK)) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (can(PageMedia.Feature.SEEK_TO)) actions = actions or PlaybackState.ACTION_SEEK_TO
        controls.setPlaybackState(
            PlaybackState.Builder().setActions(actions)
                .setState(if (media.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (media.now() * 1000).toLong(), if (media.playing) 1f else 0f)
                .build()
        )
        controls.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, sub)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, if (media.duration.isFinite() && media.duration > 0) (media.duration * 1000).toLong() else -1L)
                .apply { if (!hidden) media.artwork?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
                .build()
        )

        val buttons = mutableListOf<Notification.Action>()
        if (can(PageMedia.Feature.PREVIOUS_TRACK)) buttons += action(android.R.drawable.ic_media_previous, tr("Poprzedni"), PREVIOUS)
        buttons += if (media.playing) action(android.R.drawable.ic_media_pause, tr("Pauza"), TOGGLE) else action(android.R.drawable.ic_media_play, tr("Odtwórz"), TOGGLE)
        if (can(PageMedia.Feature.NEXT_TRACK)) buttons += action(android.R.drawable.ic_media_next, tr("Następny"), NEXT)
        val open = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_SHOW_TAB).putExtra(MainActivity.EXTRA_TAB, media.tab?.id)
        val n = Notification.Builder(this, Channels.MEDIA)
            .setSmallIcon(R.drawable.ic_stat_frost)
            .setContentTitle(title)
            .setContentText(sub)
            .setLargeIcon(if (hidden) null else media.artwork)
            .setContentIntent(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(media.playing)
            .setShowWhen(false)
            .apply { buttons.forEach { addAction(it) } }
            .setStyle(Notification.MediaStyle().setMediaSession(controls.sessionToken).setShowActionsInCompactView(*buttons.indices.toList().toIntArray()))
            .build()
        if (forceForeground) runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
            foreground = true
        } else getSystemService(android.app.NotificationManager::class.java).notify(ID, n)
    }

    private fun action(icon: Int, label: String, what: String): Notification.Action {
        val i = PendingIntent.getService(this, 0, Intent(this, MediaService::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, i).build()
    }

    /** Swiped out of the recents: the pages are gone with it. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        media.pause()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        media.onChange = null
        unregisterReceiver(unplugged)
        controls.release()
        getSystemService(android.app.NotificationManager::class.java).cancel(ID)
        super.onDestroy()
    }

    private companion object {
        const val ID = 41
        const val TOGGLE = "app.frost.browser.media.TOGGLE"
        const val NEXT = "app.frost.browser.media.NEXT"
        const val PREVIOUS = "app.frost.browser.media.PREVIOUS"
    }
}
