package app.zawias.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.zawias.core.Db
import app.zawias.core.Hub
import app.zawias.core.KIND_3DS
import app.zawias.core.KIND_PC
import app.zawias.guard.GuardService
import app.zawias.link.LinkServer
import kotlinx.coroutines.delay

/** Zgody, bez których coś nie działa. */
data class Health(val guard: Boolean = false, val guardStuck: Boolean = false, val notify: Boolean = false, val battery: Boolean = false)

fun health(c: Context): Health {
    val enabled = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        .split(':').any { ComponentName.unflattenFromString(it) == ComponentName(c, GuardService::class.java) }
    val on = GuardService.live != null
    return Health(
        on, enabled && !on,
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName),
    )
}

@Composable
fun rememberHealth(): Health {
    val c = LocalContext.current
    val h by produceState(remember { health(c) }) { while (true) { value = health(c); delay(700) } }
    return h
}

fun openAccessibility(c: Context) {
    val me = ComponentName(c, GuardService::class.java).flattenToString()
    // Ustawienia przewiną się od razu do Zawiasa tam, gdzie producent to obsługuje.
    val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra(":settings:fragment_args_key", me)
        .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", me) })
    runCatching { c.startActivity(i) }
}

fun openAppInfo(c: Context) {
    runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@SuppressLint("BatteryLife")
fun askBattery(c: Context) {
    val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { c.startActivity(i) }.isFailure) openAppInfo(c)
}

/** Lista zgód; ta sama przy pierwszym uruchomieniu i w ustawieniach. */
@Composable
fun Permissions(h: Health, all: Boolean) {
    val c = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) openAppInfo(c) }
    if (all || !h.guard) Task(h.guard, "Dostępność",
        if (h.guardStuck) "System uśpił blokadę. Wyłącz ją i włącz ponownie." else "Dzięki niej Zawias widzi Shorts i TikToka. Innych aplikacji nie widzi.", "Włącz blokadę") { openAccessibility(c) }
    if (!h.guard) {
        val colors = LocalColors.current
        Label("Przełącznik jest szary? Otwórz informacje o aplikacji, dotknij ⋮ w rogu i wybierz „Zezwól na ustawienia z ograniczeniami”.", Type.small, colors.soft, Modifier.padding(horizontal = 4.dp))
        Key("Informacje o aplikacji", colors.field, colors.edge, ink = colors.ink, height = 50.dp, style = Type.body) { openAppInfo(c) }
    }
    if (all || !h.notify) Task(h.notify, "Powiadomienia", "Czas trwającej sesji i wynik po zakończeniu.", "Zezwól") {
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else openAppInfo(c)
    }
    if (all || !h.battery) Task(h.battery, "Praca w tle", "Żeby telefon nie uśpił blokady i odebrał sygnał z 3DS.", "Zezwól") { askBattery(c) }
}

@Composable
private fun Task(done: Boolean, title: String, text: String, button: String, act: () -> Unit) {
    val c = LocalColors.current
    Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(if (done) Icons.Check else Icons.Warn, if (done) c.good else c.warn, 26.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Label(title, Type.body, c.ink)
            if (!done) Label(text, Type.small, c.soft)
        }
    }
    if (!done) Key(button, Red, RedEdge, height = 52.dp, style = Type.body, center = true, onClick = act)
}

/** Pierwsze uruchomienie: jedna strona, wszystko widać naraz i samo się odhacza. */
@Composable
fun SetupScreen(db: Db) {
    val c = LocalColors.current
    val h = rememberHealth()
    val opening = rememberOpening()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).systemBarsPadding().padding(horizontal = 14.dp)) {
        Lid(Modifier.height(268.dp), open = { opening.value }) {
            Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Mark(112.dp)
                Label("Zawias", Type.huge, Shell)
                Label("Zagraj zamiast scrollować.", Type.body, ShellSoft)
            }
        }
        Hinge()
        Column(Modifier.padding(top = 10.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Plate { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Permissions(h, all = true) } }
            Plate { Devices(db) }
            Key(if (h.guard) "Zaczynamy" else "Na razie bez blokady", if (h.guard) Red else c.surface, if (h.guard) RedEdge else c.edge,
                ink = if (h.guard) Shell else c.ink, center = true) { Hub.prefs { it.copy(onboarded = true) } }
        }
    }
}

/** 3DS i komputer: co jest połączone i co zrobić, żeby było. */
@Composable
fun Devices(db: Db) {
    val c = LocalColors.current
    val now = rememberNow()
    val address = remember(now / 5) { LinkServer.address() }
    for ((kind, icon, name) in listOf(Triple(KIND_3DS, Icons.Console, "3DS"), Triple(KIND_PC, Icons.Pc, "Komputer"))) {
        val d = db.device(kind)
        Row(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(icon, if (d != null) c.good else c.soft, 26.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Label(d?.name ?: name, Type.body, c.ink)
                Label(when {
                    d != null -> "Połączone"
                    kind == KIND_3DS -> "Włącz na konsoli Zawiasa. Znajdzie telefon sam."
                    else -> "Uruchom na nim Zawias.exe. Znajdzie telefon sam."
                }, Type.small, if (d != null) c.good else c.soft)
            }
        }
    }
    Label(if (address != null) "Adres tego telefonu: $address" else "Telefon nie jest w sieci Wi-Fi.", Type.small, if (address != null) c.soft else c.warn, Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
}
