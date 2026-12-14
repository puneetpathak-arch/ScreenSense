package com.screensense.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextOverflow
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
 * Calm, zero-jargon Floating Action Pill (L1):
 * - Eyebrow: tiny status dot + `App · Sender` + quiet `×` close
 * - Single soft-amber `"Clashes at ..."` tag when overlapping Calendar events exist
 * - Bold 1-line title + plain date/time subtitle
 * - Max 1 primary `[Add]` pill + quiet `[Mute]` outline + `×`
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
    val zoneId = ZoneId.of("Asia/Kolkata")
    val istFormatter = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a").withZone(zoneId)
    val timeOnlyFormatter = DateTimeFormatter.ofPattern("h:mm a").withZone(zoneId)

    val titleText = when (val r = proposal.result) {
        is ParsedResult.Event -> r.title
        is ParsedResult.Bill -> r.biller ?: "Bill payment${r.amountInr?.let { " · ₹$it" }.orEmpty()}"
        is ParsedResult.Ticket -> "${r.provider ?: "Ticket"}${r.pnr?.let { " · PNR $it" }.orEmpty()}"
        is ParsedResult.Task -> r.summary
        is ParsedResult.NeedsManualEdit -> "Couldn't read that — edit manually"
    }

    val detailText = when (val r = proposal.result) {
        is ParsedResult.Event -> istFormatter.format(Instant.ofEpochMilli(r.startEpochMs))
        is ParsedResult.Bill -> r.dueDateIso?.let { "Due $it" } ?: "Tap Add to save or pay"
        is ParsedResult.Ticket -> r.departureEpochMs?.let { istFormatter.format(Instant.ofEpochMilli(it)) } ?: "Travel details ready"
        is ParsedResult.Task -> r.dueEpochMs?.let { istFormatter.format(Instant.ofEpochMilli(it)) } ?: "Reminder"
        is ParsedResult.NeedsManualEdit -> "Tap Add to enter details yourself"
    }

    val dotColor = when {
        proposal.scamWarningFlagged || proposal.paymentRecipientBlocked -> MaterialTheme.colorScheme.error
        proposal.conflicts.isNotEmpty() || proposal.needsConfirmation -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }

    var pendingUpiConfirm by remember(proposal) { mutableStateOf<ActionCommand.OpenUpiDraft?>(null) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusDot(color = dotColor)
                    Text(
                        text = "${proposal.sourceAppLabel} · ${proposal.senderLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (proposal.conflicts.isNotEmpty()) {
                        val clash = proposal.conflicts.first()
                        val clashTime = timeOnlyFormatter.format(Instant.ofEpochMilli(clash.startEpochMs))
                        Surface(
                            shape = PillShape,
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = "$clashTime clash",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = titleText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (proposal.scamWarningFlagged) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = "Be careful — this sounds urgent. Check who sent it before paying.",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            } else if (proposal.needsConfirmation) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (proposal.paymentRecipientBlocked) {
                        "Quick pay off — add this person to Trusted people first."
                    } else {
                        "Please double-check details before saving."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            pendingUpiConfirm?.let { upiCmd ->
                val amtStr = upiCmd.amountInr?.let {
                    "₹${String.format(Locale.ENGLISH, "%.2f", it)}"
                } ?: "Open amount"
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(
                            text = "Double-check before paying",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("To: ${upiCmd.payeeName}", style = MaterialTheme.typography.bodySmall)
                        val upiVpa = upiCmd.vpa
                        val upiPhone = upiCmd.phoneNumber
                        val targetLabel = when {
                            !upiVpa.isNullOrBlank() -> "UPI ID: $upiVpa"
                            !upiPhone.isNullOrBlank() -> "Phone: ${SafetyPolicy.maskPhoneNumber(upiPhone)}"
                            else -> "Trusted contact"
                        }
                        Text(targetLabel, style = MaterialTheme.typography.bodySmall)
                        Text("Amount: $amtStr", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("From: ${proposal.sourceAppLabel} · ${proposal.senderLabel}", style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val confirmed = upiCmd
                                    pendingUpiConfirm = null
                                    onActionClick(confirmed)
                                },
                                shape = PillShape,
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                Text("Confirm & Pay")
                            }
                            OutlinedButton(
                                onClick = { pendingUpiConfirm = null },
                                shape = PillShape,
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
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
                            shape = PillShape,
                            modifier = Modifier.heightIn(min = 44.dp),
                            label = { Text(cmd.label, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showCloudFallbackPrompt && proposal.result is ParsedResult.NeedsManualEdit) {
                    Button(
                        onClick = onTryCloudClick,
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text("Try Cloud")
                    }
                } else {
                    Button(
                        onClick = onAddClick,
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text(if (proposal.needsConfirmation) "Review & Add" else "Add")
                    }
                }
                OutlinedButton(
                    onClick = onMuteClick,
                    shape = PillShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text("Mute")
                }
                IconButton(
                    onClick = onDismissClick,
                    modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp).size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            ExpandableDetailsRow(title = "Details") {
                val tierPlain = when (proposal.tier) {
                    Tier.ON_DEVICE -> "Runs on your phone"
                    Tier.CLOUD -> "Uses cloud (sensitive details hidden)"
                }
                Text(
                    text = "Where processed: $tierPlain",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Confidence: ${(proposal.result.confidence * 100).toInt()}% · Latency: ${proposal.result.latencyMs} ms",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val edit = proposal.result as? ParsedResult.NeedsManualEdit
                if (edit != null) {
                    Text(
                        text = "Technical note: ${edit.reason}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
