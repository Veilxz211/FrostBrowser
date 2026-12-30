package app.zawias

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.zawias.core.*
import app.zawias.guard.Gate
import app.zawias.link.Icon
import app.zawias.link.PcLink
import app.zawias.link.PcState
import app.zawias.ui.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Rysuje każdy ekran z przykładowymi danymi do pliku PNG. Bez -Pzrzuty=… nic nie robi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "pl-w360dp-h780dp-xhdpi")
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getProperty("zrzuty")

    private fun at(daysAgo: Long, hour: Int, min: Int = 0) =
        LocalDate.now().minusDays(daysAgo).atTime(hour, min).atZone(ZoneId.systemDefault()).toEpochSecond()

    private val sea = Game("g1", "Szmaragdowe Morze", 4380)
    private val fort = Game("g2", "Ostatnia Forteca", 1500)
    private val night = Game("g3", "Nocny Pociąg 3D", 420)
    private fun played(id: String, start: Long, vararg g: Game, kind: String = KIND_3DS, note: String = "") =
        Session(id, "d", kind, start, start + g.sumOf { it.seconds } + 300, true, g.toList(), note = note)

    private val db = Db(
        sessions = listOf(
            played("1", at(1, 19, 5), sea, fort, night, note = "Mam klucz do latarni, wrócić na południową plażę."),
            played("2", at(2, 20, 30), Game("g4", "Kroniki Północy: Edycja Kompletna", 7200), kind = KIND_PC),
            played("3", at(4, 18), Game("g2", "Ostatnia Forteca", 2700)),
            Session("4", "d", KIND_3DS, at(9, 21), at(9, 21) + 3100),
        ),
        devices = listOf(Device("d", KIND_3DS, "New 3DS", "t", 1, "192.168.0.7"), Device("p", KIND_PC, "Komputer w salonie", "t", 1)),
        prefs = Prefs(onboarded = true),
        days = mapOf(LocalDate.now().toString() to DayStat(3, 1, 400)),
    )

    @Before fun icons() {
        assumeTrue(out != null)
        Hub.open(RuntimeEnvironment.getApplication())
        listOf("g1" to 0xFF1AA6A6, "g2" to 0xFFD9772B, "g3" to 0xFF3B3F8F).forEach { (id, color) ->
            val b = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            Canvas(b).run {
                drawColor(color.toInt())
                drawCircle(32f, 16f, 8f, Paint().apply { this.color = Color.argb(255, 255, 230, 150) })
                drawRect(0f, 32f, 48f, 48f, Paint().apply { this.color = Color.argb(90, 0, 0, 0) })
            }
            Hub.saveIcon(Icon(id, "image", ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()))
        }
    }

    private fun shot(name: String, ms: Long = 1500, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { Box(Modifier.fillMaxSize().background(Back)) { content() } }
        repeat(6) { rule.mainClock.advanceTimeBy(ms / 6); Thread.sleep(30) }
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun gate(g: Gate, d: Db = db, ms: Long = 1500, name: String = "bramka-${g.name.lowercase()}") =
        shot(name, ms) { GateScreen(g, 0, d, {}, {}, {}, {}) }

    private fun home(d: Db, name: String, guard: Boolean = true) { Hub.update { d }; shot(name) { Pages(d, guard) } }

    @Test fun setup() = shot("start") { SetupScreen(Db()) }
    @Test fun homeEmpty() = home(Db(prefs = Prefs(onboarded = true)), "dom-pusty", guard = false)
    @Test fun homeIdle() = home(db, "dom")
    @Test fun wait3ds() = home(db.copy(waiting = Waiting(KIND_3DS, nowSeconds())), "czeka-3ds")
    @Test fun waitPc() { PcLink.state.value = PcState.Silent; home(db.copy(waiting = Waiting(KIND_PC, nowSeconds())), "czeka-pc") }
    @Test fun playing() = home(db.copy(sessions = db.sessions + Session("x", "d", KIND_3DS, nowSeconds() - 2531)), "gra")
    @Test fun done() { Hub.justEnded.value = "1"; home(db, "koniec"); Hub.justEnded.value = null }
    @Test fun journal() = shot("dziennik") { JournalScreen(db) }
    @Test fun journalEmpty() = shot("dziennik-pusty") { JournalScreen(Db()) }
    @Test @Config(qualifiers = "pl-w360dp-h1500dp-xhdpi") fun settings() = shot("ustawienia") { SettingsScreen(db, Health(guard = true, notify = true, battery = true)) }
    @Test @Config(qualifiers = "pl-w360dp-h1700dp-xhdpi") fun settingsTasks() = shot("ustawienia-zgody") { SettingsScreen(db, Health()) }
    @Test fun gateShorts() = gate(Gate.SHORTS)
    @Test fun gateOpening() = gate(Gate.SHORTS, ms = 200, name = "bramka-otwieranie")
    @Test fun gateAsk() = gate(Gate.ASK)
    @Test @Config(qualifiers = "pl-w360dp-h620dp-xhdpi") fun cover() = shot("zaslona") { CoverScreen(db) {} }
    @Test @Config(qualifiers = "pl-w360dp-h620dp-xhdpi") fun coverDark() = dark { shot("zaslona-ciemna") { CoverScreen(db) {} } }
    @Test fun homeDark() = dark { home(db, "dom-ciemny") }
    @Test fun journalDark() = dark { shot("dziennik-ciemny") { JournalScreen(db) } }
    @Test fun gateDark() = dark { gate(Gate.SHORTS, name = "bramka-ciemna") }
    @Test @Config(qualifiers = "pl-w360dp-h1500dp-xhdpi") fun settingsDark() = dark { shot("ustawienia-ciemne") { SettingsScreen(db, Health(guard = true, notify = true, battery = true)) } }
    private fun dark(draw: () -> Unit) { Night.on = true; try { draw() } finally { Night.on = false } }
    @Test @Config(qualifiers = "pl-w320dp-h600dp-xhdpi") fun gateSmall() = gate(Gate.ASK, name = "bramka-maly-ekran")
    @Test @Config(qualifiers = "pl-w320dp-h600dp-xhdpi") fun homeSmall() = home(db, "dom-maly-ekran")
}
