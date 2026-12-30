package app.zawias.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zawias.core.Db
import app.zawias.core.Device
import app.zawias.core.Hub
import app.zawias.core.Look
import app.zawias.core.duration
import app.zawias.core.nowSeconds

@Composable
fun SettingsScreen(db: Db, h: Health) {
    val c = LocalColors.current
    val p = db.prefs
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("Ustawienia", Type.title, c.ink, Modifier.padding(start = 8.dp))
        if (!h.guard || !h.notify || !h.battery) Plate { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Permissions(h, all = false) } }

        Section("Blokada")
        Plate(pad = 14.dp) {
            SwitchLine("YouTube Shorts", "Zwykłe filmy działają normalnie", p.blockShorts) { v -> Hub.prefs { it.copy(blockShorts = v) } }
            SwitchLine("Główna karta TikToka", "Zostaje tylko wyszukiwarka", p.blockTikTok) { v -> Hub.prefs { it.copy(blockTikTok = v) } }
            SwitchLine("Filmy z linków", "Pozwól obejrzeć TikToka, którego ktoś Ci przysłał", p.allowShared) { v -> Hub.prefs { it.copy(allowShared = v) } }
            Label("Jak często pytać na TikToku, czy skończyłem", Type.body, c.ink, Modifier.padding(start = 4.dp, top = 10.dp, bottom = 8.dp))
            Choice(listOf(3 to "3 min", 5 to "5 min", 10 to "10 min", 15 to "15 min"), p.askMinutes) { v -> Hub.prefs { it.copy(askMinutes = v) } }
            Spacer(Modifier.height(10.dp))
            Pause(db)
        }

        Section("Granie")
        Plate(pad = 14.dp) {
            SwitchLine("Zgaś ekran po starcie sesji", "Gdy przyjdzie sygnał z 3DS albo komputera", p.screenOff) { v -> Hub.prefs { it.copy(screenOff = v) } }
        }

        Section("Urządzenia")
        Plate(pad = 14.dp) {
            Devices(db)
            for (d in db.devices.sortedByDescending { it.seen }) DeviceRow(d)
            Pairing()
        }

        Section("Wygląd")
        Plate(pad = 14.dp) { Choice(listOf(Look.AUTO to "Jak system", Look.LIGHT to "Jasny", Look.DARK to "Ciemny"), p.look) { v -> Hub.prefs { it.copy(look = v) } } }

        Label("Wszystko zostaje w telefonie i w Twojej sieci Wi-Fi.", Type.small, c.soft, Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
    }
}

@Composable
private fun Section(text: String) = Label(text, Type.head, LocalColors.current.ink, Modifier.padding(start = 8.dp, top = 12.dp))

/** Przerwa w blokadzie wymaga chwili namysłu: klawisz odblokowuje się po dziesięciu sekundach. */
@Composable
private fun Pause(db: Db) {
    val c = LocalColors.current
    val now = rememberNow()
    if (db.pausedUntil > now) {
        Key("Włącz blokadę z powrotem", Green, GreenEdge, icon = Icons.Shield, height = 56.dp, style = Type.body) { Hub.update { it.copy(pausedUntil = 0) } }
        Label("Wróci sama za ${duration(db.pausedUntil - now + 59)}.", Type.small, c.soft, Modifier.padding(4.dp))
        return
    }
    var started by remember { mutableStateOf(false) }
    var fill by remember { mutableFloatStateOf(1f) }
    if (started) LaunchedEffect(Unit) {
        val t0 = withFrameMillis { it }
        fill = 0f
        while (fill < 1f) withFrameMillis { fill = ((it - t0) / 10_000f).coerceAtMost(1f) }
    }
    Key(if (!started) "Wstrzymaj na 15 minut" else if (fill < 1f) "Na pewno? Poczekaj chwilę" else "Tak, wstrzymaj blokadę", c.field, c.edge, ink = c.ink,
        height = 56.dp, style = Type.body, enabled = !started || fill >= 1f, fill = if (started) fill else 1f) {
        if (!started) started = true else { started = false; Hub.update { it.copy(pausedUntil = nowSeconds() + 15 * 60) } }
    }
}

@Composable
private fun DeviceRow(d: Device) {
    val c = LocalColors.current
    var sure by rememberSaveable(d.id) { mutableStateOf(false) }
    Line(onClick = { if (sure) Hub.update { db -> db.copy(devices = db.devices.filter { it.id != d.id }) } else sure = true }) {
        Glyph(Icons.Trash, if (sure) Red else c.soft, 22.dp)
        Spacer(Modifier.width(14.dp))
        Label(if (sure) "Dotknij jeszcze raz, żeby zapomnieć „${d.name}”" else "Zapomnij „${d.name}”", Type.body, if (sure) Red else c.soft)
    }
}

@Composable
private fun Pairing() {
    val c = LocalColors.current
    val until by Hub.pairingUntil.collectAsState()
    rememberNow()
    val left = (until - SystemClock.elapsedRealtime()) / 1000
    if (left > 0) Row(Modifier.padding(vertical = 14.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(Icons.Search, c.good, 24.dp); Spacer(Modifier.width(14.dp))
        Label("Czekam na nowe urządzenie. Włącz na nim Zawiasa.", Type.body, c.good)
    } else Key("Połącz nowe urządzenie", c.field, c.edge, icon = Icons.Plus, ink = c.ink, height = 56.dp, style = Type.body) {
        Hub.pairingUntil.value = SystemClock.elapsedRealtime() + 3 * 60_000
    }
}
