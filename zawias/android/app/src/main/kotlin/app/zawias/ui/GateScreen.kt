package app.zawias.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.zawias.core.Db
import app.zawias.core.KIND_3DS
import app.zawias.core.KIND_PC
import app.zawias.guard.Gate

/** Pełnoekranowa bramka: jedno zdanie u góry, wybór na dole. Nie zna usługi, więc da się ją narysować w teście. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GateScreen(
    gate: Gate, round: Int, query: String, db: Db,
    play: (String) -> Unit, search: (String) -> Unit, browser: (String) -> Unit, leave: () -> Unit, more: () -> Unit, done: () -> Unit,
) {
    var text by rememberSaveable(round) { mutableStateOf(if (gate == Gate.FAILED) query else "") }
    val typing = WindowInsets.isImeVisible
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Klawiatura z TikToka nie może zasłonić wyboru.
    LaunchedEffect(round) { withFrameMillis { }; focus.clearFocus(true); keyboard?.hide() }
    val seen = remember(round) { Animatable(0f) }
    LaunchedEffect(round) { seen.animateTo(1f, tween(320, easing = LinearOutSlowInEasing)) }
    Box(Modifier.fillMaxSize().background(White), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().systemBarsPadding().imePadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp)
                .graphicsLayer { alpha = seen.value; translationY = (1 - seen.value) * 16.dp.toPx() },
        ) {
            Column(Modifier.weight(1f).softEnd().verticalScroll(rememberScrollState()).padding(top = 56.dp, bottom = 24.dp)) {
                when (gate) {
                    Gate.SHORTS -> {
                        Label("Shorts są zamknięte.", Type.big)
                        Spacer(Modifier.height(10.dp))
                        Label("Zwykłe filmy działają jak zawsze.", Type.body, Soft)
                    }
                    Gate.TIKTOK, Gate.FAILED -> {
                        Label(if (gate == Gate.FAILED) "TikTok nie otworzył wyszukiwarki." else "Czego szukasz?", if (gate == Gate.FAILED) Type.title else Type.big)
                        Spacer(Modifier.height(20.dp))
                        Field(text, "Szukaj na TikToku", options = KeyboardOptions(KeyboardCapitalization.None, imeAction = ImeAction.Search),
                            actions = KeyboardActions(onSearch = { search(text) }), end = {
                                Box(Modifier.fillMaxHeight().clickable(role = Role.Button) { search(text) }.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) { Label("Szukaj", Type.key, Blue) }
                            }) { text = it.take(120) }
                    }
                    Gate.ASK -> {
                        Label("${db.prefs.askMinutes} minut na TikToku", Type.body, Soft)
                        Spacer(Modifier.height(4.dp))
                        BigLine("Skończyłeś?", Type.big)
                        if (query.isNotBlank()) { Spacer(Modifier.height(10.dp)); Label("Szukane: „$query”", Type.body, Ink, lines = 3) }
                    }
                }
                if (!typing && gate != Gate.FAILED) db.lastGame()?.let { (s, g) ->
                    Label("Ostatnio", Type.small, Soft, Modifier.padding(top = 40.dp, bottom = 10.dp))
                    LastGame(s, g)
                }
            }
            if (!typing) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (gate == Gate.ASK) Key("Tak, kończę", Weight.MAIN, onClick = done)
                if (gate == Gate.FAILED) Key("Szukaj w przeglądarce", Weight.SECOND) { browser(text) }
                Key("Gram na 3DS", if (gate == Gate.ASK) Weight.SECOND else Weight.MAIN, icon = Icons.Console) { play(KIND_3DS) }
                Key("Gram na komputerze", Weight.SECOND, icon = Icons.Pc) { play(KIND_PC) }
                if (gate == Gate.ASK) MoreTime(round, db.prefs.askMinutes, more)
                else Key(if (gate == Gate.SHORTS) "Wróć do YouTube’a" else "Wyjdź z TikToka", Weight.QUIET, onClick = leave)
            }
        }
    }
}

/** Kolejne minuty dopiero po trzech sekundach, żeby odpowiedź nie była odruchem. */
@Composable
private fun MoreTime(key: Any, minutes: Int, more: () -> Unit) {
    var fill by remember(key) { mutableFloatStateOf(0f) }
    LaunchedEffect(key) {
        val t0 = withFrameMillis { it }
        while (fill < 1f) withFrameMillis { fill = ((it - t0) / 3000f).coerceAtMost(1f) }
    }
    Key("Jeszcze $minutes min", Weight.QUIET, enabled = fill >= 1f, fill = fill, onClick = more)
}
