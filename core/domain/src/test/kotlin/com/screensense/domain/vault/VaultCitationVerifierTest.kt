package com.screensense.domain.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultCitationVerifierTest {

    private val sampleRetrieved = listOf(
        VaultCitation(
            sourceId = "sig-101",
            sourcePackage = "com.whatsapp",
            senderLabel = "Amit",
            title = "Design sync at 4 PM",
            snippet = "kal shaam 4 baje design sync",
            createdAtMs = 1765890000000L,
            score = 0.12
        ),
        VaultCitation(
            sourceId = "sig-202",
            sourcePackage = "android.sharesheet.pdf",
            senderLabel = "Shared PDF",
            title = "Electricity bill INR 1450",
            snippet = "BESCOM bill due 20 Dec",
            createdAtMs = 1765895000000L,
            score = 0.45
        )
    )

    @Test
    fun stripsFabricatedSourceIdsAndKeepsOnlyValidRetrievedCitations() {
        val verified = CitationQaVerifier.verifyAndGround(
            query = "When is design sync?",
            rawAnswerText = "Your design sync with Amit is at 4 PM [sig-101] [fake-999].",
            retrievedCitations = sampleRetrieved,
            latencyMs = 25L
        )
        assertTrue(verified.grounded)
        assertEquals(listOf("fake-999"), verified.rejectedFabricatedIds)
        assertEquals(listOf("sig-101"), verified.citations.map { it.sourceId })
        assertFalse(verified.answerText.contains("fake-999"))
        assertTrue(verified.answerText.contains("[sig-101]"))
    }

    @Test
    fun returnsUngroundedMessageWhenNoLocalRecordsMatch() {
        val verified = CitationQaVerifier.verifyAndGround(
            query = "passport number?",
            rawAnswerText = "Your passport is [fabricated-1].",
            retrievedCitations = emptyList(),
            latencyMs = 10L
        )
        assertFalse(verified.grounded)
        assertTrue(verified.citations.isEmpty())
    }
}
