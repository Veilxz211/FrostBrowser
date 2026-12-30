package app.zawias.guard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zawias.core.Hub
import app.zawias.core.Look
import app.zawias.ui.GateScreen
import app.zawias.ui.MainActivity
import app.zawias.ui.ZawiasTheme

enum class Gate { SHORTS, TIKTOK, ASK, FAILED }

/** Pełnoekranowa bramka nad YouTubem albo TikTokiem. Zasłania aplikację pod spodem, więc film cichnie. */
class GateActivity : ComponentActivity() {
    private var gate by mutableStateOf(Gate.TIKTOK)
    private var query by mutableStateOf("")
    private var round by mutableStateOf(0)
    private var searching = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        read(intent)
        setContent {
            val db by Hub.db.collectAsStateWithLifecycle()
            ZawiasTheme(Look.DARK) {
                BackHandler { if (gate != Gate.ASK) leave() }
                GateScreen(gate, round, query, db, ::play, ::search, ::browser, ::leave, ::more, ::done)
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); read(intent); round++ }

    private fun read(i: Intent) {
        gate = runCatching { Gate.valueOf(i.getStringExtra(KIND).orEmpty()) }.getOrDefault(Gate.TIKTOK)
        query = i.getStringExtra(QUERY).orEmpty()
        searching = false
    }

    override fun onResume() { super.onResume(); GuardService.live?.gateShown() }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        // Zgaszony ekran zostawia bramkę na miejscu; wyjście w każdy inny sposób ją zamyka.
        if (getSystemService(PowerManager::class.java).isInteractive) { GuardService.live?.gateGone(); if (!isFinishing) finishAndRemoveTask() }
    }

    private fun play(kind: String) {
        if (gate == Gate.ASK) GuardService.live?.let { it.moreTime() }
        Hub.waitFor(kind)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    private fun search(text: String) {
        if (searching) return
        searching = true
        GuardService.live?.search(text)
        if (TikTokApp.search(this, text)) finish() else { searching = false; browser(text) }
    }

    private fun browser(text: String) { if (TikTokApp.searchInBrowser(this, text)) finish() }

    /** Z Shorts wracamy do YouTube’a, z TikToka na pulpit, bo pod spodem czeka tylko główna karta. */
    private fun leave() {
        if (gate == Gate.SHORTS) GuardService.live?.backToYouTube() else GuardService.live?.goHome()
        finish()
    }

    private fun more() { GuardService.live?.moreTime(); finish() }

    private fun done() {
        Hub.today { it.copy(finished = it.finished + 1) }
        GuardService.live?.finishTikTok()
        finish()
    }

    companion object {
        private const val KIND = "kind"
        private const val QUERY = "query"
        fun open(c: Context, gate: Gate, query: String?) = try {
            c.startActivity(Intent(c, GateActivity::class.java).putExtra(KIND, gate.name).putExtra(QUERY, query)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) { Log.w("Zawias", "bramka się nie otwiera", e); Unit }
    }
}
