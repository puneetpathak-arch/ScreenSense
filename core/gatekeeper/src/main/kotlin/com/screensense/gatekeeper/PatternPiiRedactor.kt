package com.screensense.gatekeeper

data class RedactionResult(
    val redactedText: String,
    val placeholderMap: Map<String, String>
)

/**
 * Best-effort structured PII redactor for L3.
 *
 * Covers structured Indian/global tokens only:
 * `<GSTIN_n>`, `<PAN_n>`, `<IFSC_n>`, `<EMAIL_n>`, `<UPI_n>`, `<ACCT_n>`, `<PHONE_n>`, `<PIN_n>`.
 *
 * KNOWN LIMITATION (RULES.md §4.3):
 * Unstructured person names and nicknames cannot be reliably redacted by regex.
 * Keep `placeholderMap` strictly in-memory/local; never send it to CloudEngine.
 */
object PatternPiiRedactor {
    // Order matters: more specific / longer alphanumeric IDs BEFORE shorter / numeric ones.

    // 1. GSTIN: 2 digits + 5 uppercase letters + 4 digits + 1 letter + 1 alnum + Z + 1 alnum
    private val GSTIN_REGEX = Regex("""\b\d{2}[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]\b""", RegexOption.IGNORE_CASE)

    // 2. IFSC: 4 uppercase letters + 0 + 6 alphanumeric
    private val IFSC_REGEX = Regex("""\b[A-Z]{4}0[A-Z0-9]{6}\b""", RegexOption.IGNORE_CASE)

    // 3. PAN: 5 letters + 4 digits + 1 letter
    private val PAN_REGEX = Regex("""\b[A-Z]{5}\d{4}[A-Z]\b""", RegexOption.IGNORE_CASE)

    // 4. Email: standard local@domain.tld
    private val EMAIL_REGEX = Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b""")

    // 5. UPI ID: handle@psp (no dot-TLD so emails matched above aren't touched)
    private val UPI_REGEX = Regex(
        """(?i)\b[a-z0-9._\-]{2,}@(upi|ybl|ibl|axl|oksbi|okhdfcbank|okicici|okaxis|paytm|apl|ikwik|pingpay|fbl|jupiteraxis|kotak|sbi|hdfcbank|icici|barodampay|freecharge|airtel|airtelpaymentsbank|postbank|idbi|indus|federal|cnrb|pnb|unionbank|mahb|cbin|indianbank|boi|aubank|yesbank|hsbc|citi|dbs|rbl|sc|axisb|axisbank|slice|cred|naviaxis|ptaxis|pthdfc|ptsbi|ptyes|fam)\b"""
    )

    // 6. Bank account number: explicit cue (A/C, acct, account) OR standalone 11–18 digit sequence
    private val ACCT_LABELED_REGEX = Regex(
        """(?i)\b(?:a/c|acct|account)(?:\s*(?:no\.?|number|#|:))?\s*([0-9Xx*\-]{6,20})\b"""
    )
    private val ACCT_STANDALONE_REGEX = Regex("""\b\d{11,18}\b""")

    // 7. Indian mobile number: optional +91/91/0 prefix + 10 digits starting with 6-9
    private val PHONE_REGEX = Regex("""(?<!\d)(?:\+91[\s\-]?|91[\s\-]?|0)?([6-9]\d{4}[\s\-]?\d{5})(?!\d)""")

    // 8. PIN code / OTP PIN: 6-digit Indian PIN after cue or 4-6 digit explicit PIN/OTP
    private val PIN_LABELED_REGEX = Regex(
        """(?i)\b(pin(?:\s*code)?|pincode|postal(?:\s*code)?|otp)\s*(?:is|:|-)?\s*(\d{4,6})\b"""
    )

    fun redact(text: String): RedactionResult {
        val placeholderMap = LinkedHashMap<String, String>()
        val counters = mutableMapOf<String, Int>()
        var result = text

        fun nextPlaceholder(kind: String, original: String): String {
            // Re-use identical placeholder if the exact same raw value already appeared
            for ((k, v) in placeholderMap) {
                if (k.startsWith("<${kind}_") && v == original) return k
            }
            val nextIdx = (counters[kind] ?: 0) + 1
            counters[kind] = nextIdx
            val token = "<${kind}_$nextIdx>"
            placeholderMap[token] = original
            return token
        }

        // 1. GSTIN
        result = GSTIN_REGEX.replace(result) { nextPlaceholder("GSTIN", it.value) }
        // 2. IFSC
        result = IFSC_REGEX.replace(result) { nextPlaceholder("IFSC", it.value) }
        // 3. PAN
        result = PAN_REGEX.replace(result) { nextPlaceholder("PAN", it.value) }
        // 4. Email (before UPI)
        result = EMAIL_REGEX.replace(result) { nextPlaceholder("EMAIL", it.value) }
        // 5. UPI ID
        result = UPI_REGEX.replace(result) { nextPlaceholder("UPI", it.value) }
        // 6. Bank account numbers (labeled first, keeping label prefix)
        result = ACCT_LABELED_REGEX.replace(result) { match ->
            val rawNum = match.groupValues[1]
            if (rawNum.any { it.isDigit() }) {
                match.value.replace(rawNum, nextPlaceholder("ACCT", rawNum))
            } else {
                match.value
            }
        }
        result = ACCT_STANDALONE_REGEX.replace(result) { nextPlaceholder("ACCT", it.value) }
        // 7. Phone numbers (Indian 10-digit mobile with optional +91/91/0)
        result = PHONE_REGEX.replace(result) { match ->
            nextPlaceholder("PHONE", match.value)
        }
        // 8. Labeled PIN / OTP codes
        result = PIN_LABELED_REGEX.replace(result) { match ->
            val code = match.groupValues[2]
            match.value.replace(code, nextPlaceholder("PIN", code))
        }

        return RedactionResult(
            redactedText = result,
            placeholderMap = placeholderMap
        )
    }

    /**
     * Checks whether [redactedText] still contains any unmasked structured PII token
     * matched by this redactor's patterns. Returns the list of leaked pattern categories.
     */
    fun findLeaks(redactedText: String): List<String> {
        val leaks = mutableListOf<String>()
        if (GSTIN_REGEX.containsMatchIn(redactedText)) leaks.add("GSTIN")
        if (IFSC_REGEX.containsMatchIn(redactedText)) leaks.add("IFSC")
        if (PAN_REGEX.containsMatchIn(redactedText)) leaks.add("PAN")
        if (EMAIL_REGEX.containsMatchIn(redactedText)) leaks.add("EMAIL")
        if (UPI_REGEX.containsMatchIn(redactedText)) leaks.add("UPI")
        if (ACCT_STANDALONE_REGEX.containsMatchIn(redactedText)) leaks.add("ACCT")
        if (PHONE_REGEX.containsMatchIn(redactedText)) leaks.add("PHONE")
        if (PIN_LABELED_REGEX.containsMatchIn(redactedText)) leaks.add("PIN")
        return leaks
    }
}
