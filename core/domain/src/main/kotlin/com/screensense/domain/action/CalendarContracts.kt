package com.screensense.domain.action

import com.screensense.domain.model.ParsedResult

data class CalendarConflict(
    val eventId: Long,
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long
)

/**
 * Read-only Calendar conflict checker abstraction.
 * Android implementation queries `CalendarContract.Instances` over `[startEpochMs, endEpochMs]`.
 */
interface CalendarConflictChecker {
    suspend fun findConflicts(startEpochMs: Long, endEpochMs: Long): List<CalendarConflict>
}

sealed interface ActionResult {
    data class Launched(val description: String) : ActionResult
    data class Ignored(val reason: String) : ActionResult
    data class Failed(val reason: String) : ActionResult
}

/**
 * Tap-only external action executor.
 * RULES.md §4.1: ZERO silent external mutations — callers MUST pass `userConfirmedTap = true`
 * originating from an explicit L1 user tap.
 */
interface ActionExecutor {
    suspend fun insertCalendarEvent(
        event: ParsedResult.Event,
        sourcePackage: String,
        senderLabel: String,
        userConfirmedTap: Boolean
    ): ActionResult

    suspend fun editCalendarEvent(
        existingEventId: Long,
        event: ParsedResult.Event,
        userConfirmedTap: Boolean
    ): ActionResult

    suspend fun execute(
        command: ActionCommand,
        sourcePackage: String,
        senderLabel: String,
        userConfirmedTap: Boolean
    ): ActionResult
}
