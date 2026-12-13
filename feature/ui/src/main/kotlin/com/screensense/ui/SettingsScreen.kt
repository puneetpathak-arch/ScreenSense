package com.screensense.ui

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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class SettingsUiState(
    val isPaused: Boolean,
    val availableApps: List<Pair<String, String>>, // packageName to displayName
    val allowlist: Set<String>,
    val cloudCallsUsed: Int,
    val monthlyCloudQuota: Int
)

/**
 * Phase 1 Settings screen (L1): global pause toggle, app allowlist, monthly cloud quota.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onPauseToggle: (Boolean) -> Unit,
    onAllowlistToggle: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Text(text = "ScreenSense Settings", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Pause ScreenSense", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Stops reading notifications until resumed",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = state.isPaused, onCheckedChange = onPauseToggle)
        }

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Monthly Cloud Quota (privacy-minimized tier)",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = "${state.cloudCallsUsed} / ${state.monthlyCloudQuota} calls used this month",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(16.dp))

        Text(text = "Notification Allowlist", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Banking and UPI apps are excluded by default.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))

        for ((pkg, label) in state.availableApps) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = pkg in state.allowlist,
                    onCheckedChange = { checked -> onAllowlistToggle(pkg, checked) }
                )
                Column {
                    Text(text = label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = pkg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
