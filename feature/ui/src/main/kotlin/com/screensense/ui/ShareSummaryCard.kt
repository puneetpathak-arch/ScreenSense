package com.screensense.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.screensense.domain.action.ActionCommand
import com.screensense.domain.action.ActionPlanner
import com.screensense.domain.action.SafetyPolicy
import com.screensense.domain.model.ParsedResult
import com.screensense.domain.model.Tier
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Calm bottom-sheet style Share-Sheet summary card (L1).
 * Technical details (OCR/PDF library, confidence %, latency, byte counts) stay collapsed
 * inside `"Details"` by default.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareSummaryCard(
    extractionMethod: String,
    result: ParsedResult,
    bytesSent: Long,
    showCloudFallbackPrompt: Boolean,
    onCreateReminderClick: () -> Unit,
    onManualEditClick: () -> Unit,
    onAskCloudFallbackClick: () -> Unit,
    actions: List<ActionCommand> = emptyList(),
    onActionClick: (ActionCommand) -> Unit = {},
    sourceAppLabel: String = "ShareSheet",
    senderLabel: String = "ShareSheet",
    modifier: Modifier = Modifier
) {
    val istFormatter = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a")
        .withZone(ZoneId.of("Asia/Kolkata"))
    val lowConfidence = result.confidence < SafetyPolicy.CONFIRM_THRESHOLD ||
        result is ParsedResult.NeedsManualEdit
    var pendingUpiConfirm by remember(result) { mutableStateOf<ActionCommand.OpenUpiDraft?>(null) }

    pendingUpiConfirm?.let { upiCmd ->
        UpiConfirmDialog(
            command = upiCmd,
            sourceAppLabel = sourceAppLabel,
            senderLabel = senderLabel,
            onConfirm = {
                pendingUpiConfirm = null
                onActionClick(upiCmd)
            },
            onDismiss = { pendingUpiConfirm = null }
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        shape = CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(PillShape)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusTag(
                    text = if (result.tier == Tier.ON_DEVICE) "Private on phone" else "Cloud (details hidden)",
                    containerColor = if (result.tier == Tier.ON_DEVICE) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = if (result.tier == Tier.ON_DEVICE) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
                )
                if (bytesSent <= 0L) {
                    Text(
                        text = "Nothing left phone",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val compactHeader = ActionPlanner.formatCompactHeader(result)
            if (compactHeader.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = compactHeader,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            when (result) {
                is ParsedResult.Bill -> {
                    Text(
                        text = result.biller ?: "Bill Summary",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = InputShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            result.amountInr?.let {
                                KeyValueLine("AMOUNT", "₹$it", boldValue = true)
                            }
                            result.dueDateIso?.let {
                                KeyValueLine("DUE DATE", it)
                            }
                            result.referenceId?.let {
                                KeyValueLine("REFERENCE", it, monospace = true, boldValue = true)
                            }
                        }
                    }
                }
                is ParsedResult.Ticket -> {
                    Text(
                        text = result.provider ?: "Travel Ticket",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = InputShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            result.pnr?.let {
                                KeyValueLine("PNR NUMBER", it, monospace = true, boldValue = true)
                            }
                            result.departureEpochMs?.let {
                                KeyValueLine("DEPARTURE", istFormatter.format(Instant.ofEpochMilli(it)))
                            }
                            if (!result.origin.isNullOrBlank() || !result.destination.isNullOrBlank()) {
                                KeyValueLine("ROUTE", "${result.origin ?: "?"} → ${result.destination ?: "?"}")
                            }
                        }
                    }
                }
                is ParsedResult.Event -> {
                    Text(
                        text = result.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = InputShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            KeyValueLine("WHEN", istFormatter.format(Instant.ofEpochMilli(result.startEpochMs)))
                            result.location?.let { KeyValueLine("WHERE", it) }
                        }
                    }
                }
                is ParsedResult.Task -> {
                    Text(
                        text = result.summary,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    result.dueEpochMs?.let {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Due ${istFormatter.format(Instant.ofEpochMilli(it))}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                is ParsedResult.NeedsManualEdit -> {
                    Text(
                        text = "Couldn't read that — edit manually",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "This file didn't have clear dates or amounts. You can add it manually or try cloud backup.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (lowConfidence && result !is ParsedResult.NeedsManualEdit) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = PillShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "Double-check fields before saving",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            if (actions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (cmd in actions.take(3)) {
                        OutlinedButton(
                            onClick = {
                                if (cmd is ActionCommand.OpenUpiDraft && cmd.requiresExtraConfirm) {
                                    pendingUpiConfirm = cmd
                                } else {
                                    onActionClick(cmd)
                                }
                            },
                            shape = PillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text(cmd.label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (result !is ParsedResult.NeedsManualEdit) {
                    Button(
                        onClick = onCreateReminderClick,
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text(if (lowConfidence) "Confirm & Save" else "Create Reminder")
                    }
                    OutlinedButton(
                        onClick = onManualEditClick,
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text("Edit")
                    }
                } else {
                    Button(
                        onClick = onManualEditClick,
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text("Edit manually")
                    }
                }
                if (showCloudFallbackPrompt) {
                    OutlinedButton(
                        onClick = onAskCloudFallbackClick,
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text("Try Cloud")
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            ExpandableDetailsRow(title = "Details") {
                val enginePlain = if (result.tier == Tier.ON_DEVICE) {
                    "Runs on your phone"
                } else {
                    "Uses cloud (sensitive details hidden)"
                }
                Text(
                    text = "Processing: $enginePlain",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Reader: $extractionMethod · Confidence: ${(result.confidence * 100).toInt()}% · Latency: ${result.latencyMs} ms",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (bytesSent <= 0L) "Network: 0 B (Nothing left your phone)" else "Network: $bytesSent B sent",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (result is ParsedResult.NeedsManualEdit) {
                    Text(
                        text = "Reason: ${result.reason}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun KeyValueLine(
    label: String,
    value: String,
    monospace: Boolean = false,
    boldValue: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = if (boldValue) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
            fontWeight = if (boldValue) FontWeight.Bold else FontWeight.Medium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default
        )
    }
}
