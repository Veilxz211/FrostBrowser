package app.zawias.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.zawias.core.Db
import app.zawias.core.KIND_3DS
import app.zawias.core.KIND_PC
import app.zawias.guard.Gate

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GateScreen(
    gate: Gate, round: Int, query: String, db: Db,
    play: (String) -> Unit, search: (String) -> Unit, browser: (String) -> Unit, leave: () -> Unit, more: () -> Unit, done: () -> Unit,
) {
    val opening = rememberOpening(round)
    var text by rememberSaveable(round) { mutableStateOf(if (gate == Gate.FAILED) query else "") }
    val typing = WindowInsets.isImeVisible
    val c = LocalColors.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Klawiatura z TikToka nie może zasłonić wyboru.
    LaunchedEffect(round) { withFrameMillis { }; focus.clearFocus(true); keyboard?.hide() }
    Box(Modifier.fillMaxSize().background(PlumLow), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
            Spacer(Modifier.height(8.dp))
            Lid(Modifier.weight(1f), open = { opening.value }) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center) {
                    when (gate) {
                        Gate.SHORTS -> {
                            Label("Shorts są zamknięte.", Type.huge, Shell)
                            Spacer(Modifier.height(8.dp))
                            Label("Zwykłe filmy działają jak zawsze.", Type.body, ShellSoft)
                            Remember(db)
                        }
                        Gate.TIKTOK, Gate.FAILED -> {
                            Label(if (gate == Gate.FAILED) "TikTok nie otworzył wyszukiwarki." else "Czego szukasz?", if (gate == Gate.FAILED) Type.title else Type.huge, Shell)
                            Spacer(Modifier.height(16.dp))
                            Field(text, "Szukaj na TikToku", icon = Icons.Search, dark = false, back = Shell, style = Type.head,
                                options = KeyboardOptions(KeyboardCapitalization.None, imeAction = ImeAction.Search), actions = KeyboardActions(onSearch = { search(text) })) { text = it.take(120) }
                            Spacer(Modifier.height(12.dp))
                            Key("Szukaj", Blue, BlueEdge, icon = Icons.Search, height = 58.dp) { search(text) }
                            if (!typing && gate != Gate.FAILED) Remember(db)
                        }
                        Gate.ASK -> {
                            Label("${db.prefs.askMinutes} minut na TikToku", Type.body, ShellSoft)
                            BigLine("Skończyłeś?", Type.huge, Shell)
                            if (query.isNotBlank()) { Spacer(Modifier.height(8.dp)); Label("Szukane: „$query”", Type.head, Yellow, lines = 3) }
                            Remember(db)
                        }
                    }
                }
            }
            Hinge()
            AnimatedVisibility(!typing) {
                Column(Modifier.padding(top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    var i = 0
                    val order = { i++ }
                    if (gate == Gate.ASK) Rise(round, order()) { Key("Tak, kończę", Green, GreenEdge, icon = Icons.Check, height = 78.dp, style = Type.title, onClick = done) }
                    if (gate == Gate.FAILED) Rise(round, order()) { Key("Szukaj w przeglądarce", c.surface, c.edge, icon = Icons.Browser, height = 60.dp) { browser(text) } }
                    Rise(round, order()) { Key("Gram na 3DS", Red, RedEdge, icon = Icons.Console, height = if (gate == Gate.ASK) 64.dp else 84.dp, style = if (gate == Gate.ASK) Type.key else Type.title) { play(KIND_3DS) } }
                    Rise(round, order()) { Key("Gram na komputerze", Blue, BlueEdge, icon = Icons.Pc, height = 64.dp) { play(KIND_PC) } }
                    Rise(round, order()) {
                        if (gate == Gate.ASK) MoreTime(round, db.prefs.askMinutes, more)
                        else Key(if (gate == Gate.SHORTS) "Wróć do YouTube’a" else "Wyjdź z TikToka", c.surface, c.edge, icon = Icons.Back, ink = Shell, height = 56.dp, onClick = leave)
                    }
                }
            }
        }
    }
}

val GreenEdge = androidx.compose.ui.graphics.Color(0xFF167A52)

/** Przypomnienie, do czego warto wrócić. */
@Composable
private fun Remember(db: Db) {
    val (s, g) = db.lastGame() ?: return
    Spacer(Modifier.height(28.dp))
    Label("Ostatnio", Type.small, ShellSoft)
    Spacer(Modifier.height(8.dp))
    LastGame(s, g)
}

/** Klawisze wsuwają się od dołu jeden po drugim, zaraz za klapką. */
@Composable
private fun Rise(key: Any, order: Int, content: @Composable () -> Unit) {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { kotlinx.coroutines.delay(50L * order); a.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 320f)) }
    Box(Modifier.graphicsLayer { translationY = (1 - a.value) * 60.dp.toPx(); alpha = a.value.coerceIn(0f, 1f) }) { content() }
}

/** Kolejne minuty dopiero po trzech sekundach, żeby odpowiedź nie była odruchem. */
@Composable
private fun MoreTime(key: Any, minutes: Int, more: () -> Unit) {
    val c = LocalColors.current
    var fill by remember(key) { mutableFloatStateOf(0f) }
    LaunchedEffect(key) {
        val t0 = withFrameMillis { it }
        while (fill < 1f) withFrameMillis { fill = ((it - t0) / 3000f).coerceAtMost(1f) }
    }
    Key("Jeszcze $minutes min", c.surface, c.edge, ink = Shell, height = 56.dp, enabled = fill >= 1f, fill = fill, onClick = more)
}
