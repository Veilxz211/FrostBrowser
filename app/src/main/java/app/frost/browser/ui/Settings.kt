package app.frost.browser.ui

import app.frost.browser.util.tr

import android.text.format.DateUtils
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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material.icons.rounded.Vibration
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
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.concept.sync.SyncEngine
import org.mozilla.geckoview.StorageController

@Composable
fun SettingsSheet(haze: HazeState, app: BrowserApp, onSignIn: () -> Unit, onDismiss: () -> Unit, onShowTour: () -> Unit = {}) {
    val p = palette()
    val prefs = app.prefs
    val sync = app.sync
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    fun close() {
        haptics.fall()
        onDismiss()
    }

    fun changed() {
        haptics.tick()
        app.applyEngineSettings()
    }

    Box(
        Modifier
            .fillMaxSize()
            .glass(haze, RoundedCornerShape(0.dp), p, blur = 40, strong = true)
            .combinedClickableNoRipple { },
    ) {
        LazyColumn(
            Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 96.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ------------------------------------------------ default browser
            item {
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

            // ------------------------------------------------ account (only in the edition that has one)
            if (sync.available) item { Section(tr("Konto Firefox"), Icons.Rounded.AccountCircle, 0xFFFF7139) }
            if (sync.available) item {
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

            // ------------------------------------------------ look
            item { Section(tr("Wygląd"), Icons.Rounded.Palette, 0xFF7C6CFF) }
            item {
                Card {
                    Label(tr("Motyw"))
                    Segmented(ThemeMode.entries, prefs.theme, { tr(it.label) }) { prefs.theme = it; changed() }
                    Spacer(Modifier.height(14.dp))
                    Label(tr("Szkło"))
                    Segmented(GlassLevel.entries, prefs.glass, { tr(it.label) }) { prefs.glass = it; haptics.tick() }
                    Spacer(Modifier.height(14.dp))
                    Label(tr("Rozmiar paska"))
                    Segmented(BarSize.entries, prefs.barSize, { tr(it.label) }) { prefs.barSize = it; haptics.tick() }
                    Spacer(Modifier.height(14.dp))
                    Label(tr("Kolor"))
                    AccentPicker(prefs.accent) { prefs.accent = it; haptics.confirm() }
                    Spacer(Modifier.height(6.dp))
                    Toggle(tr("Ogranicz animacje"), tr("Bez sprężynowania i przejść"), prefs.reduceMotion) { prefs.reduceMotion = it }
                }
            }

            // ------------------------------------------------ search
            item { Section(tr("Wyszukiwanie"), Icons.Rounded.Search, 0xFF2F6BFF) }
            item {
                Card {
                    Label(tr("Wyszukiwarka"))
                    Chips(SearchEngine.entries, prefs.searchEngine, { it.label }) { prefs.searchEngine = it; changed() }
                    Spacer(Modifier.height(6.dp))
                    Toggle(tr("Podpowiedzi wyszukiwania"), tr("Wysyła wpisywany tekst do wybranej wyszukiwarki, nigdy w trybie prywatnym"), prefs.searchSuggestions) { prefs.searchSuggestions = it }
                    Toggle(tr("Podpowiedzi z historii"), tr("Strony, które już odwiedziłeś"), prefs.historySuggestions) { prefs.historySuggestions = it }
                }
            }

            // ------------------------------------------------ bar & gestures
            item { Section(tr("Pasek i gesty"), Icons.Rounded.Swipe, 0xFF11998E) }
            item {
                Card {
                    Toggle(tr("Chowaj pasek przy przewijaniu"), tr("Pasek wpływa w przycisk +"), prefs.collapseBarOnScroll) { prefs.collapseBarOnScroll = it }
                    Toggle(tr("Przesuń pasek, aby zmienić kartę"), tr("W bok: poprzednia/następna, w górę: karty"), prefs.swipeBarForTabs) { prefs.swipeBarForTabs = it }
                    Toggle(tr("Pociągnij w dół, aby odświeżyć"), tr("Na górze strony"), prefs.pullToClose) { prefs.pullToClose = it }
                    Toggle(tr("Ściśnij, aby streścić"), tr("Dwa palce do siebie"), prefs.pinchToSummarize) { prefs.pinchToSummarize = it }
                }
            }

            // ------------------------------------------------ haptics
            item { Section(tr("Haptyka"), Icons.Rounded.Vibration, 0xFFFF5A8A) }
            item {
                Card {
                    Toggle(tr("Wibracje"), tr("Przy gestach i przyciskach"), prefs.hapticsEnabled) { prefs.hapticsEnabled = it }
                    if (prefs.hapticsEnabled) {
                        Spacer(Modifier.height(6.dp))
                        Segmented(HapticStrength.entries, prefs.hapticStrength, { tr(it.label) }) {
                            prefs.hapticStrength = it
                            haptics.confirm()
                        }
                    }
                }
            }

            // ------------------------------------------------ pages
            item { Section(tr("Strony"), Icons.Rounded.Language, 0xFF0EA5E9) }
            item {
                Card {
                    Label(tr("Język"))
                    Chips(Language.entries, prefs.language, { it.label }) { prefs.language = it; changed() }
                    Text(
                        tr("W tym języku jest menu Frosta i streszczenia AI, a strony dostają go jako preferowany."),
                        color = p.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
                    )
                    Spacer(Modifier.height(14.dp))
                    Label(tr("Rozmiar tekstu"))
                    Segmented(TextSize.entries, prefs.textSize, { it.label }) { prefs.textSize = it; changed() }
                    Spacer(Modifier.height(6.dp))
                    Toggle(tr("Zawsze pozwalaj powiększać"), tr("Także na stronach, które to blokują"), prefs.forceZoom) { prefs.forceZoom = it; changed() }
                    Toggle(tr("Wersja na komputer domyślnie"), tr("Nowe karty otwierają strony w wersji desktopowej"), prefs.desktopByDefault) { prefs.desktopByDefault = it }
                    Toggle(tr("Otwieraj linki w aplikacjach"), tr("Np. YouTube czy Spotify, jeśli są zainstalowane"), prefs.openLinksInApps) { prefs.openLinksInApps = it }
                    Toggle(tr("Blokuj autoodtwarzanie z dźwiękiem"), tr("Filmy z dźwiękiem ruszą dopiero po stuknięciu"), prefs.blockAutoplay) { prefs.blockAutoplay = it }
                    Toggle(tr("Graj w tle"), tr("Muzyka i filmy ze stron nie milkną po wyjściu z Frosta"), prefs.backgroundPlay) { prefs.backgroundPlay = it }
                    Toggle(tr("JavaScript"), tr("Wyłączenie psuje wiele stron, ale bywa szybsze"), prefs.javaScript) { prefs.javaScript = it; changed() }
                }
            }

            // ------------------------------------------------ blocking
            item { Section(tr("Reklamy i wyskakujące okna"), Icons.Rounded.GppGood, 0xFFEF4444) }
            item {
                LaunchedEffect(Unit) { app.adBlock.retry() }
                Card {
                    val status = when (app.adBlock.status) {
                        AdBlock.Status.Active -> tr("uBlock Origin działa")
                        AdBlock.Status.Installing -> tr("Pobieram uBlock Origin…")
                        AdBlock.Status.Failed -> tr("Nie udało się pobrać uBlock Origin, spróbuję ponownie")
                        AdBlock.Status.Off -> tr("Wyłączone")
                    }
                    Toggle(tr("Blokuj reklamy"), status, prefs.blockAds) { prefs.blockAds = it; app.adBlock.apply() }
                    Toggle(
                        tr("Blokuj wyskakujące okna i przekierowania"),
                        tr("Okna i linki, które naprawdę stukniesz, otwierają się normalnie"),
                        prefs.blockPopups,
                    ) { prefs.blockPopups = it }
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

            // ------------------------------------------------ start screen & downloads
            item { Section(tr("Ekran główny i pobieranie"), Icons.Rounded.Home, 0xFFFF9500) }
            item {
                Card {
                    Toggle(tr("Powitanie"), tr("Zmieniający się tekst pod logo"), prefs.showGreeting) { prefs.showGreeting = it }
                    Toggle(
                        tr("Polubione na ekranie głównym"),
                        tr("Dodasz je, przytrzymując + na stronie · zapisanych: %d", app.favorites.items.size),
                        prefs.showFavorites,
                    ) { prefs.showFavorites = it }
                    Toggle(tr("Otwieraj plik po pobraniu"), tr("Pliki trafiają do folderu Pobrane"), prefs.openAfterDownload) { prefs.openAfterDownload = it }
                    if (app.downloads.items.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        ConfirmButton(tr("Wyczyść listę pobranych")) { app.downloads.clear() }
                    }
                }
            }

            // ------------------------------------------------ privacy
            item { Section(tr("Prywatność i bezpieczeństwo"), Icons.Rounded.Shield, 0xFF34C759) }
            item {
                Card {
                    Label(tr("Ochrona przed śledzeniem"))
                    Segmented(Tracking.entries, prefs.tracking, { tr(it.label) }) { prefs.tracking = it; changed() }
                    Spacer(Modifier.height(6.dp))
                    Toggle(tr("Tylko HTTPS"), tr("Ostrzega przed stronami bez szyfrowania"), prefs.httpsOnly) { prefs.httpsOnly = it; changed() }
                    Toggle(tr("Nie sprzedawaj moich danych"), tr("Mówi stronom, żeby nie udostępniały ani nie sprzedawały Twoich danych (GPC)"), prefs.globalPrivacyControl) { prefs.globalPrivacyControl = it; changed() }
                    Toggle(tr("Ukryj karty prywatne"), tr("Bez zrzutów ekranu i podglądu w ostatnich aplikacjach"), prefs.hidePrivate) { prefs.hidePrivate = it }
                    Spacer(Modifier.height(8.dp))
                    Label(tr("Szyfrowany DNS"))
                    Chips(SecureDns.entries, prefs.secureDns, { tr(it.label) }) { prefs.secureDns = it; changed() }
                    Text(
                        tr("Sieć Wi-Fi ani operator nie zobaczą, o jakie strony pytasz. AdGuard blokuje też część reklam."),
                        color = p.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Toggle(tr("Zapisuj historię"), tr("Wyłączone: nic nie trafia do historii ani do synchronizacji"), prefs.recordHistory) { prefs.recordHistory = it }
                    var pwCount by remember { mutableStateOf<Long?>(null) }
                    LaunchedEffect(sync.lastSyncedAt) { pwCount = sync.passwordCount() }
                    Toggle(
                        tr("Hasła"),
                        tr("Zapisuj i uzupełniaj loginy") + (pwCount?.let { tr(" · zapisanych: %d", it) } ?: ""),
                        prefs.savePasswords,
                    ) { prefs.savePasswords = it }
                    Spacer(Modifier.height(8.dp))
                    ConfirmButton(tr("Wyczyść historię")) { scope.launch { sync.clearHistory() } }
                    Spacer(Modifier.height(8.dp))
                    ConfirmButton(tr("Wyczyść ciasteczka i dane stron")) {
                        app.runtime.storageController.clearData(StorageController.ClearFlags.ALL)
                        app.icons.clear()
                    }
                }
            }

            // ------------------------------------------------ tabs
            item { Section(tr("Karty"), Icons.Rounded.Tab, 0xFF5B5B66) }
            item {
                Card {
                    Label(tr("Archiwizuj nieużywane karty po"))
                    val opts = listOf(12, 24, 168, 0)
                    Segmented(opts, prefs.archiveAfterHours, {
                        when (it) { 12 -> tr("12 h"); 24 -> tr("1 dzień"); 168 -> tr("7 dni"); else -> tr("Nigdy") }
                    }) { prefs.archiveAfterHours = it; haptics.tick() }
                }
            }

            // ------------------------------------------------ AI
            item { Section(tr("Streszczenia"), Icons.Rounded.AutoAwesome, 0xFFB15CFF) }
            item {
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

            // ------------------------------------------------ support & about
            item { Section(tr("O Froście"), Icons.Rounded.Info, 0xFF2F6BFF) }
            item { AboutCard(haze, onShowTour) }

            item {
                Text(
                    tr("Frost %s · silnik Gecko (GeckoView 161)", BuildConfig.VERSION_NAME),
                    color = p.secondary, fontSize = 12.sp, textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }
        }

        // header floats over the list
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("Ustawienia"), color = p.content, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            RoundGlassButton(haze, Icons.Rounded.Close) { close() }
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

@Composable
private fun Section(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Long) {
    val c = Color(color)
    Row(Modifier.padding(start = 6.dp, top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Brush.linearGradient(listOf(c, c.copy(alpha = 0.75f)))),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(17.dp), tint = Color.White) }
        Spacer(Modifier.width(10.dp))
        Text(title, color = palette().content, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    val p = palette()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(p.chip)
            .padding(16.dp),
    ) { content() }
}

@Composable
private fun Label(text: String) {
    Text(text, color = palette().content, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 8.dp))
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
            Text(title, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) Text(subtitle, color = p.secondary, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = { onChange(it); haptics.tick() },
            colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = Color.White),
        )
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
            .height(42.dp)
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
                .background(Brush.linearGradient(listOf(p.accent, p.accent2)))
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
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(p.accent, p.accent2)))
            .bouncyClick(0.95f, onClick = onClick),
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
