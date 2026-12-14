package com.screensense.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class OemSurvivalUiState(
    val manufacturer: String,
    val model: String,
    val isBatteryOptimizationExempt: Boolean,
    val isNotificationListenerEnabled: Boolean,
    val isOverlayGranted: Boolean,
    val isCalendarGranted: Boolean = true
)

/**
 * Simple setup checklist + plain-language Help (L1).
 * Zero hardcoded device/OEM names and zero OS jargon by default; technical diagnostics live
 * inside `"Advanced status"`.
 */
@Composable
fun OemSurvivalScreen(
    state: OemSurvivalUiState,
    onRequestBatteryExemption: () -> Unit,
    onOpenOemAppInfo: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRequestCalendarPermission: () -> Unit = {},
    activeIssues: List<DetectedIssueUi> = emptyList(),
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column {
            Text(
                text = "Keep ScreenSense working",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Four quick checks so alerts and calendar saves always work.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        ModernSectionCard {
            ChecklistRow(
                done = state.isNotificationListenerEnabled,
                title = "1. Read message alerts",
                guidance = if (state.isNotificationListenerEnabled) {
                    "Allowed — ScreenSense can spot invites, bills, and tickets."
                } else {
                    "Turn on Notification Access so ScreenSense can read selected chat alerts."
                },
                actionLabel = if (state.isNotificationListenerEnabled) null else "Turn on",
                onActionClick = onOpenNotificationSettings
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )

            ChecklistRow(
                done = state.isOverlayGranted,
                title = "2. Show helpful popups",
                guidance = if (state.isOverlayGranted) {
                    "Allowed — quick cards can appear over other apps."
                } else {
                    "Allow ScreenSense to show popups over other apps."
                },
                actionLabel = if (state.isOverlayGranted) null else "Open app settings",
                onActionClick = onOpenOemAppInfo
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )

            ChecklistRow(
                done = state.isBatteryOptimizationExempt,
                title = "3. Stay awake in background",
                guidance = if (state.isBatteryOptimizationExempt) {
                    "Ready — your phone won't pause ScreenSense when locked."
                } else {
                    "Choose Unrestricted battery so your phone doesn't stop alerts after locking."
                },
                actionLabel = if (state.isBatteryOptimizationExempt) "Recheck" else "Allow background run",
                isSecondary = state.isBatteryOptimizationExempt,
                onActionClick = onRequestBatteryExemption
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )

            ChecklistRow(
                done = state.isCalendarGranted,
                title = "4. Save to Google Calendar",
                guidance = if (state.isCalendarGranted) {
                    "Allowed — ScreenSense can check clashes and batch-import dates."
                } else {
                    "Allow Calendar access so ScreenSense can check clashes and import schedules."
                },
                actionLabel = if (state.isCalendarGranted) null else "Allow calendar",
                onActionClick = onRequestCalendarPermission
            )

            Spacer(modifier = Modifier.height(8.dp))
            ExpandableDetailsRow(title = "Advanced status") {
                Text(
                    text = "Notification listener: ${state.isNotificationListenerEnabled}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Overlay window permission: ${state.isOverlayGranted}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Battery optimization exempt: ${state.isBatteryOptimizationExempt}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Calendar read/write permission: ${state.isCalendarGranted}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        ErrorExplainerSection(activeIssues = activeIssues)
    }
}

@Composable
private fun ChecklistRow(
    done: Boolean,
    title: String,
    guidance: String,
    actionLabel: String?,
    onActionClick: () -> Unit,
    isSecondary: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (done) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Complete",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp).size(22.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(22.dp)
                    .border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = CircleShape
                    )
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = guidance,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (actionLabel != null) {
                Spacer(modifier = Modifier.height(8.dp))
                if (isSecondary) {
                    OutlinedButton(
                        onClick = onActionClick,
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text(actionLabel)
                    }
                } else {
                    Button(
                        onClick = onActionClick,
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text(actionLabel)
                    }
                }
            }
        }
    }
}
