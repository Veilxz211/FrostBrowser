package app.zawias.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.zawias.core.Db
import app.zawias.core.Device
import app.zawias.core.Hub
import app.zawias.core.KIND_3DS
import app.zawias.core.KIND_PC
import app.zawias.guard.GuardService
import app.zawias.link.LinkServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
        if (h.guardStuck) "System uśpił blokadę. Wyłącz ją i włącz ponownie." else "Dzięki niej Zawias widzi Shorts i TikToka. Innych aplikacji nie widzi.", "Włącz") { openAccessibility(c) }
    if (!h.guard) {
        Label("Przełącznik jest szary? Otwórz informacje o aplikacji, dotknij ⋮ w rogu i wybierz „Zezwól na ustawienia z ograniczeniami”.", Type.small, Soft)
        Line(onClick = { openAppInfo(c) }) { Label("Informacje o aplikacji", Type.key, Accent, Modifier.weight(1f)); Glyph(Icons.Chevron, Accent, 18.dp) }
        Rule()
    }
    if (all || !h.notify) Task(h.notify, "Powiadomienia", "Czas trwającej sesji i wynik po zakończeniu.", "Zezwól") {
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else openAppInfo(c)
    }
    if (all) Rule()
    if (all || !h.battery) Task(h.battery, "Praca w tle", "Żeby telefon nie uśpił blokady i odebrał sygnał z 3DS.", "Zezwól") { askBattery(c) }
}

@Composable
private fun Task(done: Boolean, title: String, text: String, button: String, act: () -> Unit) = Row(Modifier.heightIn(min = 64.dp).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Label(title, Type.key)
        if (!done) Label(text, Type.small, Soft)
    }
    Spacer(Modifier.width(16.dp))
    if (done) Glyph(Icons.Check, Accent, 24.dp)
    else Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Tint).clickable(role = Role.Button, onClick = act).heightIn(min = 48.dp).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) { Label(button, Type.key, Accent) }
}

/** Pierwsze uruchomienie: jedna strona, wszystko widać naraz i samo się odhacza. */
@Composable
fun SetupScreen(db: Db) {
    val h = rememberHealth()
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
        Column(Modifier.weight(1f).softEnd().verticalScroll(rememberScrollState()).padding(top = 32.dp, bottom = 24.dp)) {
            Mark(48.dp)
            Spacer(Modifier.height(18.dp))
            Label("Zagraj zamiast scrollować.", Type.title)
            Label("Zgody", Type.head, Ink, Modifier.padding(top = 28.dp, bottom = 4.dp))
            Permissions(h, all = true)
            Label("Urządzenia", Type.head, Ink, Modifier.padding(top = 28.dp, bottom = 4.dp))
            Devices(db)
        }
        Key(if (h.guard) "Zaczynamy" else "Na razie bez blokady", if (h.guard) Weight.MAIN else Weight.SECOND) { Hub.prefs { it.copy(onboarded = true) } }
    }
}

/** 3DS i komputer: co jest połączone i co zrobić, żeby było. */
@Composable
fun Devices(db: Db, forget: ((Device) -> Unit)? = null) {
    val now = rememberNow()
    val address = remember(now / 5) { LinkServer.address() }
    val known = db.devices.sortedWith(compareBy<Device> { it.kind != KIND_3DS }.thenByDescending { it.seen })
    for (d in known) {
        var sure by rememberSaveable(d.id) { mutableStateOf(false) }
        DeviceLine(d.kind, d.name, "Połączone", true) {
            if (forget != null) Box(Modifier.clickable(role = Role.Button) { if (sure) forget(d) else sure = true }.heightIn(min = 48.dp).padding(start = 12.dp), contentAlignment = Alignment.Center) {
                Label(if (sure) "Na pewno?" else "Zapomnij", Type.body, if (sure) Accent else Soft)
            }
        }
        Rule()
    }
    if (known.none { it.kind == KIND_3DS }) { DeviceLine(KIND_3DS, "3DS", "Włącz na konsoli Zawiasa. Znajdzie telefon sam.", false); Rule() }
    if (known.none { it.kind == KIND_PC }) { DeviceLine(KIND_PC, "Komputer", "Uruchom na nim Zawias.exe. Znajdzie telefon sam.", false); Rule() }
    Label(if (address != null) "Adres tego telefonu: $address" else "Telefon nie jest w sieci Wi-Fi.", Type.small, if (address != null) Soft else Ink, Modifier.padding(vertical = 14.dp))
}

@Composable
private fun DeviceLine(kind: String, name: String, text: String, on: Boolean, end: @Composable () -> Unit = {}) =
    Row(Modifier.heightIn(min = 64.dp).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(if (kind == KIND_PC) Icons.Pc else Icons.Console, if (on) Accent else Soft, 24.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) { Label(name, Type.key); Label(text, Type.small, if (on) Accent else Soft) }
        end()
    }
