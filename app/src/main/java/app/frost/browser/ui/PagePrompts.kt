package app.frost.browser.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.DialogInterface
import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.engine.TabManager
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import dev.chrisbanes.haze.HazeState
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.DateTimePrompt.Type as DT
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import java.util.Calendar
import java.util.Locale

/**
 * Everything a page can ask the user: <select> lists, alert/confirm/prompt, date, time and colour
 * pickers, "leave this page?", form re-sending, HTTP logins and navigator.share().
 * Date and time use Android's own pickers; the rest are Frost glass cards above the bar.
 */
@Composable
fun PagePromptHost(pp: TabManager.PagePrompt, haze: HazeState, onAnswer: (PromptResponse) -> Unit) {
    when (val prompt = pp.prompt) {
        is PromptDelegate.ChoicePrompt -> ChoiceCard(prompt, haze, onAnswer)
        is PromptDelegate.AlertPrompt -> MessageCard(
            haze, prompt.title, prompt.message, ok = tr("OK"), cancel = null,
            onOk = { onAnswer(prompt.dismiss()) }, onCancel = { onAnswer(prompt.dismiss()) },
        )
        is PromptDelegate.ButtonPrompt -> MessageCard(
            haze, prompt.title, prompt.message, ok = tr("OK"), cancel = tr("Anuluj"),
            onOk = { onAnswer(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) },
            onCancel = { onAnswer(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) },
        )
        is PromptDelegate.TextPrompt -> TextCard(prompt, haze, onAnswer)
        is PromptDelegate.AuthPrompt -> AuthCard(prompt, haze, onAnswer)
        is PromptDelegate.ColorPrompt -> ColorCard(prompt, haze, onAnswer)
        is PromptDelegate.DateTimePrompt -> DateTimePicker(prompt, onAnswer)
        is PromptDelegate.BeforeUnloadPrompt -> MessageCard(
            haze, tr("Opuścić tę stronę?"), tr("Zmiany, które wprowadzono na stronie, mogą nie zostać zapisane."),
            ok = tr("Opuść"), cancel = tr("Zostań"), danger = true,
            onOk = { onAnswer(prompt.confirm(AllowOrDeny.ALLOW)) },
            onCancel = { onAnswer(prompt.confirm(AllowOrDeny.DENY)) },
        )
        is PromptDelegate.RepostConfirmPrompt -> MessageCard(
            haze, tr("Wysłać formularz ponownie?"), tr("Odświeżenie wyśle jeszcze raz dane, które już wysłano, np. zamówienie lub płatność."),
            ok = tr("Wyślij ponownie"), cancel = tr("Anuluj"), danger = true,
            onOk = { onAnswer(prompt.confirm(AllowOrDeny.ALLOW)) },
            onCancel = { onAnswer(prompt.confirm(AllowOrDeny.DENY)) },
        )
        is PromptDelegate.SharePrompt -> ShareRequest(prompt, onAnswer)
        else -> LaunchedEffect(prompt) { onAnswer(prompt.dismiss()) }
    }
}

// ------------------------------------------------------------------ shared card

@Composable
private fun PageCard(haze: HazeState, onOutside: () -> Unit, content: @Composable () -> Unit) {
    val p = palette()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (p.dark) 0.35f else 0.18f))
            .combinedClickableNoRipple { onOutside() }
            .imePadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = p.aboveBar)
                .fillMaxWidth()
                .floating(RoundedCornerShape(28.dp), p)
                .glass(haze, RoundedCornerShape(28.dp), p, strong = true)
                .combinedClickableNoRipple { }
                .padding(18.dp),
        ) { content() }
    }
}

@Composable
private fun CardTitle(title: String?, subtitle: String? = null) {
    val p = palette()
    if (!title.isNullOrBlank()) {
        Text(title, color = p.content, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (!subtitle.isNullOrBlank()) {
        Text(subtitle, color = p.secondary, fontSize = 14.sp, modifier = Modifier.padding(top = if (title.isNullOrBlank()) 0.dp else 6.dp))
    }
}

@Composable
private fun TwoButtons(ok: String, cancel: String?, danger: Boolean = false, onOk: () -> Unit, onCancel: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (cancel != null) {
            Box(
                Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(CircleShape)
                    .background(p.chip)
                    .bouncyClick(0.94f) { haptics.fall(); onCancel() },
                contentAlignment = Alignment.Center,
            ) { Text(cancel, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        }
        Box(Modifier.weight(1f)) {
            if (danger) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(CircleShape)
                        .background(p.danger)
                        .bouncyClick(0.94f) { haptics.confirm(); onOk() },
                    contentAlignment = Alignment.Center,
                ) { Text(ok, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            } else PrimaryButton(ok) { haptics.confirm(); onOk() }
        }
    }
}

@Composable
private fun InputField(
    value: String,
    hint: String,
    secret: Boolean = false,
    focus: FocusRequester? = null,
    onChange: (String) -> Unit,
) {
    val p = palette()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.chip)
            .padding(14.dp),
    ) {
        if (value.isEmpty()) Text(hint, color = p.secondary, fontSize = 15.sp, maxLines = 1)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = TextStyle(color = p.content, fontSize = 15.sp),
            cursorBrush = SolidColor(p.accent),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
        )
    }
}

// ------------------------------------------------------------------ alert / confirm

@Composable
private fun MessageCard(
    haze: HazeState,
    title: String?,
    message: String?,
    ok: String,
    cancel: String?,
    danger: Boolean = false,
    onOk: () -> Unit,
    onCancel: () -> Unit,
) {
    val p = palette()
    val haptics = LocalHaptics.current
    LaunchedEffect(Unit) { haptics.rise() }
    PageCard(haze, onOutside = onCancel) {
        CardTitle(title?.takeIf { it.isNotBlank() } ?: tr("Strona pyta"))
        if (!message.isNullOrBlank()) {
            Column(
                Modifier
                    .padding(top = 8.dp)
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.45f).dp)
                    .verticalScroll(rememberScrollState()),
            ) { Text(message, color = p.content.copy(alpha = 0.85f), fontSize = 15.sp) }
        }
        TwoButtons(ok, cancel, danger, onOk, onCancel)
    }
}

// ------------------------------------------------------------------ prompt()

@Composable
private fun TextCard(prompt: PromptDelegate.TextPrompt, haze: HazeState, onAnswer: (PromptResponse) -> Unit) {
    var text by remember(prompt) { mutableStateOf(prompt.defaultValue.orEmpty()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(prompt) { runCatching { focus.requestFocus() } }
    PageCard(haze, onOutside = { onAnswer(prompt.dismiss()) }) {
        CardTitle(prompt.title?.takeIf { it.isNotBlank() } ?: tr("Strona pyta"), prompt.message)
        Spacer(Modifier.height(12.dp))
        InputField(text, "", focus = focus) { text = it }
        TwoButtons(tr("OK"), tr("Anuluj"), onOk = { onAnswer(prompt.confirm(text)) }, onCancel = { onAnswer(prompt.dismiss()) })
    }
}

// ------------------------------------------------------------------ HTTP login

@Composable
private fun AuthCard(prompt: PromptDelegate.AuthPrompt, haze: HazeState, onAnswer: (PromptResponse) -> Unit) {
    val opts = prompt.authOptions
    val onlyPassword = opts.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
    val failed = opts.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.PREVIOUS_FAILED != 0
    var user by remember(prompt) { mutableStateOf(opts.username.orEmpty()) }
    var pass by remember(prompt) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(prompt) { runCatching { focus.requestFocus() } }
    val host = opts.uri?.let { Urls.displayHost(it) }.orEmpty()
    PageCard(haze, onOutside = { onAnswer(prompt.dismiss()) }) {
        CardTitle(
            tr("Zaloguj się"),
            listOfNotNull(
                host.ifBlank { null },
                prompt.message?.takeIf { it.isNotBlank() },
                if (failed) tr("Poprzednia próba się nie udała.") else null,
            ).joinToString("\n"),
        )
        Spacer(Modifier.height(12.dp))
        if (!onlyPassword) {
            InputField(user, tr("Nazwa użytkownika"), focus = focus) { user = it }
            Spacer(Modifier.height(8.dp))
        }
        InputField(pass, tr("Hasło"), secret = true, focus = if (onlyPassword) focus else null) { pass = it }
        TwoButtons(
            tr("Zaloguj"), tr("Anuluj"),
            onOk = { onAnswer(if (onlyPassword) prompt.confirm(pass) else prompt.confirm(user, pass)) },
            onCancel = { onAnswer(prompt.dismiss()) },
        )
    }
}

// ------------------------------------------------------------------ <select>

private sealed interface ChoiceRow {
    data class Header(val label: String) : ChoiceRow
    data object Divider : ChoiceRow
    data class Item(val choice: PromptDelegate.ChoicePrompt.Choice, val nested: Boolean) : ChoiceRow
}

private fun flatten(choices: Array<PromptDelegate.ChoicePrompt.Choice>?, nested: Boolean = false): List<ChoiceRow> =
    choices.orEmpty().flatMap { c ->
        when {
            c.separator -> listOf(ChoiceRow.Divider)
            c.items != null -> listOf(ChoiceRow.Header(c.label)) + flatten(c.items, nested = true)
            else -> listOf(ChoiceRow.Item(c, nested))
        }
    }

@Composable
private fun ChoiceCard(prompt: PromptDelegate.ChoicePrompt, haze: HazeState, onAnswer: (PromptResponse) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val rows = remember(prompt) { flatten(prompt.choices) }
    val multiple = prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
    var picked by remember(prompt) {
        mutableStateOf(rows.filterIsInstance<ChoiceRow.Item>().filter { it.choice.selected }.map { it.choice.id }.toSet())
    }
    LaunchedEffect(prompt) { haptics.rise() }
    PageCard(haze, onOutside = { onAnswer(prompt.dismiss()) }) {
        CardTitle(prompt.title?.takeIf { it.isNotBlank() }, prompt.message)
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.55f).dp),
        ) {
            items(rows) { row ->
                when (row) {
                    is ChoiceRow.Header -> Text(
                        row.label, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 6.dp, top = 12.dp, bottom = 4.dp),
                    )
                    ChoiceRow.Divider -> Box(
                        Modifier
                            .padding(vertical = 6.dp)
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(p.chip),
                    )
                    is ChoiceRow.Item -> {
                        val c = row.choice
                        val on = c.id in picked
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (on) p.accent.copy(alpha = 0.12f) else Color.Transparent)
                                .bouncyClick(0.98f, enabled = !c.disabled) {
                                    if (multiple) {
                                        haptics.tick()
                                        picked = if (on) picked - c.id else picked + c.id
                                    } else {
                                        haptics.confirm()
                                        onAnswer(prompt.confirm(c))
                                    }
                                }
                                .padding(start = if (row.nested) 18.dp else 10.dp, end = 10.dp, top = 13.dp, bottom = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                c.label, fontSize = 15.sp,
                                color = if (c.disabled) p.secondary.copy(alpha = 0.4f) else p.content,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                            if (multiple) {
                                Box(
                                    Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (on) p.accent else Color.Transparent)
                                        .border(2.dp, if (on) p.accent else p.secondary.copy(alpha = 0.5f), RoundedCornerShape(7.dp)),
                                    contentAlignment = Alignment.Center,
                                ) { if (on) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = Color.White) }
                            } else if (on) {
                                Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = p.accent)
                            }
                        }
                    }
                }
            }
        }
        if (multiple) {
            Spacer(Modifier.height(12.dp))
            PrimaryButton(tr("Gotowe")) { haptics.confirm(); onAnswer(prompt.confirm(picked.toTypedArray())) }
        }
    }
}

// ------------------------------------------------------------------ <input type="color">

private val defaultColors = listOf(
    "#000000", "#5f6368", "#9aa0a6", "#ffffff", "#ef4444", "#f97316", "#f59e0b", "#eab308",
    "#84cc16", "#22c55e", "#14b8a6", "#06b6d4", "#0ea5e9", "#2f6bff", "#6366f1", "#8b5cf6",
    "#a855f7", "#d946ef", "#ec4899", "#f43f5e", "#7c2d12", "#365314", "#1e3a8a", "#4c1d95",
)

private fun parseColor(hex: String): Color? =
    runCatching { Color(android.graphics.Color.parseColor(hex.trim())) }.getOrNull()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorCard(prompt: PromptDelegate.ColorPrompt, haze: HazeState, onAnswer: (PromptResponse) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    var hex by remember(prompt) { mutableStateOf(prompt.defaultValue?.lowercase(Locale.ROOT) ?: "#2f6bff") }
    val swatches = remember(prompt) { (prompt.predefinedValues?.toList().orEmpty() + defaultColors).map { it.lowercase(Locale.ROOT) }.distinct() }
    PageCard(haze, onOutside = { onAnswer(prompt.dismiss()) }) {
        CardTitle(prompt.title?.takeIf { it.isNotBlank() } ?: tr("Wybierz kolor"))
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            swatches.forEach { s ->
                val c = parseColor(s) ?: return@forEach
                val on = s == hex
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(c)
                        .border(if (on) 3.dp else 1.dp, if (on) p.accent else p.secondary.copy(alpha = 0.3f), CircleShape)
                        .bouncyClick(0.85f) { haptics.tick(); hex = s },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(parseColor(hex) ?: Color.Transparent)
                    .border(1.dp, p.secondary.copy(alpha = 0.3f), RoundedCornerShape(14.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) { InputField(hex, "#rrggbb") { hex = it.lowercase(Locale.ROOT) } }
        }
        val valid = Regex("^#[0-9a-f]{6}$").matches(hex)
        TwoButtons(
            tr("Wybierz"), tr("Anuluj"),
            onOk = { if (valid) onAnswer(prompt.confirm(hex)) else haptics.fall() },
            onCancel = { onAnswer(prompt.dismiss()) },
        )
    }
}

// ------------------------------------------------------------------ date and time

/** Gecko's formats: date yyyy-MM-dd, month yyyy-MM, week yyyy-Www, time HH:mm, local datetime yyyy-MM-ddTHH:mm. */
@Composable
private fun DateTimePicker(prompt: PromptDelegate.DateTimePrompt, onAnswer: (PromptResponse) -> Unit) {
    val context = LocalContext.current
    val clearLabel = tr("Wyczyść")
    DisposableEffect(prompt) {
        var answered = false
        fun send(value: String?) {
            if (answered) return
            answered = true
            onAnswer(if (value == null) prompt.dismiss() else prompt.confirm(value))
        }
        val type = prompt.type
        val cal = parseInto(prompt.defaultValue, type) ?: Calendar.getInstance()
        var open: android.app.Dialog? = null

        fun pickTime(onTime: (Int, Int) -> Unit): android.app.Dialog =
            TimePickerDialog(
                context, { _, h, m -> onTime(h, m) },
                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), DateFormat.is24HourFormat(context),
            ).apply {
                setButton(DialogInterface.BUTTON_NEUTRAL, clearLabel) { _, _ -> send("") }
                setOnCancelListener { send(null) }
            }

        open = if (type == DT.TIME) {
            pickTime { h, m -> send(String.format(Locale.ROOT, "%02d:%02d", h, m)) }
        } else {
            DatePickerDialog(context, { _, y, mo, d ->
                val date = String.format(Locale.ROOT, "%04d-%02d-%02d", y, mo + 1, d)
                when (type) {
                    DT.MONTH -> send(String.format(Locale.ROOT, "%04d-%02d", y, mo + 1))
                    DT.WEEK -> {
                        val w = isoCalendar().apply { set(y, mo, d) }
                        send(String.format(Locale.ROOT, "%04d-W%02d", w.weekYear, w.get(Calendar.WEEK_OF_YEAR)))
                    }
                    DT.DATETIME_LOCAL -> {
                        open = pickTime { h, m -> send(date + String.format(Locale.ROOT, "T%02d:%02d", h, m)) }
                        open?.show()
                    }
                    else -> send(date)
                }
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).apply {
                parseInto(prompt.minValue, type)?.let { datePicker.minDate = it.timeInMillis }
                parseInto(prompt.maxValue, type)?.let { datePicker.maxDate = it.timeInMillis }
                setButton(DialogInterface.BUTTON_NEUTRAL, clearLabel) { _, _ -> send("") }
                setOnCancelListener { send(null) }
            }
        }
        open?.show()
        onDispose {
            open?.setOnCancelListener(null)
            open?.dismiss()
            send(null)
        }
    }
}

private fun isoCalendar(): Calendar = Calendar.getInstance().apply {
    firstDayOfWeek = Calendar.MONDAY
    minimalDaysInFirstWeek = 4
}

private fun parseInto(value: String?, type: Int): Calendar? {
    if (value.isNullOrBlank()) return null
    return runCatching {
        val c = Calendar.getInstance().apply { clear() }
        when (type) {
            DT.TIME -> {
                val (h, m) = value.split(":").map { it.take(2).toInt() }
                Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }
            }
            DT.WEEK -> {
                val (y, w) = value.split("-W").map { it.toInt() }
                isoCalendar().apply { clear(); setWeekDate(y, w, Calendar.MONDAY) }
            }
            DT.MONTH -> {
                val (y, m) = value.split("-").map { it.toInt() }
                c.apply { set(y, m - 1, 1) }
            }
            else -> {
                val date = value.substringBefore("T")
                val (y, m, d) = date.split("-").map { it.toInt() }
                c.set(y, m - 1, d)
                value.substringAfter("T", "").takeIf { it.length >= 5 }?.let {
                    c.set(Calendar.HOUR_OF_DAY, it.take(2).toInt()); c.set(Calendar.MINUTE, it.substring(3, 5).toInt())
                }
                c
            }
        }
    }.getOrNull()
}

// ------------------------------------------------------------------ navigator.share()

@Composable
private fun ShareRequest(prompt: PromptDelegate.SharePrompt, onAnswer: (PromptResponse) -> Unit) {
    val context = LocalContext.current
    val chooserTitle = tr("Udostępnij")
    LaunchedEffect(prompt) {
        val text = listOfNotNull(prompt.text?.takeIf { it.isNotBlank() }, prompt.uri?.takeIf { it.isNotBlank() }).joinToString("\n")
        val ok = runCatching {
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text)
                        .apply { prompt.title?.let { putExtra(Intent.EXTRA_SUBJECT, it) } },
                    chooserTitle,
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.isSuccess
        onAnswer(prompt.confirm(if (ok) PromptDelegate.SharePrompt.Result.SUCCESS else PromptDelegate.SharePrompt.Result.FAILURE))
    }
}
