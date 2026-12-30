package app.zawias.ui

import android.content.Intent
import android.os.Build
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zawias.core.Db
import app.zawias.core.Hub
import app.zawias.guard.GuardService
import app.zawias.link.LinkService
import kotlin.math.abs
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        bars()
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        setContent {
            LaunchedEffect(Night.on) { bars() }
            val db by Hub.db.collectAsStateWithLifecycle()
            Box(Modifier.fillMaxSize().background(Back), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 560.dp).fillMaxSize()) { if (db.prefs.onboarded) Pages(db) else SetupScreen(db) }
            }
        }
    }

    override fun onStart() { super.onStart(); LinkService.refresh(this); GuardService.live?.findApps() }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }
}

/** Zegar i ikony systemu w kolorze, który widać na naszym tle. */
fun ComponentActivity.bars() {
    val style = if (Night.on) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
    enableEdgeToEdge(style, style)
}

private val TABS = listOf("Granie" to Icons.Console, "Dziennik" to Icons.Journal, "Ustawienia" to Icons.Sliders)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Pages(db: Db, forceGuard: Boolean? = null) {
    val pager = rememberPagerState { TABS.size }
    val scope = rememberCoroutineScope()
    val go: (Int) -> Unit = { i -> scope.launch { pager.animateScrollToPage(i, animationSpec = spring(dampingRatio = 1f, stiffness = 300f)) } }
    val h = rememberHealth()
    BackHandler(pager.currentPage != 0) { go(0) }
    val typing = WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1) { page ->
            when (page) {
                0 -> HomeScreen(db, forceGuard ?: h.guard) { go(2) }
                1 -> JournalScreen(db)
                else -> SettingsScreen(db, h)
            }
        }
        if (!typing) Bar(pager, go)
    }
}

/** Dolny pasek. Niebieski przechodzi między ikonami dokładnie tak, jak palec przesuwa strony. */
@Composable
private fun Bar(pager: PagerState, go: (Int) -> Unit) = Column(Modifier.fillMaxWidth().background(Back).navigationBarsPadding()) {
    Rule()
    Row(Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 12.dp)) {
        TABS.forEachIndexed { i, (name, icon) ->
            Column(
                Modifier.weight(1f).fillMaxHeight().semantics { selected = pager.currentPage == i }
                    .clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { go(i) },
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val near = (1 - abs(pager.currentPage + pager.currentPageOffsetFraction - i)).coerceIn(0f, 1f)
                val color = lerp(Soft, Accent, near)
                Glyph(icon, color, 26.dp)
                Spacer(Modifier.height(4.dp))
                Label(name, Type.small, color, lines = 1)
            }
        }
    }
}
