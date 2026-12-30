package app.frost.browser.ui

import app.frost.browser.util.tr

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Https
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import app.frost.browser.util.Backdrop
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import app.frost.browser.util.BackdropPhoto
import app.frost.browser.util.Urls
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.GppGood
import app.frost.browser.engine.AdBlock
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.BrowserApp
import app.frost.browser.BuildConfig
import app.frost.browser.ai.AiProvider
import androidx.compose.runtime.key
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.sync.AccountState
import app.frost.browser.util.Accent
import app.frost.browser.util.BarSize
import app.frost.browser.util.GlassLevel
import app.frost.browser.util.SecureDns
import app.frost.browser.util.HapticStrength
import app.frost.browser.util.SearchEngine
import app.frost.browser.util.ThemeMode
import app.frost.browser.util.Tracking
import app.frost.browser.util.Language
import app.frost.browser.util.TextSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.concept.sync.SyncEngine
import org.mozilla.geckoview.StorageController

/** The rooms of the settings; the first screen lists them. */
private enum class Room(val title: String, val icon: ImageVector) {
    Account("Konto Firefox", Icons.Rounded.AccountCircle),
    Computer("Komputer", Icons.Rounded.Computer),
    Look("Wygląd", Icons.Rounded.Palette),
    Start("Ekran główny", Icons.Rounded.Home),
    Bar("Pasek, gesty i wibracje", Icons.Rounded.Swipe),
    Search("Wyszukiwanie", Icons.Rounded.Search),
    Pages("Strony", Icons.Rounded.Language),
    Tabs("Karty i pobieranie", Icons.Rounded.Tab),
    Blocking("Reklamy, okna i ciasteczka", Icons.Rounded.GppGood),
    Privacy("Prywatność i bezpieczeństwo", Icons.Rounded.Shield),
    Ai("Streszczenia", Icons.Rounded.AutoAwesome),
    About("O Froście", Icons.Rounded.Info),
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
fun SettingsSheet(app: BrowserApp, onSignIn: () -> Unit, onDismiss: () -> Unit, onShowTour: () -> Unit = {}) {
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
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(start = if (r == null) 6.dp else 0.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (r != null) {
                        FlatButton(Icons.AutoMirrored.Rounded.ArrowBack, tr("Wstecz")) { haptics.fall(); room = null }
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(
                        tr(r?.title ?: "Ustawienia"), color = p.content, fontSize = if (r == null) 32.sp else 23.sp, lineHeight = 30.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    FlatButton(Icons.Rounded.Close, tr("Zamknij")) { haptics.fall(); onDismiss() }
                }
                when (r) {
                    null -> Hall(app, query, onQuery = { query = it }) { haptics.tap(); room = it }
                    Room.Account -> AccountRoom(app, onSignIn)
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
    val haptics = LocalHaptics.current

    Row(
        Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(p.card).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = p.secondary)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(tr("Szukaj w ustawieniach"), color = p.secondary, fontSize = 16.sp)
            BasicTextField(
                query, onQuery, singleLine = true, textStyle = TextStyle(color = p.content, fontSize = 16.sp),
                cursorBrush = SolidColor(p.accent), modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) Icon(Icons.Rounded.Close, tr("Wyczyść"), Modifier.size(20.dp).combinedClickableNoRipple { onQuery("") }, tint = p.secondary)
    }

    if (query.isNotBlank()) {
        val hits = index.filter { (name, room) -> (tr(name).contains(query.trim(), true) || tr(room.title).contains(query.trim(), true)) && (room != Room.Account || app.sync.available) }
        if (hits.isEmpty()) Text(tr("Nic nie pasuje"), color = p.secondary, fontSize = 14.sp, modifier = Modifier.padding(12.dp))
        else Rows(hits) { (name, room) -> RoomRow(room.icon, tr(name), tr(room.title)) { onOpen(room) } }
        return
    }

    DefaultBrowserCard()

    if (app.sync.available) Rows(listOf(Room.Account)) {
        val state = app.sync.account
        RoomRow(
            it.icon, (state as? AccountState.SignedIn)?.let { a -> a.name ?: a.email } ?: tr(it.title),
            when (state) {
                is AccountState.SignedIn -> if (app.sync.syncing) tr("Synchronizuję…") else tr("Połączono z Zen i Firefoksem")
                AccountState.NeedsReauth -> tr("Zaloguj się ponownie")
                else -> tr("Synchronizuj z Zen i Firefoksem")
            },
            strong = true,
        ) { onOpen(it) }
    }

    Rows(listOf(Room.Computer)) {
        val c = app.computer
        RoomRow(it.icon, c.peer?.name ?: tr(it.title), if (c.peer == null) tr("Połącz z Frostem na Windows") else computerState(c), strong = !app.sync.available) { onOpen(it) }
    }

    // the switches people reach for most
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickSwitch(Icons.Rounded.GppGood, tr("Blokuj reklamy"), prefs.blockAds, Modifier.weight(1f)) { prefs.blockAds = it; app.adBlock.apply() }
            QuickSwitch(Icons.Rounded.DarkMode, tr("Ciemne strony"), prefs.darkPages, Modifier.weight(1f)) { prefs.darkPages = it; app.applyEngineSettings(); app.pages.refreshLooks() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickSwitch(Icons.Rounded.Cookie, tr("Odrzucaj ciasteczka"), prefs.refuseCookies, Modifier.weight(1f)) { prefs.refuseCookies = it; app.pages.refreshLooks() }
            QuickSwitch(Icons.Rounded.Https, tr("Tylko HTTPS"), prefs.httpsOnly, Modifier.weight(1f)) { prefs.httpsOnly = it; app.applyEngineSettings() }
        }
    }

    fun line(r: Room): String = when (r) {
        Room.Look -> tr(prefs.theme.label) + " · " + tr(prefs.accent.label)
        Room.Start -> tr(prefs.backdrop.label)
        Room.Bar -> tr(prefs.barSize.label)
        Room.Search -> prefs.searchEngine.label
        Room.Pages -> prefs.language.label + " · " + prefs.textSize.label
        Room.Tabs -> tr("Archiwum, pliki")
        Room.Blocking -> if (prefs.blockAds) tr("uBlock Origin działa").takeIf { app.adBlock.status == AdBlock.Status.Active } ?: tr("Włączone") else tr("Wyłączone")
        Room.Privacy -> tr("Ochrona: %s", tr(prefs.tracking.label))
        Room.Ai -> tr(prefs.aiProvider.label)
        else -> tr("Wersja %s", BuildConfig.VERSION_NAME)
    }
    listOf(
        listOf(Room.Look, Room.Start, Room.Bar), listOf(Room.Search, Room.Pages, Room.Tabs), listOf(Room.Blocking, Room.Privacy), listOf(Room.Ai, Room.About),
    ).forEach { group -> Rows(group) { r -> RoomRow(r.icon, tr(r.title), line(r)) { onOpen(r) } } }

    Column(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FrostMark(44.dp)
        Spacer(Modifier.height(10.dp))
        if (prefs.trackersStopped > 0) Text(
            tr("Zatrzymane elementy śledzące: %s", java.text.NumberFormat.getIntegerInstance().format(prefs.trackersStopped)),
            color = p.content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        )
        Text(tr("Frost %s · silnik Gecko (GeckoView 161)", BuildConfig.VERSION_NAME), color = p.secondary, fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun DefaultBrowserCard() {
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
    if (!isDefault) Card {
        Label(tr("Linki z innych aplikacji otwierają się w innej przeglądarce."))
        Spacer(Modifier.height(6.dp))
        PrimaryButton(tr("Ustaw Frost jako domyślną przeglądarkę")) {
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
        }
    }
}

// ------------------------------------------------------------------ rooms

@Composable
private fun AccountRoom(app: BrowserApp, onSignIn: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val sync = app.sync
    Card {
        AnimatedContent(
            sync.account,
            transitionSpec = { fadeIn(Motion.snappy(p)) togetherWith fadeOut(Motion.snappy(p)) },
            contentKey = { it::class },
            label = "account",
        ) { state ->
            when (state) {
                AccountState.Starting -> Text(tr("Sprawdzam konto…"), color = p.secondary, fontSize = 14.sp)
                AccountState.SignedOut, AccountState.NeedsReauth -> Column {
                    Text(
                        if (state == AccountState.NeedsReauth) tr("Zaloguj się ponownie") else tr("Synchronizuj z Zen i Firefoksem"),
                        color = p.content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (state == AccountState.NeedsReauth) tr("Sesja konta wygasła. Zaloguj się, żeby wznowić synchronizację.")
                        else tr("Historia, zakładki i otwarte karty z komputera, na jednym koncie Mozilla."),
                        color = p.secondary, fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton(tr("Zaloguj się kontem Mozilla")) { haptics.rise(); onSignIn() }
                    sync.lastError?.let { Text(it, color = p.danger, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
                }
                AccountState.SigningIn -> Column {
                    Text(tr("Logowanie w toku"), color = p.content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(tr("Dokończ je w karcie accounts.firefox.com. Wrócę tu sam."), color = p.secondary, fontSize = 13.sp)
                }
                is AccountState.SignedIn -> SignedInCard(app, state)
            }
        }
    }
}

@Composable
private fun LookRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    Card {
        Label(tr("Motyw"))
        Segmented(ThemeMode.entries, prefs.theme, { tr(it.label) }) { prefs.theme = it; haptics.tick(); app.applyEngineSettings() }
        Gap()
        Toggle(tr("Ciemne strony"), tr("Jasne strony też będą ciemne. Pojedynczą stronę przełączysz w narzędziach strony."), prefs.darkPages) { prefs.darkPages = it; app.applyEngineSettings(); app.pages.refreshLooks() }
    }
    Card {
        Label(tr("Kolor"))
        AccentPicker(prefs.accent) { prefs.accent = it; haptics.confirm() }
    }
    Card {
        Label(tr("Rozmycie"))
        Segmented(GlassLevel.entries, prefs.glass, { tr(it.label) }) { prefs.glass = it; haptics.tick() }
        Gap()
        Toggle(tr("Ogranicz animacje"), tr("Bez sprężynowania i przejść"), prefs.reduceMotion) { prefs.reduceMotion = it }
    }
}

@Composable
private fun StartRoom(app: BrowserApp) {
    val prefs = app.prefs
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            if (BackdropPhoto.save(context, uri)) { prefs.backdropPhoto++; prefs.backdrop = Backdrop.Photo; haptics.confirm() } else haptics.error()
        }
    }
    fun pick() { runCatching { picker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { haptics.error() } }
    Card {
        Label(tr("Tło"))
        Segmented(Backdrop.entries, prefs.backdrop, { tr(it.label) }) {
            haptics.tick()
            if (it == Backdrop.Photo && prefs.backdropPhoto == 0) pick() else prefs.backdrop = it
        }
        if (prefs.backdrop == Backdrop.Photo) {
            Gap()
            SoftButton(tr("Wybierz inne zdjęcie")) { haptics.tap(); pick() }
            Text(tr("Zdjęcie zostaje w telefonie."), color = p.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
    Card {
        Toggle(tr("Powitanie"), tr("Zmieniający się tekst pod logo"), prefs.showGreeting) { prefs.showGreeting = it }
        Line()
        Toggle(tr("Polubione na ekranie głównym"), tr("Dodasz je, przytrzymując + na stronie · zapisanych: %d", app.favorites.items.size), prefs.showFavorites) { prefs.showFavorites = it }
        Line()
        Toggle(tr("Często odwiedzane"), tr("Strony z Twojej historii, do których wracasz"), prefs.showFrequent) { prefs.showFrequent = it }
    }
}

@Composable
private fun BarRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    Card {
        Label(tr("Rozmiar paska"))
        Segmented(BarSize.entries, prefs.barSize, { tr(it.label) }) { prefs.barSize = it; haptics.tick() }
        Gap()
        Slide(tr("Krycie paska"), prefs.barFill, 10..100, 5, { "$it%" }) { prefs.barFill = it }
    }
    Card {
        Toggle(tr("Chowaj pasek przy przewijaniu"), tr("Pasek wpływa w przycisk +"), prefs.collapseBarOnScroll) { prefs.collapseBarOnScroll = it }
        Line()
        Toggle(tr("Przesuń pasek, aby zmienić kartę"), tr("W bok: poprzednia/następna, w górę: karty"), prefs.swipeBarForTabs) { prefs.swipeBarForTabs = it }
        Line()
        Toggle(tr("Pociągnij w dół, aby odświeżyć"), tr("Na górze strony"), prefs.pullToClose) { prefs.pullToClose = it }
        Line()
        Toggle(tr("Ściśnij, aby streścić"), tr("Dwa palce do siebie"), prefs.pinchToSummarize) { prefs.pinchToSummarize = it }
    }
    Card {
        Toggle(tr("Wibracje"), tr("Przy gestach i przyciskach"), prefs.hapticsEnabled) { prefs.hapticsEnabled = it }
        if (prefs.hapticsEnabled) {
            Gap()
            Segmented(HapticStrength.entries, prefs.hapticStrength, { tr(it.label) }) { prefs.hapticStrength = it; haptics.confirm() }
        }
    }
}

@Composable
private fun SearchRoom(app: BrowserApp) {
    val prefs = app.prefs
    val p = palette()
    val haptics = LocalHaptics.current
    Card {
        Label(tr("Wyszukiwarka"))
        Chips(SearchEngine.entries, prefs.searchEngine, { it.label }) { prefs.searchEngine = it; haptics.tick(); app.applyEngineSettings() }
    }
    Card {
        Toggle(tr("Podpowiedzi wyszukiwania"), tr("Wysyła wpisywany tekst do wybranej wyszukiwarki, nigdy w trybie prywatnym"), prefs.searchSuggestions) { prefs.searchSuggestions = it }
        Line()
        Toggle(tr("Podpowiedzi z historii"), tr("Strony, które już odwiedziłeś"), prefs.historySuggestions) { prefs.historySuggestions = it }
    }
    Card {
        Label(tr("Skróty wyszukiwania"))
        Text(tr("Zacznij od wykrzyknika, żeby od razu szukać w danym miejscu. Pasek policzy też działania, np. 12*4."), color = p.secondary, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        Urls.shortcuts.forEach { (key, place) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "!$key", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.width(48.dp).clip(RoundedCornerShape(10.dp)).background(p.accent.copy(alpha = 0.12f)).padding(vertical = 4.dp),
                )
                Spacer(Modifier.width(14.dp))
                Text(place.first, color = p.content, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun PagesRoom(app: BrowserApp) {
    val prefs = app.prefs
    val p = palette()
    val haptics = LocalHaptics.current
    fun changed() { haptics.tick(); app.applyEngineSettings() }
    Card {
        Label(tr("Język"))
        Chips(Language.entries, prefs.language, { it.label }) { prefs.language = it; changed() }
        Text(tr("W tym języku jest menu Frosta i streszczenia AI, a strony dostają go jako preferowany."), color = p.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
    }
    Card {
        Label(tr("Rozmiar tekstu"))
        Segmented(TextSize.entries, prefs.textSize, { it.label }) { prefs.textSize = it; changed() }
        Gap()
        Toggle(tr("Zawsze pozwalaj powiększać"), tr("Także na stronach, które to blokują"), prefs.forceZoom) { prefs.forceZoom = it; changed() }
        Line()
        Toggle(tr("Wersja na komputer domyślnie"), tr("Nowe karty otwierają strony w wersji desktopowej"), prefs.desktopByDefault) { prefs.desktopByDefault = it }
    }
    Card {
        Toggle(tr("Blokuj autoodtwarzanie z dźwiękiem"), tr("Filmy z dźwiękiem ruszą dopiero po stuknięciu"), prefs.blockAutoplay) { prefs.blockAutoplay = it }
        Line()
        Toggle(tr("Graj w tle"), tr("Muzyka i filmy ze stron nie milkną po wyjściu z Frosta"), prefs.backgroundPlay) { prefs.backgroundPlay = it }
    }
    Card {
        Toggle(tr("Otwieraj linki w aplikacjach"), tr("Np. YouTube czy Spotify, jeśli są zainstalowane"), prefs.openLinksInApps) { prefs.openLinksInApps = it }
        Line()
        Toggle(tr("JavaScript"), tr("Wyłączenie psuje wiele stron, ale bywa szybsze"), prefs.javaScript) { prefs.javaScript = it; changed() }
    }
}

@Composable
private fun TabsRoom(app: BrowserApp) {
    val prefs = app.prefs
    val haptics = LocalHaptics.current
    Card {
        Label(tr("Archiwizuj nieużywane karty po"))
        Segmented(listOf(12, 24, 168, 0), prefs.archiveAfterHours, {
            when (it) { 12 -> tr("12 h"); 24 -> tr("1 dzień"); 168 -> tr("7 dni"); else -> tr("Nigdy") }
        }) { prefs.archiveAfterHours = it; haptics.tick() }
    }
    Card {
        Toggle(tr("Otwieraj plik po pobraniu"), tr("Pliki trafiają do folderu Pobrane"), prefs.openAfterDownload) { prefs.openAfterDownload = it }
        if (app.downloads.items.isNotEmpty()) {
            Gap()
            ConfirmButton(tr("Wyczyść listę pobranych")) { app.downloads.clear() }
        }
    }
}

@Composable
private fun BlockingRoom(app: BrowserApp, onDismiss: () -> Unit) {
    val prefs = app.prefs
    val p = palette()
    LaunchedEffect(Unit) { app.adBlock.retry() }
    Card {
        val status = when (app.adBlock.status) {
            AdBlock.Status.Active -> tr("uBlock Origin działa")
            AdBlock.Status.Installing -> tr("Pobieram uBlock Origin…")
            AdBlock.Status.Failed -> tr("Nie udało się pobrać uBlock Origin, spróbuję ponownie")
            AdBlock.Status.Off -> tr("Wyłączone")
        }
        Toggle(tr("Blokuj reklamy"), status, prefs.blockAds) { prefs.blockAds = it; app.adBlock.apply() }
        Line()
        Toggle(tr("Odrzucaj ciasteczka za mnie"), tr("Naciska „odrzuć” w popularnych okienkach ze zgodą, gdy taki przycisk jest"), prefs.refuseCookies) { prefs.refuseCookies = it; app.pages.refreshLooks() }
        Line()
        Toggle(tr("Blokuj wyskakujące okna i przekierowania"), tr("Okna i linki, które naprawdę stukniesz, otwierają się normalnie"), prefs.blockPopups) { prefs.blockPopups = it }
        val options = app.adBlock.optionsUrl
        if (prefs.blockAds && options != null && app.adBlock.status == AdBlock.Status.Active) {
            Spacer(Modifier.height(8.dp))
            PrimaryButton(tr("Filtry i wyjątki uBlock Origin")) { app.tabs.open(options); onDismiss() }
        }
        val sites = prefs.popupSites
        if (sites.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Label(tr("Strony, które mogą otwierać okna"))
            sites.forEach { site ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(site, color = p.content, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(
                        tr("Usuń"), color = p.danger, fontSize = 13.sp,
                        modifier = Modifier.bouncyClick { prefs.allowPopups(site, false) }.padding(6.dp),
                    )
                }
            }
        }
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
        Card {
            if (code != null) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(code.first, color = p.content, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text2(tr("Czy komputer pokazuje te same cyfry?"))
                Text(code.second.take(3) + " " + code.second.drop(3), color = p.content, fontSize = 46.sp, lineHeight = 60.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 12.dp))
                if (code.third) Text(tr("Potwierdź jeszcze na komputerze"), color = p.accentInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                else {
                    PrimaryButton(tr("Tak, te same")) { haptics.confirm(); c.answer(true) }
                    Spacer(Modifier.height(8.dp))
                    SoftButton(tr("Nie")) { haptics.dismiss(); c.answer(false) }
                }
            } else {
                Label(tr("Połącz z komputerem"))
                Text2(tr("Karty, historia, polubione i schowek po obu stronach. Bez konta, prosto przez Wi-Fi."))
                Gap()
                listOf(tr("Połącz telefon i komputer z tą samą siecią Wi-Fi"), tr("Naciśnij tutaj Połącz"), tr("We Froście na komputerze naciśnij Alt+T i wybierz ten telefon")).forEachIndexed { i, t ->
                    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(26.dp).clip(CircleShape).background(p.chip), contentAlignment = Alignment.Center) { Text("${i + 1}", color = p.accentInk, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(12.dp))
                        Text(t, color = p.content, fontSize = 15.sp, lineHeight = 20.sp)
                    }
                }
                Gap()
                if (c.failed) { Text(tr("Nie połączono. Spróbuj jeszcze raz."), color = p.danger, fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp)) }
                if (c.waiting) SoftButton(tr("Czekam na komputer…")) { haptics.fall(); c.wait(false) }
                else PrimaryButton(tr("Połącz")) { haptics.tap(); c.wait(true) }
            }
        }
        return
    }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (c.up) Color(0xFF22B86B) else p.secondary.copy(alpha = 0.5f)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(peer.name, color = p.content, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(computerState(c), color = p.secondary, fontSize = 13.sp)
            }
        }
        Gap()
        SoftButton(tr("Wyślij schowek")) {
            val ok = c.sendClipboard()
            if (ok == null) haptics.error() else haptics.magic()
            android.widget.Toast.makeText(context, when (ok) { null -> tr("W schowku nie ma tekstu"); true -> tr("Wysłano do: %s", peer.name); false -> tr("Komputer dostanie to, gdy będzie w zasięgu") }, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    Card {
        Toggle(tr("Otwarte karty"), tr("Prywatne nigdy. Karty z komputera są w Bibliotece."), prefs.shareTabs) { prefs.shareTabs = it; c.changed() }
        Line()
        Toggle(tr("Historia"), tr("Strony odwiedzone tu i tam trafiają do obu historii"), prefs.shareHistory) { prefs.shareHistory = it; c.changed() }
        Line()
        Toggle(tr("Polubione"), tr("Dodane lub usunięte na jednym zmienią się też na drugim"), prefs.shareFavorites) { prefs.shareFavorites = it; c.changed() }
    }
    Text(tr("Urządzenia widzą się w tej samej sieci Wi-Fi, gdy Frost jest na ekranie telefonu. Wszystko idzie prosto między nimi i jest zaszyfrowane."), color = p.secondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 8.dp))
    ConfirmButton(tr("Rozłącz komputer")) { c.disconnect() }
}

@Composable
private fun PrivacyRoom(app: BrowserApp) {
    val prefs = app.prefs
    val sync = app.sync
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    fun changed() { haptics.tick(); app.applyEngineSettings() }
    Card {
        Label(tr("Ochrona przed śledzeniem"))
        Segmented(Tracking.entries, prefs.tracking, { tr(it.label) }) { prefs.tracking = it; changed() }
        Gap()
        Toggle(tr("Czyść linki ze śledzenia"), tr("Usuwa z adresów dopiski typu fbclid czy utm, także przy kopiowaniu i udostępnianiu"), prefs.cleanLinks) { prefs.cleanLinks = it; changed() }
        Line()
        Toggle(tr("Tylko HTTPS"), tr("Ostrzega przed stronami bez szyfrowania"), prefs.httpsOnly) { prefs.httpsOnly = it; changed() }
        Line()
        Toggle(tr("Nie sprzedawaj moich danych"), tr("Mówi stronom, żeby nie udostępniały ani nie sprzedawały Twoich danych (GPC)"), prefs.globalPrivacyControl) { prefs.globalPrivacyControl = it; changed() }
    }
    Card {
        Toggle(tr("Zablokuj karty prywatne"), tr("Po powrocie do Frosta poprosi o odcisk palca lub kod telefonu"), prefs.lockPrivate) { on ->
            // the same check is needed to switch it off, or the lock would mean nothing
            app.activity?.confirmOwner(tr("Karty prywatne")) { ok -> if (ok) { prefs.lockPrivate = on; if (!on) app.privateLocked = false } }
        }
        Line()
        Toggle(tr("Ukryj karty prywatne"), tr("Bez zrzutów ekranu i podglądu w ostatnich aplikacjach"), prefs.hidePrivate) { prefs.hidePrivate = it }
    }
    Card {
        Label(tr("Szyfrowany DNS"))
        Chips(SecureDns.entries, prefs.secureDns, { tr(it.label) }) { prefs.secureDns = it; changed() }
        Text(tr("Sieć Wi-Fi ani operator nie zobaczą, o jakie strony pytasz. AdGuard blokuje też część reklam."), color = p.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
    }
    Card {
        var pwCount by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(sync.lastSyncedAt) { pwCount = sync.passwordCount() }
        Toggle(tr("Hasła"), tr("Zapisuj i uzupełniaj loginy") + (pwCount?.let { tr(" · zapisanych: %d", it) } ?: ""), prefs.savePasswords) { prefs.savePasswords = it }
        Line()
        Toggle(tr("Zapisuj historię"), tr("Wyłączone: nic nie trafia do historii ani do synchronizacji"), prefs.recordHistory) { prefs.recordHistory = it }
        Gap()
        ConfirmButton(tr("Wyczyść historię")) { scope.launch { sync.clearHistory() } }
        Spacer(Modifier.height(8.dp))
        ConfirmButton(tr("Wyczyść ciasteczka i dane stron")) {
            app.runtime.storageController.clearData(StorageController.ClearFlags.ALL)
            app.icons.clear()
        }
    }
}

@Composable
private fun AiRoom(app: BrowserApp) {
    val prefs = app.prefs
    val p = palette()
    val haptics = LocalHaptics.current
    Card {
        val provider = prefs.aiProvider
        Label(tr("Model AI"))
        Chips(AiProvider.entries, provider, { if (it.free) tr(it.label) + " · free" else tr(it.label) }) {
            prefs.aiProvider = it
            prefs.aiModel = ""
            haptics.tick()
        }
        Spacer(Modifier.height(10.dp))
        Text(
            when (provider) {
                AiProvider.Claude -> tr("Płatne API Anthropic. Klucz: %s", provider.keyHint)
                AiProvider.Custom -> tr("Adres serwera zgodnego z OpenAI, np. http://192.168.1.10:11434/v1 dla Ollamy. Klucz opcjonalny.")
                else -> tr("Darmowy klucz założysz na %s. Treść strony trafia do tego dostawcy.", provider.keyHint)
            },
            color = p.secondary, fontSize = 12.sp,
        )
        Spacer(Modifier.height(10.dp))
        if (provider == AiProvider.Custom) {
            Field(prefs.customBaseUrl, "https://…/v1") { prefs.customBaseUrl = it.trim() }
            Spacer(Modifier.height(8.dp))
        }
        key(provider) {
            Field(prefs.aiKey(provider), tr("Klucz API"), secret = true) { prefs.setAiKey(provider, it) }
        }
        if (provider != AiProvider.Claude) {
            Spacer(Modifier.height(8.dp))
            key(provider, "model") {
                Field(prefs.aiModel, tr("Model: ") + provider.defaultModel.ifBlank { tr("np. llama3.1") }) { prefs.aiModel = it.trim() }
            }
        }
    }
}

@Composable
private fun SignedInCard(app: BrowserApp, state: AccountState.SignedIn) {
    val p = palette()
    val sync = app.sync
    val haptics = LocalHaptics.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(p.accent, p.accent2))),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    (state.name ?: state.email ?: "?").take(1).uppercase(),
                    color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(state.name ?: state.email ?: tr("Konto Mozilla"), color = p.content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                val sub = when {
                    sync.syncing -> tr("Synchronizuję…")
                    sync.lastError != null -> tr("Błąd: %s", sync.lastError)
                    sync.lastSyncedAt > 0 -> tr("Zsynchronizowano ") +
                        DateUtils.getRelativeTimeSpanString(sync.lastSyncedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    else -> state.email ?: ""
                }
                Text(sub, color = if (sync.lastError != null) p.danger else p.secondary, fontSize = 12.sp, maxLines = 2)
            }
            // spinning sync button
            val spin by animateFloatAsState(if (sync.syncing) 360f * 6 else 0f, Motion.glide(p), label = "spin")
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(p.chip)
                    .bouncyClick(0.8f) { haptics.confirm(); sync.syncNow() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Sync, tr("Synchronizuj"), Modifier.size(22.dp).graphicsLayer { rotationZ = -spin }, tint = p.content)
            }
        }
        Spacer(Modifier.height(10.dp))
        val names = mapOf(
            SyncEngine.History to tr("Historia"),
            SyncEngine.Bookmarks to tr("Zakładki"),
            SyncEngine.Tabs to tr("Otwarte karty"),
            SyncEngine.Passwords to tr("Hasła"),
        )
        names.forEach { (engine, label) ->
            Toggle(label, null, sync.engines[engine] ?: true) { sync.setEngine(engine, it) }
        }
        Spacer(Modifier.height(8.dp))
        ConfirmButton(tr("Wyloguj się")) { sync.signOut() }
    }
}

// ------------------------------------------------------------------ building blocks

/** A group of tappable rows with thin lines between them. */
@Composable
private fun <T> Rows(items: List<T>, row: @Composable (T) -> Unit) {
    val p = palette()
    Column(Modifier.fillMaxWidth().clip(GROUP).background(p.card)) {
        items.forEachIndexed { i, item ->
            if (i > 0) Box(Modifier.padding(start = 70.dp).fillMaxWidth().height(1.dp).background(p.divider))
            row(item)
        }
    }
}

private val GROUP = RoundedCornerShape(28.dp)

@Composable
private fun RoomRow(icon: ImageVector, title: String, detail: String, strong: Boolean = false, onClick: () -> Unit) {
    val p = palette()
    Row(
        Modifier.fillMaxWidth().bouncyClick(0.98f, onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(if (strong) Brush.linearGradient(listOf(p.accent2, p.accent)) else SolidColor(p.accent.copy(alpha = if (p.dark) 0.20f else 0.11f))),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(21.dp), tint = if (strong) Color.White else p.accentInk) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = p.content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = p.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), tint = p.secondary.copy(alpha = 0.6f))
    }
}

/** A big tile that is a switch: filled with the accent when on. */
@Composable
private fun QuickSwitch(icon: ImageVector, title: String, on: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val fill by animateColorAsState(if (on) p.accent else p.card, Motion.snappy(p), label = "tile")
    val ink by animateColorAsState(if (on) Color.White else p.content, Motion.snappy(p), label = "tileInk")
    Column(
        modifier
            .height(94.dp)
            .bouncyClick(0.95f) { if (on) haptics.fall() else haptics.confirm(); onChange(!on) }
            .clip(RoundedCornerShape(26.dp))
            .background(fill)
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(24.dp), tint = ink)
            Spacer(Modifier.weight(1f))
            Text(if (on) tr("Wł.") else tr("Wył."), color = ink.copy(alpha = 0.72f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(title, color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Round button lying flat on a sheet. */
@Composable
private fun FlatButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val p = palette()
    Box(Modifier.size(46.dp).clip(CircleShape).background(p.card).bouncyClick(0.86f, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(22.dp), tint = p.content)
    }
}

@Composable
private fun SoftButton(text: String, onClick: () -> Unit) {
    val p = palette()
    Box(Modifier.fillMaxWidth().height(46.dp).clip(CircleShape).background(p.chip).bouncyClick(0.96f, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, color = p.content, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    val p = palette()
    Column(Modifier.fillMaxWidth().clip(GROUP).background(p.card).padding(18.dp)) { content() }
}

/** Thin line between two switches. */
@Composable
private fun Line() {
    Box(Modifier.padding(vertical = 5.dp).fillMaxWidth().height(1.dp).background(palette().divider))
}

@Composable
private fun Gap() = Spacer(Modifier.height(14.dp))

@Composable
private fun Label(text: String) {
    Text(text, color = palette().content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
}

/** Single-line text field; saves on every change. */
@Composable
private fun Field(value: String, hint: String, secret: Boolean = false, onChange: (String) -> Unit) {
    val p = palette()
    var text by remember { mutableStateOf(value) }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.chip)
            .padding(14.dp)
    ) {
        if (text.isEmpty()) Text(hint, color = p.secondary, fontSize = 15.sp, maxLines = 1)
        BasicTextField(
            value = text,
            onValueChange = { text = it; onChange(it) },
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            textStyle = TextStyle(color = p.content, fontSize = 15.sp),
            cursorBrush = SolidColor(p.accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickableNoRipple { onChange(!checked); haptics.tick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.content, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) Text(subtitle, color = p.secondary, fontSize = 13.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.width(14.dp))
        Switch(
            checked = checked,
            onCheckedChange = { onChange(it); haptics.tick() },
            colors = SwitchDefaults.colors(
                checkedTrackColor = p.accent, checkedThumbColor = Color.White,
                uncheckedTrackColor = p.chip, uncheckedThumbColor = p.secondary, uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** A value picked by dragging along a line: name and value above it. */
@Composable
private fun Slide(title: String, value: Int, range: IntRange, step: Int, label: (Int) -> String, onChange: (Int) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val now by androidx.compose.runtime.rememberUpdatedState(value)
    val set by androidx.compose.runtime.rememberUpdatedState(onChange)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = p.content, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(label(value), color = p.secondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
    val at by androidx.compose.animation.core.animateFloatAsState((value - range.first) / (range.last - range.first).toFloat(), Motion.snappy(p), label = "slide")
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().height(44.dp).pointerInput(range, step) {
            val r = 13.dp.toPx()
            fun pick(x: Float) {
                val t = ((x - r) / (size.width - 2 * r)).coerceIn(0f, 1f)
                val v = (range.first + kotlin.math.round(t * (range.last - range.first) / step).toInt() * step).coerceIn(range)
                if (v != now) { set(v); haptics.tick(0.4f) }
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                // up or down is the page scrolling, not this
                val go = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
                if (go == null) { if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) pick(down.position.x); return@awaitEachGesture }
                pick(go.position.x)
                horizontalDrag(go.id) { pick(it.position.x); it.consume() }
            }
        },
    ) {
        val r = 13.dp.toPx(); val h = 6.dp.toPx(); val y = size.height / 2
        val x = r + (size.width - 2 * r) * at
        val round = androidx.compose.ui.geometry.CornerRadius(h / 2)
        drawRoundRect(p.chip, androidx.compose.ui.geometry.Offset(0f, y - h / 2), androidx.compose.ui.geometry.Size(size.width, h), round)
        drawRoundRect(p.accent, androidx.compose.ui.geometry.Offset(0f, y - h / 2), androidx.compose.ui.geometry.Size(x, h), round)
        drawCircle(p.accent, r, androidx.compose.ui.geometry.Offset(x, y))
        drawCircle(Color.White, r * 0.62f, androidx.compose.ui.geometry.Offset(x, y))
    }
}

/** Segmented control with a pill that glides to the chosen option. */
@Composable
private fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    val p = palette()
    val index = options.indexOf(selected).coerceAtLeast(0)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(CircleShape)
            .background(p.chip)
            .padding(4.dp)
    ) {
        val w = maxWidth / options.size
        val x by animateDpAsState(w * index, Motion.bouncy(p), label = "seg")
        Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset(x.roundToPx(), 0) }
                .width(w)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(p.accent)
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, o ->
                val color by animateColorAsState(if (i == index) Color.White else p.content, label = "segText")
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .bouncyClick(0.92f) { if (o != selected) onSelect(o) },
                    contentAlignment = Alignment.Center,
                ) { Text(label(o), color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    val p = palette()
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options) { o ->
            val on = o == selected
            val bg by animateColorAsState(if (on) p.accent else p.chip, Motion.snappy(p), label = "chip")
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(bg)
                    .bouncyClick(0.9f) { if (!on) onSelect(o) }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) { Text(label(o), color = if (on) Color.White else p.content, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
private fun AccentPicker(selected: Accent, onSelect: (Accent) -> Unit) {
    val p = palette()
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Accent.entries.forEach { a ->
            val on = a == selected
            val ring by animateDpAsState(if (on) 3.dp else 0.dp, Motion.bouncy(p), label = "ring")
            val s by animateFloatAsState(if (on) 1.12f else 1f, Motion.bouncy(p), label = "accentScale")
            Box(
                Modifier
                    .size(40.dp)
                    .graphicsLayer { scaleX = s; scaleY = s }
                    .clip(CircleShape)
                    .border(ring, p.content, CircleShape)
                    .padding(ring + 2.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(a.a), Color(a.b))))
                    .bouncyClick(0.8f) { onSelect(a) }
            )
        }
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit) {
    val p = palette()
    Box(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(p.accent)
            .bouncyClick(0.96f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

/** Destructive action: first tap arms it ("Na pewno?"), second tap within 3 s does it. */
@Composable
private fun ConfirmButton(text: String, onConfirm: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    var armed by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(armed, done) {
        if (armed || done) { delay(3000); armed = false; done = false }
    }
    val bg by animateColorAsState(if (armed) p.danger else p.chip, Motion.snappy(p), label = "confirm")
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(CircleShape)
            .background(bg)
            .bouncyClick(0.95f) {
                if (armed) { haptics.dismiss(); onConfirm(); armed = false; done = true }
                else { haptics.threshold(); armed = true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            when { done -> tr("Gotowe ✓"); armed -> tr("Stuknij jeszcze raz, aby potwierdzić"); else -> text },
            color = if (armed) Color.White else p.danger, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
        )
    }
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
