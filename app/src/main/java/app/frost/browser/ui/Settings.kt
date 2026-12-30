package app.frost.browser.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.BrowserApp
import app.frost.browser.BuildConfig
import app.frost.browser.ai.AiProvider
import app.frost.browser.engine.AdBlock
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Accent
import app.frost.browser.util.Backdrop
import app.frost.browser.util.BackdropPhoto
import app.frost.browser.util.BarSize
import app.frost.browser.util.GlassLevel
import app.frost.browser.util.HapticStrength
import app.frost.browser.util.Language
import app.frost.browser.util.SearchEngine
import app.frost.browser.util.SecureDns
import app.frost.browser.util.TextSize
import app.frost.browser.util.ThemeMode
import app.frost.browser.util.Tracking
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.mozilla.geckoview.StorageController

/** The rooms of the settings; the first screen lists them. */
private enum class Room(val title: String, val icon: ImageVector) {
    Computer("Komputer", Icons.Outlined.Computer),
    Look("Wygląd", Icons.Outlined.Palette),
    Start("Ekran główny", Icons.Outlined.Home),
    Bar("Pasek, gesty i wibracje", Icons.Outlined.Swipe),
    Search("Wyszukiwanie", Icons.Outlined.Search),
    Pages("Strony", Icons.Outlined.Language),
    Tabs("Karty i pobieranie", Icons.Outlined.Tab),
    Blocking("Reklamy, okna i ciasteczka", Icons.Outlined.GppGood),
    Privacy("Prywatność i bezpieczeństwo", Icons.Outlined.Shield),
    Ai("Streszczenia", Icons.Outlined.AutoAwesome),
    About("O Froście", Icons.Outlined.Info),
}

/** What the settings' own search looks through: the name of each switch and where it is. */
private val index: List<Pair<String, Room>> = listOf(
    Room.Computer to listOf("Połącz z komputerem", "Wyślij schowek", "Rozłącz komputer"),
    Room.Look to listOf("Motyw", "Ciemne strony", "Rozmycie", "Kolor", "Ogranicz animacje"),
    Room.Start to listOf("Tło", "Powitanie", "Polubione na ekranie głównym", "Często odwiedzane"),
    Room.Bar to listOf("Rozmiar paska", "Krycie paska", "Chowaj pasek przy przewijaniu", "Przesuń pasek, aby zmienić kartę", "Pociągnij w dół, aby odświeżyć", "Ściśnij, aby streścić", "Wibracje"),
    Room.Search to listOf("Wyszukiwarka", "Podpowiedzi wyszukiwania", "Podpowiedzi z historii", "Skróty wyszukiwania"),
    Room.Pages to listOf("Język", "Rozmiar tekstu", "Zawsze pozwalaj powiększać", "Wersja na komputer domyślnie", "Otwieraj linki w aplikacjach", "Blokuj autoodtwarzanie z dźwiękiem", "Graj w tle", "JavaScript"),
    Room.Tabs to listOf("Archiwizuj nieużywane karty po", "Otwieraj plik po pobraniu"),
    Room.Blocking to listOf("Blokuj reklamy", "Blokuj wyskakujące okna i przekierowania", "Odrzucaj ciasteczka za mnie"),
    Room.Privacy to listOf("Ochrona przed śledzeniem", "Czyść linki ze śledzenia", "Tylko HTTPS", "Nie sprzedawaj moich danych", "Zablokuj karty prywatne", "Ukryj karty prywatne", "Szyfrowany DNS", "Zapisuj historię", "Hasła", "Wyczyść historię", "Wyczyść ciasteczka i dane stron"),
    Room.Ai to listOf("Model AI", "Klucz API"),
    Room.About to listOf("Polityka prywatności", "Licencje open source", "Pokaż samouczek"),
).flatMap { (room, names) -> names.map { it to room } }

@Composable
fun SettingsSheet(app: BrowserApp, onDismiss: () -> Unit, onShowTour: () -> Unit = {}) {
    val p = palette()
    val haptics = LocalHaptics.current
    var room by remember { mutableStateOf<Room?>(null) }
    var query by remember { mutableStateOf("") }
    BackHandler(enabled = room != null || query.isNotEmpty()) { haptics.fall(); if (room != null) room = null else query = "" }

    Box(
        Modifier
            .fillMaxSize()
            .background(p.base)
            .combinedClickableNoRipple { },
    ) {
        AnimatedContent(
            room,
            transitionSpec = {
                // deeper goes left, back goes right
                val way = if (targetState != null) 1 else -1
                (slideInHorizontally(Motion.glide(p)) { it / 4 * way } + fadeIn(Motion.snappy(p))) togetherWith
                    (slideOutHorizontally(Motion.glide(p)) { -it / 4 * way } + fadeOut(Motion.snappy(p)))
            },
            label = "room",
        ) { r ->
            Column(
                Modifier
                    .fillMaxSize()
                    .fadeUnderClock()
                    .verticalScroll(rememberScrollState())
                    .statusBarsPadding()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(if (r == null) 14.dp else 20.dp),
            ) {
                SheetHead(tr(r?.title ?: "Ustawienia"), large = r == null, onBack = if (r == null) null else ({ haptics.fall(); room = null })) { haptics.fall(); onDismiss() }
                when (r) {
                    null -> Hall(app, query, onQuery = { query = it }) { haptics.tap(); room = it }
                    Room.Computer -> ComputerRoom(app)
                    Room.Look -> LookRoom(app)
                    Room.Start -> StartRoom(app)
                    Room.Bar -> BarRoom(app)
                    Room.Search -> SearchRoom(app)
                    Room.Pages -> PagesRoom(app)
                    Room.Tabs -> TabsRoom(app)
                    Room.Blocking -> BlockingRoom(app, onDismiss)
                    Room.Privacy -> PrivacyRoom(app)
                    Room.Ai -> AiRoom(app)
                    Room.About -> AboutCard(onShowTour)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ the first screen

@Composable
private fun Hall(app: BrowserApp, query: String, onQuery: (String) -> Unit, onOpen: (Room) -> Unit) {
    val p = palette()
    val prefs = app.prefs

    Finder(query, tr("Szukaj w ustawieniach"), onQuery)

    if (query.isNotBlank()) {
        val hits = index.filter { (name, room) -> (tr(name).contains(query.trim(), true) || tr(room.title).contains(query.trim(), true)) }
        if (hits.isEmpty()) Text(tr("Nic nie pasuje"), color = p.secondary, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 60.dp))
        else Group { hits.forEach { (name, room) -> Way(tr(name), icon = room.icon, detail = tr(room.title)) { onOpen(room) } } }
        return
    }

    DefaultBrowserRow()

    // the switches people reach for most
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickSwitch(Icons.Outlined.GppGood, tr("Blokuj reklamy"), prefs.blockAds, Modifier.weight(1f)) { prefs.blockAds = it; app.adBlock.apply() }
            QuickSwitch(Icons.Outlined.DarkMode, tr("Ciemne strony"), prefs.darkPages, Modifier.weight(1f)) { prefs.darkPages = it; app.applyEngineSettings(); app.pages.refreshLooks() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickSwitch(Icons.Outlined.Cookie, tr("Odrzucaj ciasteczka"), prefs.refuseCookies, Modifier.weight(1f)) { prefs.refuseCookies = it; app.pages.refreshLooks() }
            QuickSwitch(Icons.Outlined.Https, tr("Tylko HTTPS"), prefs.httpsOnly, Modifier.weight(1f)) { prefs.httpsOnly = it; app.applyEngineSettings() }
        }
    }

    Group {
        val c = app.computer
        Line(c.peer?.name ?: tr(Room.Computer.title), if (c.peer == null) tr("Połącz z Frostem na Windows") else computerState(c), Room.Computer.icon, onClick = { onOpen(Room.Computer) }) {
            if (c.up) { Box(Modifier.size(8.dp).clip(CircleShape).background(UP)); Spacer(Modifier.width(10.dp)) }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(19.dp), tint = p.secondary.copy(alpha = 0.55f))
        }
    }

    fun line(r: Room): String = when (r) {
        Room.Look -> tr(prefs.theme.label)
        Room.Start -> tr(prefs.backdrop.label)
        Room.Bar -> tr(prefs.barSize.label)
        Room.Search -> prefs.searchEngine.label
        Room.Pages -> prefs.language.label
        Room.Tabs -> ""
        Room.Blocking -> if (prefs.blockAds) tr("Włączone") else tr("Wyłączone")
        Room.Privacy -> tr(prefs.tracking.label)
        Room.Ai -> tr(prefs.aiProvider.label)
        else -> BuildConfig.VERSION_NAME
    }
    listOf(
        listOf(Room.Look, Room.Start, Room.Bar), listOf(Room.Search, Room.Pages, Room.Tabs), listOf(Room.Blocking, Room.Privacy), listOf(Room.Ai, Room.About),
    ).forEach { group -> Group { group.forEach { r -> Way(tr(r.title), line(r), r.icon) { onOpen(r) } } } }

    Column(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FrostMark(40.dp)
        Spacer(Modifier.height(12.dp))
        if (prefs.trackersStopped > 0) Text(
            tr("Zatrzymane elementy śledzące: %s", java.text.NumberFormat.getIntegerInstance().format(prefs.trackersStopped)),
            color = p.content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        )
        Text(tr("Frost %s · silnik Gecko (GeckoView 161)", BuildConfig.VERSION_NAME), color = p.secondary, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun DefaultBrowserRow() {
    val haptics = LocalHaptics.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // RoleManager exists from Android 10; below that, compare with the system's default browser
    fun checkDefault(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 29)
            context.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER) == true
        else context.packageManager.resolveActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName == context.packageName
    var isDefault by remember { mutableStateOf(checkDefault()) }
    // re-check when coming back from the system dialog / settings
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME)
                isDefault = checkDefault()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    if (!isDefault) Group {
        Line(tr("Domyślna przeglądarka"), tr("Linki z innych aplikacji otwierają się w innej przeglądarce."), Icons.Outlined.OpenInBrowser) { SmallButton(tr("Ustaw")) {
            haptics.tap()
            val activity = context as? android.app.Activity
            val ask = if (android.os.Build.VERSION.SDK_INT >= 29)
                context.getSystemService(android.app.role.RoleManager::class.java)
                    ?.takeIf { it.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER) }
                    ?.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER)
            else null
            val ok = ask != null && activity != null && runCatching { activity.startActivityForResult(ask, 7) }.isSuccess
            // some systems (and OEM skins) only offer it in their own settings screen
            if (!ok) runCatching {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        } }
    }
}

// ------------------------------------------------------------------ rooms

@Composable
private fun LookRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    Group {
        Pick(tr("Motyw"), ThemeMode.entries, prefs.theme, { tr(it.label) }) { prefs.theme = it; haptics.tick(); app.applyEngineSettings() }
        Plain {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Kolor"), color = palette().content, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(tr(prefs.accent.label), color = palette().secondary, fontSize = 14.sp)
            }
            AccentPicker(prefs.accent) { prefs.accent = it; haptics.confirm() }
        }
    }
    Group {
        Toggle(tr("Ciemne strony"), tr("Jasne strony też będą ciemne. Pojedynczą stronę przełączysz w narzędziach strony."), prefs.darkPages) { prefs.darkPages = it; app.applyEngineSettings(); app.pages.refreshLooks() }
    }
    Group {
        Pick(tr("Rozmycie"), GlassLevel.entries, prefs.glass, { tr(it.label) }) { prefs.glass = it; haptics.tick() }
        Toggle(tr("Ogranicz animacje"), tr("Bez sprężynowania i przejść"), prefs.reduceMotion) { prefs.reduceMotion = it }
    }
}

@Composable
private fun StartRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            if (BackdropPhoto.save(context, uri)) { prefs.backdropPhoto++; prefs.backdrop = Backdrop.Photo; haptics.confirm() } else haptics.error()
        }
    }
    fun pick() { runCatching { picker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { haptics.error() } }
    Group(note = tr("Zdjęcie zostaje w telefonie.").takeIf { prefs.backdrop == Backdrop.Photo }) {
        Pick(tr("Tło"), Backdrop.entries, prefs.backdrop, { tr(it.label) }) {
            haptics.tick()
            if (it == Backdrop.Photo && prefs.backdropPhoto == 0) pick() else prefs.backdrop = it
        }
        if (prefs.backdrop == Backdrop.Photo) Way(tr("Wybierz inne zdjęcie")) { haptics.tap(); pick() }
    }
    Group {
        Toggle(tr("Powitanie"), tr("Zmieniający się tekst pod logo"), prefs.showGreeting) { prefs.showGreeting = it }
        Toggle(tr("Polubione na ekranie głównym"), tr("Dodasz je, przytrzymując + na stronie · zapisanych: %d", app.favorites.items.size), prefs.showFavorites) { prefs.showFavorites = it }
        Toggle(tr("Często odwiedzane"), tr("Strony z Twojej historii, do których wracasz"), prefs.showFrequent) { prefs.showFrequent = it }
    }
}

@Composable
private fun BarRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    Group {
        Pick(tr("Rozmiar paska"), BarSize.entries, prefs.barSize, { tr(it.label) }) { prefs.barSize = it; haptics.tick() }
        Slide(tr("Krycie paska"), prefs.barFill, 10..100, 5, { "$it%" }) { prefs.barFill = it }
    }
    Group(tr("Gesty")) {
        Toggle(tr("Chowaj pasek przy przewijaniu"), tr("Pasek wpływa w przycisk +"), prefs.collapseBarOnScroll) { prefs.collapseBarOnScroll = it }
        Toggle(tr("Przesuń pasek, aby zmienić kartę"), tr("W bok: poprzednia/następna, w górę: karty"), prefs.swipeBarForTabs) { prefs.swipeBarForTabs = it }
        Toggle(tr("Pociągnij w dół, aby odświeżyć"), tr("Na górze strony"), prefs.pullToClose) { prefs.pullToClose = it }
        Toggle(tr("Ściśnij, aby streścić"), tr("Dwa palce do siebie"), prefs.pinchToSummarize) { prefs.pinchToSummarize = it }
    }
    Group {
        Toggle(tr("Wibracje"), tr("Przy gestach i przyciskach"), prefs.hapticsEnabled) { prefs.hapticsEnabled = it }
        if (prefs.hapticsEnabled) Pick(null, HapticStrength.entries, prefs.hapticStrength, { tr(it.label) }) { prefs.hapticStrength = it; haptics.confirm() }
    }
}

@Composable
private fun SearchRoom(app: BrowserApp) {
    val prefs = app.prefs
    val p = palette()
    val haptics = LocalHaptics.current
    Group { Pieces(tr("Wyszukiwarka"), SearchEngine.entries, prefs.searchEngine, { it.label }) { prefs.searchEngine = it; haptics.tick(); app.applyEngineSettings() } }
    Group {
        Toggle(tr("Podpowiedzi wyszukiwania"), tr("Wysyła wpisywany tekst do wybranej wyszukiwarki, nigdy w trybie prywatnym"), prefs.searchSuggestions) { prefs.searchSuggestions = it }
        Toggle(tr("Podpowiedzi z historii"), tr("Strony, które już odwiedziłeś"), prefs.historySuggestions) { prefs.historySuggestions = it }
    }
    Group(tr("Skróty wyszukiwania"), tr("Zacznij od wykrzyknika, żeby od razu szukać w danym miejscu. Pasek policzy też działania, np. 12*4.")) {
        Urls.shortcuts.forEach { (key, place) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = ROW_SIDE, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(place.first, color = p.content, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text("!$key", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(p.chip).padding(horizontal = 9.dp, vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun PagesRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    fun changed() { haptics.tick(); app.applyEngineSettings() }
    Group(note = tr("W tym języku jest menu Frosta i streszczenia AI, a strony dostają go jako preferowany.")) {
        Pieces(tr("Język"), Language.entries, prefs.language, { it.label }) { prefs.language = it; changed() }
    }
    Group {
        Pick(tr("Rozmiar tekstu"), TextSize.entries, prefs.textSize, { it.label }) { prefs.textSize = it; changed() }
        Toggle(tr("Zawsze pozwalaj powiększać"), tr("Także na stronach, które to blokują"), prefs.forceZoom) { prefs.forceZoom = it; changed() }
        Toggle(tr("Wersja na komputer domyślnie"), tr("Nowe karty otwierają strony w wersji desktopowej"), prefs.desktopByDefault) { prefs.desktopByDefault = it }
    }
    Group {
        Toggle(tr("Blokuj autoodtwarzanie z dźwiękiem"), tr("Filmy z dźwiękiem ruszą dopiero po stuknięciu"), prefs.blockAutoplay) { prefs.blockAutoplay = it }
        Toggle(tr("Graj w tle"), tr("Muzyka i filmy ze stron nie milkną po wyjściu z Frosta"), prefs.backgroundPlay) { prefs.backgroundPlay = it }
    }
    Group {
        Toggle(tr("Otwieraj linki w aplikacjach"), tr("Np. YouTube czy Spotify, jeśli są zainstalowane"), prefs.openLinksInApps) { prefs.openLinksInApps = it }
        Toggle(tr("JavaScript"), tr("Wyłączenie psuje wiele stron, ale bywa szybsze"), prefs.javaScript) { prefs.javaScript = it; changed() }
    }
}

@Composable
private fun TabsRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    Group {
        Pick(tr("Archiwizuj nieużywane karty po"), listOf(12, 24, 168, 0), prefs.archiveAfterHours, {
            when (it) { 12 -> tr("12 h"); 24 -> tr("1 dzień"); 168 -> tr("7 dni"); else -> tr("Nigdy") }
        }) { prefs.archiveAfterHours = it; haptics.tick() }
    }
    Group {
        Toggle(tr("Otwieraj plik po pobraniu"), tr("Pliki trafiają do folderu Pobrane"), prefs.openAfterDownload) { prefs.openAfterDownload = it }
        if (app.downloads.items.isNotEmpty()) Twice(tr("Wyczyść listę pobranych")) { app.downloads.clear() }
    }
}

@Composable
private fun BlockingRoom(app: BrowserApp, onDismiss: () -> Unit) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    LaunchedEffect(Unit) { app.adBlock.retry() }
    Group {
        val status = when (app.adBlock.status) {
            AdBlock.Status.Active -> tr("uBlock Origin działa")
            AdBlock.Status.Installing -> tr("Pobieram uBlock Origin…")
            AdBlock.Status.Failed -> tr("Nie udało się pobrać uBlock Origin, spróbuję ponownie")
            AdBlock.Status.Off -> tr("Wyłączone")
        }
        Toggle(tr("Blokuj reklamy"), status, prefs.blockAds) { prefs.blockAds = it; app.adBlock.apply() }
        val options = app.adBlock.optionsUrl
        if (prefs.blockAds && options != null && app.adBlock.status == AdBlock.Status.Active) Way(tr("Filtry i wyjątki uBlock Origin")) { haptics.tap(); app.tabs.open(options); onDismiss() }
    }
    Group {
        Toggle(tr("Odrzucaj ciasteczka za mnie"), tr("Naciska „odrzuć” w popularnych okienkach ze zgodą, gdy taki przycisk jest"), prefs.refuseCookies) { prefs.refuseCookies = it; app.pages.refreshLooks() }
        Toggle(tr("Blokuj wyskakujące okna i przekierowania"), tr("Okna i linki, które naprawdę stukniesz, otwierają się normalnie"), prefs.blockPopups) { prefs.blockPopups = it }
    }
    val sites = prefs.popupSites
    if (sites.isNotEmpty()) Group(tr("Strony, które mogą otwierać okna")) {
        sites.forEach { site -> Line(site) { SmallButton(tr("Usuń")) { haptics.dismiss(); prefs.allowPopups(site, false) } } }
    }
}

// ------------------------------------------------------------------ Frost on the computer

private fun computerState(c: app.frost.browser.sync.Computer): String = when {
    c.up -> tr("Połączony")
    c.seen == 0L -> tr("Czekam na komputer")
    else -> tr("Ostatnio: %s", android.text.format.DateUtils.getRelativeTimeSpanString(c.seen, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS))
}

@Composable
private fun ComputerRoom(app: BrowserApp) {
    val c = app.computer
    val p = palette()
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // nobody may find the phone once this screen is gone
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { c.wait(false) } }
    LaunchedEffect(c.peer) { if (c.peer != null) haptics.magic() }
    @Composable fun Text2(text: String) = Text(text, color = p.secondary, fontSize = 14.sp, lineHeight = 20.sp)

    val code = c.code
    val peer = c.peer
    if (peer == null) {
        Group {
            if (code != null) Column(Modifier.fillMaxWidth().padding(horizontal = ROW_SIDE, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(code.first, color = p.content, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text2(tr("Czy komputer pokazuje te same cyfry?"))
                Text(code.second.take(3) + " " + code.second.drop(3), color = p.content, fontSize = 46.sp, lineHeight = 60.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 14.dp))
                if (code.third) Text(tr("Potwierdź jeszcze na komputerze"), color = p.accentInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                else {
                    PrimaryButton(tr("Tak, te same")) { haptics.confirm(); c.answer(true) }
                    Spacer(Modifier.height(8.dp))
                    SoftButton(tr("Nie")) { haptics.dismiss(); c.answer(false) }
                }
            } else Column(Modifier.fillMaxWidth().padding(horizontal = ROW_SIDE, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(p.accentInk.copy(alpha = if (p.dark) 0.16f else 0.10f)), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Computer, null, Modifier.size(30.dp), tint = p.accentInk) }
                Spacer(Modifier.height(16.dp))
                Text(tr("Połącz z komputerem"), color = p.content, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(tr("Karty, historia, polubione i schowek po obu stronach. Bez konta, prosto przez Wi-Fi."), color = p.secondary, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                listOf(tr("Połącz telefon i komputer z tą samą siecią Wi-Fi"), tr("Naciśnij tutaj Połącz"), tr("We Froście na komputerze naciśnij Alt+T i wybierz ten telefon")).forEachIndexed { i, t ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(26.dp).clip(CircleShape).background(p.chip), contentAlignment = Alignment.Center) { Text("${i + 1}", color = p.content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                        Spacer(Modifier.width(14.dp))
                        Text(t, color = p.content, fontSize = 15.sp, lineHeight = 20.sp)
                    }
                }
                Spacer(Modifier.height(18.dp))
                if (c.failed) { Text(tr("Nie połączono. Spróbuj jeszcze raz."), color = p.danger, fontSize = 14.sp, modifier = Modifier.padding(bottom = 12.dp)) }
                if (c.waiting) SoftButton(tr("Czekam na komputer…")) { haptics.fall(); c.wait(false) }
                else PrimaryButton(tr("Połącz")) { haptics.tap(); c.wait(true) }
            }
        }
        return
    }

    Group {
        Line(peer.name, computerState(c), Icons.Outlined.Computer) { Box(Modifier.size(9.dp).clip(CircleShape).background(if (c.up) UP else p.secondary.copy(alpha = 0.5f))) }
        Way(tr("Wyślij schowek"), icon = Icons.Outlined.ContentPaste) {
            val ok = c.sendClipboard()
            if (ok == null) haptics.error() else haptics.magic()
            android.widget.Toast.makeText(context, when (ok) { null -> tr("W schowku nie ma tekstu"); true -> tr("Wysłano do: %s", peer.name); false -> tr("Komputer dostanie to, gdy będzie w zasięgu") }, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    Group(note = tr("Urządzenia widzą się w tej samej sieci Wi-Fi, gdy Frost jest na ekranie telefonu. Wszystko idzie prosto między nimi i jest zaszyfrowane.")) {
        Toggle(tr("Otwarte karty"), tr("Prywatne nigdy. Karty z komputera są w Bibliotece."), prefs.shareTabs) { prefs.shareTabs = it; c.changed() }
        Toggle(tr("Historia"), tr("Strony odwiedzone tu i tam trafiają do obu historii"), prefs.shareHistory) { prefs.shareHistory = it; c.changed() }
        Toggle(tr("Polubione"), tr("Dodane lub usunięte na jednym zmienią się też na drugim"), prefs.shareFavorites) { prefs.shareFavorites = it; c.changed() }
    }
    Group { Twice(tr("Rozłącz komputer")) { c.disconnect() } }
}

private val UP = Color(0xFF22B86B)

@Composable
private fun PrivacyRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    fun changed() { haptics.tick(); app.applyEngineSettings() }
    Group {
        Pick(tr("Ochrona przed śledzeniem"), Tracking.entries, prefs.tracking, { tr(it.label) }) { prefs.tracking = it; changed() }
        Toggle(tr("Czyść linki ze śledzenia"), tr("Usuwa z adresów dopiski typu fbclid czy utm, także przy kopiowaniu i udostępnianiu"), prefs.cleanLinks) { prefs.cleanLinks = it; changed() }
        Toggle(tr("Tylko HTTPS"), tr("Ostrzega przed stronami bez szyfrowania"), prefs.httpsOnly) { prefs.httpsOnly = it; changed() }
        Toggle(tr("Nie sprzedawaj moich danych"), tr("Mówi stronom, żeby nie udostępniały ani nie sprzedawały Twoich danych (GPC)"), prefs.globalPrivacyControl) { prefs.globalPrivacyControl = it; changed() }
    }
    Group(tr("Karty prywatne")) {
        Toggle(tr("Zablokuj karty prywatne"), tr("Po powrocie do Frosta poprosi o odcisk palca lub kod telefonu"), prefs.lockPrivate) { on ->
            // the same check is needed to switch it off, or the lock would mean nothing
            app.activity?.confirmOwner(tr("Karty prywatne")) { ok -> if (ok) { prefs.lockPrivate = on; if (!on) app.privateLocked = false } }
        }
        Toggle(tr("Ukryj karty prywatne"), tr("Bez zrzutów ekranu i podglądu w ostatnich aplikacjach"), prefs.hidePrivate) { prefs.hidePrivate = it }
    }
    Group(note = tr("Sieć Wi-Fi ani operator nie zobaczą, o jakie strony pytasz. AdGuard blokuje też część reklam.")) {
        Pieces(tr("Szyfrowany DNS"), SecureDns.entries, prefs.secureDns, { tr(it.label) }) { prefs.secureDns = it; changed() }
    }
    Group {
        var pwCount by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(Unit) { pwCount = app.data.passwordCount() }
        Toggle(tr("Hasła"), tr("Zapisuj i uzupełniaj loginy") + (pwCount?.let { tr(" · zapisanych: %d", it) } ?: ""), prefs.savePasswords) { prefs.savePasswords = it }
        Toggle(tr("Zapisuj historię"), tr("Wyłączone: nic nie trafia do historii ani do synchronizacji"), prefs.recordHistory) { prefs.recordHistory = it }
    }
    Group {
        Twice(tr("Wyczyść historię")) { scope.launch { app.data.clearHistory() } }
        Twice(tr("Wyczyść ciasteczka i dane stron")) {
            app.runtime.storageController.clearData(StorageController.ClearFlags.ALL)
            app.icons.clear()
        }
    }
}

@Composable
private fun AiRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    val provider = prefs.aiProvider
    Group(
        note = when (provider) {
            AiProvider.Claude -> tr("Płatne API Anthropic. Klucz: %s", provider.keyHint)
            AiProvider.Custom -> tr("Adres serwera zgodnego z OpenAI, np. http://192.168.1.10:11434/v1 dla Ollamy. Klucz opcjonalny.")
            else -> tr("Darmowy klucz założysz na %s. Treść strony trafia do tego dostawcy.", provider.keyHint)
        },
    ) {
        Pieces(tr("Model AI"), AiProvider.entries, provider, { if (it.free) tr(it.label) + " · free" else tr(it.label) }) {
            prefs.aiProvider = it
            prefs.aiModel = ""
            haptics.tick()
        }
        Plain {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (provider == AiProvider.Custom) Field(prefs.customBaseUrl, "https://…/v1") { prefs.customBaseUrl = it.trim() }
                key(provider) { Field(prefs.aiKey(provider), tr("Klucz API"), secret = true) { prefs.setAiKey(provider, it) } }
                if (provider != AiProvider.Claude) key(provider, "model") {
                    Field(prefs.aiModel, tr("Model: ") + provider.defaultModel.ifBlank { tr("np. llama3.1") }) { prefs.aiModel = it.trim() }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ building blocks

/** A tile that is a switch: the accent comes to it when it is on. */
@Composable
private fun QuickSwitch(icon: ImageVector, title: String, on: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val t by animateFloatAsState(if (on) 1f else 0f, Motion.snappy(p), label = "tile")
    Column(
        modifier
            .bouncyClick(0.96f) { if (on) haptics.fall() else haptics.confirm(); onChange(!on) }
            .clip(RoundedCornerShape(22.dp))
            .background(p.card)
            .background(p.accent.copy(alpha = (if (p.dark) 0.20f else 0.10f) * t.coerceIn(0f, 1f)))
            .height(88.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp), tint = lerp(p.secondary, p.accentInk, t))
            Spacer(Modifier.weight(1f))
            Text(if (on) tr("Wł.") else tr("Wył."), color = lerp(p.secondary, p.accentInk, t), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(title, color = lerp(p.content.copy(alpha = 0.82f), p.content, t), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AccentPicker(selected: Accent, onSelect: (Accent) -> Unit) {
    val p = palette()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Accent.entries.forEach { a ->
            val t by animateFloatAsState(if (a == selected) 1f else 0f, Motion.snappy(p), label = "accent")
            Box(
                Modifier.size(38.dp).bouncyClick(0.85f) { onSelect(a) }.drawBehind {
                    val r = size.minDimension / 2
                    // the chosen one steps back and a ring closes around it
                    drawCircle(Brush.linearGradient(listOf(Color(a.a), Color(a.b))), r - 5.dp.toPx() * t)
                    if (t > 0.01f) drawCircle(p.content.copy(alpha = t.coerceIn(0f, 1f)), r - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
                },
            )
        }
    }
}

/** Something that can't be taken back: the first tap arms it, a second one within 3 s does it. */
@Composable
private fun Twice(text: String, onConfirm: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    var armed by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(armed, done) { if (armed || done) { delay(3000); armed = false; done = false } }
    val t by animateFloatAsState(if (armed) 1f else 0f, Motion.snappy(p), label = "armed")
    Line(
        when { done -> tr("Gotowe ✓"); armed -> tr("Stuknij jeszcze raz, aby potwierdzić"); else -> text },
        ink = if (done) p.secondary else p.danger, modifier = Modifier.background(p.danger.copy(alpha = 0.14f * t.coerceIn(0f, 1f))),
        onClick = { if (armed) { haptics.dismiss(); onConfirm(); armed = false; done = true } else { haptics.threshold(); armed = true } },
    )
}

/** Rows scroll up behind the clock and melt away there instead of being cut off. */
@Composable
private fun Modifier.fadeUnderClock(): Modifier {
    val top = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    if (top <= 0f) return this
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black, endY = top),
            size = Size(size.width, top),
            blendMode = BlendMode.DstIn,
        )
    }
}
