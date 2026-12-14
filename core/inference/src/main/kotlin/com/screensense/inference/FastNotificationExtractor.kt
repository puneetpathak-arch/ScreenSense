package com.screensense.inference

import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.IntentHint
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier
import com.screensense.domain.time.RelativeDateResolver

/**
 * Deterministic sub-5 ms fast-path extractor for unambiguous `CaptureSource.NOTIFICATION`
 * messages (bills with amounts, tickets with PNRs, relative-date events, clear tasks).
 *
 * Skips loading the 585 MB on-device SLM (`12-17 s` on CPU) and avoids unnecessary Cloud
 * round-trips when local deterministic parsing succeeds cleanly (`0 B` sent).
 * Returns `null` for questions, long texts, or ambiguous phrasing so LLM inference handles them.
 */
object FastNotificationExtractor {
    private val relativeDateResolver = RelativeDateResolver()
    private val AMOUNT_REGEX = Regex("""(?i)\bINR\s+(\d+(?:\.\d+)?)\b""")
    private val PNR_REGEX = Regex("""(?i)\bpnr[\s:#-]*([A-Z0-9]{6,10})\b""")
    private val REF_REGEX = Regex("""(?i)\b(?:ref|reference|inv|invoice|bill)[\s:#-]*([A-Z0-9-]{3,20})\b""")

    fun tryExtract(signal: GatedSignal): ParsedResult? {
        if (signal.signal.captureSource != CaptureSource.NOTIFICATION) return null
        val text = signal.normalizedText.trim()
        if (text.isEmpty() || text.length > 220 || text.endsWith("?")) return null

        val startNs = System.nanoTime()
        return when (signal.intentHint) {
            IntentHint.BILL -> {
                val amt = AMOUNT_REGEX.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                    ?.takeIf { it > 0.0 }
                    ?: return null
                val upiPlaceholder = signal.placeholderMap.keys.firstOrNull { it.startsWith("<UPI_") }
                val gstinPlaceholder = signal.placeholderMap.keys.firstOrNull { it.startsWith("<GSTIN_") }
                val ref = gstinPlaceholder ?: REF_REGEX.find(text)?.groupValues?.getOrNull(1)
                ParsedResult.Bill(
                    biller = upiPlaceholder ?: signal.signal.senderLabel,
                    amountInr = amt,
                    dueDateIso = null,
                    referenceId = ref,
                    tier = Tier.ON_DEVICE,
                    confidence = 0.86f,
                    latencyMs = elapsedMs(startNs)
                )
            }
            IntentHint.TICKET -> {
                val pnr = PNR_REGEX.find(text)?.groupValues?.getOrNull(1) ?: return null
                val dep = relativeDateResolver.resolve(text, signal.signal.messageTimestampMs)?.epochMs
                ParsedResult.Ticket(
                    provider = if (text.contains("irctc", ignoreCase = true)) "IRCTC" else "Ticket",
                    pnr = pnr,
                    departureEpochMs = dep,
                    origin = null,
                    destination = null,
                    tier = Tier.ON_DEVICE,
                    confidence = 0.90f,
                    latencyMs = elapsedMs(startNs)
                )
            }
            IntentHint.EVENT -> {
                val resolved = relativeDateResolver.resolve(text, signal.signal.messageTimestampMs)
                    ?: return null
                val cleanTitle = cleanEventTitle(text)
                ParsedResult.Event(
                    title = cleanTitle.ifBlank { text.take(48) },
                    startEpochMs = resolved.epochMs,
                    endEpochMs = resolved.epochMs + 3_600_000L,
                    location = null,
                    tier = Tier.ON_DEVICE,
                    confidence = 0.84f,
                    latencyMs = elapsedMs(startNs)
                )
            }
            IntentHint.TASK -> {
                val dueMs = relativeDateResolver.resolve(text, signal.signal.messageTimestampMs)?.epochMs
                ParsedResult.Task(
                    summary = text.take(80),
                    dueEpochMs = dueMs,
                    tier = Tier.ON_DEVICE,
                    confidence = 0.78f,
                    latencyMs = elapsedMs(startNs)
                )
            }
            else -> null
        }
    }

    private fun cleanEventTitle(text: String): String {
        return text
            .replace(
                Regex("""(?i)\b(today|tomorrow|aaj|kal|parso|subah|dopahar|shaam|raat)\b"""),
                " "
            )
            .replace(Regex("""(?i)\b\d{1,2}(?::\d{2})?\s*(?:am|pm|baje)\b"""), " ")
            .replace(Regex("""(?i)\b(at|on|ko|pe)\b"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            .take(48)
    }

    private fun elapsedMs(startNs: Long): Long = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
}
