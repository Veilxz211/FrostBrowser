package app.zawias

import app.zawias.guard.*
import org.junit.Assert.assertEquals
import org.junit.Test

private const val AWEME = "com.ss.android.ugc.aweme"

class ClassifierTest {
    private val main = "$AWEME.main.MainActivity"
    private fun nav(picked: String?, vararg names: String = arrayOf("Strona główna", "Znajomi", "Skrzynka odbiorcza", "Profil")) =
        names.mapIndexed { i, n -> Tab(n, false, n == picked, (i + 0.5f) / names.size) }
    private fun top(picked: String?, vararg names: String = arrayOf("Odkrywaj", "Obserwowani", "Dla Ciebie")) = names.map { Tab(it, true, it == picked) }
    private fun tt(activity: String?, tabs: List<Tab> = emptyList(), field: Boolean = false, before: Surface? = null) =
        classify(Scene(App.TIKTOK, activity, tabs = tabs, searchField = field, before = before))

    @Test fun shortsOnlyWhenPlayerIsOpen() {
        assertEquals(Surface.SHORTS, classify(Scene(App.YOUTUBE, bigViews = setOf("reel_recycler"))))
        assertEquals(Surface.OTHER, classify(Scene(App.YOUTUBE, "com.google.android.apps.youtube.app.watchwhile.MainActivity")))
    }

    @Test fun onlyForYouIsCovered() {
        assertEquals(Surface.FEED, tt(main, nav("Strona główna") + top("Dla Ciebie")))
        assertEquals(Surface.OTHER, tt(main, nav("Strona główna") + top("Obserwowani")))
        assertEquals(Surface.OTHER, tt(main, nav("Strona główna") + top("Odkrywaj")))
        for (n in listOf("Znajomi", "Skrzynka odbiorcza", "Profil")) assertEquals(n, Surface.OTHER, tt(main, nav(n)))
    }

    @Test fun ownWindowsAreFree() {
        for (a in listOf("search.pages.core.ui.activity.SearchResultActivity", "detail.ui.DetailActivity", "im.sdk.chat.ChatRoomActivity", "live.LivePlayActivity", "account.login.v2.ui.SignUpOrLoginActivity"))
            assertEquals(a, Surface.OTHER, tt("$AWEME.$a", before = Surface.FEED))
        assertEquals(Surface.OTHER, tt(main, field = true))
    }

    @Test fun coversWhileLoading() {
        assertEquals(Surface.FEED, tt("$AWEME.splash.SplashActivity"))
        assertEquals(Surface.FEED, tt(main, nav("Strona główna")))
        assertEquals(Surface.OTHER, tt(null))
        assertEquals(Surface.FEED, tt(null, nav("Strona główna") + top("Dla Ciebie")))
    }

    @Test fun hiddenBarsKeepWhatWasThere() {
        assertEquals("czysty ekran na Obserwowanych", Surface.OTHER, tt(main, before = Surface.OTHER))
        assertEquals(Surface.FEED, tt(main, before = Surface.FEED))
    }

    @Test fun unreadCountIsPartOfTheLabel() {
        assertEquals(Surface.OTHER, tt(main, listOf(Tab("Home", false, false, 0.1f), Tab("Inbox, 4 unread", false, true, 0.7f))))
    }

    @Test fun missingSelectionStillWorks() {
        assertEquals("zakładki u góry są tylko na Głównej", Surface.FEED, tt(main, nav(null) + top(null)))
        assertEquals(Surface.OTHER, tt(main, nav(null), before = Surface.FEED))
    }

    @Test fun unknownLanguageGoesByPosition() {
        val names = arrayOf("Inicio", "Amigos", "Bandeja", "Perfil")
        assertEquals(Surface.FEED, tt(main, nav("Inicio", *names)))
        assertEquals(Surface.OTHER, tt(main, nav("Bandeja", *names)))
    }
}

class MachineTest {
    private val rules = Rules(shorts = true, tiktok = true, askSeconds = 300)
    private val m = Machine()
    private var now = 1_000_000L

    /** Ogląda [surface] przez [seconds], zerkając co pół sekundy; zwraca ostatnią decyzję. */
    private fun watch(surface: Surface, seconds: Int, r: Rules = rules): Act {
        var a = Act.NOTHING
        repeat(seconds * 2) { now += 500; a = m.seeTikTok(surface, now, r) }
        return a
    }

    @Test fun shorts() {
        assertEquals(Act.BLOCK_SHORTS, m.seeYouTube(Surface.SHORTS, rules))
        assertEquals(Act.UNCOVER, m.seeYouTube(Surface.OTHER, rules))
        assertEquals(Act.UNCOVER, m.seeYouTube(Surface.SHORTS, rules.copy(shorts = false)))
        assertEquals(Act.UNCOVER, m.seeYouTube(Surface.SHORTS, rules.copy(paused = true)))
    }

    @Test fun coversFeedAndNothingElse() {
        assertEquals(Act.COVER_FEED, watch(Surface.FEED, 1))
        assertEquals(Act.UNCOVER, watch(Surface.OTHER, 1))
        assertEquals(Act.COVER_FEED, watch(Surface.FEED, 1))
        assertEquals(Act.UNCOVER, watch(Surface.FEED, 1, rules.copy(tiktok = false)))
        assertEquals(Act.UNCOVER, watch(Surface.FEED, 1, rules.copy(paused = true)))
    }

    @Test fun asksEveryFiveMinutes() {
        assertEquals(Act.UNCOVER, watch(Surface.OTHER, 299))
        assertEquals(Act.ASK, watch(Surface.OTHER, 3))
        assertEquals("bez odpowiedzi pyta dalej", Act.ASK, watch(Surface.OTHER, 1))
        m.restart()
        assertEquals(Act.UNCOVER, watch(Surface.OTHER, 298))
        assertEquals(Act.ASK, watch(Surface.OTHER, 4))
    }

    @Test fun coveredTimeDoesNotCount() {
        watch(Surface.OTHER, 200)
        assertEquals(Act.COVER_FEED, watch(Surface.FEED, 400))
        assertEquals(Act.UNCOVER, watch(Surface.OTHER, 90))
        assertEquals(Act.ASK, watch(Surface.OTHER, 15))
    }

    @Test fun awayTimeDoesNotCount() {
        watch(Surface.OTHER, 200)
        now += 60_000  // zgaszony ekran bez wywołania away()
        assertEquals(Act.UNCOVER, watch(Surface.OTHER, 90))
        m.away(); now += 120_000
        assertEquals(Act.ASK, watch(Surface.OTHER, 15))
    }

    @Test fun longBreakStartsNewVisit() {
        assertEquals(Act.UNCOVER, watch(Surface.OTHER, 299))
        now += Machine.FORGET_MS + 1
        assertEquals(Act.UNCOVER, watch(Surface.OTHER, 299))
    }

    @Test fun countsSecondsForStats() {
        watch(Surface.OTHER, 61); watch(Surface.FEED, 30)
        assertEquals(60L, m.takeWatchedSeconds().coerceAtMost(60))
        assertEquals(0L, m.takeWatchedSeconds())
    }
}
