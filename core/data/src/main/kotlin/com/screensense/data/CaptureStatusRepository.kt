package com.screensense.data

import com.screensense.domain.vault.CaptureStatus
import com.screensense.domain.vault.MemoryVaultRepository

/**
 * Coordinates capture completion status updates (`PENDING` / `DONE` / `PAID`)
 * across both Room (`action_history`) and ObjectBox (`VaultEntity`).
 */
class CaptureStatusRepository(
    private val database: ScreenSenseDatabase,
    private val vaultRepository: MemoryVaultRepository
) {
    suspend fun updateCaptureStatus(
        id: String,
        status: CaptureStatus,
        completedAtMs: Long?
    ) {
        val resolvedCompletedMs = if (status == CaptureStatus.PENDING) null else (completedAtMs ?: System.currentTimeMillis())
        database.actionHistoryDao().updateCaptureStatus(
            id = id,
            status = status.name,
            completedAtMs = resolvedCompletedMs
        )
        vaultRepository.updateStatus(
            sourceId = id,
            status = status,
            completedAtMs = resolvedCompletedMs
        )
    }
}
