package app.zawias.guard

import android.content.Context
import android.content.Intent
import android.net.Uri

object TikTokApp {
    private fun installed(c: Context) = TIKTOK.filter { runCatching { c.packageManager.getPackageInfo(it, 0) }.isSuccess }

    /** Otwiera wyszukiwarkę TikToka z gotowym hasłem. Puste hasło otwiera samo pole szukania. */
    fun search(c: Context, text: String): Boolean {
        val query = if (text.isBlank()) "enter_from=home_screen_icon&enter_method=enter&enter_blank_page=1&enter_from_sub=app_outside&set_hint_by_sug_word=1"
        else "keyword=${Uri.encode(text.trim())}"
        for (pkg in installed(c)) for (scheme in listOf("snssdk1233", "snssdk1180")) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://search?$query")).setPackage(pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            if (runCatching { c.startActivity(i) }.isSuccess) return true
        }
        return false
    }

    /** Awaryjnie: ta sama wyszukiwarka w przeglądarce. */
    fun searchInBrowser(c: Context, text: String): Boolean {
        val uri = Uri.parse(if (text.isBlank()) "https://www.tiktok.com/search" else "https://www.tiktok.com/search?q=${Uri.encode(text.trim())}")
        val browser = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER).apply { data = uri }
        val i = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Selektor kieruje link do przeglądarki, a nie z powrotem do aplikacji TikToka.
        i.selector = Intent(Intent.ACTION_VIEW, Uri.parse("https://")).addCategory(Intent.CATEGORY_BROWSABLE)
        return runCatching { c.startActivity(i) }.isSuccess || runCatching { c.startActivity(browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
