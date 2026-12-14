package com.screensense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Calm Privacy Check screen (L1):
 * Shows a reassuring plain-language summary by default while keeping exact wire JSON,
 * byte counts, HTTP codes, and cloud backup counts inside collapsed `"View exact data sent"`.
 */
@Composable
fun RedactedPayloadInspector(
    tierLabel: String,
    outboundBytes: Long,
    inboundBytes: Long,
    statusCode: Int,
    exactWireJson: String,
    cloudCallsUsed: Int = 0,
    monthlyCloudQuota: Int = 0,
    modifier: Modifier = Modifier
) {
    val isOfflineOrZero = outboundBytes <= 0L || tierLabel.contains("ON_DEVICE", ignoreCase = true)
    val isCloudError = statusCode >= 400 || (statusCode == 0 && outboundBytes > 0L)
    val highCloudUsage = monthlyCloudQuota > 0 && cloudCallsUsed.toFloat() / monthlyCloudQuota.toFloat() > 0.8f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column {
            Text(
                text = "Privacy Check",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "See whether recent messages stayed on your phone or used cloud.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        ModernSectionCard(
            containerColor = if (isOfflineOrZero) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
            borderColor = if (isOfflineOrZero) {
                ForestEmeraldBorderLight
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusDot(
                        color = if (isOfflineOrZero) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.secondary
                        }
                    )
                    Text(
                        text = if (isOfflineOrZero) {
                            "Nothing left your phone"
                        } else {
                            "Used cloud (sensitive details hidden)"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (isOfflineOrZero) {
                    "Your recent message or file was handled completely offline on your phone."
                } else {
                    "Phone numbers, UPI IDs, bank account numbers, tax/ID codes, and email addresses were hidden before anything went to the cloud."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (highCloudUsage) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "Cloud backup usage is at $cloudCallsUsed of $monthlyCloudQuota this month.",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            if (isCloudError) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "The last cloud request didn't complete. Choose \"On my phone only\" in Settings to work offline.",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            ExpandableDetailsRow(title = "View exact data sent") {
                val friendlyTier = when {
                    tierLabel.contains("ON_DEVICE", ignoreCase = true) -> "Runs on your phone"
                    tierLabel.contains("CLOUD", ignoreCase = true) -> "Uses cloud (sensitive details hidden)"
                    else -> tierLabel
                }
                Text(
                    text = "Mode: $friendlyTier",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (monthlyCloudQuota > 0) {
                    Text(
                        text = "Cloud backup usage: $cloudCallsUsed / $monthlyCloudQuota this month",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "Outbound: $outboundBytes B · Inbound: $inboundBytes B · Status: ${if (statusCode == 0) "Offline / Local" else "HTTP $statusCode"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = InputShape,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = exactWireJson.ifBlank { "(no data sent outside your phone)" },
                        modifier = Modifier.padding(12.dp),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
