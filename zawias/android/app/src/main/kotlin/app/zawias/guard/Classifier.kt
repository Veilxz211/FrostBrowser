package app.zawias.guard

/** Gdzie jesteśmy, z punktu widzenia blokady. */
enum class Surface {
    /** Nic do pilnowania. */ OTHER,
    /** Odtwarzacz Shorts. */ SHORTS,
    /** Główna karta TikToka: Dla Ciebie, Obserwowani, Skrzynka, Profil. */ FEED,
    /** Wyszukiwarka i jej wyniki. */ SEARCH,
    /** Pojedynczy film, profil albo inna strona, do której dochodzi się z wyszukiwarki. */ DETAIL,
    /** Transmisja na żywo. */ LIVE,
}

/** To, co usługa dostępności widzi na ekranie, bez obiektów Androida, żeby dało się to testować. */
data class Scene(
    val pkg: String,
    /** Klasa ostatnio otwartej aktywności, jeśli ją znamy. */
    val activity: String? = null,
    /** Widoki z listy [SHORTS_IDS], które są na ekranie i zajmują jego dużą część. */
    val bigViews: Set<String> = emptySet(),
    /** Napisy z dolnego paska i górnych zakładek. */
    val tabs: Set<String> = emptySet(),
    /** Pole tekstowe w górnej części ekranu. */
    val searchField: Boolean = false,
)

val YOUTUBE = setOf("com.google.android.youtube", "app.revanced.android.youtube", "app.morphe.android.youtube")
val TIKTOK = setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go", "com.tiktok.lite.go")

/** Odtwarzacz Shorts nazywa się w kodzie YouTube’a „reel”. Nazwy z kilku wersji naraz, bo Google je zmienia. */
val SHORTS_IDS = listOf(
    "reel_recycler", "reel_watch_player", "reel_player_page_container", "reel_player_page_content", "reel_progress_bar", "reel_time_bar",
)
/** Te są cienkie, więc liczy się tylko szerokość. */
val SHORTS_BARS = setOf("reel_progress_bar", "reel_time_bar")

private val NAV_HOME = setOf("główna", "strona główna", "home")
private val NAV_REST = setOf("skrzynka odbiorcza", "skrzynka", "wiadomości", "inbox", "profil", "profile", "me", "ja", "znajomi", "friends", "sklep", "shop")
private val FEED_TABS = setOf("dla ciebie", "for you", "obserwowani", "following", "odkrywaj", "explore")

private val LOGIN = listOf("login", "signup", "verif", "captcha", "secsdk", "passport", "account", "authorize", "auth.", "permission", "compliance", "agegate", "webview", "bullet", "sparkactivity", "crossplatform")

fun classify(s: Scene): Surface = when (s.pkg) {
    in YOUTUBE -> if (s.bigViews.isNotEmpty()) Surface.SHORTS else Surface.OTHER
    in TIKTOK -> tiktok(s)
    else -> Surface.OTHER
}

private fun tiktok(s: Scene): Surface {
    val a = s.activity?.lowercase().orEmpty()
    val nav = s.tabs.any { it.lowercase() in NAV_HOME } && s.tabs.count { it.lowercase() in NAV_REST } >= 1
    val top = s.tabs.count { it.lowercase() in FEED_TABS } >= 2
    return when {
        ".search." in a || a.endsWith("searchresultactivity") || a.endsWith("searchactivity") -> Surface.SEARCH
        ".live." in a || "liveplay" in a || "livebroadcast" in a -> Surface.LIVE
        LOGIN.any { it in a } -> Surface.OTHER
        a.endsWith("mainactivity") || a.endsWith("splashactivity") || ".homepage." in a || "doublefragment" in a ->
            if (s.searchField && !nav && !top) Surface.SEARCH else Surface.FEED
        "deeplink" in a -> Surface.OTHER
        a.isNotEmpty() -> Surface.DETAIL
        // Usługa ruszyła, gdy TikTok był już otwarty: zostają napisy na ekranie.
        s.searchField && !nav && !top -> Surface.SEARCH
        nav || top -> Surface.FEED
        else -> Surface.OTHER
    }
}
