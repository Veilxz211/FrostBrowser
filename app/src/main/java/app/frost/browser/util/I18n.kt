package app.frost.browser.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Frost's own tiny translation layer. The Polish text in the code is the key; [Translations]
 * holds the other languages, one row per phrase. Reading [I18n.language] inside a composable
 * subscribes it, so switching the language in settings repaints every label at once.
 */
object I18n {
    var language by mutableStateOf(Language.Polish)
}

/** The phrase in the current language (falls back to Polish when a row is missing). */
fun tr(pl: String): String {
    val lang = I18n.language
    if (lang == Language.Polish) return pl
    return Translations.table[pl]?.getOrNull(lang.ordinal - 1)?.takeIf { it.isNotEmpty() } ?: pl
}

/** Same, with String.format placeholders (%s, %d) filled in. */
fun tr(pl: String, vararg args: Any?): String = runCatching { String.format(tr(pl), *args) }.getOrDefault(pl)
