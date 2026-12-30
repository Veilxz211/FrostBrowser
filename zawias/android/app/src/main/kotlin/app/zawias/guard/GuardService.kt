package app.zawias.guard

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import app.zawias.core.Hub
import app.zawias.core.nowSeconds
import app.zawias.link.LinkServer
import app.zawias.link.LinkService

/**
 * Patrzy tylko na YouTube i TikToka. System nie przysyła tu zdarzeń z innych aplikacji (res/xml/straz.xml).
 */
class GuardService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var power: PowerManager
    private lateinit var curtain: Curtain
    private val machine = Machine()
    private val activities = HashMap<String, String>()
    private val known = HashMap<String, Boolean>()

    private var lookedAt = 0L
    private var frontAt = 0L          // kiedy ostatnio na wierzchu był YouTube albo TikTok
    private var gate: Gate? = null    // bramka właśnie się otwiera
    private var gateSince = 0L
    private var gateVisible = false
    private var backing = 0           // ile razy cofnęliśmy już z Shorts
    private var backAt = 0L
    private var lastYouTube = YOUTUBE.first()
    private var searchSince = 0L

    private val ticker = Runnable { look() }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == Intent.ACTION_SCREEN_OFF) machine.away() else { frontAt = uptime(); schedule(200) }
        }
    }

    /** Emulator bez przyspieszenia potrzebuje więcej czasu; ustawia się tylko przez adb: settings put global zawias_cierpliwosc 4 */
    private val patience by lazy { Settings.Global.getInt(contentResolver, "zawias_cierpliwosc", 1).coerceIn(1, 10) }

    private fun uptime() = SystemClock.elapsedRealtime()

    override fun onServiceConnected() {
        power = getSystemService(PowerManager::class.java)
        curtain = Curtain(this)
        live = this
        LinkServer.start()
        LinkService.refresh(this)
        ContextCompat.registerReceiver(this, screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        frontAt = uptime()
        schedule(100)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stop()
        return super.onUnbind(intent)
    }

    override fun onDestroy() { stop(); super.onDestroy() }

    private fun stop() {
        if (live !== this) return
        live = null
        main.removeCallbacksAndMessages(null)
        curtain.hide()
        runCatching { unregisterReceiver(screen) }
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (pkg !in YOUTUBE && pkg !in TIKTOK) return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val cls = e.className?.toString()
            if (cls != null && isActivity(pkg, cls)) activities[pkg] = cls
            schedule(0)
        } else schedule(if (uptime() - lookedAt > THROTTLE) 0 else THROTTLE)
    }

    /** Okna dialogowe i listy też zgłaszają się jako nowe okna, a liczą się tylko aktywności. */
    private fun isActivity(pkg: String, cls: String) = known.getOrPut("$pkg/$cls") {
        runCatching { packageManager.getActivityInfo(ComponentName(pkg, cls), 0) }.isSuccess
    }

    private var dueAt = Long.MAX_VALUE
    private fun schedule(delay: Long) {
        val at = uptime() + delay
        if (at >= dueAt && dueAt > uptime() - 50) return
        dueAt = at
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, delay)
    }

    // ---- Oglądanie ekranu --------------------------------------------------------------------

    private fun look() {
        val now = uptime()
        dueAt = Long.MAX_VALUE
        lookedAt = now
        if (!power.isInteractive) { machine.away(); return }  // obudzi nas ACTION_SCREEN_ON

        if (gate != null) {
            // System nie wpuścił bramki na ekran: wychodzimy z aplikacji, żeby blokada i tak zadziałała.
            if (now - gateSince > 3000 * patience) { gate = null; performGlobalAction(GLOBAL_ACTION_HOME); curtain.hide(); }
            else { schedule(150); return }
        }

        val target = if (gateVisible) null else front()
        if (target != null) {
            frontAt = now
            decide(target.first, target.second, now)
        } else {
            machine.away()
            if (backing > 0) { backing = 0; open(Gate.SHORTS) }  // cofnęło nas aż do pulpitu
            else if (searchSince != 0L) { if (now - searchSince > Machine.SEARCH_MS * patience + 1500) searchFailed() }
            else if (gate == null) curtain.hide()
        }
        reportTime()
        when {
            gate != null || backing > 0 || searchSince != 0L -> schedule(120)
            target != null -> schedule(500)
            now - frontAt < 45_000 -> schedule(1200)
        }
    }

    /** Okno YouTube’a albo TikToka, jeśli któreś widać. Także na podzielonym ekranie. */
    private fun front(): Pair<AccessibilityNodeInfo, Rect>? {
        val roots = runCatching {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }.mapNotNull { it.root }
        }.getOrDefault(emptyList()).ifEmpty { listOfNotNull(rootInActiveWindow) }
        val root = roots.firstOrNull { val p = it.packageName?.toString(); p in TIKTOK || p in YOUTUBE } ?: return null
        val box = Rect().also(root::getBoundsInScreen)
        return root to box
    }

    private fun decide(root: AccessibilityNodeInfo, box: Rect, now: Long) {
        val pkg = root.packageName.toString()
        val p = Hub.now.prefs
        val rules = Rules(p.blockShorts, p.blockTikTok, p.allowShared, p.askMinutes * 60L, Hub.now.pausedUntil > nowSeconds())
        val act = if (pkg in YOUTUBE) machine.seeYouTube(classify(Scene(pkg, bigViews = shortsViews(root, box, pkg))), rules)
        else machine.seeTikTok(classify(tiktokScene(root, box, pkg)), now, rules)

        if (act != Act.COVER_SEARCH && act != Act.SEARCH_FAILED) searchSince = 0
        if (act != Act.BLOCK_SHORTS && backing > 0) { backing = 0; open(Gate.SHORTS); return }
        when (act) {
            Act.BLOCK_SHORTS -> leaveShorts(now, pkg)
            Act.BLOCK_FEED -> { curtain.show(null); Hub.today { it.copy(feeds = it.feeds + 1) }; open(Gate.TIKTOK) }
            Act.ASK -> open(Gate.ASK)
            Act.COVER_SEARCH -> curtain.show(machine.query)
            Act.SEARCH_FAILED -> searchFailed()
            Act.UNCOVER, Act.NOTHING -> curtain.hide()
        }
    }

    /** Zasłona od razu, potem Wstecz, a gdy to nie pomaga (otwarte komentarze), jeszcze raz i w końcu pulpit. */
    private fun leaveShorts(now: Long, pkg: String) {
        lastYouTube = pkg
        curtain.show(null)
        if (backing == 0) { Hub.today { it.copy(shorts = it.shorts + 1) }; backAt = 0 }
        if (now - backAt < 800 * patience) return
        backAt = now
        if (++backing <= 3) performGlobalAction(GLOBAL_ACTION_BACK)
        else { backing = 0; performGlobalAction(GLOBAL_ACTION_HOME); open(Gate.SHORTS) }
    }

    private fun shortsViews(root: AccessibilityNodeInfo, box: Rect, pkg: String): Set<String> {
        val r = Rect()
        for (prefix in setOf(pkg, "com.google.android.youtube")) for (id in SHORTS_IDS)
            for (n in root.findAccessibilityNodeInfosByViewId("$prefix:id/$id").orEmpty()) {
                if (!n.isVisibleToUser) continue
                n.getBoundsInScreen(r)
                if (!r.intersect(box)) continue
                if (r.width() >= box.width() * 0.6f && (id in SHORTS_BARS || r.height() >= box.height() * 0.5f)) return setOf(id)
            }
        return emptySet()
    }

    private fun tiktokScene(root: AccessibilityNodeInfo, box: Rect, pkg: String): Scene {
        val first = Scene(pkg, activities[pkg])
        if (first.activity != null && classify(first) != Surface.FEED) return first
        val tabs = HashSet<String>()
        var field = false
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var left = 400
        while (queue.isNotEmpty() && left-- > 0) {
            val n = queue.removeFirst()
            if (!n.isVisibleToUser) continue
            n.getBoundsInScreen(r)
            val y = (r.exactCenterY() - box.top) / box.height().coerceAtLeast(1)
            if (y < 0.16f || y > 0.88f) {
                (n.text ?: n.contentDescription)?.takeIf { it.length in 1..24 }?.let { tabs += it.toString().trim() }
                if (y < 0.2f && n.isEditable && r.width() > box.width() * 0.35f) field = true
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
        }
        return first.copy(tabs = tabs, searchField = field)
    }

    private var reportedAt = 0L
    private fun reportTime() {
        if (uptime() - reportedAt < 5000) return
        reportedAt = uptime()
        val s = machine.takeWatchedSeconds()
        if (s > 0) Hub.today { it.copy(tiktok = it.tiktok + s) }
    }

    // ---- Bramka ------------------------------------------------------------------------------

    private fun open(g: Gate) {
        if (gate != null || gateVisible) return
        gate = g
        gateSince = uptime()
        GateActivity.open(this, g, machine.query)
        schedule(150)
    }

    /** Bramka jest na ekranie i zasłania wszystko, więc zasłona może zniknąć. */
    fun gateShown() { gate = null; gateVisible = true; machine.away(); curtain.hide() }

    fun gateGone() { gateVisible = false; frontAt = uptime(); schedule(60) }

    fun search(text: String) {
        machine.expectSearch(text, uptime(), patience)
        searchSince = uptime()
        curtain.show(text.ifBlank { null }, searching = true)
        schedule(300)
    }

    private fun searchFailed() { searchSince = 0; open(Gate.FAILED) }

    /** Wraca do YouTube’a, także gdy Wstecz zamknęło go do pulpitu. */
    fun backToYouTube() {
        val i = packageManager.getLaunchIntentForPackage(lastYouTube) ?: return
        runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun moreTime() = machine.moreTime()
    fun finishTikTok() { machine.finish(); goHome() }
    fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }
    fun lockScreen() { performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }

    companion object {
        private const val THROTTLE = 150L
        /** Działająca usługa albo null, gdy użytkownik jej nie włączył. */
        @Volatile var live: GuardService? = null; private set
    }
}
