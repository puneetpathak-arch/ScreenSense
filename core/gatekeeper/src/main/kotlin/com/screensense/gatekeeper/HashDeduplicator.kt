package com.screensense.gatekeeper

import java.security.MessageDigest

/**
 * Bounded LRU + TTL SHA-256 deduplicator for normalized message texts.
 * Pure Kotlin/JVM, zero Android dependencies.
 */
class HashDeduplicator(
    private val maxEntries: Int = 512,
    private val ttlMs: Long = 10 * 60 * 1000L, // 10 minutes
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val entries = object : LinkedHashMap<String, Long>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean {
            return size > maxEntries
        }
    }

    /**
     * Returns true if [normalizedText] was already seen within [ttlMs] (duplicate),
     * or false if new (and records it).
     */
    @Synchronized
    fun isDuplicate(normalizedText: String): Boolean {
        val now = clockMs()
        val hash = sha256(normalizedText)
        val existingTimestamp = entries[hash]
        if (existingTimestamp != null && (now - existingTimestamp) <= ttlMs) {
            return true
        }
        entries[hash] = now
        return false
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size

    companion object {
        fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
            val hex = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                hex.append(Character.forDigit((b.toInt() ushr 4) and 0xF, 16))
                hex.append(Character.forDigit(b.toInt() and 0xF, 16))
            }
            return hex.toString()
        }
    }
}
