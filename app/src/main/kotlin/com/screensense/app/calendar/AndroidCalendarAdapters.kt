package com.screensense.app.calendar

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import com.screensense.domain.action.ActionExecutor
import com.screensense.domain.action.ActionResult
import com.screensense.domain.action.CalendarConflict
import com.screensense.domain.action.CalendarConflictChecker
import com.screensense.domain.model.ParsedResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Read-only Calendar conflict checker backed by `CalendarContract.Instances`.
 */
class AndroidCalendarConflictChecker(
    private val context: Context
) : CalendarConflictChecker {

    override suspend fun findConflicts(startEpochMs: Long, endEpochMs: Long): List<CalendarConflict> =
        withContext(Dispatchers.IO) {
            val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(builder, startEpochMs)
            ContentUris.appendId(builder, endEpochMs)

            val projection = arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END
            )

            val conflicts = mutableListOf<CalendarConflict>()
            context.contentResolver.query(
                builder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    conflicts.add(
                        CalendarConflict(
                            eventId = cursor.getLong(0),
                            title = cursor.getString(1) ?: "Busy",
                            startEpochMs = cursor.getLong(2),
                            endEpochMs = cursor.getLong(3)
                        )
                    )
                }
            }
            conflicts
        }
}

/**
 * Tap-only Calendar intent handoff.
 * RULES.md §4.1: Refuses to launch any intent unless `userConfirmedTap == true`.
 */
class AndroidActionExecutor(
    private val context: Context
) : ActionExecutor {

    override suspend fun insertCalendarEvent(
        event: ParsedResult.Event,
        sourcePackage: String,
        senderLabel: String,
        userConfirmedTap: Boolean
    ): ActionResult {
        if (!userConfirmedTap) {
            return ActionResult.Ignored("Blocked: Calendar insert requires explicit user tap")
        }
        return try {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, event.title)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.startEpochMs)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.endEpochMs)
                event.location?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
                putExtra(
                    CalendarContract.Events.DESCRIPTION,
                    "Proposed by ScreenSense from $sourcePackage ($senderLabel)"
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ActionResult.Launched("Opened Google Calendar ACTION_INSERT for '${event.title}'")
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: "Failed to launch Calendar insert intent")
        }
    }

    override suspend fun editCalendarEvent(
        existingEventId: Long,
        event: ParsedResult.Event,
        userConfirmedTap: Boolean
    ): ActionResult {
        if (!userConfirmedTap) {
            return ActionResult.Ignored("Blocked: Calendar edit requires explicit user tap")
        }
        return try {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existingEventId)
            val intent = Intent(Intent.ACTION_EDIT).apply {
                data = uri
                putExtra(CalendarContract.Events.TITLE, event.title)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.startEpochMs)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.endEpochMs)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ActionResult.Launched("Opened Google Calendar ACTION_EDIT for eventId=$existingEventId")
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: "Failed to launch Calendar edit intent")
        }
    }
}
