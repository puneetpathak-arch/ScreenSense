package com.screensense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.screensense.domain.action.SafetyPolicy
import com.screensense.domain.model.ParsedResult
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Phase 2 Share-Sheet Document Summary Card (L1).
 *
 * Shows extracted Bill / Ticket / Event / Task details with:
 * - [TierBadge] (`On-device` / `Cloud`)
 * - [ByteCounterView] (`0 B` in Airplane Mode / On-device execution)
 * - Confidence indicator (`Confirm?` if `< 0.70f`)
 * - Manual-edit fallback + optional explicit user-approved Cloud fallback prompt
 * - One-tap reminder / Calendar action
 */
@Composable
fun ShareSummaryCard(
    extractionMethod: String,
    result: ParsedResult,
    bytesSent: Long,
    showCloudFallbackPrompt: Boolean,
    onCreateReminderClick: () -> Unit,
    onManualEditClick: () -> Unit,
    onAskCloudFallbackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val istFormatter = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a")
        .withZone(ZoneId.of("Asia/Kolkata"))
    val lowConfidence = result.confidence < SafetyPolicy.CONFIRM_THRESHOLD ||
        result is ParsedResult.NeedsManualEdit

    Card(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TierBadge(tier = result.tier)
                ByteCounterView(bytesSent = bytesSent)
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Extracted via $extractionMethod · ${result.latencyMs} ms",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            when (result) {
                is ParsedResult.Bill -> {
                    Text(
                        text = result.biller ?: "Bill Summary",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    result.amountInr?.let { Text("Amount: ₹$it", style = MaterialTheme.typography.bodyLarge) }
                    result.dueDateIso?.let { Text("Due Date: $it", style = MaterialTheme.typography.bodyMedium) }
                    result.referenceId?.let { Text("Reference: $it", style = MaterialTheme.typography.bodySmall) }
                }
                is ParsedResult.Ticket -> {
                    Text(
                        text = result.provider ?: "Travel Ticket",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    result.pnr?.let { Text("PNR: $it", style = MaterialTheme.typography.bodyLarge) }
                    result.departureEpochMs?.let {
                        Text("Departure: ${istFormatter.format(Instant.ofEpochMilli(it))}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!result.origin.isNullOrBlank() || !result.destination.isNullOrBlank()) {
                        Text("Route: ${result.origin ?: "?"} → ${result.destination ?: "?"}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is ParsedResult.Event -> {
                    Text(
                        text = result.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = istFormatter.format(Instant.ofEpochMilli(result.startEpochMs)),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    result.location?.let { Text("Location: $it", style = MaterialTheme.typography.bodySmall) }
                }
                is ParsedResult.Task -> {
                    Text(
                        text = result.summary,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    result.dueEpochMs?.let {
                        Text("Due: ${istFormatter.format(Instant.ofEpochMilli(it))}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is ParsedResult.NeedsManualEdit -> {
                    Text(
                        text = "Needs manual review",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = result.reason, style = MaterialTheme.typography.bodyMedium)
                }
            }

            if (lowConfidence) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "Confirm? (${(result.confidence * 100).toInt()}% confidence)",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (result !is ParsedResult.NeedsManualEdit) {
                    Button(onClick = onCreateReminderClick) {
                        Text(if (lowConfidence) "Confirm & Save" else "Create Reminder")
                    }
                }
                OutlinedButton(onClick = onManualEditClick) {
                    Text("Edit")
                }
                if (showCloudFallbackPrompt) {
                    OutlinedButton(onClick = onAskCloudFallbackClick) {
                        Text("Try Cloud")
                    }
                }
            }
        }
    }
}
