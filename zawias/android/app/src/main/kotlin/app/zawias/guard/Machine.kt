package app.zawias.guard

/** Co usługa ma zrobić po obejrzeniu ekranu. */
enum class Act { NOTHING, BLOCK_SHORTS, COVER_FEED, ASK, UNCOVER }

data class Rules(val shorts: Boolean, val tiktok: Boolean, val askSeconds: Long, val paused: Boolean = false)

/**
 * Pamięta, co się działo w TikToku i YouTubie. Dostaje kolejne obrazy ekranu i mówi, co zrobić.
 * Czas w milisekundach z zegara, który idzie też w uśpieniu.
 */
class Machine {
    private var last = 0L                // poprzedni obraz TikToka
    private var lastTikTok = 0L
    private var asked = false            // pytanie czeka na odpowiedź
    var watched = 0L; private set        // ile trwa już ta wizyta od ostatniego pytania
    /** Czas w TikToku od ostatniego odbioru, do statystyk dnia. */
    private var unreported = 0L

    fun takeWatchedSeconds(): Long { val s = unreported / 1000; unreported -= s * 1000; return s }

    /** Pytanie odpowiedziane: liczymy od nowa. */
    fun restart() { asked = false; watched = 0 }

    /** Na wierzchu jest coś innego niż TikTok i YouTube albo nasz własny ekran. */
    fun away() { last = 0 }

    fun seeYouTube(surface: Surface, rules: Rules): Act {
        last = 0
        return if (surface == Surface.SHORTS && rules.shorts && !rules.paused) Act.BLOCK_SHORTS else Act.UNCOVER
    }

    fun seeTikTok(surface: Surface, now: Long, rules: Rules): Act {
        if (lastTikTok != 0L && now - lastTikTok > FORGET_MS) { last = 0; restart() }
        val step = if (last == 0L) 0 else (now - last).coerceIn(0, MAX_STEP_MS)
        last = now; lastTikTok = now
        if (!rules.tiktok || rules.paused) return Act.UNCOVER
        // Pod zasłoną nie ma czego oglądać, więc czas stoi.
        if (surface == Surface.FEED) return Act.COVER_FEED
        watched += step; unreported += step
        if (asked || watched >= rules.askSeconds * 1000) { asked = true; return Act.ASK }
        return Act.UNCOVER
    }

    companion object {
        /** Po takiej przerwie to już nowa wizyta. */
        const val FORGET_MS = 10 * 60_000L
        /** Dłuższa luka między obrazami to zgaszony ekran albo inna aplikacja, nie oglądanie. */
        const val MAX_STEP_MS = 3_000L
    }
}
