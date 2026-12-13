package com.screensense.app.platform

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SystemMemorySnapshot(
    val totalRamBytes: Long,
    val availMemBytes: Long,
    val lowMemoryFlag: Boolean
)

/**
 * Monitors device RAM (`ActivityManager.MemoryInfo`), `ComponentCallbacks2.onTrimMemory()`,
 * and `PowerManager.OnThermalStatusChangedListener` (ARCHITECTURE.md §4 L7).
 */
class MemoryAndThermalMonitor(
    private val context: Context,
    private val onMemoryPressureRelease: () -> Unit
) : ComponentCallbacks2 {

    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val _thermalAllowsLocal = MutableStateFlow(true)
    val thermalAllowsLocal: StateFlow<Boolean> = _thermalAllowsLocal

    private val _thermalStatus = MutableStateFlow(0)
    val thermalStatus: StateFlow<Int> = _thermalStatus

    private val thermalListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        PowerManager.OnThermalStatusChangedListener { status ->
            _thermalStatus.value = status
            val allows = status < PowerManager.THERMAL_STATUS_MODERATE
            _thermalAllowsLocal.value = allows
            if (status >= PowerManager.THERMAL_STATUS_SEVERE) {
                Log.w(TAG, "Thermal status SEVERE ($status) — releasing local engine")
                onMemoryPressureRelease()
            }
        }
    } else {
        null
    }

    fun start() {
        context.registerComponentCallbacks(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalListener != null) {
            powerManager.addThermalStatusListener(thermalListener)
            _thermalStatus.value = powerManager.currentThermalStatus
            _thermalAllowsLocal.value = powerManager.currentThermalStatus < PowerManager.THERMAL_STATUS_MODERATE
        }
    }

    fun stop() {
        try {
            context.unregisterComponentCallbacks(this)
        } catch (_: Exception) {}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalListener != null) {
            try {
                powerManager.removeThermalStatusListener(thermalListener)
            } catch (_: Exception) {}
        }
    }

    fun getMemorySnapshot(): SystemMemorySnapshot {
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return SystemMemorySnapshot(
            totalRamBytes = info.totalMem,
            availMemBytes = info.availMem,
            lowMemoryFlag = info.lowMemory
        )
    }

    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            Log.w(TAG, "onTrimMemory(level=$level) — invoking LocalEngine.release()")
            onMemoryPressureRelease()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {}

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        Log.w(TAG, "onLowMemory() — invoking LocalEngine.release()")
        onMemoryPressureRelease()
    }

    companion object {
        private const val TAG = "MemoryThermalMonitor"
    }
}
