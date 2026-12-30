package app.zawias

import app.zawias.core.*
import app.zawias.link.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ProtocolTest {
    private var now = 2_000_000_000L
    private var pairing = false
    private var tokens = 0
    private var db = Db()
    private fun talk() = Conversation("Telefon", "192.168.0.5", { pairing }, { now }, { "t${++tokens}" })
    private fun Conversation.say(line: String): Answer = handle(line, db).also { db = it.db }
    private fun hello(id: String = "3ds-1", kind: String = "3ds", token: String = "", at: Long = now) =
        """{"v":1,"type":"hello","device":"$id","kind":"$kind","name":"New 3DS","token":"$token","now":$at}"""

    @Test fun wholeSessionWithForeignClock() {
        val console = now + 3600  // konsola spieszy się o godzinę
        val c = talk()
        db = db.copy(waiting = Waiting(KIND_3DS, now))
        assertEquals("""{"ok":true,"token":"t1","phone":"Telefon","waiting":"3ds"}""", c.say(hello(at = console)).reply)
        assertTrue(c.say("""{"type":"start","session":"s","started":$console}""").event is LinkEvent.Started)
        assertNull(db.waiting)
        assertEquals(now, db.active!!.start)
        now += 3000
        val a = c.say("""{"type":"end","session":"s","started":$console,"ended":${console + 3000},"exact":true,"games":[
            {"id":"a","name":"Mario","seconds":600},{"id":"b","name":"Zelda","seconds":1800,"iconType":"rgb565-48","icon":"AAEC"}]}""".replace("\n", ""))
        assertEquals("""{"ok":true}""", a.reply)
        assertEquals(1, a.icons.size)
        assertEquals("b", a.icons[0].game)
        val s = db.done.single()
        assertEquals(listOf("Zelda", "Mario"), s.games.map { it.name })
        assertEquals(2400L, s.seconds(now))
        assertEquals(3000L, s.end!! - s.start)
        assertNull(db.active)
    }

    @Test fun repeatsAreHarmless() {
        val c = talk(); c.say(hello())
        repeat(3) { c.say("""{"type":"start","session":"s","started":$now}""") }
        assertEquals(1, db.sessions.size)
        val end = """{"type":"end","session":"s","started":$now,"ended":$now,"exact":false,"games":[]}"""
        assertNotNull(c.say(end).event); assertNull(c.say(end).event)
        c.say("""{"type":"start","session":"s","started":$now}""")
        assertNull("spóźniony start nie otwiera skończonej sesji", db.active)
    }

    @Test fun endWithoutStartIsSaved() {
        val c = talk(); c.say(hello()); now += 100
        c.say("""{"type":"end","session":"z","started":${now - 60},"ended":$now,"exact":false,"games":[]}""")
        assertEquals(60L, db.done.single().seconds(now))
    }

    @Test fun consoleCorrectsManualEnd() {
        val c = talk(); c.say(hello()); val t = now
        c.say("""{"type":"start","session":"s","started":$t}""")
        db = db.edit("s") { it.copy(end = t + 10, byHand = true, note = "Nowy zamek") }
        now += 500
        c.say("""{"type":"end","session":"s","started":$t,"ended":$now,"exact":true,"games":[{"id":"a","name":"M","seconds":420}]}""")
        val s = db.done.single()
        assertFalse(s.byHand); assertEquals(420L, s.seconds(now)); assertEquals("Nowy zamek", s.note)
    }

    @Test fun strangersAreRefused() {
        talk().say(hello())
        assertEquals("""{"ok":false,"error":"unpaired"}""", talk().say(hello("3ds-2")).reply)
        assertEquals("""{"ok":false,"error":"unpaired"}""", talk().say(hello(token = "zły")).reply)
        assertTrue("\"ok\":true" in talk().say(hello(token = "t1")).reply)
        pairing = true
        assertTrue("\"ok\":true" in talk().say(hello("3ds-2")).reply)
        pairing = false
        assertTrue("pierwszy komputer paruje się sam", "\"ok\":true" in talk().say(hello("pc-1", "pc")).reply)
        assertEquals("""{"ok":false,"error":"hello"}""", talk().say("""{"type":"cancel","session":"s"}""").reply)
    }

    @Test fun sessionOfAnotherDeviceIsSafe() {
        val a = talk(); a.say(hello()); a.say("""{"type":"start","session":"s","started":$now}""")
        val b = talk(); b.say(hello("pc-1", "pc"))
        assertTrue("false" in b.say("""{"type":"cancel","session":"s"}""").reply)
        assertNotNull(db.active)
        a.say("""{"type":"cancel","session":"s"}"""); assertTrue(db.sessions.isEmpty())
    }

    @Test fun newStartClosesForgottenSession() {
        val c = talk(); c.say(hello())
        c.say("""{"type":"start","session":"s1","started":$now}"""); now += 50
        c.say("""{"type":"start","session":"s2","started":$now}""")
        assertEquals("s2", db.active!!.id); assertEquals(1, db.done.size)
    }

    @Test fun rubbish() {
        val c = talk()
        for (x in listOf("", "[]", "{", "{\"type\":5}", "null", "{\"type\":\"hello\",\"device\":{}}")) assertTrue("false" in c.say(x).reply)
        c.say(hello())
        assertTrue("true" in c.say("""{"type":"end","session":"q","started":"x","games":[1,{"id":""},{"id":"g","seconds":-5,"icon":"@@@"}]}""").reply)
        assertEquals(0L, db.done.single().games.single().seconds)
    }

    @Test fun discovery() {
        assertEquals("ZAWIAS1 phone Telefon", discoveryReply("ZAWIAS1 ?phone\n", "Telefon"))
        assertNull(discoveryReply("ZAWIAS1 ?pc", "Telefon"))
    }
}

class WordsTest {
    @Test fun durations() {
        assertEquals("0\u00A0min", duration(0)); assertEquals("mniej niż minuta", duration(59))
        assertEquals("1\u00A0h", duration(3600)); assertEquals("2\u00A0h 57\u00A0min", duration(2 * 3600 + 57 * 60 + 3))
    }

    @Test fun plurals() {
        assertEquals(listOf("1 raz", "3 razy", "12 razy", "22 razy"), listOf(1, 3, 12, 22).map { plural(it, "raz", "razy", "razy") })
        assertEquals("112 sesji", plural(112, "sesja", "sesje", "sesji")); assertEquals("0 sesji", plural(0, "sesja", "sesje", "sesji"))
    }

    @Test fun week() {
        val today = LocalDate.of(2026, 5, 10)
        val noon = today.atTime(12, 0).toEpochSecond(ZoneOffset.UTC)
        val db = Db(sessions = listOf(
            Session("a", "d", KIND_3DS, noon, noon + 60), Session("b", "d", KIND_3DS, noon, noon + 30),
            Session("c", "d", KIND_3DS, noon - 6 * 86400, noon - 6 * 86400 + 7), Session("d", "d", KIND_3DS, noon - 7 * 86400, noon)))
        val w = db.playPerDay(today, now = noon, zone = ZoneOffset.UTC)
        assertEquals(listOf(7L, 0L, 0L, 0L, 0L, 0L, 90L), w.map { it.second })
    }

    @Test fun days() {
        val t = LocalDate.of(2026, 5, 10)
        assertEquals("Dzisiaj", dayName(t, t)); assertEquals("Wczoraj", dayName(t.minusDays(1), t))
        assertEquals("Piątek", dayName(t.minusDays(2), t)); assertEquals("Piątek, 1 maja", dayName(t.minusDays(9), t))
        assertEquals("w piątek", whenWord(t.minusDays(2), t))
    }
}
