package app.frost.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.I18n
import app.frost.browser.util.tr
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.DateTimePrompt.Type as DT
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** The day, month, week and time in the formats a page speaks (yyyy-MM-dd, yyyy-MM, yyyy-Www, HH:mm). */
private class Moment(val date: LocalDate?, val time: LocalTime?)

private fun parse(value: String?, type: Int): Moment? = if (value.isNullOrBlank()) null else runCatching {
    when (type) {
        DT.TIME -> Moment(null, LocalTime.parse(value.take(5)))
        DT.MONTH -> Moment(YearMonth.parse(value).atDay(1), null)
        DT.WEEK -> {
            val (y, w) = value.split("-W").map { it.toInt() }
            Moment(LocalDate.of(y, 1, 4).with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, w.toLong()).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), null)
        }
        else -> Moment(LocalDate.parse(value.substringBefore('T')), value.substringAfter('T', "").takeIf { it.length >= 5 }?.let { LocalTime.parse(it.take(5)) })
    }
}.getOrNull()

private fun format(date: LocalDate, time: LocalTime, type: Int): String {
    val clock = String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)
    return when (type) {
        DT.TIME -> clock
        DT.MONTH -> String.format(Locale.ROOT, "%04d-%02d", date.year, date.monthValue)
        DT.WEEK -> String.format(Locale.ROOT, "%04d-W%02d", date.get(IsoFields.WEEK_BASED_YEAR), date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
        DT.DATETIME_LOCAL -> "${date}T$clock"
        else -> date.toString()
    }
}

/** <input type="date | month | week | time | datetime-local">. */
@Composable
fun DateTimeCard(prompt: PromptDelegate.DateTimePrompt, onAnswer: (PromptResponse) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val type = prompt.type
    val locale = remember { Locale.forLanguageTag(I18n.language.tags.first()) }
    val given = remember(prompt) { parse(prompt.defaultValue, type) }
    val min = remember(prompt) { parse(prompt.minValue, type)?.date }
    val max = remember(prompt) { parse(prompt.maxValue, type)?.date }
    var date by remember(prompt) {
        var d = given?.date ?: LocalDate.now()
        if (max != null && d > max) d = max
        if (min != null && d < min) d = min
        mutableStateOf(d)
    }
    var time by remember(prompt) { mutableStateOf(given?.time ?: LocalTime.now().withSecond(0).withNano(0)) }
    LaunchedEffect(prompt) { haptics.rise() }

    QuestionCard(onOutside = { onAnswer(prompt.dismiss()) }) {
        val clock = String.format(Locale.ROOT, "%d:%02d", time.hour, time.minute)
        val head = when (type) {
            DT.TIME -> clock
            DT.MONTH -> monthName(YearMonth.from(date), locale)
            DT.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { it.format(DateTimeFormatter.ofPattern("d MMM", locale)) + " – " + it.plusDays(6).format(DateTimeFormatter.ofPattern("d MMM yyyy", locale)) }
            else -> date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", locale)) + if (type == DT.DATETIME_LOCAL) " · $clock" else ""
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(head, color = p.content, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(
                tr("Wyczyść"), color = p.accentInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).bouncyClick(0.92f) { haptics.dismiss(); onAnswer(prompt.confirm("")) }.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        when (type) {
            DT.TIME -> TimeWheels(time) { time = it }
            DT.MONTH -> MonthGrid(date, min, max, locale) { date = it }
            else -> Calendar(date, min, max, locale, wholeWeek = type == DT.WEEK) { date = it }
        }
        if (type == DT.DATETIME_LOCAL) {
            Spacer(Modifier.height(10.dp))
            TimeWheels(time) { time = it }
        }
        PopButtons(tr("Wybierz"), tr("Anuluj"), onOk = { onAnswer(prompt.confirm(format(date, time, type))) }, onCancel = { onAnswer(prompt.dismiss()) })
    }
}

private fun monthName(m: YearMonth, locale: Locale) =
    m.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) } + " " + m.year

private val CELL = 40.dp

@Composable
private fun Calendar(date: LocalDate, min: LocalDate?, max: LocalDate?, locale: Locale, wholeWeek: Boolean, onPick: (LocalDate) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    var month by remember { mutableStateOf(YearMonth.from(date)) }
    var years by remember { mutableStateOf(false) }
    val monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.clip(CircleShape).bouncyClick(0.95f) { haptics.tick(); years = !years }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(monthName(month, locale), color = p.content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.Rounded.ExpandMore, null, Modifier.size(22.dp).graphicsLayer { rotationZ = if (years) 180f else 0f }, tint = p.secondary)
        }
        Spacer(Modifier.weight(1f))
        if (!years) {
            RoundButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, tr("Poprzedni"), 40.dp) { haptics.tick(); month = month.minusMonths(1) }
            Spacer(Modifier.width(6.dp))
            RoundButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, tr("Następny"), 40.dp) { haptics.tick(); month = month.plusMonths(1) }
        }
    }
    if (years) {
        YearGrid(month.year, min, max) { month = month.withYear(it); years = false }
        return
    }
    Row(Modifier.fillMaxWidth()) {
        DayOfWeek.entries.forEach {
            Box(Modifier.weight(1f).height(26.dp), contentAlignment = Alignment.Center) {
                Text(it.getDisplayName(TextStyle.SHORT_STANDALONE, locale), color = p.secondary, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
    val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val today = remember { LocalDate.now() }
    Column {
        repeat(6) { w ->
            val week = first.plusWeeks(w.toLong())
            Row(
                Modifier.fillMaxWidth().height(CELL)
                    .then(if (wholeWeek && week == monday) Modifier.clip(CircleShape).background(p.accent) else Modifier),
            ) {
                repeat(7) { i ->
                    val d = week.plusDays(i.toLong())
                    val inside = YearMonth.from(d) == month
                    // a week can be picked by any of its days; single days only from their own month
                    val open = (inside || wholeWeek) && (min == null || d >= min || wholeWeek && week.plusDays(6) >= min) && (max == null || d <= max || wholeWeek && week <= max)
                    val on = if (wholeWeek) week == monday else inside && d == date
                    Box(Modifier.weight(1f).height(CELL), contentAlignment = Alignment.Center) {
                        if (inside || wholeWeek) Box(
                            Modifier
                                .size(CELL - 2.dp)
                                .clip(CircleShape)
                                .background(if (on && !wholeWeek) p.accent else Color.Transparent)
                                .then(if (d == today && !on) Modifier.border(1.5.dp, p.accentInk.copy(alpha = 0.6f), CircleShape) else Modifier)
                                .bouncyClick(0.85f, enabled = open) { haptics.tick(); onPick(d) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                d.dayOfMonth.toString(), fontSize = 15.sp,
                                color = if (on) Color.White else if (!open) p.secondary.copy(alpha = 0.35f) else if (!inside) p.secondary else p.content,
                                fontWeight = if (on || d == today) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YearGrid(year: Int, min: LocalDate?, max: LocalDate?, onPick: (Int) -> Unit) {
    val haptics = LocalHaptics.current
    val now = remember { LocalDate.now().year }
    val years = remember(min, max) { ((min?.year ?: minOf(1900, year))..(max?.year ?: maxOf(now + 100, year))).toList() }
    val grid = rememberLazyGridState((years.indexOf(year) - 8).coerceAtLeast(0) / 4 * 4)
    LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxWidth().height(26.dp + CELL * 6), grid, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(years) { y -> Tile(y.toString(), y == year) { haptics.tick(); onPick(y) } }
    }
}

@Composable
private fun MonthGrid(date: LocalDate, min: LocalDate?, max: LocalDate?, locale: Locale, onPick: (LocalDate) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    var years by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(CircleShape).bouncyClick(0.95f) { haptics.tick(); years = !years }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(date.year.toString(), color = p.content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.Rounded.ExpandMore, null, Modifier.size(22.dp).graphicsLayer { rotationZ = if (years) 180f else 0f }, tint = p.secondary)
        }
        Spacer(Modifier.weight(1f))
        if (!years) {
            RoundButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, tr("Poprzedni"), 40.dp) { haptics.tick(); onPick(date.minusYears(1)) }
            Spacer(Modifier.width(6.dp))
            RoundButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, tr("Następny"), 40.dp) { haptics.tick(); onPick(date.plusYears(1)) }
        }
    }
    if (years) YearGrid(date.year, min, max) { onPick(date.withYear(it)); years = false }
    else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (1..12).chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { m ->
                    val d = date.withDayOfMonth(1).withMonth(m)
                    val open = (min == null || YearMonth.from(d) >= YearMonth.from(min)) && (max == null || YearMonth.from(d) <= YearMonth.from(max))
                    Box(Modifier.weight(1f)) {
                        Tile(d.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale), m == date.monthValue, open) { haptics.tick(); onPick(d) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val p = palette()
    Box(
        Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(14.dp)).background(if (on) p.accent else p.chip).bouncyClick(0.94f, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, fontSize = 15.sp, maxLines = 1, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
            color = if (on) Color.White else if (enabled) p.content else p.secondary.copy(alpha = 0.4f),
        )
    }
}

// ------------------------------------------------------------------ time

private val WHEEL_ROW = 44.dp

/** Hours and minutes on two wheels. */
@Composable
private fun TimeWheels(time: LocalTime, onChange: (LocalTime) -> Unit) {
    val p = palette()
    Box(Modifier.fillMaxWidth().height(WHEEL_ROW * 3), contentAlignment = Alignment.Center) {
        Box(Modifier.width(190.dp).height(WHEEL_ROW).clip(RoundedCornerShape(16.dp)).background(p.chip))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // the wheels answer later than they are drawn, so they work on the latest time
            val now = androidx.compose.runtime.rememberUpdatedState(time)
            Wheel(24, time.hour) { onChange(now.value.withHour(it)) }
            Text(":", color = p.content, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Wheel(60, time.minute) { onChange(now.value.withMinute(it)) }
        }
    }
}

/** Endless wheel of 0 until [count]; what stops in the middle is chosen, a tap brings a number there. */
@Composable
private fun Wheel(count: Int, value: Int, onChange: (Int) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val turns = 200
    val state = rememberLazyListState(count * turns / 2 + value)
    val middle by remember { derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset * 2 > (state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: Int.MAX_VALUE)) 1 else 0 } }
    val tell by androidx.compose.runtime.rememberUpdatedState(onChange)
    LaunchedEffect(state) { snapshotFlow { middle }.drop(1).collect { haptics.tick(); tell(it % count) } }
    LazyColumn(
        Modifier.width(86.dp).height(WHEEL_ROW * 3),
        state = state, contentPadding = PaddingValues(vertical = WHEEL_ROW), flingBehavior = rememberSnapFlingBehavior(state),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(count * turns) { i ->
            Box(
                Modifier.fillMaxSize().height(WHEEL_ROW).combinedClickableNoRipple { scope.launch { state.animateScrollToItem(i) } },
                contentAlignment = Alignment.Center,
            ) {
                val on = i == middle
                Text(
                    String.format(Locale.ROOT, "%02d", i % count), fontSize = if (on) 24.sp else 20.sp,
                    color = if (on) p.content else p.secondary.copy(alpha = 0.55f), fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}
