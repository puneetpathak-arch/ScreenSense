package com.screensense.inference

import com.screensense.domain.model.IntentHint
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Outbound cloud payload.
 * RULES.md §4.2: ONLY `redactedText` is permitted to leave the device.
 * Never include `rawText`, full chat threads, PDFs, or `placeholderMap`.
 */
@Serializable
data class CloudExtractionRequest(
    val redactedText: String,
    val intentHint: IntentHint,
    val messageTimestampMs: Long,
    val timezone: String = "Asia/Kolkata"
)

/**
 * Strict wire response schema returned by the privacy-minimized cloud extraction endpoint.
 * Prefers ISO-8601 strings (`startIso`, `endIso`, `departureIso`, `dueIso`) converted
 * deterministically in Kotlin so the LLM never has to do 13-digit epoch millisecond math.
 * Retains `*EpochMs` fields for backward compatibility with direct contract callers.
 */
@Serializable
data class CloudExtractionResponse(
    val type: String,               // EVENT | BILL | TICKET | TASK | NEEDS_MANUAL_EDIT
    val confidence: Float,
    val title: String? = null,
    val startIso: String? = null,
    val endIso: String? = null,
    val startEpochMs: Long? = null,
    val endEpochMs: Long? = null,
    val location: String? = null,
    val biller: String? = null,
    val amountInr: Double? = null,
    val dueDateIso: String? = null,
    val referenceId: String? = null,
    val provider: String? = null,
    val pnr: String? = null,
    val departureIso: String? = null,
    val departureEpochMs: Long? = null,
    val origin: String? = null,
    val destination: String? = null,
    val summary: String? = null,
    val dueIso: String? = null,
    val dueEpochMs: Long? = null,
    val reason: String? = null
)

object CloudSchemaValidator {
    val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

    val strictJson: Json = Json {
        ignoreUnknownKeys = false
        isLenient = false
        explicitNulls = false
    }

    /**
     * Deterministically converts an ISO-8601 string into epoch milliseconds in `Asia/Kolkata`.
     * Accepts: `2026-12-14T16:00`, `2026-12-14T16:00:00`, `2026-12-14T16:00+05:30`,
     * `2026-12-14T10:30:00Z`, or `2026-12-14` (defaults to 09:00 IST).
     */
    fun parseIsoToEpochMs(raw: String?): Long? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            when {
                value.endsWith("Z", ignoreCase = true) ->
                    Instant.parse(value).toEpochMilli()
                value.contains('T') && (value.contains('+') || value.lastIndexOf('-') > 10) ->
                    OffsetDateTime.parse(value).toInstant().toEpochMilli()
                value.contains('T') ->
                    LocalDateTime.parse(value).atZone(IST_ZONE).toInstant().toEpochMilli()
                else ->
                    ZonedDateTime.of(LocalDate.parse(value), java.time.LocalTime.of(9, 0), IST_ZONE)
                        .toInstant().toEpochMilli()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parseAndValidate(rawJson: String, latencyMs: Long): ParsedResult {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return ParsedResult.NeedsManualEdit(
                reason = "Empty response from cloud extractor",
                tier = Tier.CLOUD,
                latencyMs = latencyMs
            )
        }

        val parsed = try {
            strictJson.decodeFromString<CloudExtractionResponse>(trimmed)
        } catch (e: Exception) {
            return ParsedResult.NeedsManualEdit(
                reason = "Schema validation failed: ${e.message ?: "invalid JSON"}",
                tier = Tier.CLOUD,
                latencyMs = latencyMs
            )
        }

        if (parsed.confidence.isNaN() || parsed.confidence !in 0.0f..1.0f) {
            return ParsedResult.NeedsManualEdit(
                reason = "Invalid confidence value: ${parsed.confidence}",
                tier = Tier.CLOUD,
                latencyMs = latencyMs
            )
        }

        return when (parsed.type.uppercase()) {
            "EVENT" -> {
                val title = parsed.title?.takeIf { it.isNotBlank() }
                val start = parseIsoToEpochMs(parsed.startIso) ?: parsed.startEpochMs
                val end = (parseIsoToEpochMs(parsed.endIso) ?: parsed.endEpochMs)
                    ?: start?.let { it + 3_600_000L }
                if (title == null || start == null || end == null || end < start) {
                    ParsedResult.NeedsManualEdit(
                        reason = "EVENT missing required title/startIso/valid endIso",
                        tier = Tier.CLOUD,
                        latencyMs = latencyMs
                    )
                } else {
                    ParsedResult.Event(
                        title = title,
                        startEpochMs = start,
                        endEpochMs = end,
                        location = parsed.location,
                        tier = Tier.CLOUD,
                        confidence = parsed.confidence,
                        latencyMs = latencyMs
                    )
                }
            }
            "BILL" -> ParsedResult.Bill(
                biller = parsed.biller,
                amountInr = parsed.amountInr,
                dueDateIso = parsed.dueDateIso,
                referenceId = parsed.referenceId,
                tier = Tier.CLOUD,
                confidence = parsed.confidence,
                latencyMs = latencyMs
            )
            "TICKET" -> ParsedResult.Ticket(
                provider = parsed.provider,
                pnr = parsed.pnr,
                departureEpochMs = parseIsoToEpochMs(parsed.departureIso) ?: parsed.departureEpochMs,
                origin = parsed.origin,
                destination = parsed.destination,
                tier = Tier.CLOUD,
                confidence = parsed.confidence,
                latencyMs = latencyMs
            )
            "TASK" -> {
                val summary = parsed.summary?.takeIf { it.isNotBlank() }
                if (summary == null) {
                    ParsedResult.NeedsManualEdit(
                        reason = "TASK missing required summary",
                        tier = Tier.CLOUD,
                        latencyMs = latencyMs
                    )
                } else {
                    ParsedResult.Task(
                        summary = summary,
                        dueEpochMs = parseIsoToEpochMs(parsed.dueIso) ?: parsed.dueEpochMs,
                        tier = Tier.CLOUD,
                        confidence = parsed.confidence,
                        latencyMs = latencyMs
                    )
                }
            }
            "NEEDS_MANUAL_EDIT" -> ParsedResult.NeedsManualEdit(
                reason = parsed.reason ?: "Cloud extractor requested manual edit",
                tier = Tier.CLOUD,
                confidence = parsed.confidence,
                latencyMs = latencyMs
            )
            else -> ParsedResult.NeedsManualEdit(
                reason = "Unsupported result type: ${parsed.type}",
                tier = Tier.CLOUD,
                latencyMs = latencyMs
            )
        }
    }
}
