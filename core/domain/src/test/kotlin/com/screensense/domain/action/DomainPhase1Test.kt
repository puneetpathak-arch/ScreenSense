package com.screensense.domain.action

import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainPhase1Test {

    @Test
    fun localUnmaskerRestoresPlaceholdersAfterValidation() {
        val raw = ParsedResult.Bill(
            biller = "<UPI_1>",
            amountInr = 1500.0,
            dueDateIso = "2026-12-20",
            referenceId = "<GSTIN_1>",
            tier = Tier.CLOUD,
            confidence = 0.92f,
            latencyMs = 120L
        )
        val unmasked = LocalUnmasker.unmask(
            raw,
            mapOf("<UPI_1>" to "landlord@okicici", "<GSTIN_1>" to "29ABCDE1234F1Z5")
        ) as ParsedResult.Bill

        assertEquals("landlord@okicici", unmasked.biller)
        assertEquals("29ABCDE1234F1Z5", unmasked.referenceId)
    }

    @Test
    fun safetyPolicyFlagsLowConfidenceAndBlocksUnknownPaymentRecipient() {
        val unknownSignal = RawSignal(
            id = "s1",
            sourcePackage = "com.whatsapp",
            senderLabel = "Unknown",
            text = "Pay Rs 5000 to scammer@ybl",
            messageTimestampMs = 1765890000000L,
            captureSource = CaptureSource.NOTIFICATION
        )
        val bill = ParsedResult.Bill(
            biller = "scammer@ybl",
            amountInr = 5000.0,
            dueDateIso = "2026-12-17",
            referenceId = "REF123",
            tier = Tier.CLOUD,
            confidence = 0.85f,
            latencyMs = 100L
        )
        val proposal = SafetyPolicy.buildProposal(
            signal = unknownSignal,
            sourceAppLabel = "WhatsApp",
            result = bill,
            knownContacts = setOf("Mom", "Rahul"),
            rawContainedPaymentRecipient = true
        )
        assertTrue(proposal.paymentRecipientBlocked)
        assertTrue(proposal.needsConfirmation)
        val safeBill = proposal.result as ParsedResult.Bill
        assertNull(safeBill.biller)
        assertNull(safeBill.referenceId)
        assertEquals("WhatsApp", proposal.sourceAppLabel)

        val lowConfEvent = ParsedResult.Event(
            title = "Maybe sync",
            startEpochMs = 1765890000000L,
            endEpochMs = 1765893600000L,
            location = null,
            tier = Tier.CLOUD,
            confidence = 0.65f,
            latencyMs = 90L
        )
        val lowConfProposal = SafetyPolicy.buildProposal(
            signal = unknownSignal.copy(senderLabel = "Rahul"),
            sourceAppLabel = "WhatsApp",
            result = lowConfEvent,
            knownContacts = setOf("Rahul")
        )
        assertTrue(lowConfProposal.needsConfirmation)
        assertFalse(lowConfProposal.paymentRecipientBlocked)
        assertNotNull(lowConfProposal.result)
    }
}
