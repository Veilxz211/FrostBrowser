package app.zawias.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.zawias.core.Db
import app.zawias.core.Hub
import app.zawias.core.KIND_PC
import app.zawias.core.Session
import app.zawias.core.dateOf
import app.zawias.core.dayLetter
import app.zawias.core.dayName
import app.zawias.core.duration
import app.zawias.core.playPerDay
import app.zawias.core.plural
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun JournalScreen(db: Db) {
    val c = LocalColors.current
    val today = LocalDate.now()
    val days = remember(db.sessions) { db.done.sortedByDescending { it.start }.groupBy { dateOf(it.start) }.toList() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Label("Dziennik", Type.title, c.ink, Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp)) }
        item { Plate { WeekChart(remember(db.sessions, today) { db.playPerDay(today) }, today) } }
        if (days.isEmpty()) item {
            Plate { Label("Tu zapiszą się sesje z 3DS i komputera: gry, czas i to, na czym skończyła się przygoda.", Type.body, c.soft) }
        }
        for ((date, sessions) in days) {
            item(key = "d$date") { Label(dayName(date, today), Type.head, c.ink, Modifier.animateItem().padding(start = 8.dp, top = 12.dp)) }
            items(sessions, key = { it.id }) { s -> Column(Modifier.animateItem()) { SessionCard(s) } }
        }
    }
}

/** Siedem dni grania. Dotknięcie albo przesunięcie palcem wybiera dzień, a drugie dotknięcie wraca do sumy. */
@Composable
private fun WeekChart(week: List<Pair<LocalDate, Long>>, today: LocalDate) {
    val c = LocalColors.current
    var picked by rememberSaveable { mutableIntStateOf(-1) }
    Label(if (picked < 0) "Ostatnie 7 dni" else dayName(week[picked].first, today), Type.body, c.soft)
    Label(duration(if (picked < 0) week.sumOf { it.second } else week[picked].second), Type.title, c.ink)
    Spacer(Modifier.height(14.dp))
    val spoken = week.joinToString("; ") { "${dayName(it.first, today)}: ${duration(it.second)}" }
    WeekBars(week, picked, Modifier.fillMaxWidth().height(136.dp).semantics { contentDescription = "Granie w ostatnich siedmiu dniach. $spoken" }.pointerInput(Unit) {
        awaitEachGesture {
            fun at(x: Float) = (x / size.width * 7).toInt().coerceIn(0, 6)
            val first = at(awaitFirstDown(requireUnconsumed = false).position.x)
            val again = first == picked
            picked = first
            var moved = false
            while (true) {
                val e = awaitPointerEvent().changes.first()
                if (!e.pressed || e.isConsumed) break
                if (at(e.position.x) != picked) { picked = at(e.position.x); moved = true }
            }
            if (again && !moved) picked = -1
        }
    }, c.soft, c.edge, c.ink)
}

/** Same słupki; [picked] mniejsze od zera znaczy, że żaden dzień nie jest wybrany. */
@Composable
fun WeekBars(week: List<Pair<LocalDate, Long>>, picked: Int, modifier: Modifier, text: Color, line: Color, strong: Color = text) {
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 160f)) }
    val measurer = rememberTextMeasurer()
    val top = week.maxOf { it.second }.coerceAtLeast(3600)
    Canvas(modifier) {
        val base = size.height - 28.dp.toPx(); val slot = size.width / 7; val w = 24.dp.toPx(); val r = 4.dp.toPx()
        drawLine(line, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
        week.forEachIndexed { i, (date, s) ->
            val x = slot * i + (slot - w) / 2
            val h = if (s > 0) (base * s / top * grow.value).coerceAtLeast(4.dp.toPx()) else 0f
            val on = picked < 0 || i == picked
            if (h > 0) drawPath(Path().apply { addRoundRect(RoundRect(Rect(Offset(x, base - h), Size(w, h)), topLeft = CornerRadius(r), topRight = CornerRadius(r))) }, if (on) Red else Red.copy(alpha = 0.38f))
            val t = measurer.measure(dayLetter(date), Type.small.copy(color = if (i == picked) strong else text))
            drawText(t, topLeft = Offset(slot * i + (slot - t.size.width) / 2, base + 7.dp.toPx()))
        }
    }
}

private val HOUR = DateTimeFormatter.ofPattern("H:mm")
private fun hour(t: Long) = Instant.ofEpochSecond(t).atZone(ZoneId.systemDefault()).format(HOUR)

@Composable
private fun SessionCard(s: Session) {
    val c = LocalColors.current
    var open by rememberSaveable(s.id) { mutableStateOf(false) }
    var sure by remember(s.id) { mutableStateOf(false) }
    val main = s.games.firstOrNull()
    Plate(Modifier.animateContentSize(spring(dampingRatio = 0.85f, stiffness = 380f)), pad = 0.dp) {
        Row(Modifier.fillMaxWidth().clickable { open = !open; sure = false }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(main, 56.dp, empty = if (s.kind == KIND_PC) Icons.Pc else Icons.Console)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Label(main?.name ?: if (s.kind == KIND_PC) "Sesja na komputerze" else "Sesja na 3DS", Type.head, c.ink, lines = 2)
                val more = s.games.size - 1
                Label("${hour(s.start)}–${hour(s.end ?: s.start)}" + if (more > 0) ", +${plural(more, "gra", "gry", "gier")}" else "", Type.small, c.soft)
            }
            Spacer(Modifier.width(10.dp))
            Label(duration(s.seconds(s.end ?: s.start)), Type.body, c.ink)
        }
        if (!open && s.note.isNotBlank()) Label("„${s.note.trim()}”", Type.body, c.soft, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), lines = 2)
        AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
                if (s.games.size > 1) for (g in s.games) Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(g, 34.dp); Spacer(Modifier.width(12.dp))
                    Label(g.name, Type.body, c.ink, Modifier.weight(1f), lines = 1); Spacer(Modifier.width(10.dp))
                    Label(duration(g.seconds), Type.body, c.soft)
                }
                Spacer(Modifier.height(8.dp))
                NoteField(s, dark = c.dark)
                Line(onClick = { if (sure) Hub.update { it.copy(sessions = it.sessions.filter { x -> x.id != s.id }) } else sure = true }) {
                    Glyph(Icons.Trash, if (sure) Red else c.soft, 22.dp); Spacer(Modifier.width(12.dp))
                    Label(if (sure) "Dotknij jeszcze raz, żeby usunąć" else "Usuń z dziennika", Type.body, if (sure) Red else c.soft)
                }
            }
        }
    }
}
