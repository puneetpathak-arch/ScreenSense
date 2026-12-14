package com.screensense.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.screensense.domain.action.CalendarAccountOption
import com.screensense.domain.action.CalendarBatchInsertResult
import com.screensense.domain.time.ExtractedDateItem

/**
 * Calm, explicit-confirmation checklist for documents containing multiple dates.
 * Users review & check/uncheck dates, pick their Google Calendar account, and tap
 * `[Import selected (N)]` to batch-insert them cleanly.
 */
@Composable
fun MultiDateImportCard(
    extractionMethod: String,
    items: List<ExtractedDateItem>,
    selectedIds: Set<String>,
    calendars: List<CalendarAccountOption>,
    selectedCalendarId: Long?,
    hasCalendarPermission: Boolean,
    isImporting: Boolean,
    importResult: CalendarBatchInsertResult?,
    onToggleItem: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    onSelectCalendar: (Long) -> Unit,
    onRequestCalendarPermission: () -> Unit,
    onImportSelectedClick: () -> Unit,
    onOpenCalendarClick: () -> Unit,
    onSwitchToSingleSummary: () -> Unit,
    onRenameItem: (id: String, newTitle: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    var calendarMenuExpanded by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<ExtractedDateItem?>(null) }
    var editingTitleDraft by remember { mutableStateOf("") }
    val selectedCount = items.count { it.id in selectedIds }
    val allSelected = selectedCount == items.size && items.isNotEmpty()
    val selectedCalendar = calendars.firstOrNull { it.calendarId == selectedCalendarId }
        ?: calendars.firstOrNull()

    editingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { editingItem = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Rename event") },
            text = {
                OutlinedTextField(
                    value = editingTitleDraft,
                    onValueChange = { editingTitleDraft = it },
                    label = { Text("Event title") },
                    singleLine = true,
                    shape = InputShape,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = editingTitleDraft.trim()
                        if (trimmed.isNotEmpty()) {
                            onRenameItem(item.id, trimmed)
                        }
                        editingItem = null
                    },
                    shape = PillShape,
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { editingItem = null },
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (importResult != null && importResult.insertedCount > 0) {
            ModernSectionCard(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                borderColor = ForestEmeraldBorderLight
            ) {
                Text(
                    text = "Added ${importResult.insertedCount} event${if (importResult.insertedCount == 1) "" else "s"} to Google Calendar",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                selectedCalendar?.let {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${it.displayName} (${it.accountName})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onOpenCalendarClick,
                    shape = PillShape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                ) {
                    Text("Open Google Calendar")
                }
            }
        }

        ModernSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusTag(
                    text = "Private on phone",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                TextButton(
                    onClick = if (allSelected) onClearAll else onSelectAll,
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(if (allSelected) "Clear all" else "Select all")
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Found ${items.size} dates",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Uncheck anything you don't want, pick a calendar, and confirm.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Calendar Account Picker or Permission Request
            if (!hasCalendarPermission) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = InputShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Calendar permission needed",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Needed to pick your Google Calendar and add checked dates.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = onRequestCalendarPermission,
                            shape = PillShape,
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text("Allow")
                        }
                    }
                }
            } else if (calendars.isNotEmpty()) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { calendarMenuExpanded = true },
                        shape = InputShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "GOOGLE CALENDAR",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = selectedCalendar?.let {
                                        if (it.accountName.isNotBlank() && it.accountName != it.displayName) {
                                            "${it.displayName} · ${it.accountName}"
                                        } else {
                                            it.displayName
                                        }
                                    } ?: "Select calendar",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "Change",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = calendarMenuExpanded,
                        onDismissRequest = { calendarMenuExpanded = false }
                    ) {
                        for (cal in calendars) {
                            val calTitle = if (cal.accountName.isNotBlank() && cal.accountName != cal.displayName) {
                                "${cal.displayName} (${cal.accountName})"
                            } else {
                                cal.displayName
                            }
                            DropdownMenuItem(
                                text = { Text(calTitle) },
                                onClick = {
                                    onSelectCalendar(cal.calendarId)
                                    calendarMenuExpanded = false
                                }
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "No writable Google Calendar account found on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Preview checklist
            items.forEachIndexed { idx, item ->
                if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
                val checked = item.id in selectedIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleItem(item.id) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onToggleItem(item.id) }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = item.dateLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            editingItem = item
                            editingTitleDraft = item.title
                        },
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Rename event",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (importResult != null && !importResult.errorReason.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = InputShape,
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = importResult.errorReason.orEmpty(),
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = {
                    if (!hasCalendarPermission) {
                        onRequestCalendarPermission()
                    } else {
                        onImportSelectedClick()
                    }
                },
                enabled = !isImporting && (!hasCalendarPermission || (selectedCount > 0 && selectedCalendar != null)),
                shape = PillShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text(
                    when {
                        isImporting -> "Importing..."
                        !hasCalendarPermission -> "Allow Calendar to import ($selectedCount)"
                        else -> "Import selected ($selectedCount)"
                    }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            ExpandableDetailsRow(title = "Details") {
                Text(
                    text = "Reader: $extractionMethod · Dates found: ${items.size}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Network: 0 B (Nothing left your phone)",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onSwitchToSingleSummary,
                    shape = PillShape,
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text("Switch to single summary")
                }
            }
        }
    }
}
