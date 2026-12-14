package com.screensense.app.calendar

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.widget.Toast
import com.screensense.domain.action.ActionCommand
import com.screensense.domain.action.ActionExecutor
import com.screensense.domain.action.ActionResult
import com.screensense.domain.action.CalendarConflict
import com.screensense.domain.action.CalendarConflictChecker
import com.screensense.domain.action.SafetyPolicy
import com.screensense.domain.action.UpiUriBuilder
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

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
    private val context: Context,
    private val preferredUpiPackageProvider: () -> String? = { null }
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

    override suspend fun execute(
        command: ActionCommand,
        sourcePackage: String,
        senderLabel: String,
        userConfirmedTap: Boolean
    ): ActionResult {
        if (!userConfirmedTap) {
            return ActionResult.Ignored("Blocked: Action execution requires explicit user tap")
        }

        return when (command) {
            is ActionCommand.AddCalendarEvent -> insertCalendarEvent(
                event = ParsedResult.Event(
                    title = command.title,
                    startEpochMs = command.startEpochMs,
                    endEpochMs = command.endEpochMs,
                    location = command.location,
                    tier = Tier.ON_DEVICE,
                    confidence = 1.0f,
                    latencyMs = 0L
                ),
                sourcePackage = sourcePackage,
                senderLabel = senderLabel,
                userConfirmedTap = true
            )
            is ActionCommand.CopyText -> copyToClipboard(command)
            is ActionCommand.ShareSummary -> shareSummaryText(command)
            is ActionCommand.SetAlarm -> setAlarm(command)
            is ActionCommand.OpenMaps -> openMaps(command)
            is ActionCommand.OpenUpiDraft -> openUpiDraft(command)
        }
    }

    fun queryInstalledDedicatedUpiApps(): List<Pair<String, String>> {
        val pm = context.packageManager
        val upiProbe = Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay"))
        val allPackages = pm.queryIntentActivities(upiProbe, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .distinct()
        val dedicated = allPackages
            .filterNot { it.startsWith("com.whatsapp") }
            .ifEmpty { allPackages }

        val ordered = buildList {
            for (pkg in PREFERRED_UPI_PACKAGES) {
                if (pkg in dedicated && pkg !in this) add(pkg)
            }
            for (pkg in dedicated) {
                if (pkg !in this) add(pkg)
            }
        }
        return ordered.map { pkg ->
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
            pkg to label
        }
    }

    private fun openUpiDraft(command: ActionCommand.OpenUpiDraft): ActionResult {
        val preferredPkg = preferredUpiPackageProvider()?.takeIf { it.isNotBlank() }

        if (!command.vpa.isNullOrBlank()) {
            if (!SafetyPolicy.isValidVpa(command.vpa)) {
                return ActionResult.Failed("Invalid UPI VPA format")
            }
            val uri = Uri.parse(UpiUriBuilder.buildPayUri(command))
            return try {
                val targeted = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (preferredPkg != null) setPackage(preferredPkg)
                }
                context.startActivity(targeted)
                ActionResult.Launched("Opened UPI app draft for ${command.vpa}")
            } catch (_: ActivityNotFoundException) {
                if (preferredPkg != null) {
                    return try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, uri).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                        ActionResult.Launched("Opened UPI app draft for ${command.vpa}")
                    } catch (_: Exception) {
                        ActionResult.Failed("No UPI app installed to handle payment draft")
                    }
                }
                ActionResult.Failed("No UPI app installed to handle payment draft")
            } catch (e: Exception) {
                ActionResult.Failed(e.message ?: "Failed to open UPI app")
            }
        }

        val normalizedPhone = SafetyPolicy.normalizeIndianPhone(command.phoneNumber)
            ?: return ActionResult.Failed("Neither valid UPI VPA nor 10-digit Indian phone number provided")

        val copyRes = copyToClipboard(
            ActionCommand.CopyText(
                label = "UPI Phone",
                value = normalizedPhone,
                sensitive = true
            )
        )
        if (copyRes is ActionResult.Failed) {
            return copyRes
        }

        val amountText = command.amountInr?.takeIf { it > 0.0 }?.let { amt ->
            val formatted = if (amt % 1.0 == 0.0) {
                amt.toLong().toString()
            } else {
                String.format(Locale.ENGLISH, "%.2f", amt)
            }
            " — pay ₹$formatted"
        }.orEmpty()
        val toastMsg = "Copied $normalizedPhone$amountText"
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, toastMsg, Toast.LENGTH_LONG).show()
        }

        return openInstalledUpiApp(toastMsg, preferredPkg)
    }

    private fun openInstalledUpiApp(toastMsg: String, preferredPkg: String?): ActionResult {
        val pm = context.packageManager
        val upiProbe = Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay"))

        val defaultPkg = pm.resolveActivity(upiProbe, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
            ?.takeIf { it != "android" && !it.startsWith("com.whatsapp") }

        val installedDedicated = queryInstalledDedicatedUpiApps().map { it.first }

        val candidatePackages = buildList {
            if (preferredPkg != null && preferredPkg in installedDedicated) add(preferredPkg)
            if (defaultPkg != null && defaultPkg in installedDedicated && defaultPkg !in this) add(defaultPkg)
            for (pkg in installedDedicated) {
                if (pkg !in this) add(pkg)
            }
        }

        val launchIntent = candidatePackages.firstNotNullOfOrNull { pkg ->
            pm.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        return try {
            if (launchIntent != null) {
                context.startActivity(launchIntent)
                ActionResult.Launched(toastMsg)
            } else {
                context.startActivity(upiProbe.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                ActionResult.Launched(toastMsg)
            }
        } catch (_: ActivityNotFoundException) {
            ActionResult.Failed("$toastMsg — no UPI app installed")
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: "Failed to open UPI app")
        }
    }

    companion object {
        private val PREFERRED_UPI_PACKAGES = listOf(
            "com.google.android.apps.nbu.paisa.user", // Google Pay
            "com.phonepe.app",                        // PhonePe
            "net.one97.paytm",                        // Paytm
            "in.org.npci.upiapp",                     // BHIM
            "com.dreamplug.androidapp",               // CRED
            "com.amazon.mShop.android.shopping"       // Amazon Pay
        )
    }

    private fun openMaps(command: ActionCommand.OpenMaps): ActionResult {
        val uri = Uri.parse("geo:0,0?q=" + Uri.encode(command.query))
        return try {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ActionResult.Launched("Opened Maps for '${command.query}'")
        } catch (e: ActivityNotFoundException) {
            copyToClipboard(ActionCommand.CopyText(label = "Address", value = command.query, sensitive = false))
            ActionResult.Failed("No Maps app found — copied address to clipboard")
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: "Failed to open Maps")
        }
    }

    private fun setAlarm(command: ActionCommand.SetAlarm): ActionResult {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, command.hour)
                putExtra(AlarmClock.EXTRA_MINUTES, command.minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, command.message)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ActionResult.Launched(
                "Opened Clock ACTION_SET_ALARM for %02d:%02d (%s)".format(
                    command.hour,
                    command.minute,
                    command.message
                )
            )
        } catch (e: ActivityNotFoundException) {
            ActionResult.Failed("No Clock app available to set alarm")
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: "Failed to launch Clock alarm intent")
        }
    }

    private fun copyToClipboard(command: ActionCommand.CopyText): ActionResult {
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText(command.label, command.value)
            if (command.sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                clip.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            clipboard.setPrimaryClip(clip)
            ActionResult.Launched("Copied '${command.label}' to clipboard")
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: "Failed to copy to clipboard")
        }
    }

    private fun shareSummaryText(command: ActionCommand.ShareSummary): ActionResult {
        return try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, command.text)
            }
            val chooser = Intent.createChooser(sendIntent, "Share summary").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            ActionResult.Launched("Opened share chooser")
        } catch (e: Exception) {
            ActionResult.Failed(e.message ?: "Failed to open share chooser")
        }
    }
}
