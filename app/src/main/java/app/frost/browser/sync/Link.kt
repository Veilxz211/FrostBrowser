package app.frost.browser.sync

import org.json.JSONObject
import java.io.DataInputStream
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * The phone's end of the line to Frost on a computer in the same network: docs/link.md says how the
 * two meet and talk, rust/frost/src/link.rs is the other end. Nothing here needs Android, so it can
 * be tried out on a computer. [news] is called from the line's own thread.
 */
class Link(private val id: String, private val name: String, private val port: Int = PORT, private val news: (News) -> Unit) {

    companion object {
        const val PORT = 47815
        private const val MOST = 4 shl 20
        private const val SOON = 5_000
    }

    /** The computer, once the two have met. */
    data class Peer(val id: String, val name: String, val key: String)

    sealed interface News {
        /** Both screens show these digits now. */
        data class Code(val name: String, val code: String) : News
        data class Paired(val peer: Peer) : News
        data object NotPaired : News
        data object Up : News
        data object Down : News
        class Msg(val v: JSONObject) : News
    }

    private class Talk(val s: Socket, val seal: Seal) {
        var heard = now()
        var said = now()
        var live = false
        fun say(v: JSONObject): Boolean { said = now(); return runCatching { s.put(seal.close(v.toString().toByteArray())) }.isSuccess }
        fun end() { runCatching { s.close() } }
    }
    private class Meeting(val talk: Talk, val peer: Peer) { var mine = false; var theirs = false; val until = now() + 90_000 }

    private val jobs = LinkedBlockingQueue<() -> Unit>()
    @Volatile private var stopped = false
    @Volatile private var open = false
    @Volatile private var key: ByteArray? = null
    private var door: ServerSocket? = null
    @Volatile private var ear: DatagramSocket? = null
    // these belong to the worker, only closing is done from outside
    @Volatile private var talk: Talk? = null
    /** Called, but hasn't shown yet that it is the right one. */
    @Volatile private var caller: Talk? = null
    @Volatile private var meeting: Meeting? = null

    fun start(peer: Peer?) {
        key = peer?.key?.unhex()
        door = runCatching { listen(port) }.recoverCatching { listen(0) }.getOrNull()
        door?.let { d ->
            thread(isDaemon = true, name = "frost-link-door") { while (!stopped) { val s = runCatching { d.accept() }.getOrNull() ?: if (stopped) break else { Thread.sleep(200); continue }; jobs.add { runCatching { guest(s) }.onFailure { runCatching { s.close() } } } } }
            thread(isDaemon = true, name = "frost-link-ear") { hearQuestions(d.localPort) }
        }
        thread(isDaemon = true, name = "frost-link") { work() }
    }

    fun stop() {
        stopped = true
        runCatching { door?.close() }; runCatching { ear?.close() }
        jobs.add { }
        // (a closed line also frees a worker that is stuck writing to it)
        thread(isDaemon = true) { talk?.end(); caller?.end(); meeting?.talk?.end() }
    }

    /** Whether a computer may find this phone and meet it. */
    fun wait(on: Boolean) { jobs.add { open = on; if (!on) part() } }
    /** Whether the digits are the same. */
    fun answer(yes: Boolean) {
        jobs.add {
            val m = meeting ?: return@add
            m.talk.say(JSONObject().put("k", if (yes) "yes" else "no"))
            if (yes) { m.mine = true; agreed() } else part()
        }
    }
    fun send(v: JSONObject) { jobs.add { talk?.let { t -> if (t.live && !t.say(v)) hangUp() } } }

    private fun listen(at: Int) = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(at)) }

    private fun work() {
        while (!stopped) {
            val job = jobs.poll(if (talk != null || meeting != null) 4_000L else 600_000L, TimeUnit.MILLISECONDS)
            if (stopped) break
            job?.let { runCatching(it) }
            val t = talk
            if (t != null) {
                if (now() - t.heard > 50_000) hangUp()
                else if (now() - t.said > 18_000 && !t.say(JSONObject().put("k", "ping"))) hangUp()
            }
            if (meeting?.let { it.until <= now() } == true) part()
        }
        talk?.end(); caller?.end(); meeting?.talk?.end()
    }

    private fun hangUp() { val t = talk ?: return; talk = null; t.end(); if (t.live) news(News.Down) }
    private fun part() { val m = meeting ?: return; meeting = null; m.talk.end(); news(News.NotPaired) }
    private fun agreed() {
        val m = meeting?.takeIf { it.mine && it.theirs } ?: return
        // (the computer hangs up and calls anew; closing here could cut off the last word)
        meeting = null; open = false; key = m.peer.key.unhex()
        talk?.end(); talk = null
        news(News.Paired(m.peer))
    }

    // ---- questions from around

    private fun hearQuestions(tcp: Int) {
        // the ear from a moment ago may not have let go of the port yet
        var u: DatagramSocket? = null
        while (!stopped && u == null) { u = runCatching { DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(this@Link.port)) } }.getOrNull(); if (u == null) Thread.sleep(200) }
        ear = u ?: return
        val b = ByteArray(1024)
        while (!stopped) {
            val p = DatagramPacket(b, b.size)
            if (runCatching { u.receive(p) }.isFailure) { if (!stopped) Thread.sleep(100); continue }
            runCatching {
                val a = reply(JSONObject(String(b, 0, p.length)), tcp)?.toString()?.toByteArray() ?: return@runCatching
                u.send(DatagramPacket(a, a.size, p.socketAddress))
            }
        }
        u.close()
    }

    /** Strangers hear nothing, unless the phone was just told to wait for a computer. */
    internal fun reply(q: JSONObject, tcp: Int): JSONObject? {
        if (q.optInt("frost") != 1) return null
        return when (q.optString("ask")) {
            "pair" -> if (open) JSONObject().put("frost", 1).put("id", id).put("name", name).put("port", tcp) else null
            "hello" -> {
                val k = key ?: return null
                val n = q.optString("n")
                if (!MessageDigest.isEqual(mac(k, "find".toByteArray(), n.toByteArray()).copyOf(16), q.optString("tag").unhex())) return null
                JSONObject().put("frost", 1).put("n", n).put("port", tcp)
                    .put("tag", mac(k, "here".toByteArray(), n.toByteArray(), tcp.toString().toByteArray()).copyOf(16).hex())
            }
            else -> null
        }
    }

    // ---- somebody called

    private fun guest(s: Socket) {
        s.tcpNoDelay = true
        s.soTimeout = SOON
        val r = DataInputStream(s.getInputStream())
        val v = JSONObject(String(r.take(4096)))
        when (v.optString("k")) {
            "hello" -> {
                val k = key ?: return s.close()
                val na = v.getString("n").unhex()
                val nb = random(16)
                s.put(JSONObject().put("n", nb.hex()).toString().toByteArray())
                val t = Talk(s, Seal(k, pc = false, na, nb))
                t.say(JSONObject().put("k", "ping"))
                caller?.end(); caller = t
                read(t, r)
            }
            "pair" -> {
                if (!open || meeting != null) return s.close()
                val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
                val pb = Curve.bytes(pair.public as ECPublicKey)
                val nb = random(16)
                val theirId = v.getString("id"); val theirName = v.getString("name")
                s.put(JSONObject().put("pk", pb.hex()).put("n", nb.hex()).put("id", id).put("name", name).toString().toByteArray())
                val a = JSONObject(String(r.take(4096)))
                val pa = a.getString("pk").unhex(); val na = a.getString("n").unhex()
                // it had to choose its key before it saw ours
                if (!MessageDigest.isEqual(sha(pa, na), v.getString("commit").unhex())) return s.close()
                val t = transcript("frost link 1".toByteArray(), pa, pb, na, nb, theirId.toByteArray(), theirName.toByteArray(), id.toByteArray(), name.toByteArray())
                val k = mac(t, Curve.agree(pair.private, pa), "key".toByteArray())
                val shown = theirName.filter { !it.isISOControl() }.take(40).ifBlank { "?" }
                val talk = Talk(s, Seal(k, pc = false, na, nb))
                meeting = Meeting(talk, Peer(theirId.take(64), shown, k.hex()))
                news(News.Code(shown, digits(t)))
                read(talk, r)
            }
            else -> s.close()
        }
    }

    /** From here on a thread of its own reads what comes. */
    private fun read(t: Talk, r: DataInputStream) {
        t.s.soTimeout = 0
        thread(isDaemon = true, name = "frost-link-read") {
            while (true) { val m = runCatching { r.take(MOST) }.getOrNull() ?: break; jobs.add { frame(t, m) } }
            jobs.add {
                if (talk === t) hangUp()
                if (meeting?.talk === t) part()
                if (caller === t) caller = null
                t.end()
            }
        }
    }

    private fun frame(t: Talk, m: ByteArray) {
        val v = runCatching { JSONObject(String(t.seal.open(m))) }.getOrNull()
        val met = meeting
        when {
            met?.talk === t -> if (v?.optString("k") == "yes") { met.theirs = true; agreed() } else part()
            // only the right one can say something that opens
            caller === t -> if (v == null) { t.end(); caller = null } else { hangUp(); caller = null; talk = t; t.live = true; t.heard = now(); news(News.Up) }
            talk === t -> if (v == null) hangUp() else { t.heard = now(); if (v.optString("k") !in listOf("", "ping")) news(News.Msg(v)) }
        }
    }
}

// ------------------------------------------------------------------ secrets

/** Seals what goes out and opens what comes in; every frame has its own number, so none can be left out or repeated. */
internal class Seal(key: ByteArray, pc: Boolean, na: ByteArray, nb: ByteArray) {
    private val a = SecretKeySpec(mac(key, "pc".toByteArray(), na, nb), "AES")
    private val b = SecretKeySpec(mac(key, "phone".toByteArray(), na, nb), "AES")
    private val out = if (pc) a else b
    private val inn = if (pc) b else a
    private var sent = 0L
    private var got = 0L
    private fun run(mode: Int, k: SecretKeySpec, n: Long, m: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run { init(mode, k, GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(n).array())); doFinal(m) }
    fun close(m: ByteArray): ByteArray = run(Cipher.ENCRYPT_MODE, out, sent++, m)
    fun open(m: ByteArray): ByteArray = run(Cipher.DECRYPT_MODE, inn, got, m).also { got++ }
}

/** P-256, with points written as 04 x y. */
internal object Curve {
    private val spec: ECParameterSpec = AlgorithmParameters.getInstance("EC").run { init(ECGenParameterSpec("secp256r1")); getParameterSpec(ECParameterSpec::class.java) }
    private fun full(n: BigInteger): ByteArray { val b = n.toByteArray(); return ByteArray(32).also { o -> val l = minOf(32, b.size); b.copyInto(o, 32 - l, b.size - l) } }
    fun bytes(k: ECPublicKey): ByteArray = byteArrayOf(4) + full(k.w.affineX) + full(k.w.affineY)
    fun agree(mine: PrivateKey, theirs: ByteArray): ByteArray {
        require(theirs.size == 65 && theirs[0] == 4.toByte())
        val x = BigInteger(1, theirs.copyOfRange(1, 33)); val y = BigInteger(1, theirs.copyOfRange(33, 65))
        val p = (spec.curve.field as ECFieldFp).p
        // a point from somewhere else could give the key away
        require(x < p && y < p && (y * y - (x * x * x + spec.curve.a * x + spec.curve.b)).mod(p).signum() == 0)
        val k = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), spec))
        return KeyAgreement.getInstance("ECDH").run { init(mine); doPhase(k, true); generateSecret() }
    }
}

internal fun mac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach { update(it) }; doFinal() }
internal fun sha(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run { parts.forEach { update(it) }; digest() }
/** What both sides saw at the meeting, in one number. */
internal fun transcript(vararg parts: ByteArray): ByteArray = sha(*parts.flatMap { listOf(ByteBuffer.allocate(4).putInt(it.size).array(), it) }.toTypedArray())
internal fun digits(t: ByteArray): String = "%06d".format(java.util.Locale.ROOT, (ByteBuffer.wrap(mac(t, "code".toByteArray())).int.toLong() and 0xFFFFFFFFL) % 1_000_000)
internal fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
internal fun ByteArray.hex() = joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
internal fun String.unhex(): ByteArray { require(length % 2 == 0); return ByteArray(length / 2) { substring(2 * it, 2 * it + 2).toInt(16).toByte() } }
private fun now() = System.nanoTime() / 1_000_000

private fun Socket.put(m: ByteArray) { getOutputStream().run { write(ByteBuffer.allocate(4 + m.size).putInt(m.size).put(m).array()); flush() } }
private fun DataInputStream.take(most: Int): ByteArray { val n = readInt(); require(n in 1..most); return ByteArray(n).also { readFully(it) } }
