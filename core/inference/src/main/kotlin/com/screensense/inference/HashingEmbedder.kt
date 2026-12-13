package com.screensense.inference

import com.screensense.domain.vault.TextEmbedder
import com.screensense.gatekeeper.HinglishNormalizer
import kotlin.math.sqrt

/**
 * Lightweight, zero-footprint deterministic local embedder (128-dim L2-normalized
 * word + character trigram feature hashing over normalized English/Hinglish text).
 *
 * Implements [TextEmbedder] so a neural embedding runtime can be swapped in behind
 * the same interface without changing `L5`, `L6`, or `L1`.
 */
class HashingEmbedder(
    override val dimensions: Int = 128
) : TextEmbedder {

    override fun embed(text: String): FloatArray {
        val vec = FloatArray(dimensions)
        val normalized = HinglishNormalizer.normalize(text).lowercase()
        if (normalized.isBlank()) return vec

        val words = normalized.split(Regex("""[^a-z0-9\u0900-\u097f]+""")).filter { it.length >= 2 }
        for (word in words) {
            addFeature(vec, "w:$word", 2.0f)
            if (word.length >= 3) {
                for (i in 0..(word.length - 3)) {
                    addFeature(vec, "c:${word.substring(i, i + 3)}", 1.0f)
                }
            }
        }

        var normSq = 0.0f
        for (v in vec) normSq += v * v
        if (normSq > 0f) {
            val invNorm = 1.0f / sqrt(normSq)
            for (i in vec.indices) vec[i] *= invNorm
        }
        return vec
    }

    private fun addFeature(vec: FloatArray, token: String, weight: Float) {
        val h = token.hashCode()
        val idx = (h and 0x7FFFFFFF) % dimensions
        val sign = if ((h and 1) == 0) 1.0f else -1.0f
        vec[idx] += sign * weight
    }
}
