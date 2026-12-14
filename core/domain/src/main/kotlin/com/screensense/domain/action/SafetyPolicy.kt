package com.screensense.domain.action

import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier

data class TrustedUpiContact(
    val sourcePackage: String,
    val senderLabel: String,
    val displayName: String,
    val phoneNumber: String? = null,
    val vpa: String? = null
) {
    init {
        require(!vpa.isNullOrBlank() || !phoneNumber.isNullOrBlank()) {
            "TrustedUpiContact requires at least one of vpa or phoneNumber"
        }
    }
}

data class AttributedProposal(
    val sourcePackage: String,
    val sourceAppLabel: String,
    val senderLabel: String,
    val tier: Tier,
    val result: ParsedResult,
    val conflicts: List<CalendarConflict>,
    val needsConfirmation: Boolean,
    val paymentRecipientBlocked: Boolean = false,
    val scamWarningFlagged: Boolean = false
)

/**
 * Enforces ScreenSense safety & attribution invariants (RULES.md §4.5):
 * - Always preserves sourcePackage, app label, senderLabel, and processing Tier.
 * - Flags `needsConfirmation = true` whenever `confidence < CONFIRM_THRESHOLD` (0.70f).
 * - Validates UPI VPAs against strict regex and blocks payment recipients from unknown/blocked senders.
 * - Flags urgency/scam cues (`urgent`, `immediately`, `account blocked`, etc.).
 */
object SafetyPolicy {
    const val CONFIRM_THRESHOLD: Float = 0.70f
    const val DEFAULT_UPI_EXTRA_CONFIRM_INR: Double = 500.0

    val VPA_REGEX: Regex = Regex("^[a-zA-Z0-9._-]{2,256}@[a-zA-Z]{2,64}$")
    val INDIAN_MOBILE_REGEX: Regex = Regex("^[6-9][0-9]{9}$")

    private val UNKNOWN_SENDERS = setOf(
        "", "unknown", "unknown sender", "spam", "unverified"
    )

    private val URGENCY_SCAM_CUES = listOf(
        "urgent",
        "immediately",
        "account blocked",
        "account suspended",
        "kyc pending",
        "kyc expired",
        "verify now",
        "click here",
        "lottery"
    )

    fun isValidVpa(candidate: String?): Boolean {
        val trimmed = candidate?.trim() ?: return false
        return VPA_REGEX.matches(trimmed)
    }

    /**
     * Normalizes an Indian mobile number by stripping whitespace, hyphens, parentheses,
     * and leading `+91` / `91` / `0`, keeping only valid 10-digit numbers matching `^[6-9][0-9]{9}$`.
     */
    fun normalizeIndianPhone(raw: String?): String? {
        val cleaned = raw?.trim()?.replace(Regex("""[\s\-().]"""), "") ?: return null
        val digits = when {
            cleaned.startsWith("+91") -> cleaned.removePrefix("+91")
            cleaned.startsWith("91") && cleaned.length == 12 -> cleaned.removePrefix("91")
            cleaned.startsWith("0") && cleaned.length == 11 -> cleaned.removePrefix("0")
            else -> cleaned
        }
        return digits.takeIf { INDIAN_MOBILE_REGEX.matches(it) }
    }

    fun maskPhoneNumber(phone: String): String {
        val normalized = normalizeIndianPhone(phone) ?: phone.filter { it.isDigit() }
        return if (normalized.length >= 4) "******${normalized.takeLast(4)}" else "******"
    }

    fun isUnknownSender(senderLabel: String): Boolean =
        senderLabel.trim().lowercase() in UNKNOWN_SENDERS

    fun isKnownSender(senderLabel: String, knownContacts: Set<String>): Boolean {
        if (isUnknownSender(senderLabel)) return false
        val trimmed = senderLabel.trim()
        return knownContacts.any { it.equals(trimmed, ignoreCase = true) }
    }

    fun hasUrgencyOrScamCue(text: String): Boolean {
        val normalized = text.lowercase()
        return URGENCY_SCAM_CUES.any { cue -> normalized.contains(cue) }
    }

    fun buildProposal(
        signal: RawSignal,
        sourceAppLabel: String,
        result: ParsedResult,
        conflicts: List<CalendarConflict> = emptyList(),
        knownContacts: Set<String> = emptySet(),
        rawContainedPaymentRecipient: Boolean = false,
        pinnedUpiContact: TrustedUpiContact? = null,
        isSenderBlocked: Boolean = false
    ): AttributedProposal {
        val scamCue = hasUrgencyOrScamCue(signal.text)
        val hasExplicitPinnedMatch = pinnedUpiContact != null &&
            !isSenderBlocked &&
            !isUnknownSender(signal.senderLabel) &&
            pinnedUpiContact.sourcePackage == signal.sourcePackage &&
            pinnedUpiContact.senderLabel == signal.senderLabel &&
            (isValidVpa(pinnedUpiContact.vpa) || normalizeIndianPhone(pinnedUpiContact.phoneNumber) != null)

        val senderAllowedForExplicitVpa = !isSenderBlocked &&
            !isUnknownSender(signal.senderLabel) &&
            (knownContacts.isEmpty() || isKnownSender(signal.senderLabel, knownContacts))

        val requireKnownSenderCheck = result is ParsedResult.Bill && rawContainedPaymentRecipient
        val recipientBlocked = isSenderBlocked || (
            requireKnownSenderCheck &&
                !hasExplicitPinnedMatch &&
                !senderAllowedForExplicitVpa
            )

        val safeResult = if (recipientBlocked && result is ParsedResult.Bill) {
            result.copy(biller = null, referenceId = null)
        } else {
            result
        }

        val needsConfirm = safeResult.confidence < CONFIRM_THRESHOLD ||
            safeResult is ParsedResult.NeedsManualEdit ||
            recipientBlocked ||
            scamCue

        return AttributedProposal(
            sourcePackage = signal.sourcePackage,
            sourceAppLabel = sourceAppLabel.ifBlank { signal.sourcePackage },
            senderLabel = signal.senderLabel.ifBlank { "Unknown sender" },
            tier = safeResult.tier,
            result = safeResult,
            conflicts = conflicts,
            needsConfirmation = needsConfirm,
            paymentRecipientBlocked = recipientBlocked,
            scamWarningFlagged = scamCue
        )
    }
}
