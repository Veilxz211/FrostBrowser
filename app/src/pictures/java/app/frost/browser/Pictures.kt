package app.frost.browser

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.chrisbanes.haze.HazeState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.ui.*
import app.frost.browser.engine.*
import app.frost.browser.util.Backdrop
import app.frost.browser.util.BarSize
import app.frost.browser.util.Favorite
import app.frost.browser.util.I18n
import app.frost.browser.util.Language
import app.frost.browser.util.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the screens of the app into the folder given as -Ppictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "pl-w411dp-h891dp-xxhdpi")
class Pictures {
    @get:Rule val rule = createComposeRule()

    /** The app without its start, which needs the engine. */
    private val app by lazy {
        BrowserApp().also {
            ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }.invoke(it, ApplicationProvider.getApplicationContext())
            I18n.language = Language.Polish
        }
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val out = File(System.getProperty("pictures")!!).apply { mkdirs() }
        File(out, "$name.png").outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun show(dark: Boolean, content: @Composable () -> Unit) {
        app.prefs.theme = if (dark) ThemeMode.Dark else ThemeMode.Light
        rule.setContent {
            val p = rememberPalette(app.prefs)
            CompositionLocalProvider(LocalPalette provides p, LocalHaptics provides app.haptics, LocalSiteIcons provides ::icon) {
                Box(Modifier.fillMaxSize().background(p.base)) { content() }
            }
        }
    }

    private fun settings(dark: Boolean) {
        val n = if (dark) "dark" else "light"
        show(dark) { SettingsSheet(app, {}) }
        shot("set_$n")
        for ((i, room) in listOf("Wygląd", "Ekran główny", "Pasek, gesty i wibracje", "Wyszukiwanie", "Strony", "Karty i pobieranie", "Komputer", "Streszczenia", "O Froście").withIndex()) {
            rule.onNodeWithText(room).performScrollTo()
            if (i == 8) shot("set_${n}_foot")
            rule.onNodeWithText(room).performClick()
            shot("set_${n}_$i")
            rule.onNodeWithContentDescription("Wstecz").performClick()
        }
    }

    /** The controls answer the finger: a tap, a drag along the line, and a scroll that must not change anything. */
    @Test fun controls() {
        show(true) { SettingsSheet(app, {}) }
        fun go(room: String) { rule.onNodeWithText(room).performScrollTo().performClick(); rule.waitForIdle() }
        val before = app.prefs.pullToClose
        go("Pasek, gesty i wibracje")
        rule.onNodeWithText("Pociągnij w dół, aby odświeżyć").performClick(); rule.waitForIdle()
        check(app.prefs.pullToClose != before) { "switch" }
        rule.onNodeWithText("Duży").performClick(); rule.waitForIdle()
        check(app.prefs.barSize == BarSize.Large) { "segments" }
        val y = rule.onNodeWithText("Krycie paska", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom + 75f
        val w = rule.onRoot().fetchSemanticsNode().size.width.toFloat()
        rule.onRoot().performTouchInput { click(Offset(w * 0.12f, y)) }; rule.waitForIdle()
        check(app.prefs.barFill <= 15) { "tap on the slider: ${app.prefs.barFill}" }
        rule.onRoot().performTouchInput { swipe(Offset(w * 0.15f, y), Offset(w * 0.95f, y), 300) }; rule.waitForIdle()
        check(app.prefs.barFill == 100) { "drag of the slider: ${app.prefs.barFill}" }
        rule.onRoot().performTouchInput { swipe(Offset(w * 0.5f, y), Offset(w * 0.5f, y - 300f), 300) }; rule.waitForIdle()
        check(app.prefs.barFill == 100) { "scrolling over the slider: ${app.prefs.barFill}" }
        shot("set_moved")
        rule.onNodeWithContentDescription("Wstecz").performClick()
        go("Karty i pobieranie"); rule.onNodeWithContentDescription("Wstecz").performClick()
    }

    /** Rooms that ask the engine or the store of passwords; what those would answer is missing here. */
    @Test fun engineRooms() {
        show(true) { SettingsSheet(app, {}) }
        for ((i, room) in listOf("Prywatność i bezpieczeństwo", "Reklamy, okna i ciasteczka").withIndex()) {
            rule.onNodeWithText(room).performScrollTo().performClick()
            shot("set_engine_$i")
            rule.onNodeWithContentDescription("Wstecz").performClick()
        }
    }

    @Test fun settingsDark() = settings(true)
    @Test fun settingsLight() = settings(false)

    /** Drawn stand-ins for site icons: a full square, dark ink on nothing, a coloured mark; the rest have none. */
    private val icons = HashMap<String, androidx.compose.ui.graphics.ImageBitmap?>()
    private fun icon(url: String?): androidx.compose.ui.graphics.ImageBitmap? = icons.getOrPut(url.orEmpty()) {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        when {
            "youtube" in url.orEmpty() -> { ink.color = 0xFFFF0033.toInt(); c.drawRoundRect(4f, 20f, 92f, 76f, 18f, 18f, ink); ink.color = -1; c.drawPath(android.graphics.Path().apply { moveTo(40f, 34f); lineTo(64f, 48f); lineTo(40f, 62f); close() }, ink) }
            "github" in url.orEmpty() -> { ink.color = 0xFF1F2328.toInt(); c.drawCircle(48f, 48f, 44f, ink) }
            "allegro" in url.orEmpty() -> { c.drawColor(0xFFFF5A00.toInt()); ink.color = -1; c.drawCircle(48f, 48f, 20f, ink) }
            else -> return@getOrPut null
        }
        b.asImageBitmap()
    }

    private val sites = listOf(
        "https://youtube.com/watch" to "Lodowce Islandii z lotu ptaka", "https://github.com/x" to "Nowe wydanie biblioteki", "https://allegro.pl/a" to "Lampka biurkowa LED",
        "https://pl.wikipedia.org/wiki/Szron" to "Szron – Wikipedia, wolna encyklopedia", "https://yr.no/a" to "Pogoda długoterminowa", "https://kwestiasmaku.com/a" to "Zupa krem z dyni", "https://meteo.pl" to "Mapy",
    )

    private fun rest(dark: Boolean) {
        val n = if (dark) "dark" else "light"
        var scene by mutableStateOf<(@Composable () -> Unit)?>(null)
        show(dark) { androidx.compose.runtime.key(scene) { scene?.invoke() } }
        fun draw(name: String, content: @Composable () -> Unit) { scene = content; shot("${name}_$n") }
        val hour = 3_600_000L; val now = System.currentTimeMillis()
        val found = sites.mapIndexed { i, (u, t) -> Found(u, t, now - i * 9 * hour, "$i") }
        val favs = sites.map { (u, t) -> Favorite(u, t.substringBefore(' ')) }
        val haze = HazeState()
        draw("lib_history") { LibraryView(listOf(0, 1, 2), 2, {}, "PC", found, found, found, {}, {}) {} }
        draw("lib_marks") { LibraryView(listOf(1, 2), 1, {}, "PC", found, found, found, {}, {}) {} }
        draw("lib_empty") { LibraryView(listOf(0, 1, 2), 0, {}, "PC", emptyList(), found, found, {}, {}) {} }
        app.downloads.items.clear()
        draw("down_empty") { DownloadsSheet(app.downloads) {} }
        app.downloads.items += listOf(
            DownloadItem("1", "raport-roczny.pdf", "https://example.com/a", "application/pdf", now - 1000, 12_400_000).apply { done = 7_100_000; speed = 2_300_000 },
            DownloadItem("2", "wakacje.jpg", "https://example.com/b", "image/jpeg", now - 2 * hour, 3_400_000, state = DownloadState.Done),
            DownloadItem("3", "film.mp4", "https://example.com/c", "video/mp4", now - 30 * hour, 0, state = DownloadState.Failed),
            DownloadItem("4", "podcast-odcinek-12.mp3", "https://example.com/c", "audio/mpeg", now - 50 * hour, 48_000_000, state = DownloadState.Done),
        )
        draw("down") { DownloadsSheet(app.downloads) {} }
        draw("start") { StartScreen(favorites = favs, frequent = favs.take(4).reversed(), settled = true) }
        draw("start_plain") { StartScreen(settled = true, backdrop = Backdrop.Plain) }
        draw("start_private") { StartScreen(private = true, settled = true) }
        val tab = Tab("t", "https://pl.wikipedia.org/wiki/Szron", "Szron – Wikipedia, wolna encyklopedia", now)
        draw("page") { PageMenuCard(tab, true, false, true, PageMenuActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})) {} }
        draw("press") { LongPressCard(PressedElement("https://pl.wikipedia.org/wiki/Lód", null, null, "Lód"), androidx.compose.ui.geometry.Offset(500f, 900f), { _, _, _ -> }, {}) {} }
        draw("ask") { SiteAskCard(SiteAsk("t", "meet.example.com", SiteAsk.Kind.Camera) {}) {} }
        draw("sum") { SummarySheet(SummaryState.Streaming("**Szron** to osad lodu powstający z pary wodnej.\n\n- tworzy się w bezwietrzne noce\n- ma postać drobnych kryształków", true), tab.title, {}) {} }
        draw("archive") { ArchiveSheet(sites.map { (u, t) -> ArchivedTab(u, t, now) }, {}) {} }
        val acts = listOf(QuickAction(Icons.Rounded.Tune, "Narzędzia") {}, QuickAction(Icons.Rounded.ContentCopy, "Kopiuj") {}, QuickAction(Icons.Rounded.Share, "Udostępnij") {}, QuickAction(Icons.Rounded.AutoAwesome, "Streść", highlight = true) {}, QuickAction(Icons.Rounded.ControlPointDuplicate, "Powiel kartę") {})
        draw("search_page") { SearchOverlay("https://pl.wikipedia.org", haze, false, { emptyList() }, onSubmit = { _, _ -> }, onDismiss = {}, actions = acts) }
        draw("search_found") { SearchOverlay("szron.pl", haze, false, { found.map { it.url to it.title }.take(3) }, { _, _ -> listOf("a" to "Szron – Wikipedia") }, onSubmit = { _, _ -> }, onDismiss = {}) }
        draw("undo") { Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) { ActionChip("Zamknięto kartę", "Cofnij") {} } }
    }

    @Test fun restDark() = rest(true)
    @Test fun restLight() = rest(false)
}
