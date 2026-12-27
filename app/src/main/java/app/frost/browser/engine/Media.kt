package app.frost.browser.engine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.frost.browser.util.Urls
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.MediaSession

/**
 * Sound and video from pages: keeps them playing when Frost is in the background, with controls
 * in the notification shade, on the lock screen and on headphones ([MediaService]), and pauses
 * them for a phone call or another player.
 */
class Media(private val context: Context) {

    /** The tab whose sound the controls belong to. */
    var tab by mutableStateOf<Tab?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var title = ""
        private set
    var artist = ""
        private set
    var artwork: Bitmap? = null
        private set
    var features = 0L
        private set
    var position = 0.0
        private set
    var duration = 0.0
        private set
    var positionAt = 0L
        private set

    private var session: MediaSession? = null
    private var pausedByUs = false

    /** Set by the service while it runs. */
    internal var onChange: (() -> Unit)? = null

    fun play() { session?.play() }
    fun pause() { session?.pause() }
    fun toggle() { if (playing) pause() else play() }
    fun next() { session?.nextTrack() }
    fun previous() { session?.previousTrack() }
    fun seekTo(seconds: Double) { session?.seekTo(seconds, false) }
    fun can(feature: Long) = features and feature != 0L

    /** The tab or its page is gone. */
    fun closed(t: Tab) {
        t.playing = false
        if (tab !== t) return
        session = null
        tab = null
        playing = false
        artwork = null
        dropFocus()
        changed()
    }

    fun delegate(t: Tab) = object : MediaSession.Delegate {
        override fun onActivated(s: GeckoSession, m: MediaSession) = Unit
        override fun onDeactivated(s: GeckoSession, m: MediaSession) = closed(t)

        override fun onMetadata(s: GeckoSession, m: MediaSession, meta: MediaSession.Metadata) {
            if (tab !== t && playing) return
            title = meta.title.orEmpty()
            artist = meta.artist.orEmpty()
            artwork = null
            meta.artwork?.getBitmap(512)?.accept({ if (tab === t || tab == null) { artwork = it; changed() } }, {})
            changed()
        }

        override fun onFeatures(s: GeckoSession, m: MediaSession, f: Long) {
            if (session == null || session === m) { features = f; changed() }
        }

        override fun onPlay(s: GeckoSession, m: MediaSession) {
            // the newest sound wins the controls; the page before it goes quiet
            if (tab !== t) {
                if (playing) session?.pause()
                tab?.playing = false
                if (tab != null) { title = ""; artist = ""; artwork = null }
                position = 0.0; duration = 0.0
            }
            tab = t
            session = m
            playing = true
            pausedByUs = false
            t.playing = true
            positionAt = System.currentTimeMillis()
            takeFocus()
            changed()
        }

        override fun onPause(s: GeckoSession, m: MediaSession) {
            t.playing = false
            if (session !== m) return
            position = now()
            playing = false
            changed()
        }

        override fun onStop(s: GeckoSession, m: MediaSession) = closed(t)

        override fun onPositionState(s: GeckoSession, m: MediaSession, state: MediaSession.PositionState) {
            if (session != null && session !== m) return
            position = state.position
            duration = state.duration
            positionAt = System.currentTimeMillis()
            changed()
        }

        override fun onFullscreen(s: GeckoSession, m: MediaSession, enabled: Boolean, meta: MediaSession.ElementMetadata?) {
            t.fullscreenWide = if (enabled && meta != null && meta.width > 0 && meta.height > 0) meta.width >= meta.height else null
        }
    }

    /** Where playback is right now, in seconds. */
    fun now(): Double = if (!playing) position
    else (position + (System.currentTimeMillis() - positionAt) / 1000.0).let { if (duration > 0) it.coerceAtMost(duration) else it }

    fun label(): String = title.ifBlank { tab?.title?.takeIf { it.isNotBlank() } ?: Urls.displayHost(tab?.url) }

    /** Private tabs show up without a name. */
    val private: Boolean get() = tab?.private == true

    private fun changed() {
        val listener = onChange
        if (listener != null) listener()
        else if (playing) runCatching {
            // not allowed from the background; there the page simply plays without the notification
            context.startForegroundService(Intent(context, MediaService::class.java))
        }
    }

    // ---- sharing the speaker with other apps ----

    private val audio = context.getSystemService(AudioManager::class.java)
    private var hasFocus = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> { hasFocus = false; pausedByUs = false; pause() }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (playing) { pausedByUs = true; pause() }
                AudioManager.AUDIOFOCUS_GAIN -> if (pausedByUs) { pausedByUs = false; play() }
            }
        }
        .build()

    private fun takeFocus() { if (!hasFocus) hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
    private fun dropFocus() { if (hasFocus) { audio.abandonAudioFocusRequest(focus); hasFocus = false } }
}
