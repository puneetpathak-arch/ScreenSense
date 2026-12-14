package com.screensense.app

import android.content.Intent
import android.os.Bundle
import android.provider.CalendarContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.screensense.capture.DocumentExtractor
import com.screensense.capture.ShareSheetReceiver
import com.screensense.domain.action.ActionCommand
import com.screensense.domain.action.ActionPlanner
import com.screensense.domain.action.ActionResult
import com.screensense.domain.action.LocalUnmasker
import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier
import com.screensense.gatekeeper.HinglishNormalizer
import com.screensense.gatekeeper.IntentPreClassifier
import com.screensense.gatekeeper.PatternPiiRedactor
import com.screensense.inference.RoutedExtraction
import com.screensense.ui.ShareSummaryCard
import kotlinx.coroutines.launch

/**
 * Phase 2 Flow B entry point: handles `ACTION_SEND` for PDFs, screenshots, and plain text.
 * Displays [ShareSummaryCard] with `TierBadge`, `ByteCounterView`, confidence indicator,
 * manual-edit fallback, optional ask-before-cloud button, and tap-only reminder creation.
 */
class ShareSheetActivity : ComponentActivity() {

    private lateinit var documentExtractor: DocumentExtractor
    private lateinit var shareSheetReceiver: ShareSheetReceiver

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as ScreenSenseApp
        documentExtractor = DocumentExtractor(this).also { it.initPdfBox() }
        shareSheetReceiver = ShareSheetReceiver(documentExtractor)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val scope = rememberCoroutineScope()
                    var isLoading by remember { mutableStateOf(true) }
                    var method by remember { mutableStateOf("UNKNOWN") }
                    var errorText by remember { mutableStateOf<String?>(null) }
                    var routed by remember { mutableStateOf<RoutedExtraction?>(null) }
                    var activeSignal by remember { mutableStateOf<GatedSignal?>(null) }
                    var bytesAtStart by remember { mutableLongStateOf(app.byteTracker.getTotalBytes()) }
                    var bytesDelta by remember { mutableLongStateOf(0L) }

                    LaunchedEffect(intent) {
                        bytesAtStart = app.byteTracker.getTotalBytes()
                        val parsed = shareSheetReceiver.handleIntent(intent)
                        if (parsed == null) {
                            errorText = "No readable text found in the shared item."
                            isLoading = false
                            return@LaunchedEffect
                        }
                        val (rawSignal, extractionMethod) = parsed
                        method = extractionMethod

                        // Normalize + redact via L3 (skip RegexGate for explicit user Share-Sheet docs)
                        val normalized = HinglishNormalizer.normalize(rawSignal.text)
                        val redaction = PatternPiiRedactor.redact(normalized)
                        val gated = GatedSignal(
                            signal = rawSignal,
                            normalizedText = normalized,
                            redactedText = redaction.redactedText,
                            placeholderMap = redaction.placeholderMap,
                            intentHint = IntentPreClassifier.classify(normalized)
                        )
                        activeSignal = gated

                        val extraction = app.extractViaTierRouter(
                            signal = gated,
                            privateModeOnly = app.settingsStore.isPrivateModeOnly()
                        )
                        val unmasked = LocalUnmasker.unmask(extraction.result, gated.placeholderMap)
                        app.indexCaptureInVault(rawSignal, unmasked)
                        routed = extraction.copy(result = unmasked)
                        bytesDelta = (app.byteTracker.getTotalBytes() - bytesAtStart).coerceAtLeast(0L)
                        isLoading = false
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                    ) {
                        Text(
                            text = "ScreenSense Share Summary",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )

                        when {
                            isLoading -> Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                            errorText != null -> Text(
                                text = errorText!!,
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            routed != null -> ShareSummaryCard(
                                extractionMethod = method,
                                result = routed!!.result,
                                bytesSent = bytesDelta,
                                showCloudFallbackPrompt = routed!!.promptCloudFallbackAfterLocalFailure,
                                actions = ActionPlanner.plan(routed!!.result),
                                onActionClick = { cmd ->
                                    val sig = activeSignal?.signal
                                    scope.launch {
                                        val res = app.actionExecutor.execute(
                                            command = cmd,
                                            sourcePackage = sig?.sourcePackage ?: "android.sharesheet",
                                            senderLabel = sig?.senderLabel ?: "ShareSheet",
                                            userConfirmedTap = true
                                        )
                                        if (cmd is ActionCommand.CopyText && res is ActionResult.Launched) {
                                            Toast.makeText(
                                                this@ShareSheetActivity,
                                                "Copied: ${cmd.value}",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else if (res is ActionResult.Failed) {
                                            Toast.makeText(
                                                this@ShareSheetActivity,
                                                res.reason,
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                onCreateReminderClick = {
                                    launchReminderIntent(routed!!.result)
                                },
                                onManualEditClick = {
                                    launchReminderIntent(routed!!.result)
                                },
                                onAskCloudFallbackClick = {
                                    val sig = activeSignal ?: return@ShareSummaryCard
                                    scope.launch {
                                        isLoading = true
                                        val cloudResult = app.extractWithExplicitCloudApproval(sig)
                                        val unmasked = LocalUnmasker.unmask(cloudResult, sig.placeholderMap)
                                        routed = RoutedExtraction(
                                            result = unmasked,
                                            selectedTier = Tier.CLOUD,
                                            promptCloudFallbackAfterLocalFailure = false
                                        )
                                        bytesDelta = (app.byteTracker.getTotalBytes() - bytesAtStart).coerceAtLeast(0L)
                                        isLoading = false
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun launchReminderIntent(result: ParsedResult) {
        val title = when (result) {
            is ParsedResult.Bill -> "Pay ${result.biller ?: "bill"}${result.amountInr?.let { " ₹$it" }.orEmpty()}"
            is ParsedResult.Ticket -> "${result.provider ?: "Ticket"}${result.pnr?.let { " PNR $it" }.orEmpty()}"
            is ParsedResult.Event -> result.title
            is ParsedResult.Task -> result.summary
            is ParsedResult.NeedsManualEdit -> "Review shared document"
        }
        try {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, title)
                if (result is ParsedResult.Event) {
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, result.startEpochMs)
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, result.endEpochMs)
                } else if (result is ParsedResult.Ticket) {
                    result.departureEpochMs?.let { dep ->
                        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, dep)
                        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, dep + 3_600_000L)
                    }
                }
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not open Calendar: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        documentExtractor.close()
        super.onDestroy()
    }
}
