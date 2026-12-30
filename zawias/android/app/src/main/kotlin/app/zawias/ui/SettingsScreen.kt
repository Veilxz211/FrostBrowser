package app.zawias.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zawias.core.Db
import app.zawias.core.Hub
import app.zawias.core.Look
import app.zawias.core.duration
import app.zawias.core.nowSeconds

@Composable
fun SettingsScreen(db: Db, h: Health) {
    val p = db.prefs
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 24.dp)) {
        Label("Ustawienia", Type.title)
        if (!h.guard || !h.notify || !h.battery) { Section("Do włączenia"); Permissions(h, all = false) }

        Section("Blokada")
        SwitchLine("YouTube Shorts", "Zwykłe filmy działają normalnie", p.blockShorts) { v -> Hub.prefs { it.copy(blockShorts = v) } }
        Rule()
        SwitchLine("„Dla Ciebie” na TikToku", "Szukanie, wiadomości i profil działają normalnie", p.blockTikTok) { v -> Hub.prefs { it.copy(blockTikTok = v) } }
        Rule()
        Label("Jak często pytać na TikToku, czy skończyłem", Type.body, Ink, Modifier.padding(top = 16.dp, bottom = 10.dp))
        Choice(listOf(3 to "3 min", 5 to "5 min", 10 to "10 min", 15 to "15 min"), p.askMinutes) { v -> Hub.prefs { it.copy(askMinutes = v) } }
        Spacer(Modifier.height(12.dp))
        Pause(db)

        Section("Granie")
        SwitchLine("Zgaś ekran po starcie sesji", "Gdy przyjdzie sygnał z 3DS albo komputera", p.screenOff) { v -> Hub.prefs { it.copy(screenOff = v) } }

        Section("Urządzenia")
        Devices(db) { d -> Hub.update { it.copy(devices = it.devices.filter { x -> x.id != d.id }) } }
        Pairing()

        Section("Wygląd")
        Choice(listOf(Look.AUTO to "Jak telefon", Look.LIGHT to "Jasny", Look.DARK to "Ciemny"), p.look, Modifier.padding(top = 8.dp)) { Hub.setLook(it) }

        Label("Wszystko zostaje w telefonie i w Twojej sieci Wi-Fi.", Type.small, Soft, Modifier.padding(top = 28.dp))
    }
}

@Composable
private fun Section(text: String) = Label(text, Type.head, Ink, Modifier.padding(top = 32.dp, bottom = 6.dp))

/** Przerwa w blokadzie wymaga chwili namysłu: klawisz odblokowuje się po dziesięciu sekundach. */
@Composable
private fun Pause(db: Db) {
    val now = rememberNow()
    if (db.pausedUntil > now) {
        Key("Włącz blokadę z powrotem", Weight.MAIN) { Hub.update { it.copy(pausedUntil = 0) } }
        Label("Wróci sama za ${duration(db.pausedUntil - now + 59)}.", Type.small, Soft, Modifier.padding(top = 8.dp))
        return
    }
    var started by remember { mutableStateOf(false) }
    var fill by remember { mutableFloatStateOf(1f) }
    if (started) LaunchedEffect(Unit) {
        val t0 = withFrameMillis { it }
        fill = 0f
        while (fill < 1f) withFrameMillis { fill = ((it - t0) / 10_000f).coerceAtMost(1f) }
    }
    Key(if (!started) "Wstrzymaj na 15 minut" else if (fill < 1f) "Na pewno? Poczekaj chwilę" else "Tak, wstrzymaj blokadę", Weight.SECOND,
        enabled = !started || fill >= 1f, fill = if (started) fill else 1f) {
        if (!started) started = true else { started = false; Hub.update { it.copy(pausedUntil = nowSeconds() + 15 * 60) } }
    }
}

@Composable
private fun Pairing() {
    val until by Hub.pairingUntil.collectAsState()
    rememberNow()
    val left = (until - SystemClock.elapsedRealtime()) / 1000
    if (left > 0) Column(Modifier.padding(vertical = 14.dp)) {
        Label("Czekam na nowe urządzenie. Włącz na nim Zawiasa.", Type.body)
        Spacer(Modifier.height(12.dp))
        Progress()
    } else Key("Połącz nowe urządzenie", Weight.SECOND) {
        Hub.pairingUntil.value = SystemClock.elapsedRealtime() + 3 * 60_000
    }
}
