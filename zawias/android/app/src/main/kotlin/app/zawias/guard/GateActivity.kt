package app.zawias.guard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zawias.core.Hub
import app.zawias.ui.GateScreen
import app.zawias.ui.MainActivity
import app.zawias.ui.Night
import app.zawias.ui.bars

enum class Gate { SHORTS, ASK }

/** Pełnoekranowa bramka nad YouTubem, a co kilka minut też nad TikTokiem. Zasłania aplikację pod spodem, więc film cichnie. */
class GateActivity : ComponentActivity() {
    private var gate by mutableStateOf(Gate.SHORTS)
    private var round by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        bars()
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        read(intent)
        setContent {
            LaunchedEffect(Night.on) { bars() }
            val db by Hub.db.collectAsStateWithLifecycle()
            BackHandler { if (gate != Gate.ASK) leave() }
            GateScreen(gate, round, db, ::play, ::leave, ::more, ::done)
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); read(intent); round++ }

    private fun read(i: Intent) {
        gate = runCatching { Gate.valueOf(i.getStringExtra(KIND).orEmpty()) }.getOrDefault(Gate.SHORTS)
    }

    override fun onResume() { super.onResume(); GuardService.live?.gateShown() }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        // Zgaszony ekran zostawia bramkę na miejscu; wyjście w każdy inny sposób ją zamyka.
        if (getSystemService(PowerManager::class.java).isInteractive) { GuardService.live?.gateGone(); if (!isFinishing) finishAndRemoveTask() }
    }

    private fun play(kind: String) {
        if (gate == Gate.ASK) GuardService.live?.moreTime()
        Hub.waitFor(kind)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    private fun leave() { GuardService.live?.backToYouTube(); finish() }

    private fun more() { GuardService.live?.moreTime(); finish() }

    private fun done() {
        Hub.today { it.copy(finished = it.finished + 1) }
        GuardService.live?.finishTikTok()
        finish()
    }

    companion object {
        private const val KIND = "kind"
        fun open(c: Context, gate: Gate) = try {
            c.startActivity(Intent(c, GateActivity::class.java).putExtra(KIND, gate.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) { Log.w("Zawias", "bramka się nie otwiera", e); Unit }
    }
}
