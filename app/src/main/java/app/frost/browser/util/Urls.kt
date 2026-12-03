package app.frost.browser.util

import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

enum class SearchEngine(val label: String, private val base: String, val host: String, val queryParam: String = "q") {
    Google("Google", "https://www.google.com/search?q=", "google."),
    DuckDuckGo("DuckDuckGo", "https://duckduckgo.com/?q=", "duckduckgo.com"),
    Bing("Bing", "https://www.bing.com/search?q=", "bing.com"),
    Brave("Brave", "https://search.brave.com/search?q=", "search.brave.com"),
    Startpage("Startpage", "https://www.startpage.com/do/search?query=", "startpage.com", "query"),
    Ecosia("Ecosia", "https://www.ecosia.org/search?q=", "ecosia.org");

    fun url(q: String) = base + URLEncoder.encode(q, "UTF-8")
}

object Urls {
    const val HOME = "about:blank"

    /** Set from settings; used for everything typed into the address bar. */
    @Volatile var engine: SearchEngine = SearchEngine.Google

    private val schemeRe = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val hostRe = Regex("^(localhost|[\\w-]+(\\.[\\w-]+)+|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?(/.*)?$")

    /** Turns whatever the user typed into a URL to load. */
    fun fromInput(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return HOME
        if (schemeRe.containsMatchIn(t) && !t.contains(' ')) return t
        if (!t.contains(' ') && hostRe.matches(t)) return "https://$t"
        return searchUrl(t)
    }

    fun searchUrl(q: String) = engine.url(q)

    /** "www.example.com/foo" -> "example.com" */
    fun displayHost(url: String?): String {
        if (url.isNullOrBlank() || url == HOME) return ""
        val host = runCatching { Uri.parse(url).host }.getOrNull() ?: return url
        return host.removePrefix("www.").removePrefix("m.")
    }

    /** If the url is a search results page, return the query so the bar can show it. */
    fun searchQuery(url: String?): String? {
        if (url == null) return null
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val e = SearchEngine.entries.firstOrNull { host.contains(it.host) } ?: return null
        if (e == SearchEngine.Google && uri.path != "/search") return null
        return uri.getQueryParameter(e.queryParam)?.takeIf { it.isNotBlank() }
    }

    suspend fun suggestions(q: String): List<String> = withContext(Dispatchers.IO) {
        if (q.isBlank()) return@withContext emptyList()
        runCatching {
            val url = URL(
                "https://suggestqueries.google.com/complete/search?client=firefox&q=" +
                    URLEncoder.encode(q, "UTF-8")
            )
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000; readTimeout = 3000
            }
            conn.inputStream.bufferedReader().use { r ->
                val arr = JSONArray(r.readText()).getJSONArray(1)
                List(minOf(arr.length(), 6)) { arr.getString(it) }
            }
        }.getOrDefault(emptyList())
    }
}
