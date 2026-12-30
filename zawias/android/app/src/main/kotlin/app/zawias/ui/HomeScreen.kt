package app.zawias.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zawias.core.Db
import app.zawias.core.Game
import app.zawias.core.Hub
import app.zawias.core.KIND_3DS
import app.zawias.core.KIND_PC
import app.zawias.core.Session
import app.zawias.core.dateOf
import app.zawias.core.duration
import app.zawias.core.playPerDay
import app.zawias.core.plural
import app.zawias.core.whenWord
import app.zawias.guard.GuardService
import app.zawias.link.LinkServer
import app.zawias.link.PcLink
import app.zawias.link.PcState
import java.time.LocalDate

private sealed interface Mode {
    data object Idle : Mode
    data class Wait(val kind: String) : Mode
    data class Play(val session: String) : Mode
    data class Done(val session: String) : Mode
}

@Composable
fun HomeScreen(db: Db, guardOn: Boolean, showSettings: () -> Unit) {
    val ended by Hub.justEnded.collectAsState()
    val mode: Mode = when {
        db.waiting != null -> Mode.Wait(db.waiting.kind)
        db.active != null -> Mode.Play(db.active!!.id)
        ended != null && db.done.any { it.id == ended } -> Mode.Done(ended!!)
        else -> Mode.Idle
    }
    val opening = rememberOpening()
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Lid(Modifier.weight(1f), open = { opening.value }) {
            AnimatedContent(mode, Modifier.fillMaxSize(), transitionSpec = {
                (fadeIn(spring(stiffness = 400f)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = 300f)) { it / 7 }) togetherWith fadeOut(spring(stiffness = 900f))
            }, label = "klapka") { m ->
                when (m) {
                    Mode.Idle -> IdleLid(db)
                    is Mode.Wait -> WaitLid(m.kind)
                    is Mode.Play -> db.sessions.find { it.id == m.session }?.let { PlayLid(it) }
                    is Mode.Done -> db.sessions.find { it.id == m.session }?.let { DoneLid(it) }
                }
            }
        }
        Hinge()
        Column(Modifier.padding(top = 10.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (mode) {
                Mode.Idle -> IdleKeys(db, guardOn, showSettings)
                is Mode.Wait -> WaitKeys()
                is Mode.Play -> PlayKeys(mode.session)
                is Mode.Done -> Key("Gotowe", Red, RedEdge, icon = Icons.Check, height = 84.dp) { Hub.justEnded.value = null }
            }
        }
    }
}

// ---- Nic się nie dzieje ----------------------------------------------------------------------

@Composable
private fun IdleLid(db: Db) {
    val today = LocalDate.now()
    val week = remember(db.sessions, today) { db.playPerDay(today).sumOf { it.second } }
    val last = db.lastGame()
    BoxWithConstraints(Modifier.fillMaxSize().padding(24.dp)) { val room = maxHeight; Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
        if (last == null) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Mark(148.dp)
                Spacer(Modifier.height(10.dp))
                Label("Zawias", Type.huge, Shell)
                Label("Zagraj zamiast scrollować.", Type.body, ShellSoft)
            }
        } else {
            Column {
                Label("Ostatnie 7 dni", Type.body, ShellSoft)
                BigLine(duration(week), Type.huge, Shell)
            }
            if (room > 330.dp) WeekBars(remember(db.sessions, today) { db.playPerDay(today) }, -1, Modifier.fillMaxWidth().height(96.dp), ShellSoft, PlumUp)
            Column { LastGame(last.first, last.second, note = room > 210.dp) }
        }
    } }
}

/** Ostatnia gra z notatką, na czym skończyła się przygoda. */
@Composable
fun LastGame(s: Session, g: Game, note: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Cover(g, 72.dp, empty = if (s.kind == KIND_PC) Icons.Pc else Icons.Console)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Label(g.name, Type.head, Shell, lines = 2)
            Label("${whenWord(dateOf(s.start), LocalDate.now())}, ${duration(g.seconds)}", Type.small, ShellSoft)
        }
    }
    if (note && s.note.isNotBlank()) {
        Spacer(Modifier.height(12.dp))
        Label("„${s.note.trim()}”", Type.body, Yellow, lines = 3)
    }
}

@Composable
private fun IdleKeys(db: Db, guardOn: Boolean, showSettings: () -> Unit) {
    val c = LocalColors.current
    Key("Gram na 3DS", Red, RedEdge, icon = Icons.Console, height = 88.dp, style = Type.title) { Hub.waitFor(KIND_3DS) }
    Key("Gram na komputerze", Blue, BlueEdge, icon = Icons.Pc, height = 64.dp) { Hub.waitFor(KIND_PC) }
    val day = db.day(LocalDate.now())
    Line(onClick = showSettings) {
        val (icon, color, text) = when {
            !guardOn -> Triple(Icons.Warn, c.warn, "Blokada nie działa. Włącz ją w Ustawieniach.")
            db.pausedUntil > rememberNow() -> Triple(Icons.Warn, c.warn, "Blokada wstrzymana jeszcze ${duration(db.pausedUntil - rememberNow())}")
            day.shorts + day.feeds == 0 && day.tiktok == 0L -> Triple(Icons.Shield, c.good, "Blokada działa. Dziś spokój.")
            else -> Triple(Icons.Shield, c.good, listOfNotNull(
                "Dziś ${plural(day.shorts + day.feeds, "blokada", "blokady", "blokad")}".takeIf { day.shorts + day.feeds > 0 },
                "TikTok ${duration(day.tiktok)}".takeIf { day.tiktok >= 60 },
            ).joinToString(", ").ifEmpty { "Blokada działa." })
        }
        Glyph(icon, color, 24.dp)
        Spacer(Modifier.width(12.dp))
        Label(text, Type.body, c.ink, Modifier.weight(1f), lines = 2)
        Glyph(Icons.Chevron, c.soft, 20.dp)
    }
}

// ---- Czekanie na sygnał ----------------------------------------------------------------------

@Composable
private fun WaitLid(kind: String) {
    val pc by PcLink.state.collectAsState()
    val now = rememberNow()
    val address = remember(now / 5) { LinkServer.address() }
    Column(Modifier.fillMaxSize().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Signal(Modifier.weight(1f, fill = false), if (kind == KIND_PC) Blue else Red) { if (kind == KIND_PC) Glyph(Icons.Pc, Shell, 88.dp) else Mark(118.dp) }
        val (title, text) = when {
            kind == KIND_3DS -> "Czekam na 3DS" to if (address == null) "Telefon nie jest w sieci Wi-Fi. Połącz go z tą samą siecią, w której jest konsola." else "Otwórz Zawiasa na konsoli i naciśnij A."
            else -> when (val p = pc) {
                PcState.Calling -> "Wołam komputer" to "Zaraz otworzy się launcher."
                is PcState.Opened -> "${p.launcher} otwarty" to "Wybierz coś przygodowego. Czas policzy się sam."
                PcState.Silent -> "Komputer śpi" to "Włącz go. Launcher otworzy się sam, gdy tylko wstanie."
                PcState.NoPc -> "Nie znam komputera" to "Uruchom na nim Zawias.exe${address?.let { ". Adres telefonu: $it" } ?: ""}"
            }
        }
        Label(title, Type.title, Shell, align = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Label(text, Type.body, ShellSoft, align = TextAlign.Center)
        if (kind == KIND_3DS && address != null) { Spacer(Modifier.height(8.dp)); Label("Adres telefonu: $address", Type.small, ShellSoft) }
    }
}

@Composable
private fun WaitKeys() {
    val c = LocalColors.current
    if (GuardService.live != null) Key("Zgaś ekran", Red, RedEdge, icon = Icons.Moon, height = 84.dp) { GuardService.live?.lockScreen() }
    Key("Nie teraz", c.surface, c.edge, icon = Icons.Back, ink = c.ink, height = 60.dp) { Hub.stopWaiting() }
}

// ---- Trwa sesja ------------------------------------------------------------------------------

@Composable
private fun PlayLid(s: Session) {
    val now = rememberNow()
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (s.kind == KIND_PC) Glyph(Icons.Pc, Green, 64.dp) else Mark(110.dp)
        Spacer(Modifier.height(14.dp))
        Label(clockText(s.seconds(now)), Type.timer, Shell)
        Label(if (s.kind == KIND_PC) "Grasz na komputerze" else "Grasz na 3DS", Type.head, Green)
        Spacer(Modifier.height(6.dp))
        Label(if (s.kind == KIND_PC) "Sesja skończy się sama, gdy zamkniesz grę." else "Na koniec otwórz Zawiasa na konsoli jeszcze raz.", Type.body, ShellSoft, align = TextAlign.Center)
    }
}

@Composable
private fun PlayKeys(id: String) {
    val c = LocalColors.current
    if (GuardService.live != null) Key("Zgaś ekran", Red, RedEdge, icon = Icons.Moon, height = 84.dp) { GuardService.live?.lockScreen() }
    Key("Skończyłem", c.surface, c.edge, icon = Icons.Check, ink = c.ink, height = 60.dp) { Hub.endByHand(id) }
}

// ---- Koniec sesji ----------------------------------------------------------------------------

@Composable
private fun DoneLid(s: Session) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center) {
        Label(if (s.exact && s.games.isEmpty()) "Tym razem bez gry" else "Zagrane", Type.body, ShellSoft)
        BigLine(duration(s.seconds(rememberNow())), Type.huge, Shell)
        Spacer(Modifier.height(14.dp))
        for (g in s.games.take(4)) {
            Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(g, 48.dp)
                Spacer(Modifier.width(14.dp))
                Label(g.name, Type.body, Shell, Modifier.weight(1f), lines = 2)
                Spacer(Modifier.width(10.dp))
                Label(duration(g.seconds), Type.body, Yellow)
            }
        }
        if (s.games.size > 4) Label("i jeszcze ${s.games.size - 4}", Type.small, ShellSoft)
        if (s.byHand && s.kind == KIND_3DS) Label("Gry dopiszą się, gdy zakończysz sesję też na konsoli.", Type.small, ShellSoft)
        Spacer(Modifier.height(12.dp))
        NoteField(s, dark = true)
    }
}

/** Jedno zdanie dla przyszłego siebie. Bramka pokaże je następnym razem. */
@Composable
fun NoteField(s: Session, dark: Boolean) {
    var text by remember(s.id) { mutableStateOf(s.note) }
    val focus = LocalFocusManager.current
    Box {
        Field(text, "Na czym skończyła się przygoda?", dark = dark, back = if (dark) PlumUp else LocalColors.current.field, single = false,
            options = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { focus.clearFocus() })) {
            text = it.take(200)
            Hub.update { db -> db.edit(s.id) { x -> x.copy(note = text) } }
        }
    }
}
