package com.screensense.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ExtractedDocumentText(
    val text: String,
    val method: String, // "PDFBOX" | "PDF_RENDERER_MLKIT_OCR" | "MLKIT_OCR" | "PLAIN_TEXT"
    val pageCount: Int = 1
)

/**
 * On-device PDF & image text extractor (L2 Capture, ARCHITECTURE.md §4).
 *
 * - Digital PDFs: `TomRoush/PdfBox-Android` (`PDFTextStripper` on `Dispatchers.IO`).
 * - Scanned PDFs (empty/tiny PdfBox output): `PdfRenderer` + ML Kit OCR v2 (Latin + Devanagari).
 * - Screenshots/Images: ML Kit OCR v2 (Latin + Devanagari).
 *
 * ZERO network calls, ZERO LLM calls.
 */
class DocumentExtractor(
    private val context: Context,
    private val maxOcrPages: Int = 3
) {
    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val devanagariRecognizer by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    fun initPdfBox() {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun extractFromPdf(uri: Uri): ExtractedDocumentText = withContext(Dispatchers.IO) {
        // 1. Try fast digital text extraction via PdfBox-Android
        val digitalResult = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                PDDocument.load(stream).use { doc ->
                    val stripper = PDFTextStripper()
                    stripper.sortByPosition = true
                    val text = stripper.getText(doc).orEmpty().trim()
                    ExtractedDocumentText(text = text, method = "PDFBOX", pageCount = doc.numberOfPages)
                }
            }
        } catch (_: Exception) {
            null
        }

        if (digitalResult != null && digitalResult.text.length >= MIN_DIGITAL_PDF_CHARS) {
            return@withContext digitalResult
        }

        // 2. Scanned PDF fallback: rasterize pages via PdfRenderer and run ML Kit OCR v2
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: return@withContext ExtractedDocumentText(text = "", method = "PDF_RENDERER_MLKIT_OCR", pageCount = 0)

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val pagesToProcess = renderer.pageCount.coerceAtMost(maxOcrPages)
                val builder = StringBuilder()
                for (i in 0 until pagesToProcess) {
                    renderer.openPage(i).use { page ->
                        val scale = 2
                        val bitmap = Bitmap.createBitmap(
                            page.width * scale,
                            page.height * scale,
                            Bitmap.Config.ARGB_8888
                        )
                        try {
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val pageText = recognizeTextLatinAndDevanagari(bitmap)
                            if (pageText.isNotBlank()) {
                                builder.appendLine(pageText)
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
                ExtractedDocumentText(
                    text = builder.toString().trim(),
                    method = "PDF_RENDERER_MLKIT_OCR",
                    pageCount = pagesToProcess
                )
            }
        }
    }

    suspend fun extractFromImage(uri: Uri): ExtractedDocumentText = withContext(Dispatchers.IO) {
        val bitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        } ?: return@withContext ExtractedDocumentText(text = "", method = "MLKIT_OCR", pageCount = 0)

        try {
            val text = recognizeTextLatinAndDevanagari(bitmap)
            ExtractedDocumentText(text = text.trim(), method = "MLKIT_OCR", pageCount = 1)
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun recognizeTextLatinAndDevanagari(bitmap: Bitmap): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        val latinText = runRecognizer(latinRecognizer, image)
        val hasNonAscii = latinText.any { it.code > 127 }
        return if (latinText.isBlank() || hasNonAscii) {
            val devText = try {
                runRecognizer(devanagariRecognizer, image)
            } catch (_: Exception) {
                ""
            }
            if (devText.length > latinText.length) devText else latinText
        } else {
            latinText
        }
    }

    private suspend fun runRecognizer(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage
    ): String = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result.text.orEmpty())
            }
            .addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
    }

    fun close() {
        try {
            latinRecognizer.close()
        } catch (_: Exception) {}
        try {
            devanagariRecognizer.close()
        } catch (_: Exception) {}
    }

    companion object {
        private const val MIN_DIGITAL_PDF_CHARS = 24
    }
}
