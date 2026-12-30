package app.zawias.link

import app.zawias.core.Db
import app.zawias.core.Device
import app.zawias.core.Game
import app.zawias.core.Session
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.Base64

const val PORT = 48653
const val PC_PORT = 48654
const val HELLO = "ZAWIAS1"

class Icon(val game: String, val type: String, val bytes: ByteArray)

/** Coś, co warto pokazać: zaczęta albo skończona sesja. */
sealed interface LinkEvent {
    data class Started(val session: Session) : LinkEvent
    data class Ended(val session: Session) : LinkEvent
    data class Cancelled(val id: String) : LinkEvent
    data class Paired(val device: Device) : LinkEvent
}

class Answer(val reply: String, val db: Db, val icons: List<Icon> = emptyList(), val event: LinkEvent? = null)

/** Jedno połączenie z konsolą albo komputerem. Czysta logika: linia i stan wchodzą, odpowiedź i nowy stan wychodzą. */
class Conversation(
    private val phoneName: String,
    private val ip: String,
    private val pairingOpen: () -> Boolean,
    private val clock: () -> Long,
    private val newToken: () -> String,
) {
    private var device: Device? = null
    private var offset = 0L

    fun handle(line: String, db: Db): Answer {
        val m = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return no(db, "json")
        val type = m.text("type")
        if (type == "hello") return hello(m, db)
        val dev = device?.takeIf { d -> db.devices.any { it.id == d.id } } ?: return no(db, "hello")
        val id = m.text("session").take(64).ifEmpty { return no(db, "session") }
        val old = db.sessions.find { it.id == id }
        if (old != null && old.device != dev.id) return no(db, "session")
        return when (type) {
            "start" -> start(m, db, dev, id, old)
            "end" -> end(m, db, dev, id, old)
            "cancel" -> ok(db.copy(sessions = db.sessions.filter { it.id != id }), event = LinkEvent.Cancelled(id))
            else -> no(db, "type")
        }
    }

    private fun hello(m: JsonObject, db: Db): Answer {
        val id = m.text("device").take(64)
        val kind = m.text("kind").take(16)
        if (id.isEmpty() || kind.isEmpty()) return no(db, "device")
        offset = m.long("now")?.let { clock() - it } ?: 0
        val known = db.devices.find { it.id == id }
        val trusted = known != null && known.token == m.text("token")
        val open = pairingOpen() || db.waiting?.kind == kind || db.devices.none { it.kind == kind }
        if (!trusted && !open) return no(db, "unpaired")
        val d = Device(
            id, kind, m.text("name").take(40).ifEmpty { kind }, if (trusted) known.token else newToken(), clock(), ip,
            m.text("mac").take(17).ifEmpty { known?.mac.orEmpty() },
        )
        device = d
        val next = db.copy(devices = db.devices.filter { it.id != id } + d)
        val reply = buildJsonObject {
            put("ok", true); put("token", d.token); put("phone", phoneName)
            db.waiting?.let { put("waiting", it.kind) }
        }
        return Answer(reply.toString(), next, event = if (trusted) null else LinkEvent.Paired(d))
    }

    private fun start(m: JsonObject, db: Db, dev: Device, id: String, old: Session?): Answer {
        if (old != null) return ok(db)  // powtórka
        val s = Session(id, dev.id, dev.kind, phoneTime(m.long("started")))
        // Niedokończona sesja tego samego urządzenia nie może trwać w nieskończoność.
        val rest = db.sessions.map { if (it.device == dev.id && it.end == null) it.copy(end = maxOf(it.start, s.start), byHand = true) else it }
        return ok(db.copy(sessions = rest + s, waiting = null), event = LinkEvent.Started(s))
    }

    private fun end(m: JsonObject, db: Db, dev: Device, id: String, old: Session?): Answer {
        val icons = ArrayList<Icon>()
        val games = (m["games"] as? JsonArray).orEmpty().take(64).mapNotNull { e ->
            val g = e as? JsonObject ?: return@mapNotNull null
            val gid = g.text("id").take(64).ifEmpty { return@mapNotNull null }
            g.text("icon").takeIf { it.length in 1..400_000 }?.let { b64 ->
                runCatching { Base64.getDecoder().decode(b64) }.getOrNull()?.let { icons += Icon(gid, g.text("iconType"), it) }
            }
            Game(gid, g.text("name").take(120).ifEmpty { "Gra $gid" }, (g.long("seconds") ?: 0).coerceIn(0, 7 * 86400))
        }.sortedByDescending { it.seconds }
        val start = phoneTime(m.long("started"))
        val s = Session(id, dev.id, dev.kind, start, maxOf(start, phoneTime(m.long("ended"))),
            (m["exact"] as? JsonPrimitive)?.booleanOrNull == true, games, note = old?.note.orEmpty())
        val repeated = old != null && old == s
        val waiting = db.waiting?.takeIf { old != null || it.kind != dev.kind }
        return ok(db.copy(sessions = db.sessions.filter { it.id != id } + s, waiting = waiting), icons, if (repeated) null else LinkEvent.Ended(s))
    }

    private fun phoneTime(t: Long?): Long = if (t == null) clock() else (t + offset).coerceAtMost(clock())

    private fun ok(db: Db, icons: List<Icon> = emptyList(), event: LinkEvent? = null) = Answer("""{"ok":true}""", db, icons, event)
    private fun no(db: Db, why: String) = Answer("""{"ok":false,"error":"$why"}""", db)
}

private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.doubleOrNull?.toLong()

/** Odpowiedź na pytanie z sieci albo null, gdy to nie do nas. */
fun discoveryReply(text: String, phoneName: String): String? =
    if (text.trim() == "$HELLO ?phone") "$HELLO phone $phoneName" else null
