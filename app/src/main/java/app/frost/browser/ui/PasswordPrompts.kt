package app.frost.browser.ui

import app.frost.browser.util.tr

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Urls
import org.mozilla.geckoview.Autocomplete

/** "Save password for example.com?" – right above the bar, out of the way of the page. */
@Composable
fun SavePasswordSheet(login: Autocomplete.LoginEntry, onAnswer: (Boolean) -> Unit) {
    val p = palette()
    LoginCard(tr("Zapisać hasło?"), listOfNotNull(login.username.ifBlank { null }, Urls.displayHost(login.origin)).joinToString(" · "), onOutside = null) {
        Text(
            if (app.frost.browser.BuildConfig.FXA_CLIENT_ID.isNotEmpty()) tr("Zostanie zaszyfrowane i zsynchronizowane z Zen przez konto Firefox.") else tr("Zostanie zaszyfrowane i zapisane tylko w tym telefonie."),
            color = p.secondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 12.dp),
        )
        PopButtons(tr("Zapisz"), tr("Nie teraz"), onOk = { onAnswer(true) }, onCancel = { onAnswer(false) })
    }
}

/** Several saved accounts for this site: pick one to fill in. */
@Composable
fun PickLoginSheet(logins: List<Autocomplete.LoginEntry>, onAnswer: (Int?) -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    LoginCard(tr("Zaloguj jako…"), Urls.displayHost(logins.firstOrNull()?.origin), onOutside = { onAnswer(null) }) {
        Spacer(Modifier.height(10.dp))
        logins.forEachIndexed { i, l ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .bouncyClick(0.97f) { haptics.confirm(); onAnswer(i) }
                    .padding(horizontal = 6.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Favicon(l.origin, 32.dp)
                Spacer(Modifier.width(14.dp))
                Text(l.username.ifBlank { tr("(bez nazwy użytkownika)") }, color = p.content, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun LoginCard(title: String, detail: String, onOutside: (() -> Unit)?, content: @Composable () -> Unit) {
    val p = palette()
    PopCard(Spot.Bar(), 480.dp, onOutside) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Badge(Icons.Rounded.Key)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = p.content, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (detail.isNotBlank()) Text(detail, color = p.secondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            content()
        }
    }
}
