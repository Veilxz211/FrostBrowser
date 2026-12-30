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
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Star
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
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(p.card)
            .padding(18.dp),
    ) {
        if (supportLink().isNotBlank()) {
            Text(tr("Wesprzyj Frosta"), color = p.content, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                tr("Frost jest darmowy, bez reklam i open source. Jeśli Ci się przydaje, możesz zostawić mi napiwek na GitHub Sponsors."),
                color = p.secondary, fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            SponsorButton { haptics.confirm(); open(context, supportLink()) }
            Spacer(Modifier.height(10.dp))
        }
        if (sourceLink().isNotBlank()) {
            AboutRow(Icons.Rounded.Code, tr("Kod źródłowy na GitHubie")) { haptics.tap(); open(context, sourceLink()) }
        }

        AboutRow(Icons.Rounded.School, tr("Pokaż samouczek"), trailing = {}) { haptics.rise(); onShowTour() }

        // only a Frost from the store has a page there to rate
        val shop = remember { runCatching { @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(context.packageName) }.getOrNull() == "com.android.vending" }
        if (shop) {
            AboutRow(Icons.Rounded.Star, tr("Oceń Frosta")) {
                haptics.tap()
                open(context, "market://details?id=${context.packageName}")
            }
        }
        if (BuildConfig.PRIVACY_URL.isNotBlank()) {
            AboutRow(Icons.Rounded.Policy, tr("Polityka prywatności")) { haptics.tap(); open(context, BuildConfig.PRIVACY_URL) }
        }

        var showLicenses by remember { mutableStateOf(false) }
        val turn by animateFloatAsState(if (showLicenses) 180f else 0f, Motion.bouncy(p), label = "lic")
        AboutRow(Icons.Rounded.Gavel, tr("Licencje open source"), trailing = {
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp).graphicsLayer { rotationZ = turn }, tint = p.secondary)
        }) { haptics.tick(); showLicenses = !showLicenses }
        AnimatedVisibility(
            visible = showLicenses,
            enter = expandVertically(Motion.bouncy(p)) + fadeIn(Motion.snappy(p)),
            exit = shrinkVertically(Motion.snappy(p)) + fadeOut(Motion.snappy(p)),
        ) {
            Column(Modifier.padding(top = 4.dp)) {
                Text(
                    tr("Frost korzysta z silnika Gecko i komponentów Mozilli na licencji MPL 2.0. Ich kod źródłowy jest dostępny pod podanymi adresami. Frost nie jest produktem Mozilli."),
                    color = p.secondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp),
                )
                libraries.forEach { lib ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .bouncyClick(0.97f, onLongClick = { licenseTexts[lib.license]?.let { open(context, it) } }) { open(context, lib.url) }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(lib.name, color = p.content, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(lib.by, color = p.secondary, fontSize = 12.sp)
                        }
                        Text(
                            lib.license, color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(p.accent.copy(alpha = 0.12f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    tr("Stuknij, aby zobaczyć kod źródłowy, przytrzymaj, aby przeczytać licencję."),
                    color = p.secondary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
                )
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

@Composable
private fun AboutRow(icon: ImageVector, label: String, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val p = palette()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .bouncyClick(0.97f, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = p.content)
        Spacer(Modifier.width(12.dp))
        Text(label, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (trailing != null) trailing() else Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp), tint = p.secondary)
    }
}
