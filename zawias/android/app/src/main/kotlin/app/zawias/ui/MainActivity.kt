package app.zawias.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zawias.core.Db
import app.zawias.core.Hub
import app.zawias.link.LinkService
import kotlinx.coroutines.launch
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.auto(0, 0), SystemBarStyle.auto(0, 0))
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        setContent {
            val db by Hub.db.collectAsStateWithLifecycle()
            ZawiasTheme(db.prefs.look) {
                Box(Modifier.fillMaxSize().background(LocalColors.current.back), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 560.dp).fillMaxSize()) { if (db.prefs.onboarded) Pages(db) else SetupScreen(db) }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); LinkService.refresh(this) }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }
}

private val TABS = listOf("Zawias" to Icons.Console, "Dziennik" to Icons.Journal, "Ustawienia" to Icons.Sliders)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Pages(db: Db, forceGuard: Boolean? = null) {
    val pager = rememberPagerState { TABS.size }
    val scope = rememberCoroutineScope()
    val go: (Int) -> Unit = { i -> scope.launch { pager.animateScrollToPage(i, animationSpec = spring(dampingRatio = 0.9f, stiffness = 260f)) } }
    val h = rememberHealth()
    BackHandler(pager.currentPage != 0) { go(0) }
    val typing = WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1) { page ->
            when (page) {
                0 -> Box(Modifier.padding(top = 8.dp)) { HomeScreen(db, forceGuard ?: h.guard) { go(2) } }
                1 -> JournalScreen(db)
                else -> SettingsScreen(db, h)
            }
        }
        if (!typing) Bar(pager, go)
    }
}

/** Dolny pasek. Podświetlenie jedzie dokładnie tak, jak palec przesuwa strony. */
@Composable
private fun Bar(pager: PagerState, go: (Int) -> Unit) {
    val c = LocalColors.current
    Row(
        Modifier.fillMaxWidth().background(c.surface).navigationBarsPadding().height(84.dp).padding(horizontal = 14.dp, vertical = 8.dp).drawBehind {
            val x = pager.currentPage + pager.currentPageOffsetFraction
            val w = size.width / TABS.size
            drawRoundRect(if (c.dark) Color(0xFF353050) else Color(0xFFE4E0F0), Offset(x * w, 0f), Size(w, size.height), CornerRadius(24.dp.toPx()))
        },
    ) {
        TABS.forEachIndexed { i, (name, icon) ->
            Column(
                Modifier.weight(1f).fillMaxHeight().semantics { selected = pager.currentPage == i }
                    .clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { go(i) },
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val near = (1 - abs(pager.currentPage + pager.currentPageOffsetFraction - i)).coerceIn(0f, 1f)
                Glyph(icon, lerp(c.soft, if (c.dark) Color(0xFFFF6B7E) else Red, near), 28.dp, Modifier.graphicsLayer { val s = 1f + 0.08f * near; scaleX = s; scaleY = s })
                Label(name, Type.small, lerp(c.soft, c.ink, near), lines = 1)
            }
        }
    }
}
