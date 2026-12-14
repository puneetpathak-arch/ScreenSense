package com.screensense.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Plain-English description of an active issue detected on the phone or from recent runs.
 * Technical details (HTTP codes, raw errors) remain tucked inside [technicalDetails].
 */
data class DetectedIssueUi(
    val title: String,
    val whatHappened: String,
    val howToFix: String,
    val fixButtonLabel: String? = null,
    val onFixClick: (() -> Unit)? = null,
    val technicalDetails: String? = null
)

private data class CommonErrorGuide(
    val question: String,
    val plainAnswer: String,
    val technicalNote: String
)

private val COMMON_ERROR_GUIDES = listOf(
    CommonErrorGuide(
        question = "Why did ScreenSense say \"Couldn't read that\"?",
        plainAnswer = "The message didn't include a clear date, time, or amount, so ScreenSense paused instead of guessing. Tap Add or Edit to enter it yourself.",
        technicalNote = "Occurs when extracted output misses required fields or fails JSON schema validation."
    ),
    CommonErrorGuide(
        question = "Why couldn't the cloud helper connect?",
        plainAnswer = "Your phone may be offline, the daily cloud limit may be full, or the cloud key isn't active. Turning on \"Keep everything on my phone\" lets ScreenSense work without internet.",
        technicalNote = "Usually HTTP 401/403 (key), 404 (endpoint), 429 (rate limit), or network timeout (HTTP 0)."
    ),
    CommonErrorGuide(
        question = "Why is 1-tap UPI pay disabled for someone?",
        plainAnswer = "For your safety, ScreenSense only prepares payment links for people you've pinned in Trusted people for UPI.",
        technicalNote = "SafetyPolicy blocks payment recipients from unpinned or unknown notification senders."
    ),
    CommonErrorGuide(
        question = "Why didn't a popup appear for a chat?",
        plainAnswer = "ScreenSense ignores casual hellos and only pops up for plans, bills, tickets, or tasks. Also double-check that message alerts and popups are turned on below.",
        technicalNote = "Requires NotificationListenerService, overlay permission, app allowlist match, and Gatekeeper L3 pass."
    ),
    CommonErrorGuide(
        question = "Why did the offline pack take a moment or stop?",
        plainAnswer = "Reading complex files offline uses extra phone memory. If your phone gets warm or busy with another app, Android pauses the offline helper until you open it again.",
        technicalNote = "Managed automatically via MemoryAndThermalMonitor (onTrimMemory / ThermalStatus >= MODERATE)."
    )
)

/**
 * Calm Error Helper section (L1) that keeps technical details collapsed under `"Details"`
 * while showing plain-English fixes by default.
 */
@Composable
fun ErrorExplainerSection(
    activeIssues: List<DetectedIssueUi>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (activeIssues.isEmpty()) {
            ModernSectionCard(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                borderColor = ForestEmeraldBorderLight
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Everything looks good",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "No setup gaps or recent reading problems.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusTag(
                        text = "Ready",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        } else {
            for (issue in activeIssues) {
                ModernSectionCard(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusDot(color = MaterialTheme.colorScheme.tertiary)
                        Text(
                            text = issue.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = issue.whatHappened,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = issue.howToFix,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val btnLabel = issue.fixButtonLabel
                    val btnClick = issue.onFixClick
                    if (!btnLabel.isNullOrBlank() && btnClick != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = btnClick,
                            shape = PillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text(btnLabel)
                        }
                    }
                    if (!issue.technicalDetails.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        ExpandableDetailsRow(title = "Details") {
                            Text(
                                text = issue.technicalDetails,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        ModernSectionCard {
            Text(
                text = "Common questions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Tap any item for a plain-language answer.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))

            COMMON_ERROR_GUIDES.forEachIndexed { idx, guide ->
                if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
                var expanded by remember(guide.question) { mutableStateOf(false) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = guide.question,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Icon(
                            imageVector = if (expanded) {
                                Icons.Rounded.KeyboardArrowUp
                            } else {
                                Icons.Rounded.KeyboardArrowDown
                            },
                            contentDescription = if (expanded) "Collapse" else "Expand",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AnimatedVisibility(visible = expanded) {
                        Column(modifier = Modifier.padding(top = 6.dp)) {
                            Text(
                                text = guide.plainAnswer,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = guide.technicalNote,
                                    modifier = Modifier.padding(8.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
