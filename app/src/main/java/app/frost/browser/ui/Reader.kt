package app.frost.browser.ui

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.frost.browser.engine.Article
import app.frost.browser.haptics.LocalHaptics
import app.frost.browser.util.Prefs
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import java.util.Locale

/** Reads an article aloud with the phone's own voices, one paragraph at a time. */
class Speaker(context: android.content.Context, private val article: Article) {
    /** Paragraph being read, -1 = none. */
    var at by mutableIntStateOf(-1)
        private set
    var speaking by mutableStateOf(false)
        private set
    /** The phone has no voice for this language (or no voices at all). */
    var unavailable by mutableStateOf(false)
        private set

    private var ready = false
    private var wanted = -1
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> main.post { started(status == TextToSpeech.SUCCESS) } }

    private fun started(ok: Boolean) {
        if (!ok) { unavailable = true; speaking = false; return }
        val locale = Locale.forLanguageTag(article.lang.ifBlank { Locale.getDefault().toLanguageTag() })
        if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) tts.setLanguage(Locale.getDefault())
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { main.post { if (speaking) at = id.toInt() } }
            override fun onDone(id: String) { main.post { if (speaking && id.toInt() == article.blocks.lastIndex) { speaking = false; at = -1 } } }
            @Deprecated("Deprecated in Java") override fun onError(id: String) { main.post { speaking = false } }
        })
        ready = true
        if (wanted >= 0) play(wanted)
    }

    fun play(from: Int = at.coerceAtLeast(0)) {
        speaking = true
        if (!ready) { wanted = from; return }
        wanted = -1
        tts.stop()
        article.blocks.drop(from).forEachIndexed { i, b ->
            tts.speak(b.text.take(TextToSpeech.getMaxSpeechInputLength() - 1), if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "${from + i}")
        }
    }

    fun pause() { speaking = false; wanted = -1; if (ready) tts.stop() }
    fun close() { speaking = false; runCatching { tts.stop(); tts.shutdown() } }
}

/** The article and nothing else: big calm text, adjustable size, read aloud. */
@Composable
fun ReaderSheet(article: Article, url: String, prefs: Prefs, readAloud: Boolean, onDismiss: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    val context = LocalContext.current
    val haze = remember { HazeState() }
    val list = rememberLazyListState()
    val speaker = remember(article) { Speaker(context, article) }
    DisposableEffect(speaker) { onDispose { speaker.close() } }
    LaunchedEffect(speaker) { if (readAloud) speaker.play(0) }
    // the page follows the voice
    LaunchedEffect(speaker.at) { if (speaker.at >= 0) list.animateScrollToItem(speaker.at + 1, scrollOffset = -300) }
    val size = prefs.readerSize
    val paper = if (p.dark) Color(0xFF101319) else Color(0xFFFBFAF7)

    Box(Modifier.fillMaxSize().background(paper).combinedClickableNoRipple { }) {
        SelectionContainer(Modifier.fillMaxSize().hazeSource(haze)) {
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize().background(paper),
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 72.dp, bottom = 130.dp),
                verticalArrangement = Arrangement.spacedBy((size * 0.8f).dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item {
                    androidx.compose.foundation.layout.Column(Modifier.widthIn(max = 680.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(Urls.displayHost(url), color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(article.title, color = p.content, fontSize = (size * 1.6f).sp, lineHeight = (size * 1.95f).sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
                        if (article.byline.isNotBlank()) Text(article.byline, color = p.secondary, fontSize = 13.sp)
                    }
                }
                itemsIndexed(article.blocks) { i, b ->
                    val head = b.tag.length == 2 && b.tag[0] == 'h'
                    val on = i == speaker.at
                    Text(
                        if (b.tag == "li") "•  ${b.text}" else b.text,
                        color = if (b.tag == "figcaption") p.secondary else p.content,
                        fontSize = (if (head) size * 1.22f else if (b.tag == "figcaption" || b.tag == "pre") size * 0.85f else size.toFloat()).sp,
                        lineHeight = (if (head) size * 1.5f else size * 1.6f).sp,
                        fontWeight = if (head) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = if (b.tag == "pre") FontFamily.Monospace else FontFamily.Serif,
                        modifier = Modifier
                            .widthIn(max = 680.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) p.accent.copy(alpha = 0.16f) else Color.Transparent)
                            .padding(start = if (b.tag == "blockquote") 16.dp else 0.dp),
                    )
                }
            }
        }
        // the clock and the battery stay readable while the text scrolls
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(paper.copy(alpha = 0.95f)))
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 10.dp)
                .floating(CircleShape, p)
                .glass(haze, CircleShape, p, strong = true)
                .padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ReaderButton(Icons.Rounded.TextDecrease, tr("Mniejszy tekst")) { prefs.readerSize = (size - 2).coerceAtLeast(14) }
            ReaderButton(Icons.Rounded.TextIncrease, tr("Większy tekst")) { prefs.readerSize = (size + 2).coerceAtMost(32) }
            if (!speaker.unavailable) ReaderButton(if (speaker.speaking) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, tr("Czytaj na głos")) {
                if (speaker.speaking) speaker.pause()
                // from where the voice stopped, or from the first paragraph on screen
                else speaker.play(if (speaker.at >= 0) speaker.at else (list.firstVisibleItemIndex - 1).coerceAtLeast(0))
            }
            ReaderButton(Icons.Rounded.Close, tr("Zamknij")) { haptics.fall(); onDismiss() }
        }
    }
}

@Composable
private fun ReaderButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val p = palette()
    val haptics = LocalHaptics.current
    Box(Modifier.clip(CircleShape).bouncyClick(0.8f) { haptics.tick(); onClick() }.padding(12.dp), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(icon, label, tint = p.content)
    }
}
