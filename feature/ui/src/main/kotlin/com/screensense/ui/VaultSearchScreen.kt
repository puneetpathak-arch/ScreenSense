package com.screensense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.screensense.domain.vault.CaptureStatus
import com.screensense.domain.vault.VaultAnswer
import com.screensense.domain.vault.VaultCitation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Phase 4B + Phase 8 UI (`L1`): Local Memory Vault, Citation Q&A & Paid/Done status toggles.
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
    val categories = listOf(null to "All", "EVENT" to "Events", "BILL" to "Bills", "TICKET" to "Tickets", "TASK" to "Tasks")
    val statusFilters = listOf("PENDING" to "Pending", "COMPLETED" to "Completed", null to "All")
    val istFormatter = DateTimeFormatter.ofPattern("d MMM, h:mm a").withZone(ZoneId.of("Asia/Kolkata"))

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Memory Vault (ObjectBox HNSW)",
            style = MaterialTheme.typography.titleLarge
        )
        Text(
            text = "$indexedCount local item(s) indexed on-device · 0 B network",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("Ask about past events, bills, or tickets") },
            placeholder = { Text("e.g. where did the 4 PM meeting come from?") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((cat, label) in categories) {
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { onCategoryChange(cat) },
                    label = { Text(label) }
                )
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((statusKey, label) in statusFilters) {
                FilterChip(
                    selected = selectedStatusFilter == statusKey,
                    onClick = { onStatusFilterChange(statusKey) },
                    label = { Text(label) }
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onSearchClick,
                enabled = !isSearching && query.isNotBlank()
            ) {
                Text(if (isSearching) "Searching..." else "Search Vault")
            }
        }

        if (answer != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (answer.grounded) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            text = if (answer.grounded) "Grounded · ${answer.latencyMs} ms" else "No local match",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = answer.answerText,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    if (answer.citations.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Verified Citations (${answer.citations.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        for (cite in answer.citations) {
                            VaultRecordCard(
                                item = cite,
                                istFormatter = istFormatter,
                                onToggleStatusClick = onToggleStatusClick
                            )
                        }
                    }
                }
            }
        }

        if (vaultItems.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Vault Captures (${vaultItems.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            for (item in vaultItems) {
                VaultRecordCard(
                    item = item,
                    istFormatter = istFormatter,
                    onToggleStatusClick = onToggleStatusClick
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
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "[${item.sourceId}] · ${item.senderLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (item.status.isCompleted) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer
                    }
                ) {
                    Text(
                        text = item.status.name,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            Text(
                text = "${item.title} · ${istFormatter.format(Instant.ofEpochMilli(item.createdAtMs))}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = item.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val toggleTarget: Pair<String, CaptureStatus>? = when (item.category.uppercase()) {
                "BILL" -> if (item.status == CaptureStatus.PAID) {
                    "Paid ✓ (Mark Pending)" to CaptureStatus.PENDING
                } else {
                    "Mark Paid" to CaptureStatus.PAID
                }
                "TASK" -> if (item.status == CaptureStatus.DONE) {
                    "Done ✓ (Mark Pending)" to CaptureStatus.PENDING
                } else {
                    "Mark Done" to CaptureStatus.DONE
                }
                else -> null
            }

            if (toggleTarget != null) {
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(onClick = { onToggleStatusClick(item, toggleTarget.second) }) {
                    Text(toggleTarget.first, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
