package app.zawias.link

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import app.zawias.core.Hub
import app.zawias.core.nowSeconds
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Słucha w sieci domowej, dopóki żyje proces, czyli dopóki włączona jest usługa blokady. */
object LinkServer {
    private var started = false
    private val workers = ThreadPoolExecutor(0, 8, 20, TimeUnit.SECONDS, SynchronousQueue()) { r, _ -> (r as? Client)?.socket?.close() }
    private val random = SecureRandom()

    @Synchronized
    fun start() {
        if (started) return
        started = true
        thread(name = "zawias-tcp", isDaemon = true) { forever("tcp") { serve() } }
        thread(name = "zawias-udp", isDaemon = true) { forever("udp") { listen() } }
        thread(name = "zawias-beacon", isDaemon = true) { forever("beacon") { beacon() } }
    }

    private fun forever(name: String, body: () -> Unit) {
        while (true) {
            try { body() } catch (e: Exception) { Log.w("Zawias", "$name: ${e.message}") }
            Thread.sleep(3000)
        }
    }

    private fun serve() = ServerSocket().use { server ->
        server.reuseAddress = true
        server.bind(InetSocketAddress(PORT), 8)
        while (true) {
            val s = server.accept()
            if (local(s.inetAddress)) workers.execute(Client(s)) else s.close()
        }
    }

    /** Tylko sieć domowa. */
    private fun local(a: InetAddress) = a.isSiteLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress ||
        (a !is Inet4Address && a.address[0].toInt() and 0xFE == 0xFC)

    private class Client(val socket: Socket) : Runnable {
        override fun run() { socket.use(::talk) }

        private fun talk(s: Socket) {
            try {
                s.soTimeout = 15_000
                s.tcpNoDelay = true
                val talk = Conversation(Hub.phoneName, s.inetAddress.hostAddress.orEmpty().substringBefore('%'), { Hub.pairingOpen }, ::nowSeconds) {
                    ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
                }
                val input = s.getInputStream().buffered(16 * 1024)
                while (true) {
                    val line = readLine(input) ?: break
                    var answer: Answer? = null
                    Hub.update { db -> talk.handle(line, db).also { answer = it }.db }
                    val a = answer!!
                    a.icons.forEach(Hub::saveIcon)
                    Hub.settle()  // po „ok” konsola kasuje swoją kopię, więc najpierw zapis
                    s.getOutputStream().run { write((a.reply + "\n").encodeToByteArray()); flush() }
                    a.event?.let(Hub::onLink)
                }
            } catch (e: Exception) {
                Log.i("Zawias", "połączenie przerwane: ${e.message}")
            }
        }

        private fun readLine(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return null
                if (b == '\n'.code) return out.toByteArray().decodeToString()
                if (out.size() > 8 * 1024 * 1024) return null
                out.write(b)
            }
        }
    }

    private fun listen() = DatagramSocket(null).use { udp ->
        udp.reuseAddress = true
        udp.bind(InetSocketAddress(PORT))
        val p = DatagramPacket(ByteArray(256), 256)
        while (true) {
            p.length = 256
            udp.receive(p)
            val reply = discoveryReply(String(p.data, 0, p.length), Hub.phoneName) ?: continue
            if (!local(p.address)) continue
            val b = reply.encodeToByteArray()
            runCatching { udp.send(DatagramPacket(b, b.size, p.socketAddress)) }
        }
    }

    /** Gdy telefon czeka, sam mówi, gdzie jest, żeby konsola nie musiała go szukać. */
    private fun beacon() = DatagramSocket().use { udp ->
        udp.broadcast = true
        while (true) {
            if (Hub.now.waiting != null || Hub.pairingOpen) {
                val b = "$HELLO phone ${Hub.phoneName}".encodeToByteArray()
                for (a in broadcasts()) runCatching { udp.send(DatagramPacket(b, b.size, a, PORT)) }
            }
            Thread.sleep(2000)
        }
    }

    private fun lanInterfaces() = runCatching { NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
        .filter { runCatching { it.isUp && !it.isLoopback && !it.isPointToPoint }.getOrDefault(false) }
        .filter { n -> listOf("wlan", "swlan", "ap", "eth", "softap").any { n.name.startsWith(it) } }

    fun broadcasts(): List<InetAddress> = lanInterfaces().flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }.distinct()

    /** Adres telefonu w sieci domowej, do wpisania na 3DS. */
    fun address(): String? = lanInterfaces().flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    /** Bez tej blokady część telefonów wyrzuca pakiety rozgłoszeniowe. */
    fun multicastLock(context: Context): WifiManager.MulticastLock =
        context.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("zawias").apply { setReferenceCounted(false) }
}
