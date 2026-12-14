package com.screensense.gatekeeper

import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.IntentHint
import com.screensense.domain.model.RawSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatekeeperUnitTest {

    @Test
    fun hinglishNormalizerConvertsCurrencyAndShorthand() {
        assertEquals(
            "kal shaam 6 baje 1200 bhejna",
            HinglishNormalizer.normalize("kl sham 6 bje 1.2k bhejna")
        )
        assertEquals(
            "bill INR 500 due aaj",
            HinglishNormalizer.normalize("bill Rs. 500/- due aj")
        )
        assertEquals(
            "Rent INR 15000",
            HinglishNormalizer.normalize("Rent ₹15,000")
        )
    }

    @Test
    fun deduplicatorRespectsTtlAndLruCapacity() {
        var now = 1_000_000L
        val dedup = HashDeduplicator(maxEntries = 2, ttlMs = 10_000L, clockMs = { now })

        assertFalse(dedup.isDuplicate("meeting tomorrow 5pm"))
        assertTrue(dedup.isDuplicate("meeting tomorrow 5pm"))

        // Advance past TTL -> no longer duplicate
        now += 15_000L
        assertFalse(dedup.isDuplicate("meeting tomorrow 5pm"))

        // LRU eviction check
        assertFalse(dedup.isDuplicate("msg 2"))
        assertFalse(dedup.isDuplicate("msg 3"))
        assertEquals(2, dedup.size())
    }

    @Test
    fun piiRedactorMasksAllStructuredTokensAndKeepsReverseMap() {
        val sample = "GSTIN 29ABCDE1234F1Z5 PAN ABCDE1234F IFSC HDFC0001234 " +
            "Email rohan.verma@example.com UPI amit99@ybl " +
            "A/C 123456789012 Phone +91 98765 43210 PIN 560001"
        val res = PatternPiiRedactor.redact(sample)

        assertTrue(res.redactedText.contains("<GSTIN_1>"))
        assertTrue(res.redactedText.contains("<PAN_1>"))
        assertTrue(res.redactedText.contains("<IFSC_1>"))
        assertTrue(res.redactedText.contains("<EMAIL_1>"))
        assertTrue(res.redactedText.contains("<UPI_1>"))
        assertTrue(res.redactedText.contains("<ACCT_1>"))
        assertTrue(res.redactedText.contains("<PHONE_1>"))
        assertTrue(res.redactedText.contains("<PIN_1>"))
        assertTrue("Expected 0 leaks, got ${PatternPiiRedactor.findLeaks(res.redactedText)}",
            PatternPiiRedactor.findLeaks(res.redactedText).isEmpty())

        assertEquals("29ABCDE1234F1Z5", res.placeholderMap["<GSTIN_1>"])
        assertEquals("amit99@ybl", res.placeholderMap["<UPI_1>"])
    }

    @Test
    fun pipelineClassifiesAndDeduplicates() {
        val pipeline = GatekeeperPipeline(HashDeduplicator(clockMs = { 1000L }))
        val signal = RawSignal(
            id = "s1",
            sourcePackage = "com.whatsapp",
            senderLabel = "Amit",
            text = "IRCTC PNR 4521897630 confirmed tomorrow 5pm",
            messageTimestampMs = 1765890000000L,
            captureSource = CaptureSource.NOTIFICATION
        )

        val first = pipeline.process(signal)
        assertNotNull(first)
        assertEquals(IntentHint.TICKET, first!!.intentHint)

        // Exact duplicate dropped
        assertNull(pipeline.process(signal))
    }

    @Test
    fun normalizesPostAmountRupeeTokensAndClassifiesAsBill() {
        val pipeline = GatekeeperPipeline(HashDeduplicator(clockMs = { 1000L }))
        val rupeeSignal = RawSignal(
            id = "r1",
            sourcePackage = "com.whatsapp",
            senderLabel = "Kushkaran",
            text = "send me 1 rupee",
            messageTimestampMs = 1765890000000L,
            captureSource = CaptureSource.NOTIFICATION
        )
        val gated1 = pipeline.process(rupeeSignal)
        assertNotNull(gated1)
        assertEquals("send me INR 1", gated1!!.normalizedText)
        assertEquals(IntentHint.BILL, gated1.intentHint)

        val rsSignal = rupeeSignal.copy(id = "r2", text = "Please send 10 rs.")
        val gated2 = pipeline.process(rsSignal)
        assertNotNull(gated2)
        assertEquals("Please send INR 10", gated2!!.normalizedText)
        assertEquals(IntentHint.BILL, gated2.intentHint)
    }

    @Test
    fun dropsCasualEnglishAndHinglishConversations() {
        val pipeline = GatekeeperPipeline(HashDeduplicator(clockMs = { 1000L }))
        val casualMessages = listOf(
            "I am coming home",
            "I am busy today",
            "kal wali reel dekhi kya",
            "send me that photo",
            "call me when free",
            "good morning bro",
            "check this meme out",
            "how was lunch?",
            "had dinner with friends",
            "where did you order from?",
            "ghar pahunch ke message karta hu"
        )
        for ((idx, msg) in casualMessages.withIndex()) {
            val res = pipeline.process(
                RawSignal(
                    id = "casual-$idx",
                    sourcePackage = "com.whatsapp",
                    senderLabel = "Friend",
                    text = msg,
                    messageTimestampMs = 1765890000000L,
                    captureSource = CaptureSource.NOTIFICATION
                )
            )
            assertNull("Expected casual chatter to be dropped: '$msg'", res)
        }
    }
}
