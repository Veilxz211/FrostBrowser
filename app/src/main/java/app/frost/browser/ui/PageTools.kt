package app.frost.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VideoCall
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.frost.browser.BrowserApp
import app.frost.browser.MainActivity
import app.frost.browser.R
import app.frost.browser.engine.FilePicks
import app.frost.browser.engine.PopupGuard
import app.frost.browser.engine.PressedElement
import app.frost.browser.engine.SiteAsk
import app.frost.browser.engine.Tab
import app.frost.browser.engine.TabManager
import app.frost.browser.sync.SyncService
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.StorageController

// ------------------------------------------------------------------ small helpers

fun copyText(context: Context, text: String, done: String = tr("Skopiowano link")) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("link", Urls.shared(text)))
    // Android 13+ shows its own clipboard confirmation
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
}

fun shareText(context: Context, text: String, subject: String = "") {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Urls.shared(text))
    if (subject.isNotBlank()) send.putExtra(Intent.EXTRA_SUBJECT, subject)
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

/** Puts the page on the phone's home screen, under the name and start address it asks for. */
fun pinToHomeScreen(context: Context, app: BrowserApp, tab: Tab): Boolean {
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
    val manifest = tab.manifest
    val name = manifest?.optString("short_name")?.ifBlank { null } ?: manifest?.optString("name")?.ifBlank { null }
        ?: tab.title.ifBlank { Urls.displayHost(tab.url) }
    // the start address has to be on the same site as the page
    val start = manifest?.optString("start_url")?.takeIf { it.startsWith("https://") && PopupGuard.siteOf(it) == PopupGuard.siteOf(tab.url) } ?: tab.url
    val icon = app.icons.cached(tab.url)
    val shortcut = ShortcutInfoCompat.Builder(context, "site:$start")
        .setShortLabel(name.take(24))
        .setLongLabel(name.take(60))
        .setIcon(if (icon != null) IconCompat.createWithBitmap(icon) else IconCompat.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(start), context, MainActivity::class.java))
        .build()
    return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
}

// ------------------------------------------------------------------ tools for the open page

class PageMenuActions(
    val forward: () -> Unit, val share: () -> Unit, val find: () -> Unit,
    val reader: () -> Unit, val listen: () -> Unit, val summarize: () -> Unit, val translate: () -> Unit, val bookmark: () -> Unit,
    val dark: () -> Unit, val desktop: () -> Unit, val print: () -> Unit, val homeScreen: () -> Unit, val send: () -> Unit, val site: () -> Unit,
)

@Composable
fun PageMenuCard(tab: Tab, bookmarked: Boolean, dark: Boolean, canSend: Boolean, sendLabel: String, actions: PageMenuActions, onDismiss: () -> Unit) {
    FloatingCard(onDismiss) {
        SiteHeader(tab.url, tab.title.ifBlank { hostOrUrl(tab.url) }, hostOrUrl(tab.url)) {
            RoundButton(if (tab.secure) Icons.Rounded.Lock else Icons.Rounded.Warning, tr("O stronie"), size = 42.dp) { actions.site() }
        }
        Spacer(Modifier.height(14.dp))
        ActionTiles(
            listOfNotNull(
                QuickAction(Icons.Rounded.Share, tr("Udostępnij"), onClick = actions.share),
                QuickAction(Icons.Rounded.FindInPage, tr("Znajdź"), onClick = actions.find),
                QuickAction(Icons.AutoMirrored.Rounded.MenuBook, tr("Czytanie"), onClick = actions.reader),
                QuickAction(Icons.Rounded.AutoAwesome, tr("Streść"), highlight = true, onClick = actions.summarize),
                QuickAction(if (bookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, tr("Zakładka"), active = bookmarked, onClick = actions.bookmark),
                QuickAction(Icons.Rounded.Translate, if (tab.translated) tr("Oryginał") else tr("Przetłumacz"), active = tab.translated, enabled = tab.translated || tab.translateFrom != null, onClick = actions.translate),
                QuickAction(Icons.AutoMirrored.Rounded.VolumeUp, tr("Na głos"), onClick = actions.listen).takeIf { !canSend }, // three full rows; the reader has its own play button
                QuickAction(Icons.Rounded.DarkMode, tr("Ciemna strona"), active = dark, onClick = actions.dark),
                QuickAction(Icons.Rounded.Computer, tr("Na komputer"), active = tab.desktop, onClick = actions.desktop),
                QuickAction(Icons.AutoMirrored.Rounded.ArrowForward, tr("Dalej"), enabled = tab.canGoForward, onClick = actions.forward),
                QuickAction(Icons.Rounded.Print, tr("Drukuj, PDF"), onClick = actions.print),
                QuickAction(Icons.AutoMirrored.Rounded.AddToHomeScreen, tr("Na pulpit"), enabled = !tab.private, onClick = actions.homeScreen),
                QuickAction(Icons.AutoMirrored.Rounded.Send, sendLabel, onClick = actions.send).takeIf { canSend },
            )
        )
    }
}

// ------------------------------------------------------------------ long press

@Composable
fun LongPressCard(
    e: PressedElement,
    touched: Offset?,
    onOpen: (url: String, background: Boolean, private: Boolean) -> Unit,
    onDownload: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val p = palette()
    fun act(block: () -> Unit): () -> Unit = { onDismiss(); block() }
    val link = e.link
    val image = e.image
    val video = e.video
    val webLink = link != null && (link.startsWith("http://") || link.startsWith("https://"))
    // the menu opens right by the finger
    FloatingCard(onDismiss, spot = touched?.let { Spot.At(it) } ?: Spot.Middle, width = 300.dp, padding = 8.dp) {
        Box(Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp)) { SiteHeader(link ?: image ?: video, e.text?.trim()?.ifBlank { null } ?: hostOrUrl(link ?: image ?: video ?: ""), (link ?: image ?: video ?: "").take(300)) }
        Spacer(Modifier.height(8.dp))
        if (link != null) {
            if (webLink) {
                MenuLine(Icons.AutoMirrored.Rounded.OpenInNew, tr("Otwórz w nowej karcie"), onClick = act { onOpen(link, false, false) })
                MenuLine(Icons.Rounded.Layers, tr("Otwórz w tle"), onClick = act { onOpen(link, true, false) })
                MenuLine(FrostIcons.Incognito, tr("Otwórz prywatnie"), onClick = act { onOpen(link, false, true) })
            }
            MenuLine(Icons.Rounded.ContentCopy, tr("Kopiuj link"), onClick = act { copyText(context, link.removePrefix("mailto:").removePrefix("tel:")) })
            MenuLine(Icons.Rounded.Share, tr("Udostępnij link"), onClick = act { shareText(context, link) })
            if (webLink && image == null) MenuLine(Icons.Rounded.Download, tr("Pobierz zawartość linku"), onClick = act { onDownload(link) })
        }
        if (image != null) {
            if (link != null) Text(tr("Obraz"), color = p.secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 10.dp, top = 8.dp))
            MenuLine(Icons.Rounded.Download, tr("Zapisz obraz"), onClick = act { onDownload(image) })
            if (image.startsWith("http")) {
                MenuLine(Icons.Rounded.Image, tr("Otwórz obraz"), onClick = act { onOpen(image, false, false) })
                MenuLine(Icons.Rounded.ImageSearch, tr("Szukaj tym obrazem"), detail = "Google Lens", onClick = act {
                    onOpen("https://lens.google.com/uploadbyurl?url=" + java.net.URLEncoder.encode(image, "UTF-8"), false, false)
                })
                MenuLine(Icons.Rounded.ContentCopy, tr("Kopiuj adres obrazu"), onClick = act { copyText(context, image) })
            }
        }
        if (video != null && video.startsWith("http")) {
            MenuLine(Icons.Rounded.Download, tr("Pobierz plik"), onClick = act { onDownload(video) })
            MenuLine(Icons.Rounded.ContentCopy, tr("Kopiuj link"), onClick = act { copyText(context, video) })
        }
    }
}

// ------------------------------------------------------------------ permissions

@Composable
fun SiteAskCard(ask: SiteAsk, onAnswer: (Boolean) -> Unit) {
    val (icon, what) = when (ask.kind) {
        SiteAsk.Kind.Location -> Icons.Rounded.LocationOn to tr("Chce poznać Twoją lokalizację")
        SiteAsk.Kind.Notifications -> Icons.Rounded.Notifications to tr("Chce wysyłać Ci powiadomienia")
        SiteAsk.Kind.Camera -> Icons.Rounded.PhotoCamera to tr("Chce użyć aparatu")
        SiteAsk.Kind.Microphone -> Icons.Rounded.Mic to tr("Chce użyć mikrofonu")
        SiteAsk.Kind.CameraAndMicrophone -> Icons.Rounded.VideoCall to tr("Chce użyć aparatu i mikrofonu")
        SiteAsk.Kind.StorageAccess -> Icons.Rounded.Cookie to tr("Chce korzystać tu ze swoich ciasteczek, np. żeby Cię zalogować")
        SiteAsk.Kind.LocalNetwork -> Icons.Rounded.Lan to tr("Chce łączyć się z urządzeniami w Twojej sieci")
        SiteAsk.Kind.Vr -> Icons.Rounded.ViewInAr to tr("Chce użyć VR")
    }
    AskCard(icon, ask.site, what, yes = tr("Pozwól"), no = tr("Nie"), onAnswer = onAnswer)
}

/** Where a page's file comes from: the camera, the gallery or any app with files. */
@Composable
fun FileSourceCard(request: TabManager.FileRequest, onCamera: (video: Boolean) -> Unit, onGallery: () -> Unit, onFiles: () -> Unit, onDismiss: () -> Unit) {
    FloatingCard(onDismiss) {
        Text(tr("Dodaj plik"), color = palette().content, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp, bottom = 6.dp))
        if (FilePicks.wantsImages(request.accept)) MenuLine(Icons.Rounded.PhotoCamera, tr("Zrób zdjęcie")) { onCamera(false) }
        if (FilePicks.wantsVideo(request.accept)) MenuLine(Icons.Rounded.Videocam, tr("Nagraj film")) { onCamera(true) }
        MenuLine(Icons.Rounded.PhotoLibrary, tr("Wybierz z galerii"), onClick = onGallery)
        MenuLine(Icons.Rounded.AttachFile, tr("Wybierz z plików"), onClick = onFiles)
    }
}

// ------------------------------------------------------------------ about the site

@Composable
fun SiteCard(tab: Tab, app: BrowserApp, onDismiss: () -> Unit) {
    val p = palette()
    val site = PopupGuard.siteOf(tab.url)
    FloatingCard(onDismiss) {
        SiteHeader(tab.url, hostOrUrl(tab.url), if (tab.secure) tr("Połączenie szyfrowane") else tr("Połączenie nie jest szyfrowane"))
        Spacer(Modifier.height(10.dp))
        val cert = tab.security?.certificate
        if (tab.secure && cert != null) {
            val issuer = remember(cert) { Regex("O=\"?([^,\"]+)").find(cert.issuerX500Principal.name)?.groupValues?.get(1) ?: cert.issuerX500Principal.name }
            Text(tr("Tożsamość potwierdza: %s", issuer), color = p.secondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 6.dp))
        } else if (!tab.secure) Text(
            tr("Nie wpisuj tu haseł ani danych karty: inni w tej samej sieci mogą je zobaczyć."),
            color = p.danger, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 6.dp),
        )
        Spacer(Modifier.height(8.dp))
        SwitchLine(
            tr("Ochrona przed śledzeniem"),
            if (tab.trackersBlocked > 0) tr("Zatrzymano tutaj: %d", tab.trackersBlocked) else tr("Wyłącz, jeśli strona nie działa jak trzeba"),
            app.tabs.trackingProtected(tab),
        ) { app.tabs.setTrackingProtection(tab, it); onDismiss() }
        if (site != null && app.prefs.blockPopups) SwitchLine(tr("Blokuj wyskakujące okna"), null, site !in app.prefs.popupSites) { app.prefs.allowPopups(site, !it) }

        // what the site was given or refused, with a way to change one's mind
        var perms by remember { mutableStateOf<List<ContentPermission>>(emptyList()) }
        LaunchedEffect(tab.url) {
            app.runtime.storageController.getPermissions(tab.url, tab.private).accept({ perms = it.orEmpty().filter { x -> nameOf(x.permission) != null && x.value != ContentPermission.VALUE_PROMPT } }, {})
        }
        perms.forEach { perm ->
            SwitchLine(nameOf(perm.permission).orEmpty(), null, perm.value == ContentPermission.VALUE_ALLOW) { on ->
                app.runtime.storageController.setPermission(perm, if (on) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_DENY)
            }
        }
        if (site != null) MenuLine(Icons.Rounded.Cookie, tr("Wyczyść dane tej strony"), detail = tr("Ciasteczka, logowanie i zapisane pliki"), danger = true) {
            app.runtime.storageController.clearDataFromBaseDomain(site, StorageController.ClearFlags.ALL).accept({ tab.let { app.tabs.reload(it) } }, {})
            onDismiss()
        }
    }
}

private fun nameOf(permission: Int): String? = when (permission) {
    PermissionDelegate.PERMISSION_GEOLOCATION -> tr("Lokalizacja")
    PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> tr("Powiadomienia")
    PermissionDelegate.PERMISSION_STORAGE_ACCESS -> tr("Ciasteczka na innych stronach")
    else -> null
}

@Composable
private fun SwitchLine(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = palette()
    var on by remember(checked) { mutableStateOf(checked) }
    Row(
        Modifier.fillMaxWidth().combinedClickableNoRipple { on = !on; onChange(on) }.padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (detail != null) Text(detail, color = p.secondary, fontSize = 12.sp)
        }
        Switch(on, { on = it; onChange(it) }, colors = SwitchDefaults.colors(checkedTrackColor = p.accent, checkedThumbColor = Color.White, uncheckedTrackColor = p.chip, uncheckedThumbColor = p.secondary, uncheckedBorderColor = Color.Transparent))
    }
}

// ------------------------------------------------------------------ send to another device

@Composable
fun SendTabCard(sync: SyncService, computer: app.frost.browser.sync.Computer, onPage: () -> Unit, onClipboard: () -> Unit, onPick: (SyncService.Target) -> Unit, onDismiss: () -> Unit) {
    val p = palette()
    var targets by remember { mutableStateOf<List<SyncService.Target>?>(null) }
    LaunchedEffect(Unit) { targets = sync.sendTargets() }
    FloatingCard(onDismiss) {
        Text(tr("Wyślij kartę"), color = p.content, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp, bottom = 6.dp))
        computer.peer?.let { c ->
            MenuLine(Icons.Rounded.Computer, c.name) { onPage() }
            MenuLine(Icons.Rounded.ContentPaste, tr("Schowek na: %s", c.name)) { onClipboard() }
        }
        when {
            computer.peer != null && (sync.account !is app.frost.browser.sync.AccountState.SignedIn || targets?.isEmpty() == true) -> Unit
            targets == null -> Text(tr("Szukam urządzeń…"), color = p.secondary, fontSize = 14.sp, modifier = Modifier.padding(10.dp))
            targets!!.isEmpty() -> Text(tr("Nie widzę innych urządzeń na tym koncie. Zaloguj się w Zen tym samym kontem Mozilla."), color = p.secondary, fontSize = 14.sp, modifier = Modifier.padding(10.dp))
            else -> targets!!.forEach { t -> MenuLine(if (t.desktop) Icons.Rounded.Computer else Icons.Rounded.PhoneAndroid, t.name) { onPick(t) } }
        }
    }
}
