package app.zawias.link

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.zawias.R
import app.zawias.core.Db
import app.zawias.core.Hub
import app.zawias.core.KIND_PC
import app.zawias.core.Session
import app.zawias.core.WAITING_SECONDS
import app.zawias.core.duration
import app.zawias.core.nowSeconds
import app.zawias.guard.GuardService
import app.zawias.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Trzyma telefon na nasłuchu, gdy czekamy na sygnał albo trwa sesja, i pokazuje to w powiadomieniu. */
class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pc: Job? = null
    private var multicast: WifiManager.MulticastLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        multicast = LinkServer.multicastLock(this).apply { runCatching { acquire() } }
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "zawias").apply { setReferenceCounted(false); runCatching { acquire() } }
        scope.launch { Hub.db.collect(::show) }
        scope.launch {
            while (true) {
                val w = Hub.now.waiting
                if (w != null && nowSeconds() - w.since > WAITING_SECONDS) Hub.update { it.copy(waiting = null) }
                delay(5000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            CANCEL -> Hub.update { it.copy(waiting = null) }
            FINISH -> Hub.now.active?.let { Hub.endByHand(it.id) }
        }
        foreground(ongoing(this, Hub.now) ?: idle(this))
        show(Hub.now)
        return START_STICKY
    }

    private fun foreground(n: Notification) = try {
        ServiceCompat.startForeground(this, ONGOING, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
    } catch (e: Exception) { Log.w("Zawias", "bez usługi pierwszoplanowej: ${e.message}") }

    private var shown: Triple<String?, Long?, String?>? = null

    private fun show(db: Db) {
        val n = ongoing(this, db)
        if (n == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        val key = Triple(db.waiting?.kind, db.waiting?.since, db.active?.id)
        if (key != shown) { shown = key; foreground(n) }
        if (db.waiting?.kind == KIND_PC) {
            if (pc?.isActive != true && PcLink.state.value !is PcState.Opened) pc = scope.launch { PcLink.call() }
        } else { pc?.cancel(); pc = null; PcLink.state.value = PcState.Calling }
    }

    override fun onDestroy() {
        scope.cancel()
        PcLink.state.value = PcState.Calling
        runCatching { multicast?.release() }
        runCatching { wifi?.release() }
        super.onDestroy()
    }

    companion object {
        private const val ONGOING = 1
        private const val RESULT = 2
        private const val CANCEL = "app.zawias.CANCEL"
        private const val FINISH = "app.zawias.FINISH"
        private const val CH_LIVE = "trwa"
        private const val CH_DONE = "wynik"

        /** Włącza usługę, jeśli jest na co czekać. */
        fun refresh(c: Context) {
            val db = Hub.now
            if (db.waiting == null && db.active == null) return
            try {
                ContextCompat.startForegroundService(c, Intent(c, LinkService::class.java))
            } catch (e: Exception) {
                // System nie pozwala z tła: zostaje zwykłe powiadomienie, a serwer i tak działa.
                Log.i("Zawias", "usługa później: ${e.message}")
                ongoing(c, db)?.let { notify(c, ONGOING, it) }
            }
        }

        fun onEvent(c: Context, e: LinkEvent) {
            when (e) {
                is LinkEvent.Started -> {
                    manager(c).cancel(RESULT)
                    refresh(c)
                    if (Hub.now.prefs.screenOff) GuardService.live?.lockScreen()
                }
                is LinkEvent.Ended -> { if (Hub.now.active == null) manager(c).cancel(ONGOING); notify(c, RESULT, result(c, e.session)) }
                is LinkEvent.Cancelled -> if (Hub.now.active == null) manager(c).cancel(ONGOING)
                is LinkEvent.Paired -> Unit
            }
        }

        private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java).apply {
            if (getNotificationChannel(CH_LIVE) == null) {
                createNotificationChannel(NotificationChannel(CH_LIVE, "Trwająca sesja", NotificationManager.IMPORTANCE_LOW))
                createNotificationChannel(NotificationChannel(CH_DONE, "Koniec sesji", NotificationManager.IMPORTANCE_DEFAULT))
            }
        }

        private fun notify(c: Context, id: Int, n: Notification) = try { manager(c).notify(id, n) } catch (e: SecurityException) { Log.i("Zawias", "powiadomienia wyłączone") }

        private fun open(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        private fun action(c: Context, a: String) = PendingIntent.getService(c, a.hashCode(), Intent(c, LinkService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)

        private fun base(c: Context, channel: String) = NotificationCompat.Builder(c, channel)
            .setSmallIcon(R.drawable.ic_znak).setColor(0xFF1A66F5.toInt()).setContentIntent(open(c))

        private fun idle(c: Context): Notification = base(c, CH_LIVE).setContentTitle("Zawias").build().also { manager(c) }

        private fun ongoing(c: Context, db: Db): Notification? {
            manager(c)
            val s = db.active
            val w = db.waiting
            val b = base(c, CH_LIVE).setOngoing(true).setOnlyAlertOnce(true).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            return when {
                w != null -> b.setContentTitle(if (w.kind == KIND_PC) "Czekam na komputer" else "Czekam na 3DS")
                    .setContentText(if (w.kind == KIND_PC) "Włącz coś przygodowego." else "Otwórz Zawiasa na konsoli i naciśnij A.")
                    .addAction(0, "Anuluj", action(c, CANCEL))
                s != null -> b.setContentTitle(if (s.kind == KIND_PC) "Grasz na komputerze" else "Grasz na 3DS")
                    .setContentText("Telefon może poczekać.").setWhen(s.start * 1000).setUsesChronometer(true).setShowWhen(true)
                    .addAction(0, "Skończyłem", action(c, FINISH))
                else -> return null
            }.build()
        }

        private fun result(c: Context, s: Session): Notification {
            val names = s.games.joinToString(", ") { it.name }
            val b = base(c, CH_DONE).setAutoCancel(true).setContentTitle("Zagrane ${duration(s.seconds(nowSeconds()))}")
                .setContentText(names.ifEmpty { if (s.kind == KIND_PC) "Sesja na komputerze zapisana." else "Sesja na 3DS zapisana." })
            s.games.firstOrNull()?.let { g -> Hub.iconFile(g.id).takeIf { it.exists() }?.let { b.setLargeIcon(BitmapFactory.decodeFile(it.path)) } }
            return b.build()
        }
    }
}
