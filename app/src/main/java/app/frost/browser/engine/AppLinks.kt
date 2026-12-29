package app.frost.browser.engine

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

/**
 * Hands links over to installed apps: a youtube.com link opens YouTube, a tel: link the
 * dialer, an intent:// link whatever it names. Frost never launches a browser this way –
 * only apps that really own the link.
 */
object AppLinks {
    sealed interface Result {
        data object Launched : Result
        /** The app isn't installed, but the page gave a web address to use instead. */
        data class Fallback(val url: String) : Result
        data object NotHandled : Result
    }

    /** Schemes the engine shows itself; everything else belongs to some app. */
    private val webSchemes = setOf("http", "https", "about", "data", "blob", "file", "resource", "moz-extension", "view-source", "javascript", "chrome")

    /** A link that downloads (`<a download>`) is announced by Gecko without an address: that is no other app either. */
    fun isWebScheme(url: String) = url.isEmpty() || url.substringBefore(':', "").lowercase() in webSchemes

    /** An http(s) link: open it in its app if one (that is not a browser) handles it. */
    fun openWebLinkInApp(context: Context, url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 30) {
            // the system refuses (throws) when only browsers could take it
            intent.addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
            return try { context.startActivity(intent); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
        }
        // Android 8–10: compare with what a plain web page resolves to (= the browsers)
        val pm = context.packageManager
        val browsers = pm.queryIntentActivities(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_ALL,
        ).map { it.activityInfo.packageName }.toSet()
        val app = pm.queryIntentActivities(intent, 0)
            .firstOrNull { it.activityInfo.packageName !in browsers && it.activityInfo.packageName != context.packageName }
            ?: return false
        intent.setPackage(app.activityInfo.packageName)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /** tel:, mailto:, market:, intent://… – anything the engine can't show. */
    fun openExternal(context: Context, url: String): Result {
        val intent = if (url.startsWith("intent:", ignoreCase = true)) {
            runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull()?.apply {
                // a page must not be able to target private components of other apps
                component = null
                selector = null
                addCategory(Intent.CATEGORY_BROWSABLE)
            } ?: return Result.NotHandled
        } else Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.`package` == context.packageName) return Result.NotHandled
        return try {
            context.startActivity(intent)
            Result.Launched
        } catch (_: Exception) {
            intent.getStringExtra("browser_fallback_url")
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?.let { Result.Fallback(it) }
                ?: intent.`package`?.let { pkg ->
                    // not installed: offer it in the store
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.fold({ Result.Launched }, { Result.NotHandled })
                }
                ?: Result.NotHandled
        }
    }

    fun hostOf(url: String?): String =
        runCatching { Uri.parse(url ?: "").host.orEmpty().lowercase().removePrefix("www.").removePrefix("m.") }.getOrDefault("")
}
