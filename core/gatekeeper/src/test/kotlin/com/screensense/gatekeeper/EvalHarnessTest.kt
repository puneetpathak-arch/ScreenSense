package com.screensense.gatekeeper

import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.RawSignal
import com.screensense.domain.time.RelativeDateResolver
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@Serializable
data class EvalMessage(
    val id: String,
    val lang: String,
    val category: String,
    val shouldPass: Boolean,
    val text: String,
    val hasPii: List<String> = emptyList()
)

class EvalHarnessTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun findDatasetFile(): File {
        val candidates = listOf(
            File("eval/messages_v1.jsonl"),
            File("../../eval/messages_v1.jsonl"),
            File("../eval/messages_v1.jsonl")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate eval/messages_v1.jsonl from cwd=${File(".").absolutePath}")
    }

    @Test
    fun runPhase0EvalHarness() {
        val file = findDatasetFile()
        val messages = file.readLines()
            .filter { it.isNotBlank() }
            .map { json.decodeFromString<EvalMessage>(it) }

        assertTrue("Expected 100-200 eval messages, got ${messages.size}", messages.size in 100..200)

        val hinglishOrHiCount = messages.count { it.lang == "hinglish" || it.lang == "hi" }
        val hinglishPct = (hinglishOrHiCount * 100.0) / messages.size
        assertTrue("Expected >= 40%% Hinglish/Hindi, got %.1f%%".format(hinglishPct), hinglishPct >= 40.0)

        val pipeline = GatekeeperPipeline(HashDeduplicator(maxEntries = 512, ttlMs = 60_000L))
        val anchorMs = ZonedDateTime.of(
            LocalDate.of(2026, 12, 16), LocalTime.of(14, 30), ZoneId.of("Asia/Kolkata")
        ).toInstant().toEpochMilli()

        // Warmup JIT slightly for realistic steady-state L3 latency measurement
        repeat(20) {
            HinglishNormalizer.normalize("kal shaam 6 baje Rs. 500/- bhej dena")
            RegexGate.passes("kal shaam 6 baje INR 500 bhej dena")
            PatternPiiRedactor.redact("UPI amit@ybl phone 9876543210")
        }

        var truePositives = 0
        var totalPositives = 0
        var trueNegatives = 0
        var totalNegatives = 0
        var redactionLeakCount = 0
        val falseNegatives = mutableListOf<String>()
        val falsePositives = mutableListOf<String>()
        val leakDetails = mutableListOf<String>()
        val latenciesNs = mutableListOf<Long>()

        for (msg in messages) {
            val raw = RawSignal(
                id = msg.id,
                sourcePackage = "eval.fixture",
                senderLabel = "EvalSender",
                text = msg.text,
                messageTimestampMs = anchorMs,
                captureSource = CaptureSource.NOTIFICATION
            )

            val startNs = System.nanoTime()
            val gated = pipeline.process(raw)
            val elapsedNs = System.nanoTime() - startNs
            latenciesNs.add(elapsedNs)

            val passed = gated != null
            if (msg.shouldPass) {
                totalPositives++
                if (passed) {
                    truePositives++
                } else {
                    falseNegatives.add("${msg.id} [${msg.category}]: ${msg.text}")
                }
            } else {
                totalNegatives++
                if (!passed) {
                    trueNegatives++
                } else {
                    falsePositives.add("${msg.id}: ${msg.text}")
                }
            }

            if (gated != null && msg.hasPii.isNotEmpty()) {
                val leaks = PatternPiiRedactor.findLeaks(gated.redactedText)
                if (leaks.isNotEmpty()) {
                    redactionLeakCount += leaks.size
                    leakDetails.add("${msg.id} leaked $leaks in '${gated.redactedText}'")
                }
            }
        }

        val sortedMs = latenciesNs.map { it / 1_000_000.0 }.sorted()
        val medianMs = sortedMs[sortedMs.size / 2]
        val p95Ms = sortedMs[(sortedMs.size * 95) / 100]

        val gateFilterRate = (trueNegatives * 100.0) / totalNegatives
        val gateRecall = (truePositives * 100.0) / totalPositives

        // Relative date resolution accuracy fixture check
        val dateResolver = RelativeDateResolver()
        val dateFixtures = listOf(
            "aaj subah 9 baje" to Pair(LocalDate.of(2026, 12, 16), LocalTime.of(9, 0)),
            "today 5pm" to Pair(LocalDate.of(2026, 12, 16), LocalTime.of(17, 0)),
            "kal shaam 6 baje" to Pair(LocalDate.of(2026, 12, 17), LocalTime.of(18, 0)),
            "kl 11 bje" to Pair(LocalDate.of(2026, 12, 17), LocalTime.of(11, 0)),
            "tomorrow at 4:30 pm" to Pair(LocalDate.of(2026, 12, 17), LocalTime.of(16, 30)),
            "parso dopahar 2 baje" to Pair(LocalDate.of(2026, 12, 18), LocalTime.of(14, 0)),
            "day after tomorrow 10am" to Pair(LocalDate.of(2026, 12, 18), LocalTime.of(10, 0)),
            "prs raat 9 baje" to Pair(LocalDate.of(2026, 12, 18), LocalTime.of(21, 0)),
            "Friday 4:30 pm" to Pair(LocalDate.of(2026, 12, 18), LocalTime.of(16, 30)),
            "Monday morning" to Pair(LocalDate.of(2026, 12, 21), LocalTime.of(9, 0))
        )
        val dateCorrect = dateFixtures.count { (text, expected) ->
            val r = dateResolver.resolve(text, anchorMs)
            r != null && r.date == expected.first && r.time == expected.second
        }
        val dateAccuracy = (dateCorrect * 100.0) / dateFixtures.size

        println("=== PHASE 0 EVAL HARNESS REPORT ===")
        println("Dataset: ${file.path} (total=${messages.size}, actionable=$totalPositives, negatives=$totalNegatives, hinglish/hi=${"%.1f".format(hinglishPct)}%)")
        println("gate_filter_rate: ${"%.2f".format(gateFilterRate)}% ($trueNegatives/$totalNegatives)")
        println("gate_recall: ${"%.2f".format(gateRecall)}% ($truePositives/$totalPositives)")
        println("redaction_leak_count: $redactionLeakCount")
        println("date_resolution_accuracy: ${"%.2f".format(dateAccuracy)}% ($dateCorrect/${dateFixtures.size})")
        println("l3_latency_median_ms: ${"%.4f".format(medianMs)} ms")
        println("l3_latency_p95_ms: ${"%.4f".format(p95Ms)} ms")
        if (falseNegatives.isNotEmpty()) {
            println("FALSE NEGATIVES (${falseNegatives.size}):")
            falseNegatives.forEach { println("  - $it") }
        }
        if (falsePositives.isNotEmpty()) {
            println("FALSE POSITIVES (${falsePositives.size}):")
            falsePositives.forEach { println("  - $it") }
        }
        if (leakDetails.isNotEmpty()) {
            println("REDACTION LEAKS:")
            leakDetails.forEach { println("  - $it") }
        }
        println("===================================")

        assertEquals("Structured PII redaction leak detected: $leakDetails", 0, redactionLeakCount)
        assertEquals("Expected 100% date accuracy on Phase 0 fixtures", dateFixtures.size, dateCorrect)
        assertTrue("Expected median L3 latency < 5 ms, got $medianMs ms", medianMs < 5.0)
        assertTrue("Expected gate_recall >= 92%, got $gateRecall% (FNs: $falseNegatives)", gateRecall >= 92.0)
    }
}
