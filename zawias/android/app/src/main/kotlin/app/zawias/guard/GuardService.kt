package app.zawias.guard

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import app.zawias.core.Hub
import app.zawias.core.nowSeconds
import app.zawias.link.LinkServer
import app.zawias.link.LinkService
import app.zawias.ui.MainActivity
import kotlin.math.max
import kotlin.math.min

/**
 * Patrzy tylko na YouTube i TikToka, także zmodowanego. System nie przysyła tu zdarzeń z innych aplikacji (res/xml/straz.xml i [findApps]).
 */
class GuardService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var power: PowerManager
    private lateinit var curtain: Curtain
    private lateinit var cover: Cover
    private val machine = Machine()
    private var tiktoks = TIKTOK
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
    private var coveredAt = -COVER_AGAIN
    private var tiktokBefore: Surface? = null
    private var tabsWindow = NONE      // okno, w którym widać było paski TikToka
    private var peekUntil = 0L         // po geście do pulpitu zasłona czeka, aż ekran się ustali

    private val ticker = Runnable { look() }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> { machine.away(); cover.hide() }
                // Pulpit albo ostatnie aplikacje: zasłona nie może zostać na wierzchu ani chwili.
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> if (cover.shown) { cover.hide(); peekUntil = uptime() + 700; schedule(720) }
                else -> { findApps(); frontAt = uptime(); schedule(200) }
            }
        }
    }

    /** Emulator bez przyspieszenia potrzebuje więcej czasu; ustawia się tylko przez adb: settings put global zawias_cierpliwosc 4 */
    private val patience by lazy { Settings.Global.getInt(contentResolver, "zawias_cierpliwosc", 1).coerceIn(1, 10) }

    private fun uptime() = SystemClock.elapsedRealtime()

    override fun onServiceConnected() {
        power = getSystemService(PowerManager::class.java)
        curtain = Curtain(this)
        cover = Cover(this, ::play).apply { recover() }
        live = this
        findApps()
        LinkServer.start()
        LinkService.refresh(this)
        ContextCompat.registerReceiver(this, screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_OFF)
            @Suppress("DEPRECATION") addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        frontAt = uptime()
        schedule(100)
    }

    /** Szuka też modów TikToka i dopisuje je do listy, z której system przysyła zdarzenia. */
    fun findApps() {
        tiktoks = findTikToks(this)
        val info = serviceInfo ?: return
        val all = (YOUTUBE + tiktoks).toTypedArray()
        if (info.packageNames?.toSet() != all.toSet()) serviceInfo = info.apply { packageNames = all }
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
        cover.hide()
        runCatching { unregisterReceiver(screen) }
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (pkg !in YOUTUBE && pkg !in tiktoks) return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val cls = e.className?.toString()
            if (cls != null && isActivity(pkg, cls)) { activities[pkg] = cls; tabsWindow = NONE }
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
            decide(target, now)
        } else {
            machine.away()
            cover.hide()
            if (now - frontAt > 3000) { tiktokBefore = null; tabsWindow = NONE }
            if (backing > 0) { backing = 0; open(Gate.SHORTS) }  // cofnęło nas aż do pulpitu
            else if (gate == null) curtain.hide()
        }
        reportTime()
        when {
            gate != null || backing > 0 -> schedule(120)
            cover.shown -> schedule(250)
            target != null -> schedule(500)
            now - frontAt < 45_000 -> schedule(1200)
        }
    }

    /** Okno pilnowanej aplikacji. */
    private class Front(val root: AccessibilityNodeInfo, val box: Rect)

    /** YouTube albo TikTok, jeśli któreś widać i nic go nie przykrywa. Także na podzielonym ekranie. */
    private fun front(): Front? {
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return null
        val all = runCatching { windows }.getOrDefault(emptyList())
        val apps = all.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
        if (apps.isEmpty()) return rootInActiveWindow?.takeIf { it.watched }?.let { Front(it, it.bounds()) }
        val above = ArrayList<Rect>()
        // Rozwinięta belka powiadomień leży pod naszą zasłoną, więc zasłona musi ustąpić.
        for (w in all) if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && w.isFocused) above += Rect().also(w::getBoundsInScreen)
        for (w in apps) {
            val root = w.root
            val box = root?.bounds() ?: Rect().also(w::getBoundsInScreen)
            if (root?.watched != true) { above += box; continue }
            if (above.any { val r = Rect(it); r.intersect(box) && r.width() * r.height() > box.width() * box.height() / 10 }) return null
            return Front(root, box)
        }
        return null
    }

    private val AccessibilityNodeInfo.watched get() = packageName?.toString().let { it in tiktoks || it in YOUTUBE }
    private fun AccessibilityNodeInfo.bounds() = Rect().also(::getBoundsInScreen)

    private fun decide(f: Front, now: Long) {
        val pkg = f.root.packageName.toString()
        val p = Hub.now.prefs
        val rules = Rules(p.blockShorts, p.blockTikTok, p.askMinutes * 60L, Hub.now.pausedUntil > nowSeconds())
        val act = if (pkg in YOUTUBE) machine.seeYouTube(classify(Scene(App.YOUTUBE, bigViews = shortsViews(f.root, f.box, pkg))), rules)
        else machine.seeTikTok(lookAtTikTok(f, pkg), now, rules)

        if (act != Act.COVER_FEED) cover.hide()
        if (act != Act.BLOCK_SHORTS && backing > 0) { backing = 0; open(Gate.SHORTS); return }
        when (act) {
            Act.BLOCK_SHORTS -> leaveShorts(now, pkg)
            Act.COVER_FEED -> if (now >= peekUntil) {
                if (!cover.shown && now - coveredAt > COVER_AGAIN) Hub.today { it.copy(feeds = it.feeds + 1) }
                coveredAt = now
                cover.show(frame)
                curtain.hide()
            }
            // W połowie pisania wiadomości pytanie poczeka.
            Act.ASK -> if (typing()) curtain.hide() else open(Gate.ASK)
            Act.UNCOVER, Act.NOTHING -> curtain.hide()
        }
    }

    private fun typing() = runCatching { windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }.getOrDefault(false)

    /** Gest, który zamyka zasłonę i otwiera Zawiasa. */
    private fun play(kind: String) {
        Hub.waitFor(kind)
        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) }
    }

    /** Zasłona od razu, potem Wstecz, a gdy to nie pomaga (otwarte komentarze), jeszcze raz i w końcu pulpit. */
    private fun leaveShorts(now: Long, pkg: String) {
        lastYouTube = pkg
        curtain.show()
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

    private var frame = Frame(0, 0, 0, 0)

    /** Czyta tylko napisy z górnych zakładek i dolnego paska. Z ich położenia wychodzi miejsce na zasłonę. */
    private fun lookAtTikTok(f: Front, pkg: String): Surface {
        val activity = activities[pkg]
        if (!isTikTokMain(activity)) return Surface.OTHER
        val box = f.box
        val dp = resources.displayMetrics.density
        val (sysTop, sysBottom) = systemBars()
        val roof = max(box.top, sysTop)
        val floor = min(box.bottom, realHeight() - sysBottom)
        val topEdge = roof + 64 * dp
        val lowEdge = floor - 64 * dp
        val tabs = ArrayList<Tab>()
        var field = false
        var tabsEnd = 0
        var navStart = Int.MAX_VALUE
        val r = Rect()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>().apply { add(f.root to false) }
        var left = 500
        while (queue.isNotEmpty() && left-- > 0) {
            val (n, inPicked) = queue.removeFirst()
            if (!n.isVisibleToUser) continue
            n.getBoundsInScreen(r)
            if (r.top > topEdge && r.bottom < lowEdge) continue  // środek ekranu nas nie obchodzi
            val picked = inPicked || n.isSelected
            val y = r.exactCenterY()
            val top = y < topEdge
            if (top || y > lowEdge) {
                (n.text ?: n.contentDescription)?.takeIf { it.length in 1..60 }?.let { label ->
                    val t = Tab(label.toString(), top, picked, (r.exactCenterX() - box.left) / box.width().coerceAtLeast(1))
                    tabs += t
                    if (top && t.name in FEED_TABS) tabsEnd = max(tabsEnd, r.bottom)
                    if (!top && t.name in NAV_TABS) navStart = min(navStart, r.top)
                }
                if (top && n.isEditable && r.width() > box.width() * 0.35f) field = true
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it to picked) }
        }
        // Okienko TikToka (prośba o zgodę, wysuwany panel) to osobne okno bez pasków. Musi dać się kliknąć.
        if (tabs.any { it.name in NAV_TABS || it.name in FEED_TABS }) tabsWindow = f.root.windowId
        else if (box.height() < realHeight() * 0.8f || (tabsWindow != NONE && tabsWindow != f.root.windowId)) return Surface.OTHER
        // Lupa stoi w tym samym rzędzie co zakładki i bywa od nich wyższa, stąd co najmniej 52 dp.
        val from = max(tabsEnd + 6 * dp, roof + 52 * dp).coerceAtMost(roof + 96 * dp).toInt()
        // Sam napis pod ikoną nie mówi, gdzie zaczyna się pasek; TikTok zostawia na niego 49 dp.
        val to = (if (navStart < floor - 44 * dp) navStart.toFloat() else floor - 49 * dp).coerceAtLeast(floor - 84 * dp).toInt()
        frame = Frame(box.left, from, box.width(), (to - from).coerceAtLeast(1))
        return classify(Scene(App.TIKTOK, activity, tabs = tabs, searchField = field, before = tiktokBefore)).also { tiktokBefore = it }
    }

    /** Wysokość belki stanu i dolnej belki nawigacji. */
    private fun systemBars(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val i = getSystemService(WindowManager::class.java).maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return i.top to i.bottom
        }
        fun size(name: String) = resources.getIdentifier(name, "dimen", "android").let { if (it != 0) resources.getDimensionPixelSize(it) else 0 }
        return size("status_bar_height") to size("navigation_bar_height")
    }

    private fun realHeight(): Int {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.height()
        else android.graphics.Point().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(it) }.y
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
        GateActivity.open(this, g)
        schedule(150)
    }

    /** Bramka jest na ekranie i zasłania wszystko, więc zasłona może zniknąć. */
    fun gateShown() { gate = null; gateVisible = true; machine.away(); curtain.hide(); cover.hide() }

    fun gateGone() { gateVisible = false; frontAt = uptime(); schedule(60) }

    /** Wraca do YouTube’a, także gdy Wstecz zamknęło go do pulpitu. */
    fun backToYouTube() {
        val i = packageManager.getLaunchIntentForPackage(lastYouTube) ?: return
        runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun moreTime() = machine.restart()
    fun finishTikTok() { machine.restart(); performGlobalAction(GLOBAL_ACTION_HOME) }
    fun lockScreen() { performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }

    companion object {
        private const val NONE = Int.MIN_VALUE
        private const val THROTTLE = 150L
        /** Powrót na „Dla Ciebie” w tym czasie to dalej ta sama blokada w statystykach. */
        private const val COVER_AGAIN = 60_000L
        /** Działająca usługa albo null, gdy użytkownik jej nie włączył. */
        @Volatile var live: GuardService? = null; private set
    }
}
