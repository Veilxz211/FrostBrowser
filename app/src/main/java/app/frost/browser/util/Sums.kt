package app.frost.browser.util

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Works out sums typed into the search field: "12*4", "(3,5+2)/2", "20% * 80", "2^10". */
object Sums {
    private val allowed = Regex("^[0-9.,+\\-*/×÷:^%() ]{3,60}$")
    private val date = Regex("^\\d{1,4}([-/.:]\\d{1,4}){1,2}$")

    /** The result, or null when the text is not a sum (a date, a phone number, a plain number). */
    fun solve(text: String): String? {
        val t = text.trim().removeSuffix("=").trim()
        if (!allowed.matches(t) || t.none { it in "+*/×÷:^%" } && !Regex("\\d\\s*-\\s*\\d").containsMatchIn(t)) return null
        if (date.matches(t) && t.any { it in "-:." } || Regex("^\\d+/\\d+/\\d+$").matches(t) || Regex("^\\+[0-9 -]+$").matches(t) || Regex("^\\d+%$").matches(t)) return null
        return runCatching {
            val s = t.replace(" ", "").replace(',', '.').replace('×', '*').replace('÷', '/').replace(':', '/')
            val v = Parser(s).all().setScale(10, RoundingMode.HALF_UP).stripTrailingZeros()
            v.toPlainString().takeIf { it.length <= 24 }
        }.getOrNull()
    }

    private class Parser(private val s: String) {
        private var i = 0
        fun all(): BigDecimal = sum().also { require(i == s.length) }

        private fun eat(c: Char): Boolean = (i < s.length && s[i] == c).also { if (it) i++ }

        private fun sum(): BigDecimal {
            var v = product()
            while (true) v = if (eat('+')) v + product() else if (eat('-')) v - product() else return v
        }

        private fun product(): BigDecimal {
            var v = power()
            while (true) v = if (eat('*')) v.multiply(power()) else if (eat('/')) v.divide(power(), MathContext.DECIMAL64) else return v
        }

        private fun power(): BigDecimal {
            // -2^2 is -4, as on paper
            if (eat('-')) return power().negate()
            val v = atom()
            return if (eat('^')) v.pow(power().intValueExact().also { require(it in -99..99) }, MathContext.DECIMAL64) else v
        }

        private fun atom(): BigDecimal {
            var v = if (eat('(')) sum().also { require(eat(')')) } else {
                val from = i
                while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                BigDecimal(s.substring(from, i))
            }
            while (eat('%')) v = v.divide(BigDecimal(100))
            return v
        }
    }
}
