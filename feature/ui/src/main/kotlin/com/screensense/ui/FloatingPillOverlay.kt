package com.screensense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.screensense.domain.action.ActionCommand
import com.screensense.domain.action.AttributedProposal
import com.screensense.domain.action.SafetyPolicy
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Minimal Phase 1 Floating Action Pill UI (L1).
 *
 * Displays:
 * - Extracted title / summary + resolved IST time (or manual-edit reason)
 * - Conflict badge when overlapping Google Calendar event exists
 * - Source app + sender attribution + explicit `Tier` badge (`Cloud` = privacy-minimized)
 * - `"Confirm?"` indicator whenever `confidence < 0.70f`
 * - Explicit tap-only `[Add]` and `[Mute]` buttons
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FloatingPillContent(
    proposal: AttributedProposal,
    onAddClick: () -> Unit,
    onMuteClick: () -> Unit,
    onDismissClick: () -> Unit,
    actions: List<ActionCommand> = emptyList(),
    onActionClick: (ActionCommand) -> Unit = {},
    showCloudFallbackPrompt: Boolean = false,
    onTryCloudClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val istFormatter = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a")
        .withZone(ZoneId.of("Asia/Kolkata"))

    val titleText = when (val r = proposal.result) {
        is ParsedResult.Event -> r.title
        is ParsedResult.Bill -> r.biller ?: "Bill payment${r.amountInr?.let { " · ₹$it" }.orEmpty()}"
        is ParsedResult.Ticket -> "${r.provider ?: "Ticket"}${r.pnr?.let { " · PNR $it" }.orEmpty()}"
        is ParsedResult.Task -> r.summary
        is ParsedResult.NeedsManualEdit -> "Needs manual review"
    }

    val detailText = when (val r = proposal.result) {
        is ParsedResult.Event -> istFormatter.format(Instant.ofEpochMilli(r.startEpochMs))
        is ParsedResult.Bill -> r.dueDateIso?.let { "Due $it" } ?: "Review bill details"
        is ParsedResult.Ticket -> r.departureEpochMs?.let { istFormatter.format(Instant.ofEpochMilli(it)) } ?: "Review ticket"
        is ParsedResult.Task -> r.dueEpochMs?.let { istFormatter.format(Instant.ofEpochMilli(it)) } ?: "Task reminder"
        is ParsedResult.NeedsManualEdit -> r.reason
    }

    val tierLabel = when (proposal.tier) {
        Tier.ON_DEVICE -> "On-device"
        Tier.CLOUD -> "Cloud (privacy-minimized)"
    }
    var pendingUpiConfirm by remember(proposal) { mutableStateOf<ActionCommand.OpenUpiDraft?>(null) }

    Card(
        modifier = modifier.fillMaxWidth().padding(12.dp),
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${proposal.sourceAppLabel} · ${proposal.senderLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = tierLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = titleText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (proposal.conflicts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = "Conflict: ${proposal.conflicts.first().title}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            if (proposal.scamWarningFlagged) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = "Warning: Urgency/scam cue detected — verify sender before paying",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            if (proposal.needsConfirmation) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = when {
                        proposal.paymentRecipientBlocked -> "Confirm? Payment recipient blocked (unknown sender)"
                        proposal.scamWarningFlagged -> "Confirm? Suspicious urgency cue flagged"
                        else -> "Confirm? Low confidence (${(proposal.result.confidence * 100).toInt()}%)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            pendingUpiConfirm?.let { upiCmd ->
                val amtStr = upiCmd.amountInr?.let {
                    "₹${String.format(Locale.ENGLISH, "%.2f", it)}"
                } ?: "Open amount"
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                        Text(
                            text = "Confirm UPI Payment Draft",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("Payee: ${upiCmd.payeeName}", style = MaterialTheme.typography.bodySmall)
                        val upiVpa = upiCmd.vpa
                        val upiPhone = upiCmd.phoneNumber
                        val targetLabel = when {
                            !upiVpa.isNullOrBlank() -> "VPA: $upiVpa"
                            !upiPhone.isNullOrBlank() -> "Phone: ${SafetyPolicy.maskPhoneNumber(upiPhone)}"
                            else -> "Target: Verified contact"
                        }
                        Text(targetLabel, style = MaterialTheme.typography.bodySmall)
                        Text("Amount: $amtStr", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text("Source: ${proposal.sourceAppLabel} · ${proposal.senderLabel}", style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val confirmed = upiCmd
                                pendingUpiConfirm = null
                                onActionClick(confirmed)
                            }) {
                                Text("Confirm & Pay")
                            }
                            OutlinedButton(onClick = { pendingUpiConfirm = null }) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }

            if (actions.isNotEmpty() && pendingUpiConfirm == null) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (cmd in actions.take(3)) {
                        AssistChip(
                            onClick = {
                                if (cmd is ActionCommand.OpenUpiDraft && cmd.requiresExtraConfirm) {
                                    pendingUpiConfirm = cmd
                                } else {
                                    onActionClick(cmd)
                                }
                            },
                            label = { Text(cmd.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showCloudFallbackPrompt && proposal.result is ParsedResult.NeedsManualEdit) {
                    Button(onClick = onTryCloudClick) {
                        Text(text = "Try Cloud")
                    }
                } else {
                    Button(onClick = onAddClick) {
                        Text(text = if (proposal.needsConfirmation) "Confirm & Add" else "Add")
                    }
                }
                OutlinedButton(onClick = onMuteClick) {
                    Text(text = "Mute")
                }
                OutlinedButton(onClick = onDismissClick) {
                    Text(text = "Dismiss")
                }
            }
        }
    }
}
