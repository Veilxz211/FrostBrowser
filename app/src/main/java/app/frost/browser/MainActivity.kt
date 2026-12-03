package app.frost.browser

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.ui.BrowserScreen
import app.frost.browser.ui.LocalPalette
import app.frost.browser.ui.rememberPalette
import app.frost.browser.util.Urls

class MainActivity : ComponentActivity() {

    private val incoming = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as BrowserApp
        if (savedInstanceState == null) handle(intent)
        // opened fresh from the launcher (after being swiped away): greet on the start screen
        val coldStart = savedInstanceState == null && intent?.action == Intent.ACTION_MAIN

        setContent {
            CompositionLocalProvider(
                LocalHaptics provides app.haptics,
                LocalPalette provides rememberPalette(app.prefs),
            ) {
                BrowserScreen(
                    app = app,
                    incomingUrl = incoming.value,
                    onIncomingHandled = { incoming.value = null },
                    coldStart = coldStart,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        (application as BrowserApp).tabs.archiveStale()
    }

    override fun onPause() {
        super.onPause()
        (application as BrowserApp).tabs.persist()
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let { incoming.value = it }
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra(SearchManager.QUERY)?.let {
                incoming.value = Urls.fromInput(it)
            }
        }
    }
}
