package com.screensense.inference

import com.screensense.domain.model.ExtractionEngine
import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.IntentHint
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier
import com.screensense.domain.time.RelativeDateResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.File

enum class LocalBackendType {
    GPU_OR_NPU,
    CPU_XNNPACK
}

/**
 * Swappable runtime contract implemented by `LiteRtLmBackend` (primary, `google-ai-edge/LiteRT-LM`)
 * or an optional `llama.cpp` Android wrapper behind the same `ExtractionEngine` interface.
 */
interface LocalRuntimeBackend {
    suspend fun load(
        modelFile: File,
        preferredBackend: LocalBackendType,
        maxNumTokens: Int
    )

    suspend fun generateJson(systemPrompt: String, userPrompt: String): String

    suspend fun close()
}

/**
 * On-device `LocalEngine` (ARCHITECTURE.md §4 L4).
 *
 * - Runs exclusively on a single-threaded dedicated dispatcher (`limitedParallelism(1)`).
 * - Tries `GPU_OR_NPU` first, then falls back cleanly to `CPU_XNNPACK`.
 * - Caps `maxNumTokens` (default `2048`, clamped to `1024..2048`) to bound KV-cache RAM.
 * - Uses schema-narrowed prompts (`buildLocalPrompts`) + deterministic Kotlin rescue
 *   for relative dates, amounts, and 10-digit PNRs when a compact SLM drops fields.
 * - Cancellation-safe and OOM-safe `release()`.
 */
class LocalEngine(
    private val modelFileProvider: () -> File?,
    private val backend: LocalRuntimeBackend,
    maxNumTokens: Int = DEFAULT_MAX_NUM_TOKENS
) : ExtractionEngine {

    override val tier: Tier = Tier.ON_DEVICE

    val maxNumTokens: Int = maxNumTokens.coerceIn(1024, 2048)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val singleThreadDispatcher = Dispatchers.Default.limitedParallelism(1)

    private val relativeDateResolver = RelativeDateResolver()

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    var activeBackendType: LocalBackendType? = null
        private set

    @Volatile
    var lastColdLoadMs: Long = 0L
        private set

    @Volatile
    private var gpuSupported: Boolean = true

    fun isLoaded(): Boolean = loaded

    override suspend fun extract(signal: GatedSignal): ParsedResult = withContext(singleThreadDispatcher) {
        val startNs = System.nanoTime()
        val text = signal.normalizedText.trim()
        if (text.isEmpty()) {
            return@withContext ParsedResult.NeedsManualEdit(
                reason = "Empty input text",
                tier = Tier.ON_DEVICE,
                latencyMs = elapsedMs(startNs)
            )
        }

        val modelFile = modelFileProvider()
        if (modelFile == null || !modelFile.exists()) {
            return@withContext ParsedResult.NeedsManualEdit(
                reason = "LOCAL_ENGINE_FAILURE: Model file not downloaded",
                tier = Tier.ON_DEVICE,
                latencyMs = elapsedMs(startNs)
            )
        }

        if (!loaded) {
            val loadStartNs = System.nanoTime()
            val loadedOk = tryLoadWithFallback(modelFile)
            lastColdLoadMs = elapsedMs(loadStartNs)
            if (!loadedOk) {
                releaseInternal()
                return@withContext ParsedResult.NeedsManualEdit(
                    reason = "LOCAL_ENGINE_FAILURE: Failed to load on-device model (GPU/NPU and CPU fallback failed)",
                    tier = Tier.ON_DEVICE,
                    latencyMs = elapsedMs(startNs)
                )
            }
        }

        return@withContext try {
            val (sysPrompt, usrPrompt) = ExtractionPromptBuilder.buildLocalPrompts(signal)
            val rawOutput = backend.generateJson(
                systemPrompt = sysPrompt,
                userPrompt = usrPrompt
            )
            val latencyMs = elapsedMs(startNs)
            val parsed = CloudSchemaValidator.parseAndValidate(rawOutput, latencyMs)
            val rescued = rescueDeterministicFields(withOnDeviceTier(parsed), signal, latencyMs)
            rescued
        } catch (ce: CancellationException) {
            throw ce
        } catch (oom: OutOfMemoryError) {
            releaseInternal()
            ParsedResult.NeedsManualEdit(
                reason = "LOCAL_ENGINE_FAILURE: Out of memory (${oom.message ?: "OOM"})",
                tier = Tier.ON_DEVICE,
                latencyMs = elapsedMs(startNs)
            )
        } catch (e: Exception) {
            releaseInternal()
            ParsedResult.NeedsManualEdit(
                reason = "LOCAL_ENGINE_FAILURE: ${e.message ?: e::class.simpleName}",
                tier = Tier.ON_DEVICE,
                latencyMs = elapsedMs(startNs)
            )
        }
    }

    override suspend fun release() = withContext(singleThreadDispatcher) {
        releaseInternal()
    }

    /**
     * Backstops small on-device models with deterministic Kotlin extraction when the SLM
     * misses an obvious PNR/amount or fails JSON formatting on a clear relative-date event.
     */
    private fun rescueDeterministicFields(
        result: ParsedResult,
        signal: GatedSignal,
        latencyMs: Long
    ): ParsedResult {
        val text = signal.normalizedText
        return when (result) {
            is ParsedResult.Bill -> {
                val amount = result.amountInr ?: extractInrAmount(text)
                result.copy(amountInr = amount)
            }
            is ParsedResult.Ticket -> {
                val pnr = result.pnr ?: PNR_REGEX.find(text)?.groupValues?.getOrNull(1)
                val dep = result.departureEpochMs
                    ?: relativeDateResolver.resolve(text, signal.signal.messageTimestampMs)?.epochMs
                result.copy(pnr = pnr, departureEpochMs = dep)
            }
            is ParsedResult.NeedsManualEdit -> {
                // Only rescue if SLM failed JSON parsing (NOT on explicit unactionable rejection)
                if (result.reason.startsWith("Schema validation failed") ||
                    result.reason.startsWith("EVENT missing")
                ) {
                    deterministicFallback(signal, latencyMs)
                        ?: result.copy(
                            reason = "On-device model could not auto-extract fields — tap Try Cloud or review manually"
                        )
                } else {
                    result
                }
            }
            else -> result
        }
    }

    private fun deterministicFallback(signal: GatedSignal, latencyMs: Long): ParsedResult? {
        val text = signal.normalizedText.trim()
        if (text.isEmpty()) return null
        return when (signal.intentHint) {
            IntentHint.TICKET -> {
                val pnr = PNR_REGEX.find(text)?.groupValues?.getOrNull(1) ?: return null
                val dep = relativeDateResolver.resolve(text, signal.signal.messageTimestampMs)?.epochMs
                ParsedResult.Ticket(
                    provider = if (text.contains("irctc", ignoreCase = true)) "IRCTC" else "Ticket",
                    pnr = pnr,
                    departureEpochMs = dep,
                    origin = null,
                    destination = null,
                    tier = Tier.ON_DEVICE,
                    confidence = 0.65f,
                    latencyMs = latencyMs
                )
            }
            IntentHint.BILL -> {
                val amt = extractInrAmount(text) ?: return null
                ParsedResult.Bill(
                    biller = signal.signal.senderLabel,
                    amountInr = amt,
                    dueDateIso = null,
                    referenceId = null,
                    tier = Tier.ON_DEVICE,
                    confidence = 0.62f,
                    latencyMs = latencyMs
                )
            }
            IntentHint.EVENT -> {
                val resolved = relativeDateResolver.resolve(text, signal.signal.messageTimestampMs)
                if (resolved != null) {
                    ParsedResult.Event(
                        title = text.take(48),
                        startEpochMs = resolved.epochMs,
                        endEpochMs = resolved.epochMs + 3_600_000L,
                        location = null,
                        tier = Tier.ON_DEVICE,
                        confidence = 0.64f,
                        latencyMs = latencyMs
                    )
                } else {
                    ParsedResult.Task(
                        summary = text.take(80),
                        dueEpochMs = null,
                        tier = Tier.ON_DEVICE,
                        confidence = 0.58f,
                        latencyMs = latencyMs
                    )
                }
            }
            IntentHint.TASK -> {
                val dueMs = relativeDateResolver.resolve(text, signal.signal.messageTimestampMs)?.epochMs
                ParsedResult.Task(
                    summary = text.take(80),
                    dueEpochMs = dueMs,
                    tier = Tier.ON_DEVICE,
                    confidence = 0.62f,
                    latencyMs = latencyMs
                )
            }
            else -> null
        }
    }

    private fun extractInrAmount(text: String): Double? {
        return AMOUNT_REGEX.find(text)?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()
    }

    private suspend fun tryLoadWithFallback(modelFile: File): Boolean {
        if (gpuSupported) {
            try {
                backend.load(modelFile, LocalBackendType.GPU_OR_NPU, maxNumTokens)
                activeBackendType = LocalBackendType.GPU_OR_NPU
                loaded = true
                return true
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                gpuSupported = false
            }
        }
        return try {
            backend.load(modelFile, LocalBackendType.CPU_XNNPACK, maxNumTokens)
            activeBackendType = LocalBackendType.CPU_XNNPACK
            loaded = true
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun releaseInternal() {
        loaded = false
        activeBackendType = null
        try {
            backend.close()
        } catch (_: Throwable) {
            // Never throw during cleanup / memory pressure
        }
    }

    private fun withOnDeviceTier(result: ParsedResult): ParsedResult = when (result) {
        is ParsedResult.Event -> result.copy(tier = Tier.ON_DEVICE)
        is ParsedResult.Bill -> result.copy(tier = Tier.ON_DEVICE)
        is ParsedResult.Ticket -> result.copy(tier = Tier.ON_DEVICE)
        is ParsedResult.Task -> result.copy(tier = Tier.ON_DEVICE)
        is ParsedResult.NeedsManualEdit -> result.copy(tier = Tier.ON_DEVICE)
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L

    companion object {
        const val DEFAULT_MAX_NUM_TOKENS = 2048
        private val PNR_REGEX = Regex("""(?i)\bpnr[\s:#-]*([A-Z0-9]{6,10})\b""")
        private val AMOUNT_REGEX = Regex("""(?i)\bINR\s+(\d+(?:\.\d+)?)\b""")
    }
}
