package com.screensense.platform

import okhttp3.Interceptor
import okhttp3.Response
import okio.Buffer
import java.util.concurrent.atomic.AtomicLong

data class NetworkTransferRecord(
    val timestampMs: Long,
    val url: String,
    val method: String,
    val requestBytes: Long,
    val responseBytes: Long,
    val statusCode: Int,
    val requestBodyPreview: String
)

/**
 * OkHttp interceptor that records exact outbound request and inbound response byte counts
 * and captures the exact wire request body for inspection in L1 `RedactedPayloadInspector`.
 */
class NetworkByteTracker(
    private val maxPreviewChars: Int = 4096,
    private val onTransfer: (NetworkTransferRecord) -> Unit = {}
) : Interceptor {

    private val totalRequestBytes = AtomicLong(0L)
    private val totalResponseBytes = AtomicLong(0L)

    @Volatile
    var lastRecord: NetworkTransferRecord? = null
        private set

    fun getTotalRequestBytes(): Long = totalRequestBytes.get()
    fun getTotalResponseBytes(): Long = totalResponseBytes.get()
    fun getTotalBytes(): Long = totalRequestBytes.get() + totalResponseBytes.get()

    fun reset() {
        totalRequestBytes.set(0L)
        totalResponseBytes.set(0L)
        lastRecord = null
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val requestBody = request.body
        val requestBytes: Long
        val preview: String

        if (requestBody != null) {
            val buffer = Buffer()
            requestBody.writeTo(buffer)
            requestBytes = buffer.size
            preview = buffer.readUtf8().take(maxPreviewChars)
        } else {
            requestBytes = 0L
            preview = ""
        }

        totalRequestBytes.addAndGet(requestBytes)

        val response = chain.proceed(request)
        val responseBytes = response.body?.contentLength()?.takeIf { it >= 0L }
            ?: run {
                val peek = response.peekBody(Long.MAX_VALUE)
                peek.contentLength().takeIf { it >= 0L } ?: 0L
            }

        totalResponseBytes.addAndGet(responseBytes)

        val record = NetworkTransferRecord(
            timestampMs = System.currentTimeMillis(),
            url = request.url.toString(),
            method = request.method,
            requestBytes = requestBytes,
            responseBytes = responseBytes,
            statusCode = response.code,
            requestBodyPreview = preview
        )
        lastRecord = record
        onTransfer(record)
        return response
    }
}
