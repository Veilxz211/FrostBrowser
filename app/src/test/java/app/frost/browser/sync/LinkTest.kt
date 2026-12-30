package app.frost.browser.sync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LinkTest {
    /** rust/frost/src/link.rs prints the same ones (`numbers_for_the_other_side`). */
    @Test fun numbersOfTheOtherSide() {
        val t = transcript("frost link 1".toByteArray(), "ab".toByteArray(), "ż".toByteArray())
        assertEquals("2c3216cf464f72a7f92fcc117643b3879f1d558a96a621bfa9ab9ca87ca5ead1", t.hex())
        assertEquals("416110", digits(t))
        val k = ByteArray(32) { 1 }
        val m = Seal(k, true, "x".toByteArray(), "y".toByteArray()).close("hej".toByteArray())
        assertEquals("9e8971e10516db215d3f2ea65584be82a53f4f", m.hex())
        assertEquals("hej", String(Seal(k, false, "x".toByteArray(), "y".toByteArray()).open(m)))
    }

    @Test fun strangersLearnNothing() {
        val l = Link("b2", "Telefon", 47990) {}
        assertNull(l.reply(JSONObject().put("frost", 1).put("ask", "pair"), 5))
        l.start(Link.Peer("a1", "PC", ByteArray(32) { 7 }.hex()))
        fun ask(b: Byte) = JSONObject().put("frost", 1).put("ask", "hello").put("n", "ab").put("tag", mac(ByteArray(32) { b }, "find".toByteArray(), "ab".toByteArray()).copyOf(16).hex())
        assertNull(l.reply(ask(8), 5))
        assertNotNull(l.reply(ask(7), 5))
        l.stop()
    }

    @Test(expected = IllegalArgumentException::class) fun aPointFromSomewhereElse() {
        val pair = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        Curve.agree(pair.private, byteArrayOf(4) + ByteArray(64) { 3 })
    }

    /**
     * The whole way with the other end in Rust: FROST_PC=…/rust/target/release/examples/pc
     * (`cargo build --release -p frost --example pc`). Without it there is nobody to talk to.
     */
    @Test fun aRealComputer() {
        val pc = System.getenv("FROST_PC")
        org.junit.Assume.assumeTrue(pc != null)
        val news = java.util.concurrent.LinkedBlockingQueue<Link.News>()
        fun <T : Link.News> until(c: Class<T>, ok: (T) -> Boolean = { true }): T {
            while (true) { val n = news.poll(15, java.util.concurrent.TimeUnit.SECONDS) ?: error("no $c"); if (c.isInstance(n) && ok(c.cast(n)!!)) return c.cast(n)!! }
        }
        fun heard(k: String) = until(Link.News.Msg::class.java) { it.v.optString("k") == k }.v
        val out = java.io.File.createTempFile("frost-pc", ".txt")
        val p = ProcessBuilder(pc, "25").redirectErrorStream(true).redirectOutput(out).start()
        val a = Link("b2", "Telefon") { news.add(it) }
        a.start(null); a.wait(true)
        val code = until(Link.News.Code::class.java)
        assertEquals("KOMPUTER", code.name)
        a.answer(true)
        val peer = until(Link.News.Paired::class.java).peer
        until(Link.News.Up::class.java)
        assertEquals("Szron – Wikipedia", heard("tabs").getJSONArray("tabs").getJSONObject(0).getString("title"))
        assertEquals("zażółć gęślą jaźń", heard("text").getString("text"))
        val long = "ż".repeat(300_000)
        a.send(JSONObject().put("k", "text").put("id", "1").put("text", long))
        assertEquals("1", heard("ack").getString("id"))
        // Frost leaves the screen and comes back at once
        a.stop()
        val b = Link("b2", "Telefon") { news.add(it) }
        news.clear(); b.start(peer)
        until(Link.News.Up::class.java)
        assertEquals(0, heard("me").getInt("have"))
        b.stop(); p.destroy()
        val said = out.readText()
        org.junit.Assert.assertTrue(said, "digits ${code.code}" in said && long in said && "NotPaired" !in said)
    }
}
