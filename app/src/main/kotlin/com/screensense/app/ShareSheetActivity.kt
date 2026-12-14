package com.screensense.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.screensense.app.calendar.AndroidCalendarBatchImporter
import com.screensense.capture.DocumentExtractor
import com.screensense.capture.ShareSheetReceiver
import com.screensense.domain.action.ActionCommand
import com.screensense.domain.action.ActionPlanner
import com.screensense.domain.action.ActionResult
import com.screensense.domain.action.CalendarAccountOption
import com.screensense.domain.action.CalendarBatchInsertItem
import com.screensense.domain.action.CalendarBatchInsertResult
import com.screensense.domain.action.LocalUnmasker
import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier
import com.screensense.domain.time.DocumentDateExtractor
import com.screensense.domain.time.ExtractedDateItem
import com.screensense.gatekeeper.HinglishNormalizer
import com.screensense.gatekeeper.IntentPreClassifier
import com.screensense.gatekeeper.PatternPiiRedactor
import com.screensense.inference.RoutedExtraction
import com.screensense.ui.ModernSectionCard
import com.screensense.ui.MultiDateImportCard
import com.screensense.ui.ScreenSenseTheme
import com.screensense.ui.ShareSummaryCard
import kotlinx.coroutines.launch

/**
 * Flow B entry point: handles `ACTION_SEND` for PDFs, images, and text.
 * Supports both single-item summaries ([ShareSummaryCard]) and multi-date batch
 * Google Calendar imports ([MultiDateImportCard]).
 */
class ShareSheetActivity : ComponentActivity() {

    private lateinit var documentExtractor: DocumentExtractor
    private lateinit var shareSheetReceiver: ShareSheetReceiver
    private lateinit var batchImporter: AndroidCalendarBatchImporter

    private var permissionRefreshTick by mutableIntStateOf(0)
    private var calendarAskedInShare = false

    private val requestCalendarPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        calendarAskedInShare = true
        permissionRefreshTick++
    }

    private fun requestCalendarOrOpenSettings() {
        val perms = arrayOf(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
        )
        val canShowRationale = perms.any { ActivityCompat.shouldShowRequestPermissionRationale(this, it) }
        if (!calendarAskedInShare || canShowRationale) {
            calendarAskedInShare = true
            requestCalendarPermissions.launch(perms)
        } else {
            Toast.makeText(
                this,
                "Enable Calendar permission under Permissions",
                Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }

    private fun hasCalendarReadWritePermission(): Boolean {
        val readOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
        val writeOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.WRITE_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
        return readOk && writeOk
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        val app = application as ScreenSenseApp
        documentExtractor = DocumentExtractor(this).also { it.initPdfBox() }
        shareSheetReceiver = ShareSheetReceiver(documentExtractor)
        batchImporter = AndroidCalendarBatchImporter(this)

        setContent {
            ScreenSenseTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val scope = rememberCoroutineScope()
                    var isLoading by remember { mutableStateOf(true) }
                    var errorText by remember { mutableStateOf<String?>(null) }
                    var method by remember { mutableStateOf("") }
                    var rawSignalState by remember { mutableStateOf<RawSignal?>(null) }
                    var routed by remember { mutableStateOf<RoutedExtraction?>(null) }
                    var activeSignal by remember { mutableStateOf<GatedSignal?>(null) }
                    var bytesAtStart by remember { mutableLongStateOf(app.byteTracker.getTotalBytes()) }
                    var bytesDelta by remember { mutableLongStateOf(0L) }

                    // Multi-date batch import state
                    var multiDates by remember { mutableStateOf<List<ExtractedDateItem>>(emptyList()) }
                    var selectedDateIds by remember { mutableStateOf<Set<String>>(emptySet()) }
                    var forceSingleMode by remember { mutableStateOf(false) }
                    var hasCalendarPermission by remember(permissionRefreshTick) {
                        mutableStateOf(hasCalendarReadWritePermission())
                    }
                    var calendars by remember { mutableStateOf<List<CalendarAccountOption>>(emptyList()) }
                    var selectedCalendarId by remember { mutableStateOf<Long?>(null) }
                    var isImporting by remember { mutableStateOf(false) }
                    var batchImportResult by remember { mutableStateOf<CalendarBatchInsertResult?>(null) }

                    val lifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(lifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_RESUME) {
                                permissionRefreshTick++
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }

                    LaunchedEffect(multiDates.size) {
                        if (multiDates.size >= 2 && !hasCalendarReadWritePermission() && !calendarAskedInShare) {
                            calendarAskedInShare = true
                            requestCalendarPermissions.launch(
                                arrayOf(
                                    Manifest.permission.READ_CALENDAR,
                                    Manifest.permission.WRITE_CALENDAR
                                )
                            )
                        }
                    }

                    LaunchedEffect(permissionRefreshTick) {
                        hasCalendarPermission = hasCalendarReadWritePermission()
                        if (hasCalendarPermission) {
                            val found = batchImporter.queryWritableCalendars()
                            calendars = found
                            if (selectedCalendarId == null || found.none { it.calendarId == selectedCalendarId }) {
                                selectedCalendarId = found.firstOrNull()?.calendarId
                            }
                        }
                    }

                    LaunchedEffect(intent) {
                        bytesAtStart = app.byteTracker.getTotalBytes()
                        val parsed = shareSheetReceiver.handleIntent(intent)
                        if (parsed == null) {
                            errorText = "No readable text was found in what you shared."
                            isLoading = false
                            return@LaunchedEffect
                        }
                        val (rawSignal, extractionMethod) = parsed
                        rawSignalState = rawSignal
                        method = extractionMethod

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

                        val detectedDates = DocumentDateExtractor.extractAll(
                            text = rawSignal.text,
                            anchorTimestampMs = rawSignal.messageTimestampMs
                        )
                        if (detectedDates.size >= 2) {
                            multiDates = detectedDates
                            selectedDateIds = detectedDates.map { it.id }.toSet()
                            bytesDelta = (app.byteTracker.getTotalBytes() - bytesAtStart).coerceAtLeast(0L)
                            isLoading = false
                            return@LaunchedEffect
                        }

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
                            .verticalScroll(rememberScrollState())
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                        ) {
                            Text(
                                text = if (multiDates.size >= 2 && !forceSingleMode) "Schedule Import" else "Quick Summary",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (multiDates.size >= 2 && !forceSingleMode) {
                                    "Pick the dates to save into Google Calendar."
                                } else {
                                    "Turn shared bills, tickets, and plans into actions."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        when {
                            isLoading -> Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CircularProgressIndicator()
                                    Text(
                                        text = "Reading quietly on your phone...",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            errorText != null -> ModernSectionCard(
                                modifier = Modifier.padding(horizontal = 20.dp)
                            ) {
                                Text(
                                    text = "Couldn't read that file",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = errorText!!,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Try sharing a clearer screenshot, PDF bill or ticket, or message text.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            multiDates.size >= 2 && !forceSingleMode -> MultiDateImportCard(
                                extractionMethod = method,
                                items = multiDates,
                                selectedIds = selectedDateIds,
                                calendars = calendars,
                                selectedCalendarId = selectedCalendarId,
                                hasCalendarPermission = hasCalendarPermission,
                                isImporting = isImporting,
                                importResult = batchImportResult,
                                onToggleItem = { id ->
                                    selectedDateIds = if (id in selectedDateIds) {
                                        selectedDateIds - id
                                    } else {
                                        selectedDateIds + id
                                    }
                                },
                                onSelectAll = {
                                    selectedDateIds = multiDates.map { it.id }.toSet()
                                },
                                onClearAll = {
                                    selectedDateIds = emptySet()
                                },
                                onSelectCalendar = { calId ->
                                    selectedCalendarId = calId
                                },
                                onRenameItem = { itemId, newTitle ->
                                    multiDates = multiDates.map { item ->
                                        if (item.id == itemId) item.copy(title = newTitle) else item
                                    }
                                },
                                onRequestCalendarPermission = {
                                    requestCalendarOrOpenSettings()
                                },
                                onImportSelectedClick = {
                                    val targetCalId = selectedCalendarId ?: return@MultiDateImportCard
                                    val chosen = multiDates.filter { it.id in selectedDateIds }
                                    if (chosen.isEmpty()) return@MultiDateImportCard
                                    scope.launch {
                                        isImporting = true
                                        val batchItems = chosen.map { item ->
                                            CalendarBatchInsertItem(
                                                title = item.title,
                                                startEpochMs = item.startEpochMs,
                                                endEpochMs = item.endEpochMs,
                                                allDay = item.allDay,
                                                description = "Imported by ScreenSense from shared document"
                                            )
                                        }
                                        val res = batchImporter.insertBatch(
                                            calendarId = targetCalId,
                                            items = batchItems,
                                            userConfirmedTap = true
                                        )
                                        batchImportResult = res
                                        if (res.insertedCount > 0) {
                                            rawSignalState?.let { sig ->
                                                for (item in chosen) {
                                                    app.indexCaptureInVault(
                                                        signal = sig.copy(id = "${sig.id}:${item.id}"),
                                                        result = ParsedResult.Event(
                                                            title = item.title,
                                                            startEpochMs = item.startEpochMs,
                                                            endEpochMs = item.endEpochMs,
                                                            location = null,
                                                            tier = Tier.ON_DEVICE,
                                                            confidence = 1.0f,
                                                            latencyMs = 0L
                                                        )
                                                    )
                                                }
                                            }
                                            Toast.makeText(
                                                this@ShareSheetActivity,
                                                "Imported ${res.insertedCount} events to Google Calendar",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        isImporting = false
                                    }
                                },
                                onOpenCalendarClick = {
                                    val firstSelectedMs = multiDates
                                        .firstOrNull { it.id in selectedDateIds }
                                        ?.startEpochMs
                                        ?: multiDates.firstOrNull()?.startEpochMs
                                        ?: System.currentTimeMillis()
                                    val calUri = CalendarContract.CONTENT_URI.buildUpon()
                                        .appendPath("time")
                                        .appendPath(firstSelectedMs.toString())
                                        .build()
                                    try {
                                        startActivity(Intent(Intent.ACTION_VIEW, calUri))
                                    } catch (_: Exception) {
                                        Toast.makeText(this@ShareSheetActivity, "No Calendar app found", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onSwitchToSingleSummary = {
                                    val gated = activeSignal ?: return@MultiDateImportCard
                                    val raw = rawSignalState ?: return@MultiDateImportCard
                                    forceSingleMode = true
                                    scope.launch {
                                        isLoading = true
                                        val extraction = app.extractViaTierRouter(
                                            signal = gated,
                                            privateModeOnly = app.settingsStore.isPrivateModeOnly()
                                        )
                                        val unmasked = LocalUnmasker.unmask(extraction.result, gated.placeholderMap)
                                        app.indexCaptureInVault(raw, unmasked)
                                        routed = extraction.copy(result = unmasked)
                                        bytesDelta = (app.byteTracker.getTotalBytes() - bytesAtStart).coerceAtLeast(0L)
                                        isLoading = false
                                    }
                                }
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
                        Spacer(modifier = Modifier.height(24.dp))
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
        } catch (_: Exception) {
            Toast.makeText(this, "No Calendar app found", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("unused")
    private fun emptyFallback(signal: RawSignal): ParsedResult = ParsedResult.NeedsManualEdit(
        reason = "Unsupported item (${signal.captureSource.name})",
        tier = Tier.ON_DEVICE,
        confidence = 0.0f,
        latencyMs = 0L
    )
}
