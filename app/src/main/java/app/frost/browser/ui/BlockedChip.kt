package app.frost.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.engine.PopupGuard
import app.frost.browser.util.tr
import dev.chrisbanes.haze.HazeState

/** "Blocked a pop-up to x.com · Open · Always here", floating over the bottom bar. */
@Composable
fun BlockedChip(
    b: PopupGuard.Blocked,
    haze: HazeState,
    onOpen: () -> Unit,
    onAllowSite: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = palette()
    val shape = RoundedCornerShape(22.dp)
    val target = PopupGuard.siteOf(b.url) ?: b.url
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .floating(shape, p)
            .glass(haze, shape, p, strong = true)
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(30.dp).background(p.accent.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.GppGood, null, tint = p.accent, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val title = if (b.redirect) tr("Zablokowano przekierowanie") else tr("Zablokowano wyskakujące okno")
                    Text(
                        if (b.count > 1) "$title ×${b.count}" else title,
                        color = p.content, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "→ $target", color = p.secondary, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier.size(34.dp).bouncyClick(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Close, tr("Zamknij"), tint = p.secondary, modifier = Modifier.size(18.dp)) }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                ChipButton(tr("Zawsze na %s", b.site.ifEmpty { "…" }), filled = false, onClick = onAllowSite)
                ChipButton(tr("Otwórz"), filled = true, onClick = onOpen)
            }
        }
    }
}

@Composable
private fun ChipButton(text: String, filled: Boolean, onClick: () -> Unit) {
    val p = palette()
    Box(
        Modifier
            .bouncyClick(onClick = onClick)
            .background(if (filled) p.accent else p.chip, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            text, color = if (filled) androidx.compose.ui.graphics.Color.White else p.content,
            fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
