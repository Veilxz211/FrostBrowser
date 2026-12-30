package app.zawias.link

import android.util.Log
import app.zawias.core.Device
import app.zawias.core.Hub
import app.zawias.core.KIND_PC
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

sealed interface PcState {
    data object Calling : PcState
    /** Komputer milczy: śpi, jest wyłączony albo nie ma na nim Zawiasa. */
    data object Silent : PcState
    data class Opened(val launcher: String) : PcState
    data object NoPc : PcState
}

/** Prosi komputer, żeby otworzył launcher. Woła do skutku, dopóki telefon czeka. */
object PcLink {
    val state = MutableStateFlow<PcState>(PcState.Calling)

    suspend fun call() = withContext(Dispatchers.IO) {
        state.value = PcState.Calling
        var tries = 0
        while (isActive) {
            val pc = Hub.now.device(KIND_PC)
            if (pc == null) state.value = PcState.NoPc
            else {
                val launcher = ask(pc)
                if (launcher != null) { state.value = PcState.Opened(launcher); return@withContext }
                if (++tries >= 2) state.value = PcState.Silent
                wake(pc.mac)
            }
            delay(3000)
        }
    }

    private fun ask(pc: Device): String? {
        for (ip in listOf(pc.ip, find()).filterNotNull().filter { it.isNotEmpty() }.distinct()) try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, PC_PORT), 1200)
                s.soTimeout = 4000
                s.getOutputStream().write("{\"v\":1,\"type\":\"play\",\"token\":\"${pc.token}\"}\n".encodeToByteArray())
                val o = Json.parseToJsonElement(s.getInputStream().bufferedReader().readLine() ?: return@use).jsonObject
                if (o["ok"]?.jsonPrimitive?.contentOrNull == "true") return o["launcher"]?.jsonPrimitive?.contentOrNull ?: "launcher"
            }
        } catch (e: Exception) {
            Log.i("Zawias", "komputer nie odpowiada: ${e.message}")
        }
        return null
    }

    /** Szuka komputera w sieci, gdyby zmienił adres. */
    private fun find(): String? = runCatching {
        DatagramSocket().use { u ->
            u.broadcast = true
            u.soTimeout = 700
            val q = "$HELLO ?pc".encodeToByteArray()
            for (a in LinkServer.broadcasts()) u.send(DatagramPacket(q, q.size, a, PORT))
            val p = DatagramPacket(ByteArray(256), 256)
            repeat(4) {
                u.receive(p)
                if (String(p.data, 0, p.length).startsWith("$HELLO pc ")) return p.address.hostAddress
            }
            null
        }
    }.getOrNull()

    /** Pakiet budzący (Wake-on-LAN). Działa, jeśli komputer ma to włączone. */
    private fun wake(mac: String) {
        val m = mac.split(':', '-').mapNotNull { it.toIntOrNull(16)?.toByte() }
        if (m.size != 6) return
        val packet = ByteArray(6) { -1 } + ByteArray(96) { m[it % 6] }
        runCatching {
            DatagramSocket().use { u ->
                u.broadcast = true
                for (a in LinkServer.broadcasts() + InetAddress.getByName("255.255.255.255")) runCatching { u.send(DatagramPacket(packet, packet.size, a, 9)) }
            }
        }
    }
}
