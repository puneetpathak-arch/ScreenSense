package com.screensense.domain.action

import com.screensense.domain.model.ParsedResult
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure-Kotlin action commands proposed by L5 (`ActionPlanner`) and executed in `:app`
 * ONLY after an explicit user tap (`userConfirmedTap = true`).
 */
sealed interface ActionCommand {
    val label: String

    data class AddCalendarEvent(
        val title: String,
        val startEpochMs: Long,
        val endEpochMs: Long,
        val location: String? = null,
        override val label: String = "Add to Calendar"
    ) : ActionCommand

    data class SetAlarm(
        val hour: Int,
        val minute: Int,
        val message: String,
        override val label: String = "Set Alarm"
    ) : ActionCommand

    data class CopyText(
        override val label: String,
        val value: String,
        val sensitive: Boolean = false
    ) : ActionCommand

    data class OpenMaps(
        val query: String,
        override val label: String = "Open Maps"
    ) : ActionCommand

    data class ShareSummary(
        val text: String,
        override val label: String = "Share"
    ) : ActionCommand

    data class OpenUpiDraft(
        val vpa: String? = null,
        val payeeName: String,
        val phoneNumber: String? = null,
        val amountInr: Double?,
        val note: String?,
        val requiresExtraConfirm: Boolean = true,
        override val label: String = "Review & Pay"
    ) : ActionCommand
}

data class UpiPlanContext(
    val sourcePackage: String = "",
    val senderLabel: String = "",
    val explicitVpa: String? = null,
    val pinnedContact: TrustedUpiContact? = null,
    val isSenderBlocked: Boolean = false,
    val scamCueFlagged: Boolean = false,
    val extraConfirmThresholdInr: Double = SafetyPolicy.DEFAULT_UPI_EXTRA_CONFIRM_INR
)

object UpiUriBuilder {
    fun buildPayUri(command: ActionCommand.OpenUpiDraft): String {
        val validVpa = requireNotNull(command.vpa?.trim()?.takeIf { SafetyPolicy.isValidVpa(it) }) {
            "Valid VPA is required to construct upi://pay URI"
        }
        val pa = encode(validVpa)
        val pn = encode(command.payeeName.trim().ifBlank { "Recipient" })
        val amPart = command.amountInr?.takeIf { it > 0.0 }?.let {
            "&am=${String.format(Locale.ENGLISH, "%.2f", it)}"
        }.orEmpty()
        val tnPart = command.note?.trim()?.takeIf { it.isNotEmpty() }?.let {
            "&tn=${encode(it)}"
        }.orEmpty()
        return "upi://pay?pa=$pa&pn=$pn$amPart&cu=INR$tnPart"
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
}

/**
 * Plans at most 3 user-tappable [ActionCommand]s (1 primary + up to 2 secondary)
 * from a validated [ParsedResult].
 */
object ActionPlanner {
    private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    private val IST_SHORT_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH).withZone(IST_ZONE)

    fun plan(
        result: ParsedResult,
        nowMs: Long = System.currentTimeMillis(),
        upiContext: UpiPlanContext? = null
    ): List<ActionCommand> {
        val commands = mutableListOf<ActionCommand>()

        when (result) {
            is ParsedResult.Event -> {
                commands += ActionCommand.AddCalendarEvent(
                    title = result.title,
                    startEpochMs = result.startEpochMs,
                    endEpochMs = result.endEpochMs,
                    location = result.location
                )
                val trimmedLocation = result.location?.trim()?.takeIf { it.isNotEmpty() }
                if (trimmedLocation != null) {
                    commands += ActionCommand.OpenMaps(query = trimmedLocation)
                }
                buildAlarm(
                    targetEpochMs = result.startEpochMs,
                    offsetMinutes = EVENT_ALARM_OFFSET_MINUTES,
                    message = result.title,
                    label = "Alarm (-15m)",
                    nowMs = nowMs
                )?.let { commands += it }
                commands += ActionCommand.ShareSummary(
                    text = formatEventSummary(result)
                )
            }
            is ParsedResult.Ticket -> {
                result.departureEpochMs?.let { depMs ->
                    val route = listOfNotNull(
                        result.origin?.takeIf { it.isNotBlank() },
                        result.destination?.takeIf { it.isNotBlank() }
                    ).joinToString(" -> ")
                    val title = buildString {
                        append(result.provider?.takeIf { it.isNotBlank() } ?: "Travel")
                        if (route.isNotBlank()) append(" ($route)")
                        result.pnr?.takeIf { it.isNotBlank() }?.let { append(" · PNR $it") }
                    }
                    commands += ActionCommand.AddCalendarEvent(
                        title = title,
                        startEpochMs = depMs,
                        endEpochMs = depMs + 3_600_000L,
                        location = result.origin
                    )
                    buildAlarm(
                        targetEpochMs = depMs,
                        offsetMinutes = TICKET_ALARM_OFFSET_MINUTES,
                        message = title,
                        label = "Alarm (-2h)",
                        nowMs = nowMs
                    )?.let { commands += it }
                }
                val pnr = result.pnr?.trim()?.takeIf { it.isNotEmpty() }
                if (pnr != null) {
                    commands += ActionCommand.CopyText(
                        label = "Copy PNR",
                        value = pnr,
                        sensitive = false
                    )
                }
                commands += ActionCommand.ShareSummary(
                    text = formatTicketSummary(result)
                )
            }
            is ParsedResult.Bill -> {
                buildUpiDraft(result, upiContext)?.let { commands += it }
                val amount = result.amountInr?.takeIf { it > 0.0 }
                if (amount != null) {
                    commands += ActionCommand.CopyText(
                        label = "Copy Amount",
                        value = formatAmount(amount),
                        sensitive = false
                    )
                }
                val ref = result.referenceId?.trim()?.takeIf { it.isNotEmpty() }
                if (ref != null) {
                    commands += ActionCommand.CopyText(
                        label = "Copy Ref",
                        value = ref,
                        sensitive = false
                    )
                }
                commands += ActionCommand.ShareSummary(
                    text = formatBillSummary(result)
                )
            }
            is ParsedResult.Task -> {
                result.dueEpochMs?.let { dueMs ->
                    commands += ActionCommand.AddCalendarEvent(
                        title = result.summary,
                        startEpochMs = dueMs,
                        endEpochMs = dueMs + 1_800_000L
                    )
                }
                val summary = result.summary.trim()
                if (summary.isNotEmpty()) {
                    commands += ActionCommand.CopyText(
                        label = "Copy Task",
                        value = summary,
                        sensitive = false
                    )
                }
                commands += ActionCommand.ShareSummary(
                    text = formatTaskSummary(result)
                )
            }
            is ParsedResult.NeedsManualEdit -> {
                // No automatic action planned for unparsed/invalid extractions.
            }
        }

        return commands.take(MAX_COMMANDS)
    }

    fun formatCompactHeader(result: ParsedResult): String = when (result) {
        is ParsedResult.Ticket -> listOfNotNull(
            result.provider?.takeIf { it.isNotBlank() } ?: "Ticket",
            result.pnr?.takeIf { it.isNotBlank() }?.let { "PNR $it" },
            result.departureEpochMs?.let { IST_SHORT_FORMATTER.format(Instant.ofEpochMilli(it)) }
        ).joinToString(" · ")

        is ParsedResult.Bill -> listOfNotNull(
            result.biller?.takeIf { it.isNotBlank() } ?: "Bill",
            result.amountInr?.let { "₹${formatAmount(it)}" },
            result.dueDateIso?.takeIf { it.isNotBlank() }?.let { "Due $it" }
        ).joinToString(" · ")

        is ParsedResult.Event -> listOfNotNull(
            result.title,
            IST_SHORT_FORMATTER.format(Instant.ofEpochMilli(result.startEpochMs)),
            result.location?.takeIf { it.isNotBlank() }
        ).joinToString(" · ")

        is ParsedResult.Task -> listOfNotNull(
            result.summary,
            result.dueEpochMs?.let { "Due ${IST_SHORT_FORMATTER.format(Instant.ofEpochMilli(it))}" }
        ).joinToString(" · ")

        is ParsedResult.NeedsManualEdit -> result.reason
    }

    fun formatEventSummary(event: ParsedResult.Event): String = buildString {
        append(event.title)
        append(" · ")
        append(IST_SHORT_FORMATTER.format(Instant.ofEpochMilli(event.startEpochMs)))
        append(" IST")
        event.location?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
    }

    fun formatTicketSummary(ticket: ParsedResult.Ticket): String = buildString {
        append(ticket.provider?.takeIf { it.isNotBlank() } ?: "Ticket")
        ticket.pnr?.takeIf { it.isNotBlank() }?.let { append(" · PNR $it") }
        if (!ticket.origin.isNullOrBlank() || !ticket.destination.isNullOrBlank()) {
            append(" · ${ticket.origin ?: "?"} -> ${ticket.destination ?: "?"}")
        }
        ticket.departureEpochMs?.let {
            append(" · ")
            append(IST_SHORT_FORMATTER.format(Instant.ofEpochMilli(it)))
            append(" IST")
        }
    }

    fun formatBillSummary(bill: ParsedResult.Bill): String = buildString {
        append(bill.biller?.takeIf { it.isNotBlank() } ?: "Bill")
        bill.amountInr?.let { append(" · INR ${formatAmount(it)}") }
        bill.dueDateIso?.takeIf { it.isNotBlank() }?.let { append(" · Due $it") }
        bill.referenceId?.takeIf { it.isNotBlank() }?.let { append(" · Ref $it") }
    }

    fun formatTaskSummary(task: ParsedResult.Task): String = buildString {
        append("Task: ")
        append(task.summary)
        task.dueEpochMs?.let {
            append(" · Due ")
            append(IST_SHORT_FORMATTER.format(Instant.ofEpochMilli(it)))
            append(" IST")
        }
    }

    private fun buildUpiDraft(
        bill: ParsedResult.Bill,
        ctx: UpiPlanContext?
    ): ActionCommand.OpenUpiDraft? {
        if (ctx == null || ctx.isSenderBlocked) return null

        val pinned = ctx.pinnedContact?.takeIf {
            !SafetyPolicy.isUnknownSender(ctx.senderLabel) &&
                it.sourcePackage == ctx.sourcePackage &&
                it.senderLabel == ctx.senderLabel &&
                (SafetyPolicy.isValidVpa(it.vpa) || SafetyPolicy.normalizeIndianPhone(it.phoneNumber) != null)
        }

        val resolvedVpa: String?
        val resolvedPhone: String?
        val resolvedName: String
        if (pinned != null) {
            val pinnedVpa = pinned.vpa?.trim()?.takeIf { SafetyPolicy.isValidVpa(it) }
            val explicitMsgVpa = ctx.explicitVpa?.trim()?.takeIf { SafetyPolicy.isValidVpa(it) }
            resolvedVpa = pinnedVpa ?: explicitMsgVpa
            resolvedPhone = SafetyPolicy.normalizeIndianPhone(pinned.phoneNumber)
            if (resolvedVpa == null && resolvedPhone == null) return null
            resolvedName = pinned.displayName.trim().ifBlank { ctx.senderLabel }
        } else {
            if (SafetyPolicy.isUnknownSender(ctx.senderLabel)) return null
            val candidateVpa = listOf(ctx.explicitVpa, bill.biller, bill.referenceId)
                .firstOrNull { SafetyPolicy.isValidVpa(it) }
                ?.trim()
                ?: return null
            resolvedVpa = candidateVpa
            resolvedPhone = null
            resolvedName = bill.biller
                ?.trim()
                ?.takeIf { it.isNotBlank() && !SafetyPolicy.isValidVpa(it) }
                ?: ctx.senderLabel.trim().ifBlank { candidateVpa }
        }

        val amount = bill.amountInr?.takeIf { it > 0.0 }
        val extraConfirm = (amount != null && amount > ctx.extraConfirmThresholdInr) ||
            ctx.scamCueFlagged

        return ActionCommand.OpenUpiDraft(
            vpa = resolvedVpa,
            payeeName = resolvedName,
            phoneNumber = resolvedPhone,
            amountInr = amount,
            note = bill.referenceId?.trim()?.takeIf { it.isNotEmpty() }
                ?: bill.biller?.trim()?.takeIf { it.isNotEmpty() }
                ?: "ScreenSense payment",
            requiresExtraConfirm = extraConfirm
        )
    }

    private fun buildAlarm(
        targetEpochMs: Long,
        offsetMinutes: Long,
        message: String,
        label: String,
        nowMs: Long
    ): ActionCommand.SetAlarm? {
        val alarmEpochMs = targetEpochMs - offsetMinutes * 60_000L
        if (alarmEpochMs <= nowMs) return null
        val zdt = Instant.ofEpochMilli(alarmEpochMs).atZone(IST_ZONE)
        return ActionCommand.SetAlarm(
            hour = zdt.hour,
            minute = zdt.minute,
            message = message.take(80),
            label = label
        )
    }

    private fun formatAmount(amount: Double): String {
        return if (amount % 1.0 == 0.0) {
            amount.toLong().toString()
        } else {
            String.format(Locale.ENGLISH, "%.2f", amount)
        }
    }

    const val MAX_COMMANDS = 3
    const val TICKET_ALARM_OFFSET_MINUTES = 120L
    const val EVENT_ALARM_OFFSET_MINUTES = 15L
}
