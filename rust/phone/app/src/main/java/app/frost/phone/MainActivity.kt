package app.frost.phone

import android.app.Activity
import android.app.PictureInPictureParams
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** The window and everything only Android can do. */
class MainActivity : Activity() {
    private lateinit var pages: Pages
    private lateinit var screen: Screen
    private var asked: ((Boolean) -> Unit)? = null
    private var picked: ((List<Uri>) -> Unit)? = null
    private val vibrator by lazy { getSystemService(Vibrator::class.java) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 29) { window.isNavigationBarContrastEnforced = false; window.isStatusBarContrastEnforced = false }
        if (Build.VERSION.SDK_INT >= 28) window.attributes.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        val clock = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        Native.start(filesDir.resolve("frost").apply { mkdirs() }.path, BuildConfig.VERSION_NAME, java.util.Locale.getDefault().language == "pl", clock, arrayOf("/system/fonts/Roboto-Regular.ttf", "/system/fonts/NotoSansSymbols-Regular-Subsetted.ttf"))
        // the engine keeps its open pages with the window that made them
        pages = Pages(this)
        screen = Screen(this, pages)
        pages.screen = screen
        setContentView(screen)
        look()
        // the fastest pictures the display can show
        if (Build.VERSION.SDK_INT >= 30) display?.supportedModes?.maxByOrNull { it.refreshRate }?.let { m -> window.attributes = window.attributes.apply { preferredDisplayModeId = m.modeId } }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { _, i ->
            val b = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            screen.top = b.top.toFloat()
            screen.bottom = maxOf(b.bottom, i.getInsets(WindowInsetsCompat.Type.ime()).bottom).toFloat()
            screen.requestRender()
            i
        }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        if (state == null) take(intent)
    }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()
    private fun back() { if (Native.back()) screen.requestRender() else moveTaskToBack(true) }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i) }
    private fun take(i: Intent?) {
        val u = when (i?.action) { Intent.ACTION_VIEW -> i.dataString; Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> Regex("https?://\\S+").find(t)?.value ?: t }; else -> null } ?: return
        Native.open(u); screen.requestRender()
    }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); look() }
    private fun look() { screen.dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES; screen.requestRender() }
    override fun onResume() { super.onResume(); screen.onResume(); pages.pause(false); screen.requestRender() }
    override fun onPause() { super.onPause(); Native.save(); if (!isInPictureInPictureMode) screen.onPause() }
    override fun onStop() { super.onStop(); pages.pause(true) }
    override fun onStart() { super.onStart(); pages.pause(false) }

    private var behind = -1
    /** Lets the wallpaper show under see-through pages, softened by [blur] pixels; below 0 not at all. */
    fun wallpaper(blur: Int) {
        if (blur == behind) return
        behind = blur
        val show = android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER
        if (blur >= 0) { window.setFormat(android.graphics.PixelFormat.TRANSLUCENT); window.addFlags(show) } else window.clearFlags(show)
        if (Build.VERSION.SDK_INT < 31) return
        val soft = android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        if (blur > 0) window.addFlags(soft) else window.clearFlags(soft)
        window.attributes = window.attributes.apply { blurBehindRadius = blur.coerceAtLeast(0) }
    }
    private var ground = 0
    private var floor = 1
    private var lightFoot = false
    /** The signs of the system stay readable over what is under them. */
    fun bars(dark: Boolean, base: Int, foot: Boolean) {
        val under = if (behind >= 0) 0 else base
        if (base == ground && under == floor && foot == lightFoot) return
        ground = base; floor = under; lightFoot = foot
        window.setBackgroundDrawable(ColorDrawable(under))
        val light = (0.299 * (base shr 16 and 255) + 0.587 * (base shr 8 and 255) + 0.114 * (base and 255)) > 150
        WindowInsetsControllerCompat(window, screen).apply { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = !dark && foot }
    }
    fun fullscreen(on: Boolean) = WindowInsetsControllerCompat(window, screen).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }
    fun pip() { runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().build()) } }
    fun tick(strength: Float) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 30 && v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) v.vibrate(VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength.coerceIn(.05f, 1f)).compose())
        else if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    }
    fun view(uri: Uri) { runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } }
    fun makeDefault() {
        val r = if (Build.VERSION.SDK_INT >= 29) getSystemService(RoleManager::class.java) else null
        if (Build.VERSION.SDK_INT >= 29 && r?.isRoleAvailable(RoleManager.ROLE_BROWSER) == true) startActivityForResult(r.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 1)
        else startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    }
    fun startOver() {
        Native.save()
        startActivity(packageManager.getLaunchIntentForPackage(packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Runtime.getRuntime().exit(0)
    }

    fun ask(what: Array<out String>, then: (Boolean) -> Unit) {
        val left = what.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (left.isEmpty()) return then(true)
        asked?.invoke(false); asked = then
        requestPermissions(left.toTypedArray(), 2)
    }
    override fun onRequestPermissionsResult(code: Int, what: Array<out String>, r: IntArray) { if (code == 2) { asked?.invoke(r.isNotEmpty() && r.any { it == PackageManager.PERMISSION_GRANTED }); asked = null } }
    fun pick(i: Intent, then: (List<Uri>) -> Unit) { picked?.invoke(emptyList()); picked = then; runCatching { startActivityForResult(i, 3) }.onFailure { picked = null; then(emptyList()) } }
    @Deprecated("Deprecated in Java") override fun onActivityResult(code: Int, result: Int, d: Intent?) {
        if (code != 3) return
        val c = d?.clipData
        picked?.invoke(if (result != RESULT_OK) emptyList() else if (c != null) (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } else listOfNotNull(d?.data))
        picked = null
    }
}
