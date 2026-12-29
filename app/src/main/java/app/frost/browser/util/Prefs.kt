package app.frost.browser.util

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import app.frost.browser.ai.AiProvider
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class ThemeMode(val label: String) { System("Systemowy"), Light("Jasny"), Dark("Ciemny") }

enum class GlassLevel(val label: String, val blurScale: Float, val tintBoost: Float) {
    Subtle("Delikatne", 0.65f, -0.12f),
    Normal("Normalne", 1f, 0f),
    Strong("Mocne", 1.4f, 0.12f),
}

enum class Accent(val label: String, val a: Long, val b: Long) {
    Frost("Frost", 0xFF2F6BFF, 0xFF38BDF8),   // the house blue
    Ocean("Ocean", 0xFF2F80ED, 0xFF56CCF2),
    Violet("Fiolet", 0xFF7C6CFF, 0xFFFF7EB3),
    Mint("Mięta", 0xFF11998E, 0xFF38EF7D),
    Sunset("Zachód", 0xFFFF6A3D, 0xFFFFC23D),
    Mono("Grafit", 0xFF5B5B66, 0xFF9A9AA6),
}

/** What the start screen lies on. */
enum class Backdrop(val label: String) { Aurora("Zorza"), Plain("Gładkie"), Photo("Zdjęcie") }

/** Height of the bottom bar (dp). */
/** What shows through a page. */
enum class Behind(val label: String) { Wallpaper("Tapeta telefonu"), Start("Tło startowe") }

enum class BarSize(val label: String, val height: Int) { Small("Mały", 48), Compact("Normalny", 58), Large("Duży", 66) }

enum class HapticStrength(val label: String, val scale: Float) {
    Light("Słaba", 0.55f), Normal("Normalna", 1f), Strong("Mocna", 1.35f),
}

enum class Tracking(val label: String) { Standard("Standardowa"), Strict("Ścisła") }

/** Language pages are asked for (Accept-Language) and summaries are written in. */
enum class Language(val label: String, val english: String, val tags: Array<String>) {
    Polish("Polski", "Polish", arrayOf("pl-PL", "pl", "en-US", "en")),
    English("English", "English", arrayOf("en-US", "en")),
    German("Deutsch", "German", arrayOf("de-DE", "de", "en")),
    Spanish("Español", "Spanish", arrayOf("es-ES", "es", "en")),
    French("Français", "French", arrayOf("fr-FR", "fr", "en")),
    Italian("Italiano", "Italian", arrayOf("it-IT", "it", "en")),
    Ukrainian("Українська", "Ukrainian", arrayOf("uk-UA", "uk", "en")),
    Czech("Čeština", "Czech", arrayOf("cs-CZ", "cs", "en")),
    Portuguese("Português", "Portuguese", arrayOf("pt-PT", "pt", "en"));

    /** Two-letter code ("pl"). */
    val code: String get() = tags.first().substringBefore('-')
}

enum class SecureDns(val label: String, val url: String) {
    Off("Systemowy", ""),
    Cloudflare("Cloudflare", "https://mozilla.cloudflare-dns.com/dns-query"),
    Quad9("Quad9", "https://dns.quad9.net/dns-query"),
    AdGuard("AdGuard", "https://dns.adguard-dns.com/dns-query"),
}

enum class TextSize(val label: String, val factor: Float) {
    Small("90%", 0.9f), Normal("100%", 1f), Large("115%", 1.15f), Huge("130%", 1.3f),
}

/**
 * Settings, backed by SharedPreferences. Every value is also Compose state,
 * so the UI repaints the moment something changes (theme, accent, glass…).
 */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("frost", Context.MODE_PRIVATE)

    private fun string(key: String, def: String) = Pref({ sp.getString(key, def) ?: def }, { putString(key, it) })
    private fun bool(key: String, def: Boolean) = Pref({ sp.getBoolean(key, def) }, { putBoolean(key, it) })
    private fun int(key: String, def: Int) = Pref({ sp.getInt(key, def) }, { putInt(key, it) })
    private inline fun <reified E : Enum<E>> enum(key: String, def: E) = Pref(
        { runCatching { enumValueOf<E>(sp.getString(key, def.name)!!) }.getOrDefault(def) },
        { putString(key, it.name) },
    )

    private inner class Pref<T>(
        read: () -> T,
        private val write: android.content.SharedPreferences.Editor.(T) -> Unit,
    ) : ReadWriteProperty<Any?, T> {
        private val state: MutableState<T> = mutableStateOf(read())
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            sp.edit { write(value) }
        }
    }

    // ---- AI ----
    var apiKey by string("anthropic_api_key", "")
    var pinchToSummarize by bool("pinch_summarize", true)
    var aiProvider by enum("ai_provider", AiProvider.Groq)
    var groqKey by string("ai_key_groq", "")
    var openRouterKey by string("ai_key_openrouter", "")
    var geminiKey by string("ai_key_gemini", "")
    var customKey by string("ai_key_custom", "")
    var customBaseUrl by string("ai_custom_url", "")
    /** Empty = the provider's default model. */
    var aiModel by string("ai_model", "")

    fun aiKey(p: AiProvider = aiProvider): String = when (p) {
        AiProvider.Claude -> apiKey
        AiProvider.Groq -> groqKey
        AiProvider.OpenRouter -> openRouterKey
        AiProvider.Gemini -> geminiKey
        AiProvider.Custom -> customKey
    }

    fun setAiKey(p: AiProvider, v: String) {
        val k = v.trim()
        when (p) {
            AiProvider.Claude -> apiKey = k
            AiProvider.Groq -> groqKey = k
            AiProvider.OpenRouter -> openRouterKey = k
            AiProvider.Gemini -> geminiKey = k
            AiProvider.Custom -> customKey = k
        }
    }

    /** Ready to summarize? A custom server may need no key (e.g. local Ollama). */
    fun aiReady(): Boolean = when (aiProvider) {
        AiProvider.Custom -> customBaseUrl.isNotBlank()
        else -> aiKey().isNotBlank()
    }

    // ---- look ----
    var theme by enum("theme", ThemeMode.System)
    var glass by enum("glass", GlassLevel.Normal)
    var accent by enum("accent", Accent.Frost)
    var reduceMotion by bool("reduce_motion", false)
    var barSize by enum("bar_size", BarSize.Compact)

    // ---- bar & gestures ----
    var collapseBarOnScroll by bool("collapse_bar", true)
    var pullToClose by bool("pull_to_close", true)
    var swipeBarForTabs by bool("swipe_bar_tabs", true)

    // ---- haptics ----
    var hapticsEnabled by bool("haptics", true)
    var hapticStrength by enum("haptic_strength", HapticStrength.Normal)

    // ---- search ----
    var searchEngine by enum("search_engine", SearchEngine.Google)
    var searchSuggestions by bool("search_suggestions", true)
    var historySuggestions by bool("history_suggestions", true)

    // ---- pages ----
    var language by enum("language", Language.Polish)
    var textSize by enum("text_size", TextSize.Normal)
    var forceZoom by bool("force_zoom", true)
    var javaScript by bool("javascript", true)
    var desktopByDefault by bool("desktop_default", false)
    var blockAutoplay by bool("block_autoplay", true)
    var backgroundPlay by bool("background_play", true)
    var readerSize by int("reader_size", 18)
    var openLinksInApps by bool("open_links_in_apps", true)

    /** Pages without a dark look of their own get one made for them. */
    var darkPages by bool("dark_pages", false)
    /** Sites that go against [darkPages], whichever way it is set. */
    private var darkFlipsRaw by string("dark_flips", "")
    fun isDark(site: String?): Boolean = darkPages != (site != null && site in darkFlipsRaw.split('\n'))
    fun flipDark(site: String) {
        val all = darkFlipsRaw.split('\n').filter { it.isNotBlank() }.toSet()
        darkFlipsRaw = (if (site in all) all - site else all + site).joinToString("\n")
    }

    // ---- blocking ----
    var refuseCookies by bool("refuse_cookies", true)
    var cleanLinks by bool("clean_links", true)
    /** Trackers stopped since Frost was installed. */
    var trackersStopped by int("trackers_stopped", 0)
    var blockAds by bool("block_ads", true)
    var blockPopups by bool("block_popups", true)
    var adBlockChecked by Pref({ sp.getLong("adblock_checked", 0L) }, { putLong("adblock_checked", it) })
    /** Sites (registrable domains) allowed to open pop-ups and redirect, one per line. */
    private var popupSitesRaw by string("popup_sites", "")
    val popupSites: Set<String> get() = popupSitesRaw.split('\n').filter { it.isNotBlank() }.toSet()
    fun allowPopups(site: String, allow: Boolean) {
        popupSitesRaw = (if (allow) popupSites + site else popupSites - site).sorted().joinToString("\n")
    }

    // ---- start screen & downloads ----
    var showFavorites by bool("show_favorites", true)
    var showGreeting by bool("show_greeting", true)
    var showFrequent by bool("show_frequent", true)
    var backdrop by enum("backdrop", Backdrop.Aurora)
    /** Grows with every new photo, so the start screen knows to load it again. */
    var backdropPhoto by int("backdrop_photo", 0)
    /** How much of a page's own background is taken away, in percent. */
    var pageGlass by int("page_glass", 35)
    var behindPages by enum("behind_pages", Behind.Wallpaper)
    /** How soft the wallpaper is behind a page (dp). */
    var behindBlur by int("behind_blur", 16)
    /** How solid the bar is, in percent. */
    var barFill by int("bar_fill", 70)
    var openAfterDownload by bool("open_after_download", false)
    var tourDone by bool("tour_done", false)

    // ---- privacy ----
    var tracking by enum("tracking", Tracking.Strict)
    var secureDns by enum("secure_dns", SecureDns.Off)
    var globalPrivacyControl by bool("gpc", true)
    var lockPrivate by bool("lock_private", false)
    var hidePrivate by bool("hide_private", true)
    /** Old versions refused every permission for good; those refusals are cleared once. */
    var permissionsReset by bool("permissions_reset_14", false)
    var httpsOnly by bool("https_only", false)
    var recordHistory by bool("record_history", true)
    var savePasswords by bool("save_passwords", true)

    /** Tabs untouched for this long are moved to the archive. 0 = never. */
    var archiveAfterHours by int("archive_hours", 24)

    // ---- state ----
    var tabsJson by string("tabs", "[]")
    var archiveJson by string("archive", "[]")
    var selectedTabId: String?
        get() = sp.getString("selected", null)
        set(v) = sp.edit { putString("selected", v) }
}
