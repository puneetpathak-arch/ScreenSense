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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Gemini REST API adapter for the privacy-minimized Cloud tier (never labeled "private").
 *
 * - Sends ONLY `GatedSignal.redactedText`, `intentHint`, `messageTimestampMs`, and `Asia/Kolkata`.
 * - Passes the API key via `x-goog-api-key` header (never inside the URL).
 * - Validates the returned JSON strictly via [CloudSchemaValidator].
 * - Any HTTP error, timeout, or malformed JSON returns [ParsedResult.NeedsManualEdit].
 */
class GeminiCloudEngine(
    private val endpointUrl: String,
    private val apiKey: String,
    private val byteTracker: NetworkByteTracker = NetworkByteTracker(),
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
    private val json = Json { ignoreUnknownKeys = true }
    private val istFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneId.of("Asia/Kolkata"))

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
        if (apiKey.isBlank()) {
            return@withContext ParsedResult.NeedsManualEdit(
                reason = "Cloud API key not configured",
                tier = Tier.CLOUD,
                latencyMs = elapsedMs(startNs)
            )
        }

        val prompt = "${ExtractionPromptBuilder.systemPrompt}\n\n${ExtractionPromptBuilder.buildUserPrompt(signal)}"

        val requestPayload: JsonObject = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject {
                            put("text", JsonPrimitive(prompt))
                        })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", JsonPrimitive(0.0))
                put("responseMimeType", JsonPrimitive("application/json"))
            })
        }

        val bodyJson = json.encodeToString(JsonObject.serializer(), requestPayload)
        val request = Request.Builder()
            .url(endpointUrl)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .header("x-goog-api-key", apiKey)
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val latencyMs = elapsedMs(startNs)
                val responseBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext ParsedResult.NeedsManualEdit(
                        reason = "HTTP ${response.code} from Gemini API",
                        tier = Tier.CLOUD,
                        latencyMs = latencyMs
                    )
                }
                val candidateText = extractCandidateText(responseBody)
                    ?: return@withContext ParsedResult.NeedsManualEdit(
                        reason = "Missing JSON candidate text in Gemini response",
                        tier = Tier.CLOUD,
                        latencyMs = latencyMs
                    )
                CloudSchemaValidator.parseAndValidate(candidateText, latencyMs)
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
                reason = "Unexpected Gemini extraction failure: ${e.message ?: e::class.simpleName}",
                tier = Tier.CLOUD,
                latencyMs = elapsedMs(startNs)
            )
        }
    }

    override suspend fun release() {
        // Stateless HTTP client.
    }

    private fun extractCandidateText(responseBody: String): String? {
        return try {
            val root = json.parseToJsonElement(responseBody).jsonObject
            val candidates: JsonArray = root["candidates"]?.jsonArray ?: return null
            val first = candidates.firstOrNull()?.jsonObject ?: return null
            val parts = first["content"]?.jsonObject?.get("parts")?.jsonArray ?: return null
            parts.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
        } catch (_: Exception) {
            null
        }
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L
}
