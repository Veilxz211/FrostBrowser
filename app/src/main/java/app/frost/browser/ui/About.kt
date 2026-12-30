package app.frost.browser.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.BuildConfig
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.tr

private class Library(val name: String, val by: String, val license: String, val url: String)

/** Everything Frost is built from, with its licence (shown in Settings -> O Froście). */
private val libraries = listOf(
    Library("GeckoView", "Mozilla", "MPL 2.0", "https://github.com/mozilla-firefox/firefox"),
    Library("Android Components", "Mozilla", "MPL 2.0", "https://github.com/mozilla-firefox/firefox/tree/main/mobile/android/android-components"),
    Library("Application Services", "Mozilla", "MPL 2.0", "https://github.com/mozilla/application-services"),
    Library("Jetpack Compose, AndroidX", "Google", "Apache 2.0", "https://developer.android.com/jetpack/androidx"),
    Library("Material Icons", "Google", "Apache 2.0", "https://fonts.google.com/icons"),
    Library("Kotlin, kotlinx.coroutines", "JetBrains", "Apache 2.0", "https://github.com/Kotlin/kotlinx.coroutines"),
    Library("Haze", "Chris Banes", "Apache 2.0", "https://github.com/chrisbanes/haze"),
    Library("Anthropic Java SDK", "Anthropic", "Apache 2.0", "https://github.com/anthropics/anthropic-sdk-java"),
    Library("jsoup", "Jonathan Hedley", "MIT", "https://jsoup.org/license"),
)

private val licenseTexts = mapOf(
    "MPL 2.0" to "https://www.mozilla.org/MPL/2.0/",
    "Apache 2.0" to "https://www.apache.org/licenses/LICENSE-2.0",
    "MIT" to "https://opensource.org/license/mit",
)

/** The GitHub Sponsors page, unless the build still has the placeholder user name. */
fun supportLink(): String = BuildConfig.SUPPORT_URL.takeUnless { "GITHUB_USER" in it }.orEmpty()
fun sourceLink(): String = BuildConfig.SOURCE_URL.takeUnless { "GITHUB_USER" in it }.orEmpty()

fun openLink(context: android.content.Context, url: String) = open(context, url)

private fun open(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Support (GitHub Sponsors), source code, rating, privacy policy and the open-source licences. */
@Composable
fun AboutCard(onShowTour: () -> Unit = {}) {
    val p = palette()
    val context = LocalContext.current
    val haptics = LocalHaptics.current
    @Composable fun Out() { Spacer(Modifier.width(10.dp)); Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp), tint = p.secondary.copy(alpha = 0.6f)) }
    if (supportLink().isNotBlank()) Group {
        Plain {
            Text(tr("Wesprzyj Frosta"), color = p.content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                tr("Frost jest darmowy, bez reklam i open source. Jeśli Ci się przydaje, możesz zostawić mi napiwek na GitHub Sponsors."),
                color = p.secondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 3.dp, bottom = 14.dp),
            )
            SponsorButton { haptics.confirm(); open(context, supportLink()) }
        }
    }
    Group {
        Way(tr("Pokaż samouczek"), icon = Icons.Outlined.School) { haptics.rise(); onShowTour() }
        if (sourceLink().isNotBlank()) Line(tr("Kod źródłowy na GitHubie"), icon = Icons.Outlined.Code, onClick = { haptics.tap(); open(context, sourceLink()) }) { Out() }
        // only a Frost from the store has a page there to rate
        val shop = remember { runCatching { @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(context.packageName) }.getOrNull() == "com.android.vending" }
        if (shop) Line(tr("Oceń Frosta"), icon = Icons.Outlined.StarOutline, onClick = { haptics.tap(); open(context, "market://details?id=${context.packageName}") }) { Out() }
        if (BuildConfig.PRIVACY_URL.isNotBlank()) Line(tr("Polityka prywatności"), icon = Icons.Outlined.Policy, onClick = { haptics.tap(); open(context, BuildConfig.PRIVACY_URL) }) { Out() }
    }

    var showLicenses by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (showLicenses) 180f else 0f, Motion.snappy(p), label = "lic")
    Group(note = tr("Frost korzysta z silnika Gecko i komponentów Mozilli na licencji MPL 2.0. Ich kod źródłowy jest dostępny pod podanymi adresami. Frost nie jest produktem Mozilli.") + (if (showLicenses) "\n\n" + tr("Stuknij, aby zobaczyć kod źródłowy, przytrzymaj, aby przeczytać licencję.") else "")) {
        Line(tr("Licencje open source"), icon = Icons.Outlined.Gavel, onClick = { haptics.tick(); showLicenses = !showLicenses }) {
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp).graphicsLayer { rotationZ = turn }, tint = p.secondary)
        }
        if (showLicenses) libraries.forEach { lib ->
            Line(lib.name, lib.by, onLongClick = { licenseTexts[lib.license]?.let { open(context, it) } }, onClick = { open(context, lib.url) }) {
                Text(lib.license, color = p.secondary, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

/**
 * GitHub Sponsors' look (dark pill, pink heart), so people recognise it. A soft heartbeat
 * every few seconds invites a tap without being pushy.
 */
@Composable
fun SponsorButton(modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val beat = androidx.compose.animation.core.rememberInfiniteTransition(label = "beat")
    val t by beat.animateFloat(
        0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(2600, easing = androidx.compose.animation.core.LinearEasing)),
        label = "t",
    )
    // two quick pulses at the start of each cycle, like a heartbeat
    val pulse = when {
        t < 0.08f -> kotlin.math.sin(t / 0.08f * Math.PI).toFloat()
        t in 0.12f..0.2f -> 0.6f * kotlin.math.sin((t - 0.12f) / 0.08f * Math.PI).toFloat()
        else -> 0f
    }
    Row(
        modifier
            .then(if (compact) Modifier else Modifier.fillMaxWidth())
            .height(if (compact) 40.dp else 48.dp)
            .clip(CircleShape)
            .background(Color(0xFF24292F))
            .bouncyClick(0.95f, onClick = onClick)
            .padding(horizontal = 18.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.Favorite, null,
            Modifier.size(18.dp).graphicsLayer { val s = 1f + 0.22f * pulse; scaleX = s; scaleY = s },
            tint = Color(0xFFDB61A2),
        )
        Spacer(Modifier.width(8.dp))
        Text(tr("Zostaw napiwek na GitHubie"), color = Color.White, fontSize = if (compact) 14.sp else 15.sp, fontWeight = FontWeight.Bold)
    }
}
