package com.screensense.inference

import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.gatekeeper.GatekeeperPipeline
import com.screensense.gatekeeper.HashDeduplicator
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Properties

@Serializable
data class LiveEvalItem(
    val id: String,
    val lang: String,
    val category: String,
    val shouldPass: Boolean,
    val text: String
)

/**
 * Live Groq CloudEngine benchmark against `eval/messages_v1.jsonl`.
 * Guarded by `-DrunLiveCloudEval=true` so standard `./gradlew test` remains offline & deterministic.
 */
class LiveCloudBenchmarkTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun benchmarkActionableMessagesAgainstConfiguredCloudProvider() = runBlocking {
        assumeTrue(
            "Skipped unless -DrunLiveCloudEval=true",
            System.getProperty("runLiveCloudEval") == "true"
        )

        val rootDir = listOf(File("."), File(".."), File("../.."))
            .firstOrNull { File(it, "eval/messages_v1.jsonl").exists() }
            ?: error("Could not find repo root")

        val props = Properties().apply {
            val lp = File(rootDir, "local.properties")
            if (lp.exists()) lp.inputStream().use { load(it) }
        }
        val endpoint = props.getProperty("CLOUD_LLM_ENDPOINT").orEmpty()
        val apiKey = props.getProperty("CLOUD_LLM_API_KEY").orEmpty()
        assumeTrue("CLOUD_LLM_API_KEY missing in local.properties", apiKey.isNotBlank())

        val engine = GroqCloudEngine(
            endpointUrl = endpoint,
            apiKey = apiKey,
            model = GroqCloudEngine.DEFAULT_MODEL
        )
        val pipeline = GatekeeperPipeline(HashDeduplicator(maxEntries = 512, ttlMs = 60_000L))
        val anchorMs = ZonedDateTime.of(
            LocalDate.of(2026, 12, 16), LocalTime.of(14, 30), ZoneId.of("Asia/Kolkata")
        ).toInstant().toEpochMilli()

        val items = File(rootDir, "eval/messages_v1.jsonl").readLines()
            .filter { it.isNotBlank() }
            .map { json.decodeFromString<LiveEvalItem>(it) }
            .filter { it.shouldPass }

        var shown = 0
        var categoryMatched = 0
        var manualEdits = 0
        val latencies = mutableListOf<Long>()
        val mismatches = mutableListOf<String>()

        for (item in items) {
            val gated = pipeline.process(
                RawSignal(item.id, "eval.pkg", "EvalSender", item.text, anchorMs, CaptureSource.NOTIFICATION)
            ) ?: continue

            val res = engine.extract(gated)
            latencies.add(res.latencyMs)

            if (res is ParsedResult.NeedsManualEdit) {
                manualEdits++
                mismatches.add("${item.id} -> NeedsManualEdit(${res.reason})")
            } else {
                shown++
                val actualCat = when (res) {
                    is ParsedResult.Event -> "EVENT"
                    is ParsedResult.Bill -> "BILL"
                    is ParsedResult.Ticket -> "TICKET"
                    is ParsedResult.Task -> "TASK"
                    is ParsedResult.NeedsManualEdit -> "NONE"
                }
                if (actualCat == item.category) {
                    categoryMatched++
                } else {
                    mismatches.add("${item.id} expected=${item.category} got=$actualCat")
                }
            }
            // Pace gently to avoid burst 429s
            delay(250L)
        }

        val sortedLat = latencies.sorted()
        val p50 = sortedLat[sortedLat.size / 2]
        val p95 = sortedLat[(sortedLat.size * 95) / 100]
        val precision = if (shown > 0) (categoryMatched * 100.0) / shown else 0.0

        println("=== LIVE CLOUD BENCHMARK (Groq ${GroqCloudEngine.DEFAULT_MODEL}) ===")
        println("Actionable tested: ${items.size}, shown: $shown, matched: $categoryMatched, NeedsManualEdit: $manualEdits")
        println("extraction_precision: ${"%.2f".format(precision)}% ($categoryMatched/$shown)")
        println("latency_p50_ms: $p50 ms")
        println("latency_p95_ms: $p95 ms")
        if (mismatches.isNotEmpty()) {
            println("MISMATCHES/FALLBACKS (${mismatches.size}):")
            mismatches.take(15).forEach { println("  - $it") }
        }
        println("=============================================================")
    }
}
