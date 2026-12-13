package com.screensense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class OemSurvivalUiState(
    val manufacturer: String,
    val model: String,
    val isBatteryOptimizationExempt: Boolean,
    val isNotificationListenerEnabled: Boolean,
    val isOverlayGranted: Boolean
)

/**
 * Phase 3 OEM background-survival onboarding screen (L1, DESIGN.md §4).
 * Guides users through battery-optimization exemption and OEM autostart / background lock
 * settings so `NotificationListenerService` survives locked-screen idle periods.
 */
@Composable
fun OemSurvivalScreen(
    state: OemSurvivalUiState,
    onRequestBatteryExemption: () -> Unit,
    onOpenOemAppInfo: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val oemHint = when {
        state.manufacturer.contains("vivo", ignoreCase = true) ||
            state.manufacturer.contains("iqoo", ignoreCase = true) ->
            "Funtouch / OriginOS: Settings -> Apps -> ScreenSense -> Battery -> High background power usage (Allow) + enable Autostart."
        state.manufacturer.contains("xiaomi", ignoreCase = true) ||
            state.manufacturer.contains("redmi", ignoreCase = true) ||
            state.manufacturer.contains("poco", ignoreCase = true) ->
            "MIUI / HyperOS: App Info -> Autostart (Enable) + Battery Saver -> No restrictions + Lock app in Recents."
        state.manufacturer.contains("oppo", ignoreCase = true) ||
            state.manufacturer.contains("realme", ignoreCase = true) ||
            state.manufacturer.contains("oneplus", ignoreCase = true) ->
            "ColorOS / OxygenOS: App Info -> Battery usage -> Allow background activity + Allow auto-launch."
        state.manufacturer.contains("samsung", ignoreCase = true) ->
            "One UI: Settings -> Apps -> ScreenSense -> Battery -> Unrestricted (never put in Deep Sleeping Apps)."
        else ->
            "Moto / Stock Android: App Info -> App battery usage -> Unrestricted (allow background usage) so Android does not sleep the listener."
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Background Survival Setup",
            style = MaterialTheme.typography.titleLarge
        )
        Text(
            text = "Device: ${state.manufacturer} ${state.model}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("1. Battery Optimization Exemption", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (state.isBatteryOptimizationExempt) {
                        "Status: Exempt (Unrestricted)"
                    } else {
                        "Status: Restricted — Android may kill the listener after 10–15 min screen-off."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = onRequestBatteryExemption) {
                    Text(if (state.isBatteryOptimizationExempt) "Recheck Battery Setting" else "Allow Unrestricted Battery")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("2. OEM Autostart & Background Lock", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = oemHint, style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenOemAppInfo) {
                    Text("Open App Info -> Battery")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("3. Listener & Overlay Check", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Notification Access: ${if (state.isNotificationListenerEnabled) "Granted" else "Missing"} · " +
                        "Overlay: ${if (state.isOverlayGranted) "Granted" else "Missing"}",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenNotificationSettings) {
                    Text("Verify Notification Access")
                }
            }
        }
    }
}
