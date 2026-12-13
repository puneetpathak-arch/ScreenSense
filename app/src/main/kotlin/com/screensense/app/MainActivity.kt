package com.screensense.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.screensense.app.platform.ModelDownloadManager
import com.screensense.capture.ScreenSenseNotificationListener
import com.screensense.domain.model.PowerMode
import com.screensense.domain.vault.VaultAnswer
import com.screensense.domain.vault.VaultQueryFilter
import com.screensense.ui.ModelDownloadCard
import com.screensense.ui.ModelDownloadUiState
import com.screensense.ui.OemSurvivalScreen
import com.screensense.ui.OemSurvivalUiState
import com.screensense.ui.RedactedPayloadInspector
import com.screensense.ui.SettingsScreen
import com.screensense.ui.SettingsUiState
import com.screensense.ui.VaultSearchScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val requestCalendarPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* handled via system prompt */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as ScreenSenseApp
        val settingsStore = app.settingsStore
        val db = app.database

        val supportedApps = listOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "org.telegram.messenger" to "Telegram",
            "com.google.android.apps.messaging" to "Google Messages"
        )

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var selectedTab by remember { mutableIntStateOf(0) }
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
                    val workInfos by ModelDownloadManager.observeDownloadWork(this@MainActivity).collectAsState(initial = emptyList())
                    val activeWork = workInfos.firstOrNull()
                    val isDownloading = activeWork?.state == androidx.work.WorkInfo.State.RUNNING ||
                        activeWork?.state == androidx.work.WorkInfo.State.ENQUEUED
                    val downloadPct = activeWork?.progress?.getInt(ModelDownloadManager.KEY_PROGRESS_PCT, 0) ?: 0
                    val auditLogs by app.database.auditLogDao().observeRecent().collectAsState(initial = emptyList())
                    val latestAudit = auditLogs.firstOrNull()
                    val uiScope = rememberCoroutineScope()
                    var vaultQuery by remember { mutableStateOf("") }
                    var vaultCategory by remember { mutableStateOf<String?>(null) }
                    var vaultCount by remember { mutableLongStateOf(0L) }
                    var vaultAnswer by remember { mutableStateOf<VaultAnswer?>(null) }
                    var vaultSearching by remember { mutableStateOf(false) }

                    LaunchedEffect(selectedTab) {
                        if (selectedTab == 3) {
                            vaultCount = app.vaultStore.count()
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                    ) {
                        TabRow(selectedTabIndex = selectedTab) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text("Settings") }
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text("Inspector") }
                            )
                            Tab(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                text = { Text("Survival") }
                            )
                            Tab(
                                selected = selectedTab == 3,
                                onClick = { selectedTab = 3 },
                                text = { Text("Vault") }
                            )
                        }

                        if (selectedTab == 0) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                ) {
                                    Button(onClick = {
                                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                    }) {
                                        Text("Notification Access")
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                    Button(onClick = {
                                        if (!Settings.canDrawOverlays(this@MainActivity)) {
                                            startActivity(
                                                Intent(
                                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                    Uri.parse("package:$packageName")
                                                )
                                            )
                                        } else {
                                            requestCalendarPermission.launch(Manifest.permission.READ_CALENDAR)
                                        }
                                    }) {
                                        Text("Overlay / Calendar")
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Private Mode Only (On-Device)", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            "Never fall back to CloudEngine",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = privateModeOnly,
                                        onCheckedChange = { enabled ->
                                            privateModeOnly = enabled
                                            settingsStore.setPrivateModeOnly(enabled)
                                        }
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Instant Assist (50 s Warm Local)", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            text = when {
                                                !thermalAllowsLocal -> "Auto-downgraded to On-Demand (Thermal >= Moderate)"
                                                powerMode == PowerMode.INSTANT_ASSIST -> "Keeps LocalEngine warm for 50 s"
                                                else -> "On-Demand (default: releases model immediately)"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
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
                                val effectiveModelReady = modelReady ||
                                    activeWork?.state == androidx.work.WorkInfo.State.SUCCEEDED ||
                                    ModelDownloadManager.isModelReady(this@MainActivity)
                                val sizeMb = ModelDownloadManager.modelSizeMb(this@MainActivity)
                                ModelDownloadCard(
                                    state = ModelDownloadUiState(
                                        modelReady = effectiveModelReady,
                                        isDownloading = isDownloading,
                                        progressPct = downloadPct,
                                        statusText = when {
                                            effectiveModelReady ->
                                                "Downloaded · Qwen3-0.6B.litertlm ($sizeMb MB ready offline)"
                                            isDownloading -> "Downloading (${activeWork.state.name})..."
                                            else -> "Not downloaded (~585 MB Qwen3-0.6B)"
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
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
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
                            }
                        } else if (selectedTab == 1) {
                            RedactedPayloadInspector(
                                tierLabel = latestAudit?.tier ?: "Cloud (privacy-minimized)",
                                outboundBytes = latestAudit?.outboundBytes ?: 0L,
                                inboundBytes = latestAudit?.inboundBytes ?: 0L,
                                statusCode = latestAudit?.statusCode ?: 0,
                                exactWireJson = latestAudit?.redactedPreview.orEmpty()
                            )
                        } else if (selectedTab == 2) {
                            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                            val enabledListeners = Settings.Secure.getString(
                                contentResolver,
                                "enabled_notification_listeners"
                            ).orEmpty()
                            val listenerComponent = ComponentName(
                                this@MainActivity,
                                ScreenSenseNotificationListener::class.java
                            ).flattenToString()

                            OemSurvivalScreen(
                                state = OemSurvivalUiState(
                                    manufacturer = Build.MANUFACTURER,
                                    model = Build.MODEL,
                                    isBatteryOptimizationExempt = pm.isIgnoringBatteryOptimizations(packageName),
                                    isNotificationListenerEnabled = enabledListeners.contains(listenerComponent),
                                    isOverlayGranted = Settings.canDrawOverlays(this@MainActivity)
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
                                }
                            )
                        } else {
                            VaultSearchScreen(
                                query = vaultQuery,
                                selectedCategory = vaultCategory,
                                indexedCount = vaultCount,
                                answer = vaultAnswer,
                                isSearching = vaultSearching,
                                onQueryChange = { vaultQuery = it },
                                onCategoryChange = { vaultCategory = it },
                                onSearchClick = {
                                    uiScope.launch {
                                        vaultSearching = true
                                        vaultAnswer = app.vaultQaEngine.ask(
                                            query = vaultQuery,
                                            filter = VaultQueryFilter(category = vaultCategory)
                                        )
                                        vaultCount = app.vaultStore.count()
                                        vaultSearching = false
                                    }
                                }
                            )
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
