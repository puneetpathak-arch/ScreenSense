package com.screensense.app

import android.app.Application
import android.util.Log
import android.widget.Toast
import androidx.room.Room
import com.screensense.app.calendar.AndroidActionExecutor
import com.screensense.app.calendar.AndroidCalendarConflictChecker
import com.screensense.app.inference.LiteRtLmBackend
import com.screensense.app.overlay.FloatingPillOverlayHost
import com.screensense.app.platform.MemoryAndThermalMonitor
import com.screensense.app.platform.ModelDownloadManager
import com.screensense.capture.ScreenSenseNotificationListener
import com.screensense.data.ActionHistoryEntity
import com.screensense.data.AuditLogEntity
import com.screensense.data.EncryptedSettingsStore
import com.screensense.data.MuteRuleEntity
import com.screensense.data.ObjectBoxVaultStore
import com.screensense.data.ScreenSenseDatabase
import com.screensense.domain.action.LocalUnmasker
import com.screensense.domain.action.SafetyPolicy
import com.screensense.domain.model.ExtractionEngine
import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.PowerMode
import com.screensense.domain.model.RawSignal
import com.screensense.domain.model.Tier
import com.screensense.gatekeeper.GatekeeperPipeline
import com.screensense.inference.CloudEngine
import com.screensense.inference.DeviceHeadroom
import com.screensense.inference.GeminiCloudEngine
import com.screensense.inference.GroqCloudEngine
import com.screensense.inference.HashingEmbedder
import com.screensense.inference.LocalEngine
import com.screensense.inference.LocalSessionManager
import com.screensense.inference.RoutedExtraction
import com.screensense.inference.TierRouter
import com.screensense.inference.VaultQaEngine
import com.screensense.platform.NetworkByteTracker
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Wires the Phase 1 vertical slice end-to-end:
 * L2 (NotificationListener) -> L3 (GatekeeperPipeline) -> L4 (GeminiCloudEngine/CloudEngine)
 * -> L5 (LocalUnmasker + CalendarConflictChecker + SafetyPolicy) -> L1 (FloatingPillOverlayHost)
 * -> L6 (Room DB + EncryptedSettingsStore) + L7 (NetworkByteTracker).
 */
class ScreenSenseApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settingsStore: EncryptedSettingsStore
        private set
    lateinit var database: ScreenSenseDatabase
        private set
    lateinit var byteTracker: NetworkByteTracker
        private set

    private lateinit var gatekeeper: GatekeeperPipeline
    private lateinit var engine: ExtractionEngine
    lateinit var localEngine: LocalEngine
        private set
    lateinit var localSessionManager: LocalSessionManager
        private set
    lateinit var vaultStore: ObjectBoxVaultStore
        private set
    lateinit var vaultQaEngine: VaultQaEngine
        private set
    lateinit var memoryMonitor: MemoryAndThermalMonitor
        private set
    private lateinit var conflictChecker: AndroidCalendarConflictChecker
    private lateinit var actionExecutor: AndroidActionExecutor
    private lateinit var overlayHost: FloatingPillOverlayHost

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)

        settingsStore = EncryptedSettingsStore(this)
        database = Room.databaseBuilder(
            this,
            ScreenSenseDatabase::class.java,
            ScreenSenseDatabase.DATABASE_NAME
        ).build()

        byteTracker = NetworkByteTracker(
            onTransfer = { record ->
                appScope.launch(Dispatchers.IO) {
                    database.auditLogDao().insertCapped(
                        AuditLogEntity(
                            timestampMs = record.timestampMs,
                            tier = "CLOUD",
                            outboundBytes = record.requestBytes,
                            inboundBytes = record.responseBytes,
                            statusCode = record.statusCode,
                            redactedPreview = record.requestBodyPreview
                        )
                    )
                }
            }
        )

        gatekeeper = GatekeeperPipeline()
        engine = when (BuildConfig.CLOUD_LLM_PROVIDER.lowercase()) {
            "gemini" -> GeminiCloudEngine(
                endpointUrl = BuildConfig.CLOUD_LLM_ENDPOINT,
                apiKey = BuildConfig.CLOUD_LLM_API_KEY,
                byteTracker = byteTracker
            )
            "groq" -> GroqCloudEngine(
                endpointUrl = BuildConfig.CLOUD_LLM_ENDPOINT,
                apiKey = BuildConfig.CLOUD_LLM_API_KEY,
                model = GroqCloudEngine.DEFAULT_MODEL,
                byteTracker = byteTracker
            )
            else -> CloudEngine(
                endpointUrl = BuildConfig.CLOUD_LLM_ENDPOINT,
                byteTracker = byteTracker,
                apiKeyProvider = { BuildConfig.CLOUD_LLM_API_KEY }
            )
        }

        val liteRtBackend = LiteRtLmBackend()
        localEngine = LocalEngine(
            modelFileProvider = {
                ModelDownloadManager.modelFile(this).takeIf { it.exists() }
            },
            backend = liteRtBackend
        )
        localSessionManager = LocalSessionManager(
            scope = appScope,
            idleTimeoutMs = LocalSessionManager.DEFAULT_IDLE_TIMEOUT_MS,
            onRelease = { localEngine.release() }
        )
        vaultStore = ObjectBoxVaultStore(this)
        vaultQaEngine = VaultQaEngine(
            repository = vaultStore,
            embedder = HashingEmbedder(),
            localBackend = liteRtBackend,
            isLocalLoaded = { localEngine.isLoaded() }
        )
        memoryMonitor = MemoryAndThermalMonitor(
            context = this,
            onMemoryPressureRelease = {
                localSessionManager.onThermalThrottled()
            }
        ).also { it.start() }

        conflictChecker = AndroidCalendarConflictChecker(this)
        actionExecutor = AndroidActionExecutor(this)
        overlayHost = FloatingPillOverlayHost(this)

        ScreenSenseNotificationListener.onServiceAttached = { listener ->
            listener.allowlistProvider = { settingsStore.getAllowlist() }
            listener.isPausedProvider = { settingsStore.isPaused() }
            listener.onSignalAccepted = { signal ->
                appScope.launch { handleSignal(signal) }
            }
            Log.i(TAG, "NotificationListener attached to Phase 1 pipeline")
        }
    }

    suspend fun extractViaTierRouter(signal: GatedSignal, privateModeOnly: Boolean = false): RoutedExtraction {
        val mem = memoryMonitor.getMemorySnapshot()
        val headroom = DeviceHeadroom(
            privateModeOnly = privateModeOnly,
            totalRamBytes = mem.totalRamBytes,
            availMemBytes = mem.availMemBytes,
            lowMemoryFlag = mem.lowMemoryFlag,
            modelReady = ModelDownloadManager.isModelReady(this),
            thermalAllowsLocal = memoryMonitor.thermalAllowsLocal.value
        )
        val routed = TierRouter.routeAndExtract(
            signal = signal,
            headroom = headroom,
            localEngine = localEngine,
            cloudEngine = engine
        )
        if (routed.selectedTier == Tier.ON_DEVICE) {
            val requestedMode = runCatching {
                PowerMode.valueOf(settingsStore.getPowerModeName())
            }.getOrDefault(PowerMode.ON_DEMAND)
            localSessionManager.onExtractionFinished(
                requestedMode = requestedMode,
                thermalAllowsLocal = memoryMonitor.thermalAllowsLocal.value
            )
            database.auditLogDao().insertCapped(
                AuditLogEntity(
                    timestampMs = System.currentTimeMillis(),
                    tier = Tier.ON_DEVICE.name,
                    outboundBytes = 0L,
                    inboundBytes = 0L,
                    statusCode = 200,
                    redactedPreview = "(ON_DEVICE local inference · 0 B sent)"
                )
            )
        }
        return routed
    }

    fun replaySignalForDebug(signal: RawSignal) {
        appScope.launch { handleSignal(signal) }
    }

    suspend fun extractWithExplicitCloudApproval(signal: GatedSignal): ParsedResult {
        return engine.extract(signal)
    }

    private suspend fun handleSignal(signal: RawSignal) {
        val now = System.currentTimeMillis()
        val activeMutes = database.muteRuleDao().countActiveRules(
            pkg = signal.sourcePackage,
            sender = signal.senderLabel,
            nowMs = now
        )
        if (activeMutes > 0) {
            Log.d(TAG, "Suppressed muted sender=${signal.senderLabel} pkg=${signal.sourcePackage}")
            return
        }

        val gated = gatekeeper.process(signal) ?: run {
            Log.d(TAG, "Signal dropped by L3 gatekeeper")
            return
        }

        val privateModeOnly = settingsStore.isPrivateModeOnly()
        val mem = memoryMonitor.getMemorySnapshot()
        val expectedTier = TierRouter.selectEngine(
            privateModeOnly = privateModeOnly,
            totalRamBytes = mem.totalRamBytes,
            availMemBytes = mem.availMemBytes,
            lowMemoryFlag = mem.lowMemoryFlag,
            modelReady = ModelDownloadManager.isModelReady(this),
            thermalAllowsLocal = memoryMonitor.thermalAllowsLocal.value
        )
        if (expectedTier == Tier.CLOUD) {
            if (!settingsStore.hasCloudQuotaRemaining()) {
                Log.w(TAG, "Monthly cloud quota exhausted")
                return
            }
            settingsStore.recordCloudCall()
        }

        val routed = extractViaTierRouter(gated, privateModeOnly = privateModeOnly)
        val rawResult = routed.result
        Log.i(
            TAG,
            "FlowA tier=${routed.selectedTier} result=${rawResult::class.simpleName} " +
                "confidence=${rawResult.confidence} latencyMs=${rawResult.latencyMs} coldLoadMs=${localEngine.lastColdLoadMs}"
        )
        val unmasked = LocalUnmasker.unmask(rawResult, gated.placeholderMap)

        val conflicts = if (unmasked is ParsedResult.Event) {
            try {
                conflictChecker.findConflicts(unmasked.startEpochMs, unmasked.endEpochMs)
            } catch (e: SecurityException) {
                Log.w(TAG, "READ_CALENDAR permission missing for conflict check")
                emptyList()
            }
        } else {
            emptyList()
        }

        val appLabel = appDisplayName(signal.sourcePackage)
        val proposal = SafetyPolicy.buildProposal(
            signal = signal,
            sourceAppLabel = appLabel,
            result = unmasked,
            conflicts = conflicts,
            rawContainedPaymentRecipient = gated.placeholderMap.keys.any { it.startsWith("<UPI_") }
        )

        overlayHost.show(
            proposal = proposal,
            onAddClick = {
                Log.i(TAG, "onAddClick resultType=${proposal.result::class.simpleName}")
                val event = proposal.result as? ParsedResult.Event
                if (event != null) {
                    appScope.launch(Dispatchers.Main.immediate) {
                        val actionResult = actionExecutor.insertCalendarEvent(
                            event = event,
                            sourcePackage = signal.sourcePackage,
                            senderLabel = signal.senderLabel,
                            userConfirmedTap = true
                        )
                        Log.i(TAG, "insertCalendarEvent -> $actionResult")
                        logHistory(signal, proposal.result, "APPROVED")
                    }
                } else {
                    Log.w(TAG, "Non-Event proposal tapped (${proposal.result::class.simpleName}); no Calendar insert")
                    Toast.makeText(
                        this@ScreenSenseApp,
                        "Saved to history (${proposal.result::class.simpleName}) — not a Calendar event",
                        Toast.LENGTH_SHORT
                    ).show()
                    appScope.launch(Dispatchers.IO) {
                        logHistory(signal, proposal.result, "APPROVED")
                    }
                }
            },
            onMuteClick = {
                appScope.launch(Dispatchers.IO) {
                    database.muteRuleDao().insert(
                        MuteRuleEntity(
                            sourcePackage = signal.sourcePackage,
                            senderLabel = signal.senderLabel,
                            mutedUntilMs = Long.MAX_VALUE
                        )
                    )
                    logHistory(signal, proposal.result, "MUTED")
                }
            },
            onDismissClick = {
                appScope.launch(Dispatchers.IO) {
                    logHistory(signal, proposal.result, "DISMISSED")
                }
            }
        )
    }

    suspend fun indexCaptureInVault(signal: RawSignal, result: ParsedResult) {
        val (category, title) = when (result) {
            is ParsedResult.Event -> "EVENT" to result.title
            is ParsedResult.Bill -> "BILL" to (result.biller ?: "Bill${result.amountInr?.let { " ₹$it" }.orEmpty()}")
            is ParsedResult.Ticket -> "TICKET" to "${result.provider ?: "Ticket"}${result.pnr?.let { " $it" }.orEmpty()}"
            is ParsedResult.Task -> "TASK" to result.summary
            is ParsedResult.NeedsManualEdit -> return
        }
        vaultQaEngine.indexCapture(
            sourceId = signal.id,
            sourcePackage = signal.sourcePackage,
            senderLabel = signal.senderLabel,
            category = category,
            title = title,
            content = signal.text,
            createdAtMs = signal.messageTimestampMs
        )
    }

    private suspend fun logHistory(signal: RawSignal, result: ParsedResult, feedback: String) {
        if (feedback == "APPROVED") {
            indexCaptureInVault(signal, result)
        }
        val (category, title) = when (result) {
            is ParsedResult.Event -> "EVENT" to result.title
            is ParsedResult.Bill -> "BILL" to (result.biller ?: "Bill")
            is ParsedResult.Ticket -> "TICKET" to (result.provider ?: "Ticket")
            is ParsedResult.Task -> "TASK" to result.summary
            is ParsedResult.NeedsManualEdit -> "NEEDS_MANUAL_EDIT" to result.reason
        }
        database.actionHistoryDao().insert(
            ActionHistoryEntity(
                signalId = signal.id,
                sourcePackage = signal.sourcePackage,
                senderLabel = signal.senderLabel,
                category = category,
                title = title,
                tier = result.tier.name,
                confidence = result.confidence,
                userFeedback = feedback,
                createdAtMs = System.currentTimeMillis()
            )
        )
    }

    private fun appDisplayName(pkg: String): String = when (pkg) {
        "com.whatsapp" -> "WhatsApp"
        "com.whatsapp.w4b" -> "WhatsApp Business"
        "org.telegram.messenger" -> "Telegram"
        "com.google.android.apps.messaging" -> "Google Messages"
        else -> pkg
    }

    override fun onTerminate() {
        memoryMonitor.stop()
        localSessionManager.cancelTimer()
        appScope.launch {
            localEngine.release()
            vaultStore.close()
        }
        super.onTerminate()
    }

    companion object {
        private const val TAG = "ScreenSenseApp"
    }
}
