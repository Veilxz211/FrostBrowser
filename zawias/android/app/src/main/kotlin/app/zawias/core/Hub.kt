package app.zawias.core

import android.app.Application
import android.app.UiModeManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.AtomicFile
import android.util.Log
import app.zawias.link.Icon
import app.zawias.link.LinkEvent
import app.zawias.link.LinkServer
import app.zawias.link.LinkService
import app.zawias.ui.Night
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.Executors

class ZawiasApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Hub.open(this)
        LinkServer.start()
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Hub.paint(c) }
}

/** Jedyne miejsce ze stanem aplikacji. Zapis na dysk idzie w tle, w kolejności zmian. */
object Hub {
    lateinit var app: Application; private set
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val disk = Executors.newSingleThreadExecutor()
    private lateinit var file: AtomicFile
    private lateinit var iconDir: File
    private val state = MutableStateFlow(Db())
    val db: StateFlow<Db> = state
    val now: Db get() = state.value

    /** Sesja, która właśnie się skończyła; ekran główny pokazuje jej podsumowanie. */
    val justEnded = MutableStateFlow<String?>(null)
    /** Ekran parowania jest otwarty do tej chwili (zegar od startu telefonu). */
    val pairingUntil = MutableStateFlow(0L)
    val pairingOpen: Boolean get() = !state.value.prefs.onboarded || SystemClock.elapsedRealtime() < pairingUntil.value

    val phoneName: String
        get() = state.value.prefs.phoneName.ifBlank {
            Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL
        }.replace('\n', ' ').take(40)

    fun open(a: Application) {
        app = a
        file = AtomicFile(File(a.filesDir, "zawias.json"))
        iconDir = File(a.filesDir, "okladki").apply { mkdirs() }
        state.value = try {
            json.decodeFromString<Db>(file.readFully().decodeToString())
        } catch (e: java.io.FileNotFoundException) {
            Db()
        } catch (e: Exception) {
            // Uszkodzony plik zostaje obok, zamiast zniknąć pod nowym.
            Log.w("Zawias", "nie czytam zapisu", e)
            runCatching { file.baseFile.copyTo(File(a.filesDir, "zawias-uszkodzony.json"), overwrite = true) }
            Db()
        }
        paint()
    }

    /** Jasno czy ciemno. System dostaje ten sam wybór, żeby ekran startowy miał od razu właściwe tło. */
    fun paint(c: Configuration = app.resources.configuration) {
        val look = now.prefs.look
        Night.on = if (look == Look.AUTO) c.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES else look == Look.DARK
    }

    fun setLook(look: Look) {
        prefs { it.copy(look = look) }
        if (Build.VERSION.SDK_INT >= 31) app.getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (look) { Look.AUTO -> UiModeManager.MODE_NIGHT_AUTO; Look.LIGHT -> UiModeManager.MODE_NIGHT_NO; Look.DARK -> UiModeManager.MODE_NIGHT_YES })
        paint()
    }

    @Synchronized
    fun update(change: (Db) -> Db) {
        val next = change(state.value)
        if (next == state.value) return
        state.value = next
        disk.execute {
            if (state.value !== next) return@execute  // nowsza zmiana zapisze całość
            val out = file.startWrite()
            try { out.write(json.encodeToString(Db.serializer(), next).encodeToByteArray()); file.finishWrite(out) }
            catch (e: Exception) { file.failWrite(out); Log.w("Zawias", "nie zapisuję", e) }
        }
    }

    /** Czeka, aż wszystkie dotychczasowe zmiany trafią na dysk. */
    fun settle() { disk.submit {}.get() }

    fun prefs(change: (Prefs) -> Prefs) = update { it.copy(prefs = change(it.prefs)) }
    fun today(change: (DayStat) -> DayStat) = update { it.onDay(LocalDate.now(), change) }

    // ---- Granie ------------------------------------------------------------------------------

    fun waitFor(kind: String) {
        justEnded.value = null
        update { it.copy(waiting = Waiting(kind, nowSeconds()), prefs = it.prefs.copy(onboarded = true)) }
        LinkService.refresh(app)
    }

    fun stopWaiting() { update { it.copy(waiting = null) }; LinkService.refresh(app) }

    /** Koniec z telefonu, gdy konsola już śpi. Jeśli później przyśle swój wynik, zastąpi ten. */
    fun endByHand(id: String) {
        update { db -> db.edit(id) { it.copy(end = nowSeconds(), byHand = true) } }
        justEnded.value = id
        LinkService.refresh(app)
    }

    fun onLink(event: LinkEvent) {
        when (event) {
            is LinkEvent.Started -> justEnded.value = null
            is LinkEvent.Ended -> justEnded.value = event.session.id
            is LinkEvent.Cancelled -> if (justEnded.value == event.id) justEnded.value = null
            is LinkEvent.Paired -> pairingUntil.value = 0
        }
        LinkService.onEvent(app, event)
    }

    // ---- Okładki -----------------------------------------------------------------------------

    /** Rośnie, gdy przyjdzie nowa okładka, żeby ekran ją dociągnął. */
    val iconCount = MutableStateFlow(0)

    fun iconFile(game: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(game.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        return File(iconDir, h.take(24))
    }

    fun saveIcon(icon: Icon) {
        val bitmap = when (icon.type) {
            "rgb565-48" -> if (icon.bytes.size == 48 * 48 * 2) Bitmap.createBitmap(48, 48, Bitmap.Config.RGB_565).apply {
                copyPixelsFromBuffer(ByteBuffer.wrap(icon.bytes).order(ByteOrder.nativeOrder()))
            } else null
            "image" -> {
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(icon.bytes, 0, icon.bytes.size, size)
                if (size.outWidth in 1..4096 && size.outHeight in 1..4096) BitmapFactory.decodeByteArray(icon.bytes, 0, icon.bytes.size) else null
            }
            else -> null
        } ?: return
        runCatching {
            val f = iconFile(icon.game)
            val tmp = File(f.path + ".tmp")
            tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tmp.renameTo(f)
            iconCount.value++
        }
    }
}
