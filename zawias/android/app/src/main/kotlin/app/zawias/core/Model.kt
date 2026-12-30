package app.zawias.core

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val KIND_3DS = "3ds"
const val KIND_PC = "pc"

@Serializable
data class Game(val id: String, val name: String, val seconds: Long)

/** Jedna sesja grania. [end] równe null znaczy, że jeszcze trwa. Czasy w sekundach według zegara telefonu. */
@Serializable
data class Session(
    val id: String,
    val device: String,
    val kind: String,
    val start: Long,
    val end: Long? = null,
    val exact: Boolean = false,
    val games: List<Game> = emptyList(),
    /** Zamknięta przyciskiem na telefonie; prawdziwy koniec z konsoli może ją jeszcze poprawić. */
    val byHand: Boolean = false,
    val note: String = "",
) {
    /** Czas grania: suma gier z historii systemu, a gdy jej nie ma, czas od startu do końca. */
    fun seconds(now: Long): Long = when {
        end == null -> (now - start).coerceAtLeast(0)
        exact -> games.sumOf { it.seconds }
        else -> (end - start).coerceAtLeast(0)
    }
}

@Serializable
data class Device(
    val id: String,
    val kind: String,
    val name: String,
    val token: String,
    val seen: Long,
    val ip: String = "",
    /** Adres karty sieciowej komputera, żeby dało się go obudzić. */
    val mac: String = "",
)

@Serializable
data class Waiting(val kind: String, val since: Long)

@Serializable
data class DayStat(val shorts: Int = 0, val feeds: Int = 0, val tiktok: Long = 0, val finished: Int = 0)

@Serializable
enum class Look { AUTO, LIGHT, DARK }

@Serializable
data class Prefs(
    val blockShorts: Boolean = true,
    val blockTikTok: Boolean = true,
    /** Film otwarty z linku od znajomego, bez szukania. */
    val allowShared: Boolean = false,
    val askMinutes: Int = 5,
    val look: Look = Look.AUTO,
    val onboarded: Boolean = false,
    val screenOff: Boolean = false,
    val phoneName: String = "",
)

@Serializable
data class Db(
    val sessions: List<Session> = emptyList(),
    val devices: List<Device> = emptyList(),
    val prefs: Prefs = Prefs(),
    val waiting: Waiting? = null,
    val days: Map<String, DayStat> = emptyMap(),
    /** Blokada wstrzymana do tej chwili (sekundy). */
    val pausedUntil: Long = 0,
) {
    val active: Session? get() = sessions.filter { it.end == null }.maxByOrNull { it.start }
    val done: List<Session> get() = sessions.filter { it.end != null }
    fun device(kind: String): Device? = devices.filter { it.kind == kind }.maxByOrNull { it.seen }
    fun day(date: LocalDate): DayStat = days[date.toString()] ?: DayStat()

    /** Ostatnio grana gra, do przypomnienia przy bramce. */
    fun lastGame(kind: String? = null): Pair<Session, Game>? = done
        .filter { (kind == null || it.kind == kind) && it.games.isNotEmpty() }
        .maxByOrNull { it.start }
        ?.let { s -> s to s.games.maxBy { it.seconds } }

    fun onDay(date: LocalDate, change: (DayStat) -> DayStat): Db {
        val key = date.toString()
        val oldest = date.minusDays(90).toString()
        return copy(days = days.filterKeys { it >= oldest } + (key to change(days[key] ?: DayStat())))
    }

    fun edit(id: String, change: (Session) -> Session): Db =
        copy(sessions = sessions.map { if (it.id == id) change(it) else it })
}

const val WAITING_SECONDS = 30 * 60L

fun nowSeconds(): Long = System.currentTimeMillis() / 1000
fun dateOf(seconds: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochSecond(seconds).atZone(zone).toLocalDate()

/** Ile sekund grania przypada na każdy z ostatnich [days] dni, od najstarszego. Sesja liczy się do dnia, w którym się zaczęła. */
fun Db.playPerDay(today: LocalDate, days: Int = 7, now: Long = nowSeconds(), zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, Long>> {
    val sums = sessions.groupBy { dateOf(it.start, zone) }.mapValues { (_, s) -> s.sumOf { it.seconds(now) } }
    return (days - 1 downTo 0).map { today.minusDays(it.toLong()) }.map { it to (sums[it] ?: 0L) }
}
