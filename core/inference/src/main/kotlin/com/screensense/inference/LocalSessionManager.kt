package com.screensense.inference

import com.screensense.domain.model.PowerMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Coordinates [LocalEngine] warm-session lifecycle between `ON_DEMAND` and `INSTANT_ASSIST`.
 *
 * - `ON_DEMAND` (default): calls `onRelease()` immediately after every extraction.
 * - `INSTANT_ASSIST`: schedules `onRelease()` after [idleTimeoutMs] (default `50_000 ms`,
 *   within the 45–60 s Phase 3 spec) and cancels/resets the timer on new activity.
 * - Auto-downgrades to `ON_DEMAND` whenever `thermalAllowsLocal == false` (`ThermalStatus >= MODERATE`).
 */
class LocalSessionManager(
    private val scope: CoroutineScope,
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    private val onRelease: suspend () -> Unit
) {
    private var idleJob: Job? = null

    fun effectiveMode(requestedMode: PowerMode, thermalAllowsLocal: Boolean): PowerMode {
        return if (!thermalAllowsLocal) PowerMode.ON_DEMAND else requestedMode
    }

    @Synchronized
    fun onExtractionFinished(requestedMode: PowerMode, thermalAllowsLocal: Boolean) {
        idleJob?.cancel()
        idleJob = null

        val effective = effectiveMode(requestedMode, thermalAllowsLocal)
        if (effective == PowerMode.ON_DEMAND) {
            scope.launch { onRelease() }
        } else {
            idleJob = scope.launch {
                delay(idleTimeoutMs)
                onRelease()
            }
        }
    }

    @Synchronized
    fun onThermalThrottled() {
        idleJob?.cancel()
        idleJob = null
        scope.launch { onRelease() }
    }

    @Synchronized
    fun cancelTimer() {
        idleJob?.cancel()
        idleJob = null
    }

    companion object {
        const val DEFAULT_IDLE_TIMEOUT_MS: Long = 50_000L // 50 s (within 45-60 s spec)
    }
}
