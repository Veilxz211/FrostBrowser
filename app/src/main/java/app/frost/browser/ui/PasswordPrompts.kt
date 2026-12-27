package app.frost.browser.ui

import app.frost.browser.util.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import dev.chrisbanes.haze.HazeState
import org.mozilla.geckoview.Autocomplete

/** "Save password for example.com?" – sits right above the bar. */
@Composable
fun SavePasswordSheet(login: Autocomplete.LoginEntry, haze: HazeState, onAnswer: (Boolean) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    PromptCard(haze) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeyBadge()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("Zapisać hasło?"), color = p.content, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    listOf(login.username.ifBlank { null }, Urls.displayHost(login.origin)).filterNotNull().joinToString(" · "),
                    color = p.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            if (app.frost.browser.BuildConfig.FXA_CLIENT_ID.isNotEmpty()) tr("Zostanie zaszyfrowane i zsynchronizowane z Zen przez konto Firefox.") else tr("Zostanie zaszyfrowane i zapisane tylko w tym telefonie."),
            color = p.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(CircleShape)
                    .background(p.chip)
                    .bouncyClick(0.94f) { haptics.fall(); onAnswer(false) },
                contentAlignment = Alignment.Center,
            ) { Text(tr("Nie teraz"), color = p.content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            Box(Modifier.weight(1f)) { PrimaryButton(tr("Zapisz")) { haptics.confirm(); onAnswer(true) } }
        }
    }
}

/** Several saved accounts for this site: pick one to fill in. */
@Composable
fun PickLoginSheet(logins: List<Autocomplete.LoginEntry>, haze: HazeState, onAnswer: (Int?) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    PromptCard(haze, onOutside = { onAnswer(null) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeyBadge()
            Spacer(Modifier.width(12.dp))
            Text(tr("Zaloguj jako…"), color = p.content, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        logins.forEachIndexed { i, l ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .bouncyClick(0.97f) { haptics.confirm(); onAnswer(i) }
                    .padding(horizontal = 6.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Favicon(l.origin, 28.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(l.username.ifBlank { tr("(bez nazwy użytkownika)") }, color = p.content, fontSize = 15.sp, maxLines = 1)
                    Text(Urls.displayHost(l.origin), color = p.secondary, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun KeyBadge() {
    val p = palette()
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(p.accent, p.accent2))),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Key, null, Modifier.size(20.dp), tint = Color.White) }
}

@Composable
private fun PromptCard(haze: HazeState, onOutside: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val p = palette()
    Box(
        Modifier
            .fillMaxSize()
            .then(if (onOutside != null) Modifier.combinedClickableNoRipple { onOutside() } else Modifier),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = p.aboveBar)
                .fillMaxWidth()
                .glass(haze, RoundedCornerShape(28.dp), p, strong = true)
                .combinedClickableNoRipple { }
                .padding(18.dp),
        ) { content() }
    }
}
