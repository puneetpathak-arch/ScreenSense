package com.screensense.domain.action

import com.screensense.domain.model.ParsedResult

/**
 * Restores redacted placeholders (`<PHONE_1>`, `<UPI_1>`, etc.) from the strictly local
 * `placeholderMap` ONLY AFTER L4 JSON schema validation succeeds.
 *
 * `placeholderMap` MUST NEVER leave the device.
 */
object LocalUnmasker {
    private val PLACEHOLDER_PATTERN = Regex("""<[A-Z]+_\d+>""")

    fun unmaskText(text: String, placeholderMap: Map<String, String>): String {
        if (placeholderMap.isEmpty() || !text.contains('<')) return text
        return PLACEHOLDER_PATTERN.replace(text) { match ->
            placeholderMap[match.value] ?: match.value
        }
    }

    fun unmask(result: ParsedResult, placeholderMap: Map<String, String>): ParsedResult {
        if (placeholderMap.isEmpty()) return result
        return when (result) {
            is ParsedResult.Event -> result.copy(
                title = unmaskText(result.title, placeholderMap),
                location = result.location?.let { unmaskText(it, placeholderMap) }
            )
            is ParsedResult.Bill -> result.copy(
                biller = result.biller?.let { unmaskText(it, placeholderMap) },
                referenceId = result.referenceId?.let { unmaskText(it, placeholderMap) }
            )
            is ParsedResult.Ticket -> result.copy(
                provider = result.provider?.let { unmaskText(it, placeholderMap) },
                pnr = result.pnr?.let { unmaskText(it, placeholderMap) },
                origin = result.origin?.let { unmaskText(it, placeholderMap) },
                destination = result.destination?.let { unmaskText(it, placeholderMap) }
            )
            is ParsedResult.Task -> result.copy(
                summary = unmaskText(result.summary, placeholderMap)
            )
            is ParsedResult.NeedsManualEdit -> result
        }
    }
}
