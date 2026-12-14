package com.screensense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.screensense.domain.vault.CaptureStatus
import com.screensense.domain.vault.VaultAnswer
import com.screensense.domain.vault.VaultCitation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Calm Saved Items & Search screen (L1):
 * plain-English filters, Mark Paid / Mark Done toggles, warm empty state,
 * and technical IDs/citations tucked inside `"Source & details"`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultSearchScreen(
    query: String,
    selectedCategory: String?,
    selectedStatusFilter: String? = null, // "PENDING" | "COMPLETED" | null (All)
    indexedCount: Long,
    answer: VaultAnswer?,
    vaultItems: List<VaultCitation> = emptyList(),
    isSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onCategoryChange: (String?) -> Unit,
    onStatusFilterChange: (String?) -> Unit = {},
    onToggleStatusClick: (VaultCitation, CaptureStatus) -> Unit = { _, _ -> },
    onSearchClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val categories = listOf(
        null to "All",
        "EVENT" to "Events",
        "BILL" to "Bills",
        "TICKET" to "Tickets",
        "TASK" to "Tasks"
    )
    val statusFilters = listOf("PENDING" to "Pending", "COMPLETED" to "Completed", null to "All")
    val istFormatter = DateTimeFormatter.ofPattern("d MMM, h:mm a").withZone(ZoneId.of("Asia/Kolkata"))

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column {
            Text(
                text = "Saved",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "$indexedCount item${if (indexedCount == 1L) "" else "s"} stored on your phone · Nothing leaves your phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        ModernSectionCard {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("Search bills, tickets, reminders...") },
                singleLine = true,
                shape = InputShape,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onSearchClick,
                enabled = !isSearching && query.isNotBlank(),
                shape = PillShape,
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text(if (isSearching) "Searching..." else "Search")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((statusKey, label) in statusFilters) {
                    FilterChip(
                        selected = selectedStatusFilter == statusKey,
                        onClick = { onStatusFilterChange(statusKey) },
                        shape = PillShape,
                        label = { Text(label) }
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((cat, label) in categories) {
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { onCategoryChange(cat) },
                        shape = PillShape,
                        label = { Text(label) }
                    )
                }
            }
        }

        if (answer != null) {
            ModernSectionCard {
                StatusTag(
                    text = if (answer.grounded) "Found in your saved items" else "No match found",
                    containerColor = if (answer.grounded) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    contentColor = if (answer.grounded) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = answer.answerText,
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(8.dp))
                ExpandableDetailsRow(title = "Source & details") {
                    Text(
                        text = "Matched ${answer.citations.size} item(s) in ${answer.latencyMs} ms",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    for (cite in answer.citations) {
                        Text(
                            text = "${cite.sourceId} · ${cite.category} (${cite.senderLabel})",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (vaultItems.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (item in vaultItems) {
                    VaultRecordCard(
                        item = item,
                        istFormatter = istFormatter,
                        onToggleStatusClick = onToggleStatusClick
                    )
                }
            }
        } else {
            ModernSectionCard(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ) {
                Text(
                    text = "Nothing saved here yet — bills, tickets, and reminders you capture will appear neatly here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun VaultRecordCard(
    item: VaultCitation,
    istFormatter: DateTimeFormatter,
    onToggleStatusClick: (VaultCitation, CaptureStatus) -> Unit
) {
    ModernSectionCard {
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
                StatusDot(
                    color = if (item.status.isCompleted) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.tertiary
                    }
                )
                Text(
                    text = item.senderLabel.ifBlank { "Saved item" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = when (item.status) {
                    CaptureStatus.PAID -> "Paid"
                    CaptureStatus.DONE -> "Done"
                    CaptureStatus.PENDING -> "Pending"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (item.status.isCompleted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.tertiary
                }
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = if (item.snippet.isNotBlank() && item.snippet != item.title) {
                "${istFormatter.format(Instant.ofEpochMilli(item.createdAtMs))} · ${item.snippet}"
            } else {
                istFormatter.format(Instant.ofEpochMilli(item.createdAtMs))
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val toggleTarget: Pair<String, CaptureStatus>? = when (item.category.uppercase()) {
            "BILL" -> if (item.status == CaptureStatus.PAID) {
                "Mark Pending" to CaptureStatus.PENDING
            } else {
                "Mark Paid" to CaptureStatus.PAID
            }
            "TASK" -> if (item.status == CaptureStatus.DONE) {
                "Mark Pending" to CaptureStatus.PENDING
            } else {
                "Mark Done" to CaptureStatus.DONE
            }
            else -> null
        }

        if (toggleTarget != null) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = { onToggleStatusClick(item, toggleTarget.second) },
                shape = PillShape,
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text(toggleTarget.first)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        ExpandableDetailsRow(title = "Source & details") {
            Text(
                text = "Category: ${item.category} · ID: ${item.sourceId}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
