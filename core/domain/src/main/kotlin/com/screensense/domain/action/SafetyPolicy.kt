package com.screensense.domain.action

import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier

data class AttributedProposal(
    val sourcePackage: String,
    val sourceAppLabel: String,
    val senderLabel: String,
    val tier: Tier,
    val result: ParsedResult,
    val conflicts: List<CalendarConflict>,
    val needsConfirmation: Boolean,
    val paymentRecipientBlocked: Boolean = false
)

/**
 * Enforces ScreenSense safety & attribution invariants (RULES.md §4.5):
 * - Always preserves sourcePackage, app label, senderLabel, and processing Tier.
 * - Flags `needsConfirmation = true` whenever `confidence < CONFIRM_THRESHOLD` (0.70f).
 * - Blocks auto-populated payment recipients from unknown senders.
 */
object SafetyPolicy {
    const val CONFIRM_THRESHOLD: Float = 0.70f

    private val UNKNOWN_SENDERS = setOf(
        "", "unknown", "unknown sender", "spam", "unverified"
    )

    fun isKnownSender(senderLabel: String, knownContacts: Set<String>): Boolean {
        val trimmed = senderLabel.trim()
        if (trimmed.lowercase() in UNKNOWN_SENDERS) return false
        return knownContacts.any { it.equals(trimmed, ignoreCase = true) }
    }

    fun buildProposal(
        signal: RawSignal,
        sourceAppLabel: String,
        result: ParsedResult,
        conflicts: List<CalendarConflict> = emptyList(),
        knownContacts: Set<String> = emptySet(),
        rawContainedPaymentRecipient: Boolean = false
    ): AttributedProposal {
        val requireKnownSenderCheck = result is ParsedResult.Bill && rawContainedPaymentRecipient
        val recipientBlocked = requireKnownSenderCheck && !isKnownSender(signal.senderLabel, knownContacts)

        val safeResult = if (recipientBlocked && result is ParsedResult.Bill) {
            result.copy(biller = null, referenceId = null)
        } else {
            result
        }

        val needsConfirm = safeResult.confidence < CONFIRM_THRESHOLD ||
            safeResult is ParsedResult.NeedsManualEdit ||
            recipientBlocked

        return AttributedProposal(
            sourcePackage = signal.sourcePackage,
            sourceAppLabel = sourceAppLabel.ifBlank { signal.sourcePackage },
            senderLabel = signal.senderLabel.ifBlank { "Unknown sender" },
            tier = safeResult.tier,
            result = safeResult,
            conflicts = conflicts,
            needsConfirmation = needsConfirm,
            paymentRecipientBlocked = recipientBlocked
        )
    }
}
