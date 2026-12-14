package com.screensense.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.screensense.app.platform.ModelDownloadManager
import com.screensense.capture.ScreenSenseNotificationListener
import com.screensense.data.TrustedUpiContactEntity
import com.screensense.domain.action.SafetyPolicy
import com.screensense.domain.model.PowerMode
import com.screensense.domain.vault.CaptureStatus
import com.screensense.domain.vault.VaultAnswer
import com.screensense.domain.vault.VaultCitation
import com.screensense.domain.vault.VaultQueryFilter
import com.screensense.ui.DetectedIssueUi
import com.screensense.ui.ExpandableDetailsRow
import com.screensense.ui.ImportedContactDraft
import com.screensense.ui.ModelDownloadCard
import com.screensense.ui.ModelDownloadUiState
import com.screensense.ui.ModernSectionCard
import com.screensense.ui.OemSurvivalScreen
import com.screensense.ui.OemSurvivalUiState
import com.screensense.ui.RedactedPayloadInspector
import com.screensense.ui.ScreenSenseTheme
import com.screensense.ui.SettingsScreen
import com.screensense.ui.SettingsUiState
import com.screensense.ui.StatusDot
import com.screensense.ui.TrustedUpiContactUiItem
import com.screensense.ui.TrustedUpiContactsSection
import com.screensense.ui.VaultSearchScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {

    private var calendarPermissionTick by mutableIntStateOf(0)
    private var calendarAskedThisSession = false

    private val requestCalendarPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        calendarAskedThisSession = true
        calendarPermissionTick++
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

    private fun requestCalendarOrOpenSettings() {
        val perms = arrayOf(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
        )
        val canShowRationale = perms.any { ActivityCompat.shouldShowRequestPermissionRationale(this, it) }
        if (!calendarAskedThisSession || canShowRationale) {
            calendarAskedThisSession = true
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

    private val pickDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val resolvedMime = contentResolver.getType(uri) ?: "application/pdf"
        val shareIntent = Intent(this, ShareSheetActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = resolvedMime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(shareIntent)
    }

    private var importedContactState by mutableStateOf<ImportedContactDraft?>(null)

    private val pickContactLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val contactUri = result.data?.data ?: return@registerForActivityResult
        contentResolver.query(
            contactUri,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                val rawPhone = if (numIdx >= 0) cursor.getString(numIdx) else null
                importedContactState = ImportedContactDraft(
                    requestToken = System.nanoTime(),
                    displayName = name,
                    normalizedPhone = SafetyPolicy.normalizeIndianPhone(rawPhone)
                )
            }
        }
    }

    private fun readNotificationListenerEnabled(): Boolean {
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val listenerComponent = ComponentName(
            this,
            ScreenSenseNotificationListener::class.java
        ).flattenToString()
        return enabledListeners.contains(listenerComponent)
    }

    private fun readBatteryExempt(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        val app = application as ScreenSenseApp
        val settingsStore = app.settingsStore
        val db = app.database

        val supportedApps = listOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "org.telegram.messenger" to "Telegram",
            "com.google.android.apps.messaging" to "Google Messages"
        )
        val appLabelMap = supportedApps.toMap()
        val istShortFormatter = DateTimeFormatter.ofPattern("d MMM, h:mm a")
            .withZone(ZoneId.of("Asia/Kolkata"))

        setContent {
            ScreenSenseTheme {
                var selectedTab by remember { mutableIntStateOf(0) } // 0=Home, 1=Saved, 2=UPI, 3=Privacy
                var showSettings by remember { mutableStateOf(false) }
                var settingsShowHelp by remember { mutableStateOf(false) }

                BackHandler(enabled = showSettings) {
                    if (settingsShowHelp) {
                        settingsShowHelp = false
                    } else {
                        showSettings = false
                    }
                }

                var isPaused by remember { mutableStateOf(settingsStore.isPaused()) }
                var privateModeOnly by remember { mutableStateOf(settingsStore.isPrivateModeOnly()) }
                var powerMode by remember {
                    mutableStateOf(
                        runCatching { PowerMode.valueOf(settingsStore.getPowerModeName()) }
                            .getOrDefault(PowerMode.ON_DEMAND)
                    )
                }
                val thermalAllowsLocal by app.memoryMonitor.thermalAllowsLocal.collectAsState()
                var allowlist by remember { mutableStateOf(settingsStore.getAllowlist()) }
                var modelReady by remember { mutableStateOf(ModelDownloadManager.isModelReady(this@MainActivity)) }
                var isNotificationListenerEnabled by remember { mutableStateOf(readNotificationListenerEnabled()) }
                var isOverlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(this@MainActivity)) }
                var isBatteryExempt by remember { mutableStateOf(readBatteryExempt()) }
                var hasCalendarPermission by remember(calendarPermissionTick) {
                    mutableStateOf(hasCalendarReadWritePermission())
                }

                LaunchedEffect(Unit) {
                    if (!hasCalendarReadWritePermission() && !calendarAskedThisSession) {
                        calendarAskedThisSession = true
                        requestCalendarPermissions.launch(
                            arrayOf(
                                Manifest.permission.READ_CALENDAR,
                                Manifest.permission.WRITE_CALENDAR
                            )
                        )
                    }
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            isNotificationListenerEnabled = readNotificationListenerEnabled()
                            isOverlayGranted = Settings.canDrawOverlays(this@MainActivity)
                            isBatteryExempt = readBatteryExempt()
                            hasCalendarPermission = hasCalendarReadWritePermission()
                            modelReady = ModelDownloadManager.isModelReady(this@MainActivity)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val workInfos by ModelDownloadManager.observeDownloadWork(this@MainActivity).collectAsState(initial = emptyList())
                val activeWork = workInfos.firstOrNull()
                val isDownloading = activeWork?.state == androidx.work.WorkInfo.State.RUNNING ||
                    activeWork?.state == androidx.work.WorkInfo.State.ENQUEUED
                val downloadPct = activeWork?.progress?.getInt(ModelDownloadManager.KEY_PROGRESS_PCT, 0) ?: 0
                val auditLogs by app.database.auditLogDao().observeRecent().collectAsState(initial = emptyList())
                val trustedUpiContacts by db.trustedUpiContactDao().observeAll().collectAsState(initial = emptyList())
                val installedUpiApps = remember { app.actionExecutor.queryInstalledDedicatedUpiApps() }
                var preferredUpiApp by remember { mutableStateOf(settingsStore.getPreferredUpiPackage()) }
                val recentHistory by db.actionHistoryDao().observeRecent().collectAsState(initial = emptyList())
                val pendingPreview = remember(recentHistory) {
                    recentHistory
                        .filter {
                            it.status == "PENDING" &&
                                it.category != "NEEDS_MANUAL_EDIT" &&
                                it.userFeedback != "DISMISSED" &&
                                it.userFeedback != "MUTED"
                        }
                        .take(3)
                }
                val latestAudit = auditLogs.firstOrNull()
                val latestCapture = recentHistory.firstOrNull()
                val uiScope = rememberCoroutineScope()

                val activeIssues = remember(
                    isNotificationListenerEnabled,
                    isOverlayGranted,
                    hasCalendarPermission,
                    isBatteryExempt,
                    latestAudit,
                    latestCapture
                ) {
                    buildList {
                        if (!isNotificationListenerEnabled) {
                            add(
                                DetectedIssueUi(
                                    title = "Message alerts are turned off",
                                    whatHappened = "ScreenSense can't spot bills or plans until you allow it to read message alerts.",
                                    howToFix = "Turn on message alerts to get started.",
                                    fixButtonLabel = "Turn on message alerts",
                                    onFixClick = {
                                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                    },
                                    technicalDetails = "NotificationListenerService disabled"
                                )
                            )
                        }
                        if (!isOverlayGranted) {
                            add(
                                DetectedIssueUi(
                                    title = "Popups are turned off",
                                    whatHappened = "Quick action pills won't appear over your chat apps yet.",
                                    howToFix = "Allow ScreenSense to show popups over other apps.",
                                    fixButtonLabel = "Allow popups",
                                    onFixClick = {
                                        startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:$packageName")
                                            )
                                        )
                                    },
                                    technicalDetails = "Settings.canDrawOverlays == false"
                                )
                            )
                        }
                        if (!hasCalendarPermission) {
                            add(
                                DetectedIssueUi(
                                    title = "Calendar access is off",
                                    whatHappened = "ScreenSense needs Calendar permission to check schedule clashes and batch-import PDF dates.",
                                    howToFix = "Tap below to allow Calendar access.",
                                    fixButtonLabel = "Allow calendar access",
                                    onFixClick = { requestCalendarOrOpenSettings() },
                                    technicalDetails = "READ_CALENDAR / WRITE_CALENDAR not granted"
                                )
                            )
                        }
                        if (!isBatteryExempt) {
                            add(
                                DetectedIssueUi(
                                    title = "Battery saver may pause alerts",
                                    whatHappened = "Your phone may put ScreenSense to sleep when locked for a while.",
                                    howToFix = "Choose Unrestricted battery so alerts always come through.",
                                    fixButtonLabel = "Allow background run",
                                    onFixClick = {
                                        startActivity(
                                            Intent(
                                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                                Uri.parse("package:$packageName")
                                            )
                                        )
                                    },
                                    technicalDetails = "PowerManager.isIgnoringBatteryOptimizations == false"
                                )
                            )
                        }
                        if (latestAudit != null && (latestAudit.statusCode >= 400 || (latestAudit.statusCode == 0 && latestAudit.outboundBytes > 0L))) {
                            val code = latestAudit.statusCode
                            val explanation = when (code) {
                                401, 403 -> "Cloud backup didn't recognize your API key."
                                404 -> "The cloud helper address wasn't found."
                                429 -> "Cloud backup reached a temporary speed limit."
                                in 500..599 -> "The cloud service had a brief hiccup."
                                else -> "Couldn't reach cloud backup — check your internet connection."
                            }
                            add(
                                DetectedIssueUi(
                                    title = "Cloud helper couldn't connect",
                                    whatHappened = explanation,
                                    howToFix = "Choose \"On my phone only\" in Settings to work offline, or check your network.",
                                    fixButtonLabel = "Open Privacy Check",
                                    onFixClick = {
                                        showSettings = false
                                        settingsShowHelp = false
                                        selectedTab = 3
                                    },
                                    technicalDetails = "HTTP status=$code, outbound=${latestAudit.outboundBytes} B, inbound=${latestAudit.inboundBytes} B"
                                )
                            )
                        }
                        if (latestCapture != null && latestCapture.category == "NEEDS_MANUAL_EDIT") {
                            add(
                                DetectedIssueUi(
                                    title = "Couldn't read the last message",
                                    whatHappened = "A recent message from ${latestCapture.senderLabel} didn't have enough clear details for an automatic card.",
                                    howToFix = "You can still tap Add to enter details manually whenever it pops up.",
                                    technicalDetails = "category=NEEDS_MANUAL_EDIT, tier=${latestCapture.tier}, confidence=${latestCapture.confidence}"
                                )
                            )
                        }
                    }
                }

                var vaultQuery by remember { mutableStateOf("") }
                var vaultCategory by remember { mutableStateOf<String?>(null) }
                var vaultStatusFilter by remember { mutableStateOf<String?>("PENDING") }
                var vaultCount by remember { mutableLongStateOf(0L) }
                var vaultAnswer by remember { mutableStateOf<VaultAnswer?>(null) }
                var vaultItems by remember { mutableStateOf<List<VaultCitation>>(emptyList()) }
                var vaultSearching by remember { mutableStateOf(false) }

                LaunchedEffect(selectedTab, showSettings, vaultCategory, vaultStatusFilter) {
                    if (!showSettings && selectedTab == 1) {
                        vaultCount = app.vaultStore.count()
                        vaultItems = app.vaultStore.listByFilter(
                            VaultQueryFilter(
                                category = vaultCategory,
                                statusFilter = vaultStatusFilter
                            )
                        )
                    }
                }

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = if (showSettings) 8.dp else 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (showSettings) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = {
                                                if (settingsShowHelp) {
                                                    settingsShowHelp = false
                                                } else {
                                                    showSettings = false
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                                contentDescription = "Back"
                                            )
                                        }
                                        Text(
                                            text = if (settingsShowHelp) "Help" else "Settings",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "ScreenSense",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    IconButton(
                                        onClick = {
                                            settingsShowHelp = false
                                            showSettings = true
                                        },
                                        modifier = Modifier.heightIn(min = 44.dp)
                                    ) {
                                        BadgedBox(
                                            badge = {
                                                if (activeIssues.isNotEmpty()) {
                                                    Badge()
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Settings,
                                                contentDescription = "Settings"
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    },
                    bottomBar = {
                        if (!showSettings) {
                            val navColors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    tonalElevation = 0.dp
                                ) {
                                    NavigationBarItem(
                                        selected = selectedTab == 0,
                                        onClick = { selectedTab = 0 },
                                        icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                                        label = { Text("Home", maxLines = 1) },
                                        colors = navColors
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == 1,
                                        onClick = { selectedTab = 1 },
                                        icon = { Icon(Icons.AutoMirrored.Rounded.List, contentDescription = "Saved") },
                                        label = { Text("Saved", maxLines = 1) },
                                        colors = navColors
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == 2,
                                        onClick = { selectedTab = 2 },
                                        icon = { Icon(Icons.Rounded.Person, contentDescription = "UPI") },
                                        label = { Text("UPI", maxLines = 1) },
                                        colors = navColors
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == 3,
                                        onClick = { selectedTab = 3 },
                                        icon = { Icon(Icons.Rounded.Lock, contentDescription = "Privacy") },
                                        label = { Text("Privacy", maxLines = 1) },
                                        colors = navColors
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (showSettings) {
                            if (settingsShowHelp) {
                                OemSurvivalScreen(
                                    state = OemSurvivalUiState(
                                        manufacturer = Build.MANUFACTURER,
                                        model = Build.MODEL,
                                        isBatteryOptimizationExempt = isBatteryExempt,
                                        isNotificationListenerEnabled = isNotificationListenerEnabled,
                                        isOverlayGranted = isOverlayGranted,
                                        isCalendarGranted = hasCalendarPermission
                                    ),
                                    onRequestBatteryExemption = {
                                        startActivity(
                                            Intent(
                                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                                Uri.parse("package:$packageName")
                                            )
                                        )
                                    },
                                    onOpenOemAppInfo = {
                                        startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:$packageName")
                                            )
                                        )
                                    },
                                    onOpenNotificationSettings = {
                                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                    },
                                    onRequestCalendarPermission = { requestCalendarOrOpenSettings() },
                                    activeIssues = activeIssues
                                )
                            } else {
                                val effectiveModelReady = modelReady ||
                                    activeWork?.state == androidx.work.WorkInfo.State.SUCCEEDED ||
                                    ModelDownloadManager.isModelReady(this@MainActivity)
                                val sizeMb = ModelDownloadManager.modelSizeMb(this@MainActivity)

                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(vertical = 20.dp),
                                    verticalArrangement = Arrangement.spacedBy(20.dp)
                                ) {
                                    // Privacy mode (mutually exclusive 2-choice selector)
                                    ModernSectionCard(modifier = Modifier.padding(horizontal = 20.dp)) {
                                        Text(
                                            text = "Privacy mode",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    privateModeOnly = true
                                                    settingsStore.setPrivateModeOnly(true)
                                                    settingsStore.setPreferCloudForNotifications(false)
                                                }
                                                .padding(vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RadioButton(
                                                selected = privateModeOnly,
                                                onClick = {
                                                    privateModeOnly = true
                                                    settingsStore.setPrivateModeOnly(true)
                                                    settingsStore.setPreferCloudForNotifications(false)
                                                }
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "On my phone only",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                Text(
                                                    text = "Nothing ever leaves your phone, even for tricky messages.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 6.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                        )

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    privateModeOnly = false
                                                    settingsStore.setPrivateModeOnly(false)
                                                    settingsStore.setPreferCloudForNotifications(true)
                                                }
                                                .padding(vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RadioButton(
                                                selected = !privateModeOnly,
                                                onClick = {
                                                    privateModeOnly = false
                                                    settingsStore.setPrivateModeOnly(false)
                                                    settingsStore.setPreferCloudForNotifications(true)
                                                }
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Smart mode",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                Text(
                                                    text = "Uses cloud backup when unsure, hiding sensitive details first.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(6.dp))
                                        ExpandableDetailsRow(title = "Advanced") {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                    Text(
                                                        text = "Keep offline pack warm (50 s)",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Text(
                                                        text = if (!thermalAllowsLocal) {
                                                            "Auto-paused (phone thermal >= MODERATE)."
                                                        } else {
                                                            "Mode: ${powerMode.name} · faster back-to-back replies."
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                Switch(
                                                    checked = powerMode == PowerMode.INSTANT_ASSIST && thermalAllowsLocal,
                                                    enabled = thermalAllowsLocal,
                                                    onCheckedChange = { warm ->
                                                        val next = if (warm) PowerMode.INSTANT_ASSIST else PowerMode.ON_DEMAND
                                                        powerMode = next
                                                        settingsStore.setPowerModeName(next.name)
                                                    }
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(8.dp))
                                            OutlinedButton(
                                                onClick = { requestCalendarOrOpenSettings() },
                                                shape = RoundedCornerShape(999.dp),
                                                modifier = Modifier.heightIn(min = 44.dp)
                                            ) {
                                                Text(if (hasCalendarPermission) "Calendar access granted" else "Allow calendar access")
                                            }
                                        }
                                    }

                                    ModelDownloadCard(
                                        state = ModelDownloadUiState(
                                            modelReady = effectiveModelReady,
                                            isDownloading = isDownloading,
                                            progressPct = downloadPct,
                                            statusText = when {
                                                effectiveModelReady ->
                                                    "File: Qwen3-0.6B.litertlm ($sizeMb MB ready offline)"
                                                isDownloading -> "WorkManager state: ${activeWork.state.name} ($downloadPct%)"
                                                else -> "File: Qwen3-0.6B.litertlm (~585 MB, not downloaded)"
                                            }
                                        ),
                                        onDownloadClick = {
                                            ModelDownloadManager.enqueueDownload(
                                                context = this@MainActivity,
                                                modelUrl = DEFAULT_MODEL_URL,
                                                expectedSha256 = DEFAULT_MODEL_SHA256,
                                                wifiOnly = false
                                            )
                                            modelReady = ModelDownloadManager.isModelReady(this@MainActivity)
                                        },
                                        onCancelClick = {
                                            ModelDownloadManager.cancel(this@MainActivity)
                                        },
                                        modifier = Modifier.padding(horizontal = 20.dp)
                                    )

                                    SettingsScreen(
                                        state = SettingsUiState(
                                            isPaused = isPaused,
                                            availableApps = supportedApps,
                                            allowlist = allowlist,
                                            cloudCallsUsed = settingsStore.getCurrentMonthCloudCalls(),
                                            monthlyCloudQuota = settingsStore.getMonthlyCloudQuota()
                                        ),
                                        onPauseToggle = { paused ->
                                            isPaused = paused
                                            settingsStore.setPaused(paused)
                                        },
                                        onAllowlistToggle = { pkg, enabled ->
                                            val updated = if (enabled) allowlist + pkg else allowlist - pkg
                                            allowlist = updated
                                            settingsStore.setAllowlist(updated)
                                        }
                                    )

                                    ModernSectionCard(modifier = Modifier.padding(horizontal = 20.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    if (activeIssues.isNotEmpty()) {
                                                        StatusDot(color = MaterialTheme.colorScheme.tertiary)
                                                    }
                                                    Text(
                                                        text = "Help & troubleshooting",
                                                        style = MaterialTheme.typography.titleMedium,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text(
                                                    text = if (activeIssues.isNotEmpty()) {
                                                        "${activeIssues.size} item(s) need attention."
                                                    } else {
                                                        "Check setup status and common answers."
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            TextButton(
                                                onClick = { settingsShowHelp = true },
                                                modifier = Modifier.heightIn(min = 44.dp)
                                            ) {
                                                Text("Open")
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            when (selectedTab) {
                                0 -> {
                                    val setupReady = isNotificationListenerEnabled && isOverlayGranted && hasCalendarPermission

                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = 20.dp, vertical = 20.dp),
                                        verticalArrangement = Arrangement.spacedBy(20.dp)
                                    ) {
                                        // 1. Compact Status Header with Pause/Resume pill beside it
                                        ModernSectionCard(
                                            containerColor = if (isPaused) {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            } else {
                                                MaterialTheme.colorScheme.primaryContainer
                                            },
                                            borderColor = if (isPaused) {
                                                MaterialTheme.colorScheme.outlineVariant
                                            } else {
                                                Color(0xFFBFE3CE)
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        StatusDot(
                                                            color = if (isPaused) {
                                                                MaterialTheme.colorScheme.onSurfaceVariant
                                                            } else if (!setupReady) {
                                                                MaterialTheme.colorScheme.tertiary
                                                            } else {
                                                                MaterialTheme.colorScheme.primary
                                                            }
                                                        )
                                                        Text(
                                                            text = when {
                                                                isPaused -> "ScreenSense is paused"
                                                                !setupReady -> "One step left"
                                                                else -> "ScreenSense is ready"
                                                            },
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    }
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = when {
                                                            isPaused -> "Tap Resume whenever you want alerts checked again."
                                                            privateModeOnly -> "Running on your phone only."
                                                            else -> "Spotting plans, bills, and tickets."
                                                        },
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                if (isPaused) {
                                                    Button(
                                                        onClick = {
                                                            isPaused = false
                                                            settingsStore.setPaused(false)
                                                        },
                                                        shape = RoundedCornerShape(999.dp),
                                                        modifier = Modifier.heightIn(min = 44.dp)
                                                    ) {
                                                        Text("Resume")
                                                    }
                                                } else {
                                                    OutlinedButton(
                                                        onClick = {
                                                            isPaused = true
                                                            settingsStore.setPaused(true)
                                                        },
                                                        shape = RoundedCornerShape(999.dp),
                                                        modifier = Modifier.heightIn(min = 44.dp)
                                                    ) {
                                                        Text("Pause")
                                                    }
                                                }
                                            }

                                            if (!setupReady) {
                                                Spacer(modifier = Modifier.height(12.dp))
                                                Button(
                                                    onClick = {
                                                        when {
                                                            !isNotificationListenerEnabled -> {
                                                                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                                            }
                                                            !isOverlayGranted -> {
                                                                startActivity(
                                                                    Intent(
                                                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                                        Uri.parse("package:$packageName")
                                                                    )
                                                                )
                                                            }
                                                            else -> requestCalendarOrOpenSettings()
                                                        }
                                                    },
                                                    shape = RoundedCornerShape(999.dp),
                                                    modifier = Modifier.heightIn(min = 44.dp)
                                                ) {
                                                    Text(
                                                        when {
                                                            !isNotificationListenerEnabled -> "Turn on message alerts"
                                                            !isOverlayGranted -> "Allow popups"
                                                            else -> "Allow calendar access"
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        // 2. Quiet warning banner ONLY when permissions/battery need attention
                                        if (activeIssues.isNotEmpty()) {
                                            ModernSectionCard {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                                        Text(
                                                            text = activeIssues.first().title,
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                        Spacer(modifier = Modifier.height(2.dp))
                                                        Text(
                                                            text = if (activeIssues.size > 1) {
                                                                "+${activeIssues.size - 1} more note in Help."
                                                            } else {
                                                                activeIssues.first().howToFix
                                                            },
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                    OutlinedButton(
                                                        onClick = {
                                                            showSettings = true
                                                            settingsShowHelp = true
                                                        },
                                                        shape = RoundedCornerShape(999.dp),
                                                        modifier = Modifier.heightIn(min = 44.dp)
                                                    ) {
                                                        Text("Help")
                                                    }
                                                }
                                            }
                                        }

                                        // 3. Caught today preview (latest 3 pending items + View all -> Saved)
                                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Caught today",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                if (pendingPreview.isNotEmpty()) {
                                                    TextButton(
                                                        onClick = { selectedTab = 1 },
                                                        modifier = Modifier.heightIn(min = 44.dp)
                                                    ) {
                                                        Text("View all")
                                                    }
                                                }
                                            }

                                            if (pendingPreview.isNotEmpty()) {
                                                for (item in pendingPreview) {
                                                    val appName = appLabelMap[item.sourcePackage]
                                                        ?: if (item.sourcePackage.startsWith("android.sharesheet")) "Shared file" else "Message"
                                                    ModernSectionCard {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                                Text(
                                                                    text = "$appName · ${item.senderLabel}",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                Spacer(modifier = Modifier.height(2.dp))
                                                                Text(
                                                                    text = item.title,
                                                                    style = MaterialTheme.typography.titleSmall,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                Spacer(modifier = Modifier.height(2.dp))
                                                                Text(
                                                                    text = istShortFormatter.format(Instant.ofEpochMilli(item.createdAtMs)),
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }
                                                            TextButton(
                                                                onClick = { selectedTab = 1 },
                                                                modifier = Modifier.heightIn(min = 44.dp)
                                                            ) {
                                                                Text("Open")
                                                            }
                                                        }
                                                    }
                                                }

                                                OutlinedButton(
                                                    onClick = {
                                                        pickDocumentLauncher.launch(arrayOf("application/pdf", "image/*"))
                                                    },
                                                    shape = RoundedCornerShape(999.dp),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 44.dp)
                                                ) {
                                                    Text("Scan PDF, bill, or schedule")
                                                }
                                            } else {
                                                // 4. Friendly empty state + primary scan CTA
                                                ModernSectionCard {
                                                    Text(
                                                        text = "Nothing caught yet",
                                                        style = MaterialTheme.typography.titleMedium,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    Text(
                                                        text = "New bills, tickets, and invites from your chats appear here, or scan any PDF, bill, or multi-date schedule.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Spacer(modifier = Modifier.height(14.dp))
                                                    Button(
                                                        onClick = {
                                                            pickDocumentLauncher.launch(arrayOf("application/pdf", "image/*"))
                                                        },
                                                        shape = RoundedCornerShape(999.dp),
                                                        modifier = Modifier.heightIn(min = 44.dp)
                                                    ) {
                                                        Text("Scan PDF, bill, or schedule")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                1 -> {
                                    VaultSearchScreen(
                                        query = vaultQuery,
                                        selectedCategory = vaultCategory,
                                        selectedStatusFilter = vaultStatusFilter,
                                        indexedCount = vaultCount,
                                        answer = vaultAnswer,
                                        vaultItems = vaultItems,
                                        isSearching = vaultSearching,
                                        onQueryChange = { vaultQuery = it },
                                        onCategoryChange = { vaultCategory = it },
                                        onStatusFilterChange = { vaultStatusFilter = it },
                                        onToggleStatusClick = { citation, nextStatus ->
                                            uiScope.launch {
                                                val nowMs = System.currentTimeMillis()
                                                app.captureStatusRepository.updateCaptureStatus(
                                                    id = citation.sourceId,
                                                    status = nextStatus,
                                                    completedAtMs = if (nextStatus == CaptureStatus.PENDING) null else nowMs
                                                )
                                                vaultItems = app.vaultStore.listByFilter(
                                                    VaultQueryFilter(
                                                        category = vaultCategory,
                                                        statusFilter = vaultStatusFilter
                                                    )
                                                )
                                                if (vaultQuery.isNotBlank()) {
                                                    vaultAnswer = app.vaultQaEngine.ask(
                                                        query = vaultQuery,
                                                        filter = VaultQueryFilter(
                                                            category = vaultCategory,
                                                            statusFilter = vaultStatusFilter
                                                        )
                                                    )
                                                }
                                            }
                                        },
                                        onSearchClick = {
                                            uiScope.launch {
                                                vaultSearching = true
                                                vaultAnswer = app.vaultQaEngine.ask(
                                                    query = vaultQuery,
                                                    filter = VaultQueryFilter(
                                                        category = vaultCategory,
                                                        statusFilter = vaultStatusFilter
                                                    )
                                                )
                                                vaultCount = app.vaultStore.count()
                                                vaultSearching = false
                                            }
                                        }
                                    )
                                }

                                2 -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(vertical = 20.dp),
                                        verticalArrangement = Arrangement.spacedBy(20.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                                            Text(
                                                text = "Trusted people",
                                                style = MaterialTheme.typography.headlineSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = "Save someone once to unlock quick 1-tap UPI links.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        TrustedUpiContactsSection(
                                            availableApps = supportedApps,
                                            contacts = trustedUpiContacts.map { entity ->
                                                TrustedUpiContactUiItem(
                                                    id = entity.id,
                                                    sourcePackage = entity.sourcePackage,
                                                    sourceAppLabel = appLabelMap[entity.sourcePackage] ?: entity.sourcePackage,
                                                    senderLabel = entity.senderLabel,
                                                    displayName = entity.displayName,
                                                    phoneNumber = entity.phoneNumber,
                                                    vpa = entity.vpa
                                                )
                                            },
                                            installedUpiApps = installedUpiApps,
                                            selectedUpiAppPackage = preferredUpiApp,
                                            onSelectUpiApp = { pkg ->
                                                preferredUpiApp = pkg
                                                settingsStore.setPreferredUpiPackage(pkg)
                                            },
                                            importedDraft = importedContactState,
                                            onImportFromContactsClick = {
                                                val pickIntent = Intent(
                                                    Intent.ACTION_PICK,
                                                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                                                )
                                                pickContactLauncher.launch(pickIntent)
                                            },
                                            onSaveContact = { id, pkg, sender, displayName, phoneNumber, vpa ->
                                                uiScope.launch(Dispatchers.IO) {
                                                    db.trustedUpiContactDao().insertValidated(
                                                        TrustedUpiContactEntity(
                                                            id = id,
                                                            sourcePackage = pkg,
                                                            senderLabel = sender,
                                                            displayName = displayName,
                                                            phoneNumber = phoneNumber,
                                                            vpa = vpa,
                                                            verifiedAtMs = System.currentTimeMillis()
                                                        )
                                                    )
                                                }
                                            },
                                            onRemoveContact = { contactId ->
                                                uiScope.launch(Dispatchers.IO) {
                                                    db.trustedUpiContactDao().deleteById(contactId)
                                                }
                                            }
                                        )
                                    }
                                }

                                else -> {
                                    RedactedPayloadInspector(
                                        tierLabel = latestAudit?.tier ?: "ON_DEVICE",
                                        outboundBytes = latestAudit?.outboundBytes ?: 0L,
                                        inboundBytes = latestAudit?.inboundBytes ?: 0L,
                                        statusCode = latestAudit?.statusCode ?: 0,
                                        exactWireJson = latestAudit?.redactedPreview.orEmpty(),
                                        cloudCallsUsed = settingsStore.getCurrentMonthCloudCalls(),
                                        monthlyCloudQuota = settingsStore.getMonthlyCloudQuota()
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_MODEL_URL =
            "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm"
        const val DEFAULT_MODEL_SHA256 =
            "c5f39b4191926786c3e6668b62af4d6eb15248dfc7a5348252a9b406f33f2108"
    }
}
