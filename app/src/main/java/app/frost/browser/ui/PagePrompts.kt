package app.frost.browser.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.engine.TabManager
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.tr
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import java.util.Locale

/**
 * Everything a page can ask the user: <select> lists, alert/confirm/prompt, date, time and colour
 * pickers, "leave this page?", form re-sending, HTTP logins and navigator.share(). Lists open right
 * by the field that was tapped ([touched]), questions in the middle of the screen, signed with the
 * name of the site.
 */
@Composable
fun PagePromptHost(pp: TabManager.PagePrompt, pageUrl: String?, touched: Offset?, onAnswer: (PromptResponse) -> Unit) {
    when (val prompt = pp.prompt) {
        is PromptDelegate.ChoicePrompt -> ChoiceCard(prompt, touched, onAnswer)
        is PromptDelegate.AlertPrompt -> MessageCard(
            askerOf(prompt.title, pageUrl), prompt.title, prompt.message, ok = tr("OK"), cancel = null,
            onOk = { onAnswer(prompt.dismiss()) }, onCancel = { onAnswer(prompt.dismiss()) },
        )
        is PromptDelegate.ButtonPrompt -> MessageCard(
            askerOf(prompt.title, pageUrl), prompt.title, prompt.message, ok = tr("OK"), cancel = tr("Anuluj"),
            onOk = { onAnswer(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) },
            onCancel = { onAnswer(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) },
        )
        is PromptDelegate.TextPrompt -> TextCard(prompt, askerOf(prompt.title, pageUrl), onAnswer)
        is PromptDelegate.AuthPrompt -> AuthCard(prompt, prompt.authOptions.uri ?: pageUrl, onAnswer)
        is PromptDelegate.ColorPrompt -> ColorCard(prompt, onAnswer)
        is PromptDelegate.DateTimePrompt -> DateTimeCard(prompt, onAnswer)
        is PromptDelegate.BeforeUnloadPrompt -> MessageCard(
            pageUrl, tr("Opuścić tę stronę?"), tr("Zmiany, które wprowadzono na stronie, mogą nie zostać zapisane."),
            ok = tr("Opuść"), cancel = tr("Zostań"), danger = true,
            onOk = { onAnswer(prompt.confirm(AllowOrDeny.ALLOW)) },
            onCancel = { onAnswer(prompt.confirm(AllowOrDeny.DENY)) },
        )
        is PromptDelegate.RepostConfirmPrompt -> MessageCard(
            pageUrl, tr("Wysłać formularz ponownie?"), tr("Odświeżenie wyśle jeszcze raz dane, które już wysłano, np. zamówienie lub płatność."),
            ok = tr("Wyślij ponownie"), cancel = tr("Anuluj"), danger = true,
            onOk = { onAnswer(prompt.confirm(AllowOrDeny.ALLOW)) },
            onCancel = { onAnswer(prompt.confirm(AllowOrDeny.DENY)) },
        )
        is PromptDelegate.SharePrompt -> ShareRequest(prompt, onAnswer)
        else -> LaunchedEffect(prompt) { onAnswer(prompt.dismiss()) }
    }
}

private val address = Regex("https?://[^\\s\"'”»]+")

/**
 * The engine signs a page's question with "The page at https://… says:", in English. The address in
 * it is worth keeping, because a frame inside the page may be the one asking; the sentence is not.
 */
private fun askerOf(title: String?, pageUrl: String?): String? = title?.let { address.find(it)?.value?.trimEnd(':', '.', ',') } ?: pageUrl

// ------------------------------------------------------------------ shared pieces

/** A question in the middle of the screen. */
@Composable
fun QuestionCard(onOutside: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    PopCard(Spot.Middle, 348.dp, onOutside) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 18.dp)) { content() }
    }
}

@Composable
private fun InputField(
    value: String,
    hint: String,
    secret: Boolean = false,
    focus: FocusRequester? = null,
    marked: Boolean = false,
    onDone: () -> Unit = {},
    onChange: (String) -> Unit,
) {
    val p = palette()
    // [marked]: what is already there is selected, so typing replaces it
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(if (marked) 0 else value.length, value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.chip)
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        if (value.isEmpty()) Text(hint, color = p.secondary, fontSize = 16.sp, maxLines = 1)
        BasicTextField(
            value = field,
            onValueChange = { field = it; if (it.text != value) onChange(it.text) },
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = TextStyle(color = p.content, fontSize = 16.sp),
            cursorBrush = SolidColor(p.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
        )
    }
}

// ------------------------------------------------------------------ alert / confirm

@Composable
private fun MessageCard(
    asker: String?,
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
    QuestionCard(onOutside = onCancel) {
        AskingSite(asker, hostOrUrl(asker.orEmpty()).ifBlank { tr("Strona pyta") })
        // the page's own title, when it has one that is not just its address again
        val head = title?.takeIf { it.isNotBlank() && !address.containsMatchIn(it) }
        if (head != null) Text(head, color = p.content, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
        if (!message.isNullOrBlank()) {
            val short = head == null && message.length <= 90
            Text(
                message, color = if (head == null) p.content else p.secondary,
                fontSize = if (short) 19.sp else 16.sp, lineHeight = if (short) 26.sp else 23.sp,
                fontWeight = if (short) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.padding(top = if (head == null) 14.dp else 8.dp),
            )
        }
        PopButtons(ok, cancel, danger, onOk = onOk, onCancel = onCancel)
    }
}

// ------------------------------------------------------------------ prompt()

@Composable
private fun TextCard(prompt: PromptDelegate.TextPrompt, asker: String?, onAnswer: (PromptResponse) -> Unit) {
    val p = palette()
    var text by remember(prompt) { mutableStateOf(prompt.defaultValue.orEmpty()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(prompt) { runCatching { focus.requestFocus() } }
    QuestionCard(onOutside = { onAnswer(prompt.dismiss()) }) {
        AskingSite(asker, hostOrUrl(asker.orEmpty()).ifBlank { tr("Strona pyta") })
        prompt.message?.takeIf { it.isNotBlank() }?.let {
            Text(it, color = p.content, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
        }
        Spacer(Modifier.height(14.dp))
        InputField(text, "", focus = focus, marked = true, onDone = { onAnswer(prompt.confirm(text)) }) { text = it }
        PopButtons(tr("OK"), tr("Anuluj"), onOk = { onAnswer(prompt.confirm(text)) }, onCancel = { onAnswer(prompt.dismiss()) })
    }
}

// ------------------------------------------------------------------ HTTP login

@Composable
private fun AuthCard(prompt: PromptDelegate.AuthPrompt, asker: String?, onAnswer: (PromptResponse) -> Unit) {
    val p = palette()
    val opts = prompt.authOptions
    val onlyPassword = opts.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
    val failed = opts.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.PREVIOUS_FAILED != 0
    var user by remember(prompt) { mutableStateOf(opts.username.orEmpty()) }
    var pass by remember(prompt) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val answer = { onAnswer(if (onlyPassword) prompt.confirm(pass) else prompt.confirm(user, pass)) }
    LaunchedEffect(prompt) { runCatching { focus.requestFocus() } }
    QuestionCard(onOutside = { onAnswer(prompt.dismiss()) }) {
        AskingSite(asker, hostOrUrl(asker.orEmpty()))
        Text(tr("Zaloguj się"), color = p.content, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp))
        prompt.message?.takeIf { it.isNotBlank() }?.let { Text(it, color = p.secondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 6.dp)) }
        if (failed) Text(tr("Poprzednia próba się nie udała."), color = p.danger, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(14.dp))
        if (!onlyPassword) {
            InputField(user, tr("Nazwa użytkownika"), focus = focus) { user = it }
            Spacer(Modifier.height(8.dp))
        }
        InputField(pass, tr("Hasło"), secret = true, focus = if (onlyPassword) focus else null, onDone = answer) { pass = it }
        PopButtons(tr("Zaloguj"), tr("Anuluj"), onOk = answer, onCancel = { onAnswer(prompt.dismiss()) })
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

/** From this many choices on, the list can be searched. */
private const val SEARCHABLE = 16

@Composable
private fun ChoiceCard(prompt: PromptDelegate.ChoicePrompt, touched: Offset?, onAnswer: (PromptResponse) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val all = remember(prompt) { flatten(prompt.choices) }
    val multiple = prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
    var picked by remember(prompt) {
        mutableStateOf(all.filterIsInstance<ChoiceRow.Item>().filter { it.choice.selected }.map { it.choice.id }.toSet())
    }
    var query by remember(prompt) { mutableStateOf("") }
    val rows = remember(all, query) {
        if (query.isBlank()) all else all.filter { it is ChoiceRow.Item && it.choice.label.contains(query.trim(), ignoreCase = true) }
    }
    // opens at the current choice, with a bit of what comes before it
    val list = rememberLazyListState((all.indexOfFirst { it is ChoiceRow.Item && it.choice.selected } - 2).coerceAtLeast(0))
    // as wide as its words need
    val width = remember(all) { ((all.maxOfOrNull { (it as? ChoiceRow.Item)?.choice?.label?.length ?: 0 } ?: 0) * 9 + 84).coerceIn(230, 340).dp }
    LaunchedEffect(prompt) { haptics.rise() }
    PopCard(touched?.let { Spot.At(it) } ?: Spot.Middle, if (all.size >= SEARCHABLE) 340.dp else width, onOutside = { onAnswer(prompt.dismiss()) }) {
        Column(Modifier.fillMaxWidth()) {
            if (all.size >= SEARCHABLE) Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 15.dp, bottom = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = p.secondary)
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(tr("Szukaj na liście"), color = p.secondary, fontSize = 16.sp, maxLines = 1)
                    BasicTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        textStyle = TextStyle(color = p.content, fontSize = 16.sp), cursorBrush = SolidColor(p.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (all.size >= SEARCHABLE) Box(Modifier.fillMaxWidth().height(1.dp).background(p.divider))
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list, contentPadding = PaddingValues(7.dp)) {
                items(rows) { row ->
                    when (row) {
                        is ChoiceRow.Header -> Text(
                            row.label, color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 13.dp, end = 13.dp, top = 14.dp, bottom = 6.dp),
                        )
                        ChoiceRow.Divider -> Box(Modifier.padding(horizontal = 13.dp, vertical = 6.dp).fillMaxWidth().height(1.dp).background(p.divider))
                        is ChoiceRow.Item -> ChoiceLine(row, on = row.choice.id in picked && !(row.choice.disabled && !multiple), multiple) {
                            val c = row.choice
                            if (multiple) {
                                haptics.tick()
                                picked = if (c.id in picked) picked - c.id else picked + c.id
                            } else {
                                haptics.confirm()
                                onAnswer(prompt.confirm(c))
                            }
                        }
                    }
                }
                if (rows.isEmpty()) item { Text(tr("Brak wyników"), color = p.secondary, fontSize = 15.sp, modifier = Modifier.padding(13.dp)) }
            }
            if (multiple) PopButtons(
                tr("Gotowe"), null, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                onOk = { onAnswer(prompt.confirm(picked.toTypedArray())) }, onCancel = {},
            )
        }
    }
}

@Composable
private fun ChoiceLine(row: ChoiceRow.Item, on: Boolean, multiple: Boolean, onClick: () -> Unit) {
    val p = palette()
    val c = row.choice
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp))
            .background(if (on && !multiple) p.accentInk.copy(alpha = if (p.dark) 0.18f else 0.10f) else Color.Transparent)
            .bouncyClick(0.98f, enabled = !c.disabled, onClick = onClick)
            .heightIn(min = 50.dp)
            .padding(start = 13.dp, end = 13.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            c.label, fontSize = 16.sp, lineHeight = 21.sp,
            color = if (c.disabled) p.secondary.copy(alpha = 0.6f) else if (on && !multiple) p.accentInk else p.content,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (multiple) {
            val box = RoundedCornerShape(8.dp)
            Box(
                Modifier.size(24.dp).clip(box).background(if (on) p.accent else Color.Transparent)
                    .border(2.dp, if (on) p.accent else p.secondary.copy(alpha = 0.5f), box),
                contentAlignment = Alignment.Center,
            ) { if (on) Icon(Icons.Rounded.Check, null, Modifier.size(17.dp), tint = Color.White) }
        } else if (on) {
            Spacer(Modifier.width(10.dp))
            Icon(Icons.Rounded.Check, null, Modifier.size(21.dp), tint = p.accentInk)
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
private fun ColorCard(prompt: PromptDelegate.ColorPrompt, onAnswer: (PromptResponse) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    var hex by remember(prompt) { mutableStateOf(prompt.defaultValue?.lowercase(Locale.ROOT) ?: "#2f6bff") }
    val swatches = remember(prompt) { (prompt.predefinedValues?.toList().orEmpty() + defaultColors).map { it.lowercase(Locale.ROOT) }.distinct() }
    val valid = Regex("^#[0-9a-f]{6}$").matches(hex)
    QuestionCard(onOutside = { onAnswer(prompt.dismiss()) }) {
        Text(tr("Wybierz kolor"), color = p.content, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            swatches.forEach { s ->
                val c = parseColor(s) ?: return@forEach
                val on = s == hex
                Box(
                    Modifier
                        .size(40.dp)
                        .bouncyClick(0.85f) { haptics.tick(); hex = s }
                        .border(if (on) 2.5.dp else 0.dp, if (on) p.accentInk else Color.Transparent, CircleShape)
                        .padding(if (on) 5.dp else 0.dp)
                        .clip(CircleShape)
                        .background(c)
                        .border(1.dp, p.content.copy(alpha = 0.14f), CircleShape),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(parseColor(hex) ?: Color.Transparent)
                    .border(1.dp, p.content.copy(alpha = 0.14f), RoundedCornerShape(16.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) { InputField(hex, "#rrggbb") { hex = it.lowercase(Locale.ROOT) } }
        }
        PopButtons(tr("Wybierz"), tr("Anuluj"), enabled = valid, onOk = { onAnswer(prompt.confirm(hex)) }, onCancel = { onAnswer(prompt.dismiss()) })
    }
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
