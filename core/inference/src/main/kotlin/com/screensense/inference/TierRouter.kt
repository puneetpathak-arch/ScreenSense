package com.screensense.inference

import com.screensense.domain.model.GatedSignal
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier

data class DeviceHeadroom(
    val privateModeOnly: Boolean,
    val totalRamBytes: Long,
    val availMemBytes: Long,
    val lowMemoryFlag: Boolean,
    val modelReady: Boolean,
    val thermalAllowsLocal: Boolean,
    val preferCloud: Boolean = false
)

data class RoutedExtraction(
    val result: ParsedResult,
    val selectedTier: Tier,
    val promptCloudFallbackAfterLocalFailure: Boolean = false
)

/**
 * Deterministic routing gate between `ON_DEVICE` and `CLOUD` (ARCHITECTURE.md §4).
 *
 * RULES.md §4.7:
 * - When `privateModeOnly == true`, NEVER silently fall back to `CloudEngine`.
 * - On `LocalEngine` OOM/failure, call `release()`, return `NeedsManualEdit`, and
 *   ask the user before any cloud fallback (when `!privateModeOnly`).
 */
object TierRouter {
    const val MIN_TOTAL_RAM_BYTES: Long = 7_500_000_000L // ~8 GB nominal devices
    const val MIN_AVAIL_MEM_BYTES: Long = 2_200_000_000L // tuned during Phase 2 profiling

    fun selectEngine(
        privateModeOnly: Boolean,
        totalRamBytes: Long,
        availMemBytes: Long,
        lowMemoryFlag: Boolean,
        modelReady: Boolean,
        thermalAllowsLocal: Boolean,
        preferCloud: Boolean = false
    ): Tier {
        if (privateModeOnly) return Tier.ON_DEVICE
        if (preferCloud) return Tier.CLOUD
        val isFlagshipRam = totalRamBytes >= MIN_TOTAL_RAM_BYTES
        val hasHeadroom = availMemBytes >= MIN_AVAIL_MEM_BYTES
        return if (isFlagshipRam && hasHeadroom && !lowMemoryFlag && modelReady && thermalAllowsLocal) {
            Tier.ON_DEVICE
        } else {
            Tier.CLOUD
        }
    }

    fun selectEngine(headroom: DeviceHeadroom): Tier = selectEngine(
        privateModeOnly = headroom.privateModeOnly,
        totalRamBytes = headroom.totalRamBytes,
        availMemBytes = headroom.availMemBytes,
        lowMemoryFlag = headroom.lowMemoryFlag,
        modelReady = headroom.modelReady,
        thermalAllowsLocal = headroom.thermalAllowsLocal,
        preferCloud = headroom.preferCloud
    )

    /**
     * Routes a single [GatedSignal] according to [headroom] and enforces zero silent
     * privacy downgrades on LocalEngine failure/OOM.
     */
    suspend fun routeAndExtract(
        signal: GatedSignal,
        headroom: DeviceHeadroom,
        localEngine: LocalEngine,
        cloudEngine: com.screensense.domain.model.ExtractionEngine
    ): RoutedExtraction {
        val selected = selectEngine(headroom)
        if (selected == Tier.ON_DEVICE) {
            val localResult = localEngine.extract(signal)
            if (localResult is ParsedResult.NeedsManualEdit) {
                if (localResult.reason.startsWith("LOCAL_ENGINE_FAILURE")) {
                    localEngine.release()
                }
                return RoutedExtraction(
                    result = localResult,
                    selectedTier = Tier.ON_DEVICE,
                    promptCloudFallbackAfterLocalFailure = !headroom.privateModeOnly
                )
            }
            return RoutedExtraction(
                result = localResult,
                selectedTier = Tier.ON_DEVICE,
                promptCloudFallbackAfterLocalFailure = false
            )
        } else {
            val cloudResult = cloudEngine.extract(signal)
            if (cloudResult is ParsedResult.NeedsManualEdit &&
                isCloudFailureReason(cloudResult.reason) &&
                headroom.modelReady &&
                headroom.thermalAllowsLocal
            ) {
                val fallback = localEngine.extract(signal)
                if (fallback !is ParsedResult.NeedsManualEdit) {
                    return RoutedExtraction(result = fallback, selectedTier = Tier.ON_DEVICE)
                }
            }
            return RoutedExtraction(result = cloudResult, selectedTier = Tier.CLOUD)
        }
    }

    private fun isCloudFailureReason(reason: String): Boolean {
        return reason.startsWith("Network error") ||
            reason.startsWith("HTTP ") ||
            reason.startsWith("Cloud API key") ||
            reason.startsWith("Cloud endpoint") ||
            reason.startsWith("Missing JSON") ||
            reason.startsWith("Empty response") ||
            reason.startsWith("Schema validation failed") ||
            reason.startsWith("Unexpected ")
    }
}
