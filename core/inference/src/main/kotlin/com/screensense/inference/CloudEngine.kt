package com.screensense.inference

import com.screensense.domain.model.ExtractionEngine
import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier
import com.screensense.platform.NetworkByteTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Privacy-minimized CloudEngine (never labeled "private" — RULES.md §4.3).
 *
 * - Runs on `Dispatchers.IO`.
 * - Enforces `3 s` connect timeout and `6 s` read timeout (ARCHITECTURE.md §2).
 * - Sends ONLY `GatedSignal.redactedText`, `intentHint`, `messageTimestampMs`, and `Asia/Kolkata`.
 * - Tracks exact outbound/inbound bytes via [NetworkByteTracker].
 * - Any empty input, HTTP error, timeout, or schema failure returns `ParsedResult.NeedsManualEdit`.
 */
class CloudEngine(
    private val endpointUrl: String,
    private val byteTracker: NetworkByteTracker = NetworkByteTracker(),
    private val apiKeyProvider: () -> String? = { null },
    private val connectTimeoutSeconds: Long = 3L,
    private val readTimeoutSeconds: Long = 6L,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
        .addNetworkInterceptor(byteTracker)
        .build()
) : ExtractionEngine {

    override val tier: Tier = Tier.CLOUD

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun extract(signal: GatedSignal): ParsedResult = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        val redacted = signal.redactedText.trim()
        if (redacted.isEmpty()) {
            return@withContext ParsedResult.NeedsManualEdit(
                reason = "Empty redacted text",
                tier = Tier.CLOUD,
                latencyMs = elapsedMs(startNs)
            )
        }

        val payload = CloudExtractionRequest(
            redactedText = redacted,
            intentHint = signal.intentHint,
            messageTimestampMs = signal.signal.messageTimestampMs,
            timezone = "Asia/Kolkata"
        )
        val bodyJson = CloudSchemaValidator.strictJson.encodeToString(payload)

        val requestBuilder = Request.Builder()
            .url(endpointUrl)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")

        apiKeyProvider()?.takeIf { it.isNotBlank() }?.let { key ->
            requestBuilder.header("Authorization", "Bearer $key")
        }

        try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val latencyMs = elapsedMs(startNs)
                if (!response.isSuccessful) {
                    return@withContext ParsedResult.NeedsManualEdit(
                        reason = "HTTP ${response.code} from cloud extractor",
                        tier = Tier.CLOUD,
                        latencyMs = latencyMs
                    )
                }
                val responseBody = response.body?.string().orEmpty()
                CloudSchemaValidator.parseAndValidate(responseBody, latencyMs)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            ParsedResult.NeedsManualEdit(
                reason = "Network error/timeout: ${ioe.message ?: ioe::class.simpleName}",
                tier = Tier.CLOUD,
                latencyMs = elapsedMs(startNs)
            )
        } catch (e: Exception) {
            ParsedResult.NeedsManualEdit(
                reason = "Unexpected cloud extraction failure: ${e.message ?: e::class.simpleName}",
                tier = Tier.CLOUD,
                latencyMs = elapsedMs(startNs)
            )
        }
    }

    override suspend fun release() {
        // Stateless HTTP client; no native session to free.
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L
}
