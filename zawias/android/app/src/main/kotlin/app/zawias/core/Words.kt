package app.zawias.core

import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

private val PL = Locale.forLanguageTag("pl")

fun duration(seconds: Long): String {
    val m = seconds / 60
    return when {
        seconds <= 0 -> "0\u00A0min"
        m < 1 -> "mniej niż minuta"
        m < 60 -> "$m\u00A0min"
        m % 60 == 0L -> "${m / 60}\u00A0h"
        else -> "${m / 60}\u00A0h ${m % 60}\u00A0min"
    }
}

/** Polska odmiana po liczebniku: 1 sesja, 2 sesje, 5 sesji. */
fun plural(n: Int, one: String, few: String, many: String): String = when {
    n == 1 -> "$n $one"
    n % 10 in 2..4 && n % 100 !in 12..14 -> "$n $few"
    else -> "$n $many"
}

fun dayName(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Dzisiaj"
    today.minusDays(1) -> "Wczoraj"
    else -> {
        val name = date.dayOfWeek.getDisplayName(TextStyle.FULL, PL).replaceFirstChar { it.titlecase(PL) }
        if (date > today.minusDays(7)) name
        else "$name, ${date.dayOfMonth} ${date.month.getDisplayName(TextStyle.FULL, PL)}" + if (date.year != today.year) " ${date.year}" else ""
    }
}

fun dayLetter(date: LocalDate): String = date.dayOfWeek.getDisplayName(TextStyle.SHORT, PL).removeSuffix(".")

/** „wczoraj”, „w piątek”, „3 maja”: do zdań o ostatniej grze. */
fun whenWord(date: LocalDate, today: LocalDate): String = when {
    date == today -> "dzisiaj"
    date == today.minusDays(1) -> "wczoraj"
    date > today.minusDays(7) -> listOf("w poniedziałek", "we wtorek", "w środę", "w czwartek", "w piątek", "w sobotę", "w niedzielę")[date.dayOfWeek.value - 1]
    else -> "${date.dayOfMonth} ${date.month.getDisplayName(TextStyle.FULL, PL)}"
}

fun kindName(kind: String): String = if (kind == KIND_PC) "komputer" else "3DS"
