package com.screensense.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class Tier { ON_DEVICE, CLOUD }

@Serializable
enum class CaptureSource { NOTIFICATION, SHARE_PDF, SHARE_IMAGE, SHARE_TEXT, VOICE }

@Serializable
enum class IntentHint { EVENT, BILL, TICKET, TASK, QUESTION, OTHER }

@Serializable
data class RawSignal(
    val id: String,
    val sourcePackage: String,
    val senderLabel: String,          // Attribution only; never an identity/auth key
    val text: String,
    val messageTimestampMs: Long,     // Anchor for relative time parsing ("kal", "Thu")
    val captureSource: CaptureSource
)

@Serializable
data class GatedSignal(
    val signal: RawSignal,
    val normalizedText: String,
    val redactedText: String,         // Only field permitted to leave device
    val placeholderMap: Map<String, String>, // Kept strictly in-memory / local
    val intentHint: IntentHint
)

@Serializable
sealed interface ParsedResult {
    val tier: Tier
    val confidence: Float             // 0.0f..1.0f
    val latencyMs: Long

    @Serializable
    data class Event(
        val title: String,
        val startEpochMs: Long,
        val endEpochMs: Long,
        val location: String?,
        override val tier: Tier,
        override val confidence: Float,
        override val latencyMs: Long
    ) : ParsedResult

    @Serializable
    data class Bill(
        val biller: String?,
        val amountInr: Double?,
        val dueDateIso: String?,      // YYYY-MM-DD
        val referenceId: String?,     // e.g., invoice/consumer ID
        override val tier: Tier,
        override val confidence: Float,
        override val latencyMs: Long
    ) : ParsedResult

    @Serializable
    data class Ticket(
        val provider: String?,        // e.g., IRCTC, Indigo
        val pnr: String?,
        val departureEpochMs: Long?,
        val origin: String?,
        val destination: String?,
        override val tier: Tier,
        override val confidence: Float,
        override val latencyMs: Long
    ) : ParsedResult

    @Serializable
    data class Task(
        val summary: String,
        val dueEpochMs: Long?,
        override val tier: Tier,
        override val confidence: Float,
        override val latencyMs: Long
    ) : ParsedResult

    @Serializable
    data class NeedsManualEdit(
        val reason: String,
        override val tier: Tier,
        override val confidence: Float = 0f,
        override val latencyMs: Long
    ) : ParsedResult
}

interface ExtractionEngine {
    val tier: Tier
    suspend fun extract(signal: GatedSignal): ParsedResult
    suspend fun release()
}
