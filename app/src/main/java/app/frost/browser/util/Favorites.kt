package app.frost.browser.util

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

data class Favorite(val url: String, val title: String)

/** "Polubione": sites pinned to the start screen. Compose state, saved on every change. */
class Favorites(context: Context) {
    private val sp = context.getSharedPreferences("frost_favorites", Context.MODE_PRIVATE)
    val items = mutableStateListOf<Favorite>()
    var onChange: () -> Unit = {}

    init {
        runCatching {
            val arr = JSONArray(sp.getString("items", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items.add(Favorite(o.getString("url"), o.optString("title")))
            }
        }
    }

    private fun key(url: String) = Urls.displayHost(url).ifEmpty { url }.lowercase() + "|" + url.substringAfter("://").trimEnd('/')

    fun isFavorite(url: String?): Boolean = url != null && items.any { key(it.url) == key(url) }

    /** Adds or removes the page; returns whether it is a favourite now. */
    fun toggle(url: String, title: String): Boolean {
        val existing = items.firstOrNull { key(it.url) == key(url) }
        if (existing != null) items.remove(existing) else items.add(Favorite(url, title.ifBlank { Urls.displayHost(url) }))
        save()
        return existing == null
    }

    fun remove(f: Favorite) { items.remove(f); save() }

    /** The whole list, as agreed with another device. */
    fun replace(all: List<Favorite>) { if (all != items.toList()) { items.clear(); items.addAll(all); save() } }

    private fun save() {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("url", it.url).put("title", it.title)) }
        sp.edit().putString("items", arr.toString()).apply()
        onChange()
    }
}
