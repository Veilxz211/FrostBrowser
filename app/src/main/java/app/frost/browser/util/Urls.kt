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

    /** Where suggestions come from. Startpage has no public service, so it gets DuckDuckGo's. */
    internal fun suggestUrl(q: String): String {
        val e = URLEncoder.encode(q, "UTF-8")
        return when (this) {
            Google -> "https://suggestqueries.google.com/complete/search?client=firefox&q=$e"
            Bing -> "https://api.bing.com/osjson.aspx?query=$e"
            Brave -> "https://search.brave.com/api/suggest?q=$e"
            Ecosia -> "https://ac.ecosia.org/autocomplete?type=list&q=$e"
            DuckDuckGo, Startpage -> "https://duckduckgo.com/ac/?type=list&q=$e"
        }
    }
}

object Urls {
    const val HOME = "about:blank"

    /** Set from settings; used for everything typed into the address bar. */
    @Volatile var engine: SearchEngine = SearchEngine.Google

    private val schemeRe = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    /** Schemes that work without "//". Anything else before a colon is a host with a port, or just text. */
    private val bareSchemes = setOf("about", "mailto", "tel", "sms", "smsto", "geo", "market", "intent", "data", "blob", "view-source", "javascript", "magnet", "moz-extension")
    private val ipRe = Regex("^(\\d{1,3}(\\.\\d{1,3}){3}|\\[[0-9a-fA-F:]+])$")
    private val nameRe = Regex("^[\\p{L}\\p{N}_]([\\p{L}\\p{N}_-]*[\\p{L}\\p{N}_])?(\\.[\\p{L}\\p{N}_]([\\p{L}\\p{N}_-]*[\\p{L}\\p{N}_])?)*\\.?$")
    private val addressRe = Regex("^([^/?#\\s]+)([/?#].*)?$")

    /** The address behind what was typed, or null when it reads like a search. */
    fun addressOf(input: String): String? {
        val t = input.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        if (t.contains("://") && schemeRe.containsMatchIn(t)) return t
        val scheme = t.substringBefore(':', "").lowercase()
        if (scheme in bareSchemes && t.length > scheme.length + 1) return t
        val authority = addressRe.matchEntire(t)?.groupValues?.get(1) ?: return null
        if ('@' in authority) return null   // an e-mail address is looked up, not visited
        val port = Regex(":(\\d{1,5})$").find(authority)
        val host = authority.removeSuffix(port?.value ?: "")
        // this network and this machine rarely speak https
        if (ipRe.matches(host)) return if (host.startsWith("[") || host.split('.').all { it.toInt() <= 255 }) "http://$t" else null
        if (!nameRe.matches(host)) return null
        if (host.equals("localhost", true) || host.endsWith(".local", true) || host.endsWith(".lan", true)) return "http://$t"
        val tld = host.trimEnd('.').substringAfterLast('.', "")
        return when {
            // "3.14", "v1.2", "node.js?": an ending is letters only (or punycode)
            tld.length >= 2 && (tld.all { it.isLetter() } || tld.startsWith("xn--")) -> "https://$t"
            // "router:8080"
            '.' !in host && port != null -> "http://$t"
            else -> null
        }
    }

    /** Turns whatever the user typed into a URL to load. */
    fun fromInput(input: String): String =
        if (input.isBlank()) HOME else shortcutOf(input.trim()) ?: addressOf(input) ?: searchUrl(input.trim())

    /** "!yt cats" searches YouTube straight away. */
    val shortcuts = linkedMapOf(
        "yt" to ("YouTube" to "https://www.youtube.com/results?search_query="),
        "w" to ("Wikipedia" to "https://%s.wikipedia.org/w/index.php?search="),
        "m" to ("Google Maps" to "https://www.google.com/maps/search/"),
        "i" to ("Google Images" to "https://www.google.com/search?udm=2&q="),
        "t" to ("Google Translate" to "https://translate.google.com/?sl=auto&op=translate&tl=%s&text="),
        "gh" to ("GitHub" to "https://github.com/search?q="),
        "r" to ("Reddit" to "https://www.reddit.com/search/?q="),
        "a" to ("Allegro" to "https://allegro.pl/listing?string="),
        "s" to ("Spotify" to "https://open.spotify.com/search/"),
    )

    private fun shortcutOf(text: String): String? {
        val m = Regex("^!(\\w{1,2})\\s+(.+)$").find(text) ?: return null
        val base = shortcuts[m.groupValues[1].lowercase()]?.second ?: return null
        // "+" means a space only after "?"
        return base.replace("%s", I18n.language.code) + URLEncoder.encode(m.groupValues[2], "UTF-8").replace("+", "%20")
    }

    /** Parameters added only to follow people from site to site. */
    val trackingParams = arrayOf(
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "twclid", "ttclid", "yclid", "igshid", "igsh", "mc_eid", "mc_cid",
        "oly_enc_id", "oly_anon_id", "_openstat", "vero_id", "wickedid", "__s", "_hsenc", "_hsmi", "__hssc", "__hstc", "__hsfp", "hsCtaTracking", "mkt_tok",
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id", "srsltid",
    )

    /** Set from settings: whether links leave Frost without their tracking tails. */
    @Volatile var cleanShared = true
    fun shared(text: String) = if (cleanShared) clean(text) else text

    /** The address without [trackingParams]; everything else stays exactly as it was. */
    fun clean(url: String): String {
        val q = url.indexOf('?')
        if (q < 0 || !url.startsWith("http")) return url
        val end = url.indexOf('#', q).let { if (it < 0) url.length else it }
        val parts = url.substring(q + 1, end).split('&')
        val kept = parts.filter { it.substringBefore('=') !in trackingParams }
        if (kept.size == parts.size) return url
        return url.substring(0, q) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + url.substring(end)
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

    /** Suggestions from the search engine the user chose. Never called for private tabs. */
    suspend fun suggestions(q: String): List<String> = withContext(Dispatchers.IO) {
        if (q.isBlank()) return@withContext emptyList()
        runCatching {
            val conn = (URL(engine.suggestUrl(q)).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000; readTimeout = 3000
            }
            // Google answers in the charset it names in the header, not always UTF-8
            val charset = conn.contentType?.substringAfter("charset=", "")?.trim()?.ifEmpty { null } ?: "UTF-8"
            conn.inputStream.bufferedReader(java.nio.charset.Charset.forName(charset)).use { r ->
                val arr = JSONArray(r.readText()).getJSONArray(1)
                List(minOf(arr.length(), 6)) { arr.getString(it) }
            }
        }.getOrDefault(emptyList())
    }
}
