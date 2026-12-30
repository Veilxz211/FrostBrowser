package app.zawias

import app.zawias.guard.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val TT = "com.zhiliaoapp.musically"
private const val YT = "com.google.android.youtube"
private const val AWEME = "com.ss.android.ugc.aweme"

class ClassifierTest {
    private fun tt(activity: String?, tabs: Set<String> = emptySet(), field: Boolean = false) =
        classify(Scene(TT, activity, tabs = tabs, searchField = field))

    @Test fun shortsOnlyWhenPlayerIsOpen() {
        assertEquals(Surface.SHORTS, classify(Scene(YT, bigViews = setOf("reel_recycler"))))
        assertEquals(Surface.OTHER, classify(Scene(YT, "com.google.android.apps.youtube.app.watchwhile.MainActivity")))
        assertEquals(Surface.SHORTS, classify(Scene("app.revanced.android.youtube", bigViews = setOf("reel_time_bar"))))
        assertEquals(Surface.OTHER, classify(Scene("com.android.chrome", bigViews = setOf("reel_recycler"))))
    }

    @Test fun tiktokScreens() {
        assertEquals(Surface.FEED, tt("$AWEME.splash.SplashActivity"))
        assertEquals(Surface.FEED, tt("$AWEME.main.MainActivity"))
        assertEquals(Surface.FEED, tt("$AWEME.homepage.msadapt.DoubleFragmentMainActivity"))
        assertEquals(Surface.SEARCH, tt("$AWEME.search.pages.core.ui.activity.SearchResultActivity"))
        assertEquals(Surface.DETAIL, tt("$AWEME.detail.ui.DetailActivity"))
        assertEquals(Surface.LIVE, tt("$AWEME.live.LivePlayActivity"))
        assertEquals(Surface.OTHER, tt("$AWEME.account.login.v2.ui.SignUpOrLoginActivity"))
        assertEquals(Surface.OTHER, tt("$AWEME.deeplink.DeepLinkActivityV2"))
    }

    @Test fun searchInsideMainActivityIsSearch() {
        assertEquals(Surface.SEARCH, tt("$AWEME.main.MainActivity", field = true))
        assertEquals(Surface.FEED, tt("$AWEME.main.MainActivity", setOf("Główna", "Profil"), field = true))
    }

    @Test fun unknownActivityFallsBackToLabels() {
        assertEquals(Surface.FEED, tt(null, setOf("Główna", "Skrzynka odbiorcza", "Profil")))
        assertEquals(Surface.FEED, tt(null, setOf("For You", "Following")))
        assertEquals(Surface.OTHER, tt(null))
        assertEquals(Surface.SEARCH, tt(null, field = true))
    }
}

class MachineTest {
    private val rules = Rules(shorts = true, tiktok = true, shared = false, askSeconds = 300)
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

    @Test fun feedIsBlockedAndSearchIsNot() {
        assertEquals(Act.BLOCK_FEED, watch(Surface.FEED, 1))
        assertEquals(Act.UNCOVER, watch(Surface.SEARCH, 1))
        assertEquals(Act.UNCOVER, watch(Surface.DETAIL, 1))
        assertEquals(Act.BLOCK_FEED, watch(Surface.LIVE, 1))
        assertEquals(Act.BLOCK_FEED, watch(Surface.FEED, 1))
    }

    @Test fun videoWithoutSearchingIsBlocked() {
        assertEquals(Act.BLOCK_FEED, watch(Surface.DETAIL, 1))
        assertEquals(Act.UNCOVER, watch(Surface.DETAIL, 1, rules.copy(shared = true)))
        watch(Surface.SEARCH, 1); watch(Surface.FEED, 1)  // karta główna kasuje przepustkę
        assertEquals(Act.BLOCK_FEED, watch(Surface.DETAIL, 1))
    }

    @Test fun asksEveryFiveMinutes() {
        assertEquals(Act.UNCOVER, watch(Surface.SEARCH, 299))
        assertEquals(Act.ASK, watch(Surface.DETAIL, 3))
        assertEquals("bez odpowiedzi pyta dalej", Act.ASK, watch(Surface.DETAIL, 1))
        m.moreTime()
        assertEquals(Act.UNCOVER, watch(Surface.DETAIL, 298))
        assertEquals(Act.ASK, watch(Surface.DETAIL, 4))
        m.finish()
        assertEquals(Act.BLOCK_FEED, watch(Surface.DETAIL, 1))
    }

    @Test fun awayTimeDoesNotCount() {
        watch(Surface.SEARCH, 200)
        now += 60_000  // zgaszony ekran bez wywołania away()
        assertEquals(Act.UNCOVER, watch(Surface.SEARCH, 90))
        m.away(); now += 120_000
        assertEquals(Act.ASK, watch(Surface.SEARCH, 15))
    }

    @Test fun longBreakStartsNewVisit() {
        m.expectSearch("pierogi", now)
        assertEquals(Act.UNCOVER, watch(Surface.SEARCH, 299))
        assertEquals("pierogi", m.query)
        now += Machine.FORGET_MS + 1
        assertEquals(Act.UNCOVER, watch(Surface.SEARCH, 299))
        assertNull(m.query)
    }

    @Test fun waitsForSearchFromGate() {
        watch(Surface.FEED, 1)
        m.expectSearch("jak zszyć guzik", now)
        assertEquals(Act.COVER_SEARCH, watch(Surface.FEED, 2))
        assertEquals(Act.COVER_SEARCH, watch(Surface.OTHER, 1))
        assertEquals(Act.UNCOVER, watch(Surface.SEARCH, 1))
        assertEquals(Act.BLOCK_FEED, watch(Surface.FEED, 1))
    }

    @Test fun tellsWhenSearchDidNotOpen() {
        m.expectSearch("x", now)
        var failed = 0
        repeat(30) { now += 500; if (m.seeTikTok(Surface.FEED, now, rules) == Act.SEARCH_FAILED) failed++ }
        assertEquals(1, failed)
        assertEquals(Act.BLOCK_FEED, m.seeTikTok(Surface.FEED, now, rules))
    }

    @Test fun expectingSearchSurvivesLongBreak() {
        watch(Surface.SEARCH, 10); now += Machine.FORGET_MS * 2
        m.expectSearch("mapa", now); now += 500
        assertEquals(Act.COVER_SEARCH, m.seeTikTok(Surface.FEED, now, rules))
        assertEquals("mapa", m.query)
    }

    @Test fun countsSecondsForStats() {
        watch(Surface.SEARCH, 61); watch(Surface.FEED, 30)
        assertEquals(60L, m.takeWatchedSeconds().coerceAtMost(60))
        assertEquals(0L, m.takeWatchedSeconds())
    }
}
