package app.zawias.guard

/** Gdzie jesteśmy, z punktu widzenia blokady. */
enum class Surface {
    /** Nic do pilnowania. */ OTHER,
    /** Odtwarzacz Shorts. */ SHORTS,
    /** Karta „Dla Ciebie” w TikToku. */ FEED,
}

/** Napis z górnych zakładek ([top]) albo z dolnego paska TikToka. [x] to środek, od 0 do 1 szerokości okna. */
data class Tab(val label: String, val top: Boolean, val selected: Boolean, val x: Float = 0.5f) {
    /** „Skrzynka odbiorcza, 4 nieprzeczytane” to dalej skrzynka. */
    val name: String get() = label.substringBefore(',').trim().lowercase()
}

enum class App { YOUTUBE, TIKTOK }

/** To, co usługa dostępności widzi na ekranie, bez obiektów Androida, żeby dało się to testować. */
data class Scene(
    val app: App,
    /** Klasa ostatnio otwartej aktywności, jeśli ją znamy. */
    val activity: String? = null,
    /** Widoki z listy [SHORTS_IDS], które są na ekranie i zajmują jego dużą część. */
    val bigViews: Set<String> = emptySet(),
    val tabs: List<Tab> = emptyList(),
    /** Pole tekstowe w górnej części ekranu. */
    val searchField: Boolean = false,
    /** Co było w głównym oknie TikToka przed chwilą. Rozstrzyga, gdy paski są schowane. */
    val before: Surface? = null,
)

val YOUTUBE = setOf("com.google.android.youtube", "app.revanced.android.youtube", "app.morphe.android.youtube")
/** Mody miewają inne nazwy; te znajduje [findTikToks]. */
val TIKTOK = setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go", "com.tiktok.lite.go")

/** Odtwarzacz Shorts nazywa się w kodzie YouTube’a „reel”. Nazwy z kilku wersji naraz, bo Google je zmienia. */
val SHORTS_IDS = listOf(
    "reel_recycler", "reel_watch_player", "reel_player_page_container", "reel_player_page_content", "reel_progress_bar", "reel_time_bar",
)
/** Te są cienkie, więc liczy się tylko szerokość. */
val SHORTS_BARS = setOf("reel_progress_bar", "reel_time_bar")

private val HOME = setOf("główna", "strona główna", "home")
private val PLACES = setOf("skrzynka odbiorcza", "skrzynka", "wiadomości", "inbox", "profil", "profile", "me", "ja", "znajomi", "friends", "sklep", "shop", "odkrywaj", "discover")
private val FOR_YOU = setOf("dla ciebie", "for you")
val FEED_TABS = FOR_YOU + setOf("obserwowani", "obserwowane", "obserwujesz", "following", "odkrywaj", "explore", "znajomi", "friends", "sklep", "shop", "live", "stem")
val NAV_TABS = HOME + PLACES

fun classify(s: Scene): Surface = when (s.app) {
    App.YOUTUBE -> if (s.bigViews.isNotEmpty()) Surface.SHORTS else Surface.OTHER
    App.TIKTOK -> tiktok(s)
}

/** Okno, w którym są wszystkie karty z dolnego paska. Wyszukiwarka, czat i pojedynczy film mają własne okna. */
fun isTikTokMain(activity: String?): Boolean {
    val a = activity?.lowercase() ?: return true
    return a.endsWith("mainactivity") || a.endsWith("splashactivity") || ".homepage." in a || "doublefragment" in a
}

private fun tiktok(s: Scene): Surface {
    if (!isTikTokMain(s.activity)) return Surface.OTHER
    val nav = s.tabs.filter { !it.top }
    val known = nav.filter { it.name in NAV_TABS }
    val top = s.tabs.filter { it.top }
    val forYou = top.firstOrNull { it.name in FOR_YOU }
    val feedTabs = top.count { it.name in FEED_TABS }
    // Nieznany język: Główna jest zawsze pierwsza od lewej.
    val home = (known.firstOrNull { it.selected } ?: nav.firstOrNull { it.selected })?.let { it.name in HOME || (it.name !in PLACES && it.x < 0.2f) }
    return when {
        home == false -> Surface.OTHER
        forYou != null || feedTabs >= 2 -> when {
            forYou?.selected == true -> Surface.FEED
            top.any { it.selected } -> Surface.OTHER  // Obserwowani, Znajomi, Odkrywaj
            else -> Surface.FEED
        }
        home == true -> Surface.FEED
        s.searchField || known.size >= 2 -> Surface.OTHER
        else -> s.before ?: if (s.activity == null) Surface.OTHER else Surface.FEED
    }
}
