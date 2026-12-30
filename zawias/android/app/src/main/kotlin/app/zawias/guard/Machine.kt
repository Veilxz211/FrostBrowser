package app.zawias.guard

/** Co usługa ma zrobić po obejrzeniu ekranu. */
enum class Act { NOTHING, BLOCK_SHORTS, BLOCK_FEED, ASK, COVER_SEARCH, UNCOVER, SEARCH_FAILED }

data class Rules(val shorts: Boolean, val tiktok: Boolean, val shared: Boolean, val askSeconds: Long, val paused: Boolean = false)

/**
 * Pamięta, co się działo w TikToku i YouTubie. Dostaje kolejne obrazy ekranu i mówi, co zrobić.
 * Czas w milisekundach z zegara, który idzie też w uśpieniu.
 */
class Machine {
    private var last = 0L                // poprzedni obraz TikToka
    private var lastTikTok = 0L
    private var searchedAt = 0L          // kiedy ostatnio widać było wyszukiwarkę
    private var expectUntil = 0L         // do kiedy czekamy, aż TikTok otworzy wyszukiwanie z bramki
    private var asked = false            // pytanie czeka na odpowiedź
    var watched = 0L; private set        // ile trwa już ta wizyta od ostatniego pytania
    var query: String? = null; private set
    /** Czas w TikToku od ostatniego odbioru, do statystyk dnia. */
    private var unreported = 0L

    fun takeWatchedSeconds(): Long { val s = unreported / 1000; unreported -= s * 1000; return s }

    /** Z bramki poszło szukanie; TikTok ma chwilę, żeby je pokazać. */
    fun expectSearch(text: String, now: Long, patience: Int = 1) { query = text.ifBlank { null }; expectUntil = now + SEARCH_MS * patience }

    fun moreTime() { asked = false; watched = 0 }

    fun finish() { asked = false; watched = 0; searchedAt = 0; query = null; expectUntil = 0 }

    /** Na wierzchu jest coś innego niż TikTok i YouTube albo nasz własny ekran. */
    fun away() { last = 0 }

    fun seeYouTube(surface: Surface, rules: Rules): Act {
        last = 0
        return if (surface == Surface.SHORTS && rules.shorts && !rules.paused) Act.BLOCK_SHORTS else Act.UNCOVER
    }

    fun seeTikTok(surface: Surface, now: Long, rules: Rules): Act {
        if (lastTikTok != 0L && now - lastTikTok > FORGET_MS) {
            last = 0; watched = 0; asked = false; searchedAt = 0
            if (now >= expectUntil) query = null
        }
        val step = if (last == 0L) 0 else (now - last).coerceIn(0, MAX_STEP_MS)
        last = now; lastTikTok = now
        if (!rules.tiktok || rules.paused) { expectUntil = 0; return Act.UNCOVER }

        if (expectUntil != 0L) {
            when {
                surface == Surface.SEARCH || surface == Surface.DETAIL -> expectUntil = 0
                now >= expectUntil -> { expectUntil = 0; return Act.SEARCH_FAILED }
                else -> return Act.COVER_SEARCH
            }
        }
        if (surface == Surface.SEARCH) searchedAt = now
        val passed = searchedAt != 0L
        val blocked = when (surface) {
            Surface.FEED, Surface.LIVE -> true
            Surface.DETAIL -> !passed && !rules.shared
            else -> false
        }
        if (blocked) { if (surface == Surface.FEED) searchedAt = 0; return Act.BLOCK_FEED }
        watched += step; unreported += step
        if (asked || watched >= rules.askSeconds * 1000) { asked = true; return Act.ASK }
        return Act.UNCOVER
    }

    companion object {
        const val SEARCH_MS = 8_000L
        /** Po takiej przerwie to już nowa wizyta. */
        const val FORGET_MS = 10 * 60_000L
        /** Dłuższa luka między obrazami to zgaszony ekran albo inna aplikacja, nie oglądanie. */
        const val MAX_STEP_MS = 3_000L
    }
}
