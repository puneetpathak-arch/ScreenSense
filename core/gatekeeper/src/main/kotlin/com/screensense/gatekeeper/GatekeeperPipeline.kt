package com.screensense.gatekeeper

import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.RawSignal

/**
 * Orchestrates the pure-Kotlin L3 pipeline:
 * Normalize -> Dedup LRU -> RegexGate -> IntentPreClassifier -> PatternPiiRedactor.
 *
 * Returns null if the signal is empty, a recent duplicate, or dropped by the gate.
 */
class GatekeeperPipeline(
    private val deduplicator: HashDeduplicator = HashDeduplicator()
) {
    fun process(rawSignal: RawSignal): GatedSignal? {
        val normalized = HinglishNormalizer.normalize(rawSignal.text)
        if (normalized.isEmpty()) return null
        if (deduplicator.isDuplicate(normalized)) return null
        if (!RegexGate.passes(normalized)) return null

        val intentHint = IntentPreClassifier.classify(normalized)
        val redaction = PatternPiiRedactor.redact(normalized)

        return GatedSignal(
            signal = rawSignal,
            normalizedText = normalized,
            redactedText = redaction.redactedText,
            placeholderMap = redaction.placeholderMap,
            intentHint = intentHint
        )
    }
}
