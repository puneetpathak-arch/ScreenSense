package com.screensense.capture

import android.content.Intent
import android.net.Uri
import android.os.Build
import com.screensense.domain.model.CaptureSource
import com.screensense.domain.model.RawSignal
import java.util.UUID

/**
 * Parses `ACTION_SEND` Share-Sheet intents (`application/pdf`, `image/`, `text/plain`)
 * into `RawSignal` values using [DocumentExtractor] for on-device PDF/OCR extraction.
 */
class ShareSheetReceiver(
    private val documentExtractor: DocumentExtractor
) {
    suspend fun handleIntent(intent: Intent?): Pair<RawSignal, String>? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null
        val mime = intent.type?.lowercase() ?: return null
        val nowMs = System.currentTimeMillis()
        val id = "share:${nowMs}:${UUID.randomUUID().toString().take(8)}"

        return when {
            mime == "application/pdf" -> {
                val uri = extractStreamUri(intent) ?: return null
                val extracted = documentExtractor.extractFromPdf(uri)
                if (extracted.text.isBlank()) return null
                RawSignal(
                    id = id,
                    sourcePackage = "android.sharesheet.pdf",
                    senderLabel = "Shared PDF",
                    text = extracted.text,
                    messageTimestampMs = nowMs,
                    captureSource = CaptureSource.SHARE_PDF
                ) to extracted.method
            }
            mime.startsWith("image/") -> {
                val uri = extractStreamUri(intent) ?: return null
                val extracted = documentExtractor.extractFromImage(uri)
                if (extracted.text.isBlank()) return null
                RawSignal(
                    id = id,
                    sourcePackage = "android.sharesheet.image",
                    senderLabel = "Shared Screenshot",
                    text = extracted.text,
                    messageTimestampMs = nowMs,
                    captureSource = CaptureSource.SHARE_IMAGE
                ) to extracted.method
            }
            mime == "text/plain" -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return null
                if (text.isEmpty()) return null
                RawSignal(
                    id = id,
                    sourcePackage = "android.sharesheet.text",
                    senderLabel = "Shared Text",
                    text = text,
                    messageTimestampMs = nowMs,
                    captureSource = CaptureSource.SHARE_TEXT
                ) to "PLAIN_TEXT"
            }
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private fun extractStreamUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }
}
