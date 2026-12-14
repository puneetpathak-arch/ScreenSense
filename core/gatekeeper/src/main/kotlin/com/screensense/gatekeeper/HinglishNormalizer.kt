package com.screensense.gatekeeper

import java.math.BigDecimal

/**
 * Normalizes common Romanized Hinglish temporal spellings and Indian currency shorthands
 * into canonical tokens while leaving the original RawSignal untouched for local display.
 */
object HinglishNormalizer {
    private val WHITESPACE = Regex("""\s+""")

    // Currency shorthands: "Rs. 500/-", "Rs500", "₹ 1,200", "INR 500/-"
    private val CURRENCY_SYMBOL_AMOUNT = Regex(
        """(?i)(?:₹|\brs\.?|\binr\b)\s*(\d+(?:,\d{2,3})*(?:\.\d+)?)(?:\s*/-)?"""
    )
    // Post-amount currency units: "1 rupee", "10 rs.", "500 rupees", "250 rupaye"
    private val TRAILING_CURRENCY_AMOUNT = Regex(
        """(?i)\b(\d+(?:,\d{2,3})*(?:\.\d+)?)\s*(?:rs\.?|inr|rupees?|rupaye|rupaya|₹)(?:\s*/-)?(?=$|\s|[.,!?])"""
    )
    private val TRAILING_SLASH_DASH = Regex("""\b(\d+(?:,\d{2,3})*(?:\.\d+)?)\s*/-""")

    // Compact numeric multipliers: "1.2k" -> "1200", "2k" -> "2000"
    private val COMPACT_K = Regex("""(?i)\b(\d+(?:\.\d+)?)k\b""")

    // Hinglish spelling variants (word boundary safe)
    private val TOKEN_REPLACEMENTS: List<Pair<Regex, String>> = listOf(
        Regex("""\b(kl|tmrw|tmr)\b""", RegexOption.IGNORE_CASE) to "kal",
        Regex("""\b(prs|parson)\b""", RegexOption.IGNORE_CASE) to "parso",
        Regex("""\b(aj)\b""", RegexOption.IGNORE_CASE) to "aaj",
        Regex("""\b(bje)\b""", RegexOption.IGNORE_CASE) to "baje",
        Regex("""\b(sham)\b""", RegexOption.IGNORE_CASE) to "shaam",
        Regex("""\b(subh)\b""", RegexOption.IGNORE_CASE) to "subah",
        Regex("""\b(rat)\b""", RegexOption.IGNORE_CASE) to "raat",
        Regex("""\b(dophr)\b""", RegexOption.IGNORE_CASE) to "dopahar",
        Regex("""\b(plz|pls)\b""", RegexOption.IGNORE_CASE) to "please",
        Regex("""\b(msg)\b""", RegexOption.IGNORE_CASE) to "message",
        Regex("""\b(mtg|meetng)\b""", RegexOption.IGNORE_CASE) to "meeting",
        Regex("""\b(tmrw)\b""", RegexOption.IGNORE_CASE) to "tomorrow"
    )

    fun normalize(rawText: String): String {
        var text = rawText.trim()
        if (text.isEmpty()) return ""

        // 1. Expand compact "1.2k" -> "1200"
        text = COMPACT_K.replace(text) { match ->
            val value = match.groupValues[1].toBigDecimalOrNull() ?: return@replace match.value
            val expanded = value.multiply(BigDecimal(1000)).stripTrailingZeros().toPlainString()
            expanded
        }

        // 2. Canonicalize currency prefixes, post-amount units, and trailing "/-"
        text = CURRENCY_SYMBOL_AMOUNT.replace(text) { match ->
            val cleanNumber = match.groupValues[1].replace(",", "")
            "INR $cleanNumber"
        }
        text = TRAILING_CURRENCY_AMOUNT.replace(text) { match ->
            val cleanNumber = match.groupValues[1].replace(",", "")
            "INR $cleanNumber"
        }
        text = TRAILING_SLASH_DASH.replace(text) { match ->
            val cleanNumber = match.groupValues[1].replace(",", "")
            "INR $cleanNumber"
        }

        // 3. Canonicalize common Hinglish/chat abbreviations
        for ((pattern, replacement) in TOKEN_REPLACEMENTS) {
            text = pattern.replace(text, replacement)
        }

        // 4. Collapse extra whitespace
        return text.replace(WHITESPACE, " ").trim()
    }
}
