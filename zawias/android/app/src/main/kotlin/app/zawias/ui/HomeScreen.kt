package app.zawias.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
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
    AnimatedContent(mode, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(100)) }, label = "stan") { m ->
        Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 16.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (m) {
                    Mode.Idle -> Idle(db)
                    is Mode.Wait -> Wait(m.kind)
                    is Mode.Play -> db.sessions.find { it.id == m.session }?.let { Play(it) }
                    is Mode.Done -> db.sessions.find { it.id == m.session }?.let { Done(it) }
                }
            }
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (m) {
                    Mode.Idle -> {
                        Status(db, guardOn, showSettings)
                        Key("Gram na 3DS", Weight.MAIN, icon = Icons.Console) { Hub.waitFor(KIND_3DS) }
                        Key("Gram na komputerze", Weight.SECOND, icon = Icons.Pc) { Hub.waitFor(KIND_PC) }
                    }
                    is Mode.Wait -> {
                        if (GuardService.live != null) Key("Zgaś ekran", Weight.MAIN) { GuardService.live?.lockScreen() }
                        Key("Nie teraz", Weight.QUIET) { Hub.stopWaiting() }
                    }
                    is Mode.Play -> {
                        if (GuardService.live != null) Key("Zgaś ekran", Weight.MAIN) { GuardService.live?.lockScreen() }
                        Key("Skończyłem", Weight.SECOND) { Hub.endByHand(m.session) }
                    }
                    is Mode.Done -> Key("Gotowe", Weight.MAIN) { Hub.justEnded.value = null }
                }
            }
        }
    }
}

@Composable
private fun Idle(db: Db) {
    val today = LocalDate.now()
    val week = remember(db.sessions, today) { db.playPerDay(today) }
    val last = db.lastGame()
    if (last == null) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        Mark(64.dp)
        Spacer(Modifier.height(20.dp))
        Label("Zagraj zamiast scrollować.", Type.title)
        Spacer(Modifier.height(8.dp))
        Label("Wybierz, na czym grasz. Zawias policzy czas i zapisze gry.", Type.body, Soft)
    } else BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        Column {
            Label("Ostatnie 7 dni", Type.body, Soft)
            BigLine(duration(week.sumOf { it.second }), Type.huge)
            if (room > 330.dp) { Spacer(Modifier.height(20.dp)); WeekBars(week, -1, Modifier.fillMaxWidth().height(112.dp)) }
            Spacer(Modifier.height(24.dp))
            LastGame(last.first, last.second, note = room > 210.dp)
        }
    }
}

/** Ostatnia gra z notatką, na czym skończyła się przygoda. */
@Composable
fun LastGame(s: Session, g: Game, note: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Cover(g, 56.dp, empty = if (s.kind == KIND_PC) Icons.Pc else Icons.Console)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Label(g.name, Type.head, lines = 2)
            Label("${whenWord(dateOf(s.start), LocalDate.now())}, ${duration(g.seconds)}", Type.small, Soft)
        }
    }
    if (note && s.note.isNotBlank()) {
        Spacer(Modifier.height(12.dp))
        Label("„${s.note.trim()}”", Type.body, lines = 3)
    }
}

@Composable
private fun Status(db: Db, guardOn: Boolean, showSettings: () -> Unit) {
    val day = db.day(LocalDate.now())
    val now = rememberNow()
    val well = guardOn && db.pausedUntil <= now
    val text = when {
        !guardOn -> "Blokada nie działa. Włącz ją."
        db.pausedUntil > now -> "Blokada wstrzymana jeszcze ${duration(db.pausedUntil - now)}"
        else -> listOfNotNull(
            "Dziś ${plural(day.shorts + day.feeds, "blokada", "blokady", "blokad")}".takeIf { day.shorts + day.feeds > 0 },
            "TikTok ${duration(day.tiktok)}".takeIf { day.tiktok >= 60 },
        ).joinToString(", ").ifEmpty { "Blokada działa" }
    }
    Line(onClick = showSettings) {
        Glyph(if (well) Icons.Shield else Icons.Warn, Accent, 22.dp)
        Spacer(Modifier.width(10.dp))
        Label(text, Type.body, if (well) Soft else Ink, Modifier.weight(1f), lines = 2)
        Glyph(Icons.Chevron, Soft, 18.dp)
    }
}

/** Wspólny układ czekania i trwającej sesji: ikona, duży napis, jedno zdanie. */
@Composable
private fun Middle(icon: ImageVector, title: String, text: String, big: Boolean = false, extra: @Composable ColumnScope.() -> Unit = {}) =
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        Glyph(icon, Accent, 48.dp, Modifier.offset(x = if (icon == Icons.Console) (-6).dp else (-3).dp))  // równo z tekstem
        Spacer(Modifier.height(20.dp))
        if (big) BigLine(title, Type.timer) else Label(title, Type.title)
        Spacer(Modifier.height(8.dp))
        Label(text, Type.body, Soft)
        extra()
    }

@Composable
private fun Wait(kind: String) {
    val pc by PcLink.state.collectAsState()
    val now = rememberNow()
    val address = remember(now / 5) { LinkServer.address() }
    val (title, text) = when {
        kind == KIND_3DS -> "Czekam na 3DS" to if (address == null) "Telefon nie jest w sieci Wi-Fi. Połącz go z tą samą siecią, w której jest konsola." else "Otwórz Zawiasa na konsoli i naciśnij A."
        else -> when (val p = pc) {
            PcState.Calling -> "Wołam komputer" to "Zaraz otworzy się launcher."
            is PcState.Opened -> "${p.launcher} otwarty" to "Wybierz coś przygodowego. Czas policzy się sam."
            PcState.Silent -> "Komputer śpi" to "Włącz go. Launcher otworzy się sam, gdy tylko wstanie."
            PcState.NoPc -> "Nie znam komputera" to "Uruchom na nim Zawias.exe${address?.let { ". Adres telefonu: $it" } ?: ""}"
        }
    }
    Middle(if (kind == KIND_PC) Icons.Pc else Icons.Console, title, text) {
        Spacer(Modifier.height(24.dp))
        Progress()
        if (kind == KIND_3DS && address != null) { Spacer(Modifier.height(16.dp)); Label("Adres telefonu: $address", Type.small, Soft) }
    }
}

@Composable
private fun Play(s: Session) = Middle(
    if (s.kind == KIND_PC) Icons.Pc else Icons.Console, clockText(s.seconds(rememberNow())),
    if (s.kind == KIND_PC) "Grasz na komputerze. Sesja skończy się sama, gdy zamkniesz grę." else "Grasz na 3DS. Na koniec otwórz Zawiasa na konsoli jeszcze raz.", big = true,
)

@Composable
private fun Done(s: Session) = Column(Modifier.fillMaxSize().softEnd().verticalScroll(rememberScrollState())) {
    Label(if (s.exact && s.games.isEmpty()) "Tym razem bez gry" else "Zagrane", Type.body, Soft)
    BigLine(duration(s.seconds(rememberNow())), Type.huge)
    Spacer(Modifier.height(16.dp))
    for (g in s.games.take(5)) GameLine(g)
    if (s.games.size > 5) Label("i jeszcze ${s.games.size - 5}", Type.small, Soft, Modifier.padding(vertical = 6.dp))
    if (s.byHand && s.kind == KIND_3DS) Label("Gry dopiszą się, gdy zakończysz sesję też na konsoli.", Type.small, Soft)
    Spacer(Modifier.height(14.dp))
    NoteField(s)
    Spacer(Modifier.height(24.dp))
}

@Composable
fun GameLine(g: Game) = Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
    Cover(g, 40.dp)
    Spacer(Modifier.width(14.dp))
    Label(g.name, Type.body, Ink, Modifier.weight(1f), lines = 2)
    Spacer(Modifier.width(12.dp))
    Label(duration(g.seconds), Type.body, Soft)
}

/** Jedno zdanie dla przyszłego siebie. Bramka pokaże je następnym razem. */
@Composable
fun NoteField(s: Session) {
    var text by remember(s.id) { mutableStateOf(s.note) }
    val focus = LocalFocusManager.current
    Field(text, "Na czym skończyła się przygoda?", single = false,
        options = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { focus.clearFocus() })) {
        text = it.take(200)
        Hub.update { db -> db.edit(s.id) { x -> x.copy(note = text) } }
    }
}
