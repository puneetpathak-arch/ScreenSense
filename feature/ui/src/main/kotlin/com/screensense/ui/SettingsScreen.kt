package com.screensense.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class SettingsUiState(
    val isPaused: Boolean,
    val availableApps: List<Pair<String, String>>, // packageName to displayName
    val allowlist: Set<String>,
    val cloudCallsUsed: Int,
    val monthlyCloudQuota: Int
)

/**
 * Clean Settings cards (L1):
 * Pause ScreenSense, Connected apps, and quiet usage notice (>80%) / Details.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onPauseToggle: (Boolean) -> Unit,
    onAllowlistToggle: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val usageRatio = if (state.monthlyCloudQuota > 0) {
        state.cloudCallsUsed.toFloat() / state.monthlyCloudQuota.toFloat()
    } else {
        0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        ModernSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Pause ScreenSense",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Temporarily stop checking incoming message alerts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = state.isPaused, onCheckedChange = onPauseToggle)
            }
        }

        ModernSectionCard {
            Text(
                text = "Connected apps",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Bank and payment apps are always skipped automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))

            state.availableApps.forEachIndexed { idx, (pkg, label) ->
                if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
                val checked = pkg in state.allowlist
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAllowlistToggle(pkg, !checked) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onAllowlistToggle(pkg, it) }
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (usageRatio > 0.8f) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = InputShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "Cloud backup usage is high (${state.cloudCallsUsed} of ${state.monthlyCloudQuota} this month).",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            ExpandableDetailsRow(title = "Details") {
                Text(
                    text = "Cloud backup usage: ${state.cloudCallsUsed} of ${state.monthlyCloudQuota} this month.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                for ((pkg, label) in state.availableApps) {
                    Text(
                        text = "$label → $pkg",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
