package com.screensense.platform

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Computes and verifies SHA-256 checksums for downloaded model artifacts.
 * Pure Kotlin/JVM — unit-testable without an emulator.
 */
object Sha256Verifier {
    fun computeHex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verify(file: File, expectedSha256Hex: String): Boolean {
        if (!file.exists() || expectedSha256Hex.isBlank()) return false
        val actual = computeHex(file)
        return actual.equals(expectedSha256Hex.trim(), ignoreCase = true)
    }
}
