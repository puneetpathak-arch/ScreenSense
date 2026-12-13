package com.screensense.platform

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Sha256VerifierTest {

    @Test
    fun verifyAcceptsMatchingHashAndRejectsCorruptedFile() {
        val temp = File.createTempFile("model-check", ".bin").apply {
            deleteOnExit()
            writeText("screensense-test-weights-v1")
        }
        val expected = Sha256Verifier.computeHex(temp)
        assertTrue(Sha256Verifier.verify(temp, expected))
        assertTrue(Sha256Verifier.verify(temp, expected.uppercase()))

        // Corrupt a single byte -> MUST be rejected
        temp.writeText("screensense-test-weights-v2")
        assertFalse(Sha256Verifier.verify(temp, expected))
    }
}
