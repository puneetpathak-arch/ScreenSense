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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.screensense.domain.action.ActionCommand
import com.screensense.domain.action.SafetyPolicy
import java.util.Locale

data class TrustedUpiContactUiItem(
    val id: Long,
    val sourcePackage: String,
    val sourceAppLabel: String,
    val senderLabel: String,
    val displayName: String,
    val phoneNumber: String? = null,
    val vpa: String? = null
)

data class ImportedContactDraft(
    val requestToken: Long,
    val displayName: String,
    val normalizedPhone: String?
)

/**
 * Settings UI to manually add, import via system Contact Picker, edit, and remove
 * **Pinned Trusted UPI Contacts** (Phase 9).
 *
 * - Zero `READ_CONTACTS` permission (uses `Intent.ACTION_PICK` per-contact URI).
 * - Validates strict VPA regex (`^[a-zA-Z0-9._-]{2,256}@[a-zA-Z]{2,64}$`) and
 *   Indian 10-digit mobile regex (`^[6-9][0-9]{9}$`) live.
 * - Requires at least one of VPA or normalized 10-digit phone number before saving.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrustedUpiContactsSection(
    availableApps: List<Pair<String, String>>,
    contacts: List<TrustedUpiContactUiItem>,
    recentSenders: List<Pair<String, String>> = emptyList(),
    installedUpiApps: List<Pair<String, String>> = emptyList(),
    selectedUpiAppPackage: String? = null,
    onSelectUpiApp: (String?) -> Unit = {},
    importedDraft: ImportedContactDraft? = null,
    onImportFromContactsClick: () -> Unit = {},
    onSaveContact: (
        id: Long,
        sourcePackage: String,
        senderLabel: String,
        displayName: String,
        phoneNumber: String?,
        vpa: String?
    ) -> Unit,
    onRemoveContact: (id: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val defaultPkg = availableApps.firstOrNull()?.first ?: "com.whatsapp"
    var editingId by remember { mutableStateOf(0L) }
    var selectedPkg by remember { mutableStateOf(defaultPkg) }
    var senderLabel by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var phoneInput by remember { mutableStateOf("") }
    var vpaInput by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(importedDraft?.requestToken) {
        if (importedDraft != null) {
            displayName = importedDraft.displayName
            if (senderLabel.isBlank()) {
                senderLabel = importedDraft.displayName
            }
            phoneInput = importedDraft.normalizedPhone.orEmpty()
            validationError = if (importedDraft.normalizedPhone == null) {
                "Picked contact has no valid 10-digit Indian mobile number (add phone or UPI ID)"
            } else {
                null
            }
        }
    }

    val trimmedVpa = vpaInput.trim()
    val normalizedPhone = SafetyPolicy.normalizeIndianPhone(phoneInput)
    val isVpaEntered = trimmedVpa.isNotEmpty()
    val isVpaLiveValid = !isVpaEntered || SafetyPolicy.isValidVpa(trimmedVpa)
    val isPhoneEntered = phoneInput.trim().isNotEmpty()
    val isPhoneLiveValid = !isPhoneEntered || normalizedPhone != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        HorizontalDivider()
        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Pinned Trusted UPI Contacts",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = "Exact (source app + sender label) pinning only. Zero READ_CONTACTS permission or fuzzy matching.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (installedUpiApps.isNotEmpty()) {
            Text(
                text = "Default UPI App (for payments)",
                style = MaterialTheme.typography.labelMedium
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = selectedUpiAppPackage == null,
                    onClick = { onSelectUpiApp(null) },
                    label = { Text("Auto (${installedUpiApps.first().second})", style = MaterialTheme.typography.labelSmall) }
                )
                for ((upiPkg, upiLabel) in installedUpiApps) {
                    FilterChip(
                        selected = selectedUpiAppPackage == upiPkg,
                        onClick = { onSelectUpiApp(upiPkg) },
                        label = { Text(upiLabel, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        OutlinedButton(onClick = onImportFromContactsClick) {
            Text("+ Import from Contacts")
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (availableApps.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((pkg, label) in availableApps) {
                    FilterChip(
                        selected = selectedPkg == pkg,
                        onClick = { selectedPkg = pkg },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }

        OutlinedTextField(
            value = senderLabel,
            onValueChange = {
                senderLabel = it
                validationError = null
            },
            label = { Text("Exact Notification Sender Label") },
            supportingText = {
                Text("Must match notification title exactly (e.g. WhatsApp contact/group name)")
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (recentSenders.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Recent notification senders (tap to copy exact sender label):",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val appLabels = availableApps.toMap()
                for ((pkg, sender) in recentSenders.take(6)) {
                    AssistChip(
                        onClick = {
                            selectedPkg = pkg
                            senderLabel = sender
                            validationError = null
                        },
                        label = {
                            Text(
                                "${appLabels[pkg] ?: pkg}: $sender",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = displayName,
            onValueChange = {
                displayName = it
                validationError = null
            },
            label = { Text("Payee Display Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = phoneInput,
            onValueChange = {
                phoneInput = it
                validationError = null
            },
            label = { Text("Phone Number (optional 10-digit Indian mobile)") },
            isError = !isPhoneLiveValid,
            supportingText = if (!isPhoneLiveValid) {
                { Text("Enter valid 10-digit Indian mobile (starts with 6-9)") }
            } else if (normalizedPhone != null) {
                { Text("Normalized: $normalizedPhone") }
            } else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = vpaInput,
            onValueChange = {
                vpaInput = it
                validationError = null
            },
            label = { Text("UPI ID / VPA (optional, e.g. rahul@okicici)") },
            isError = !isVpaLiveValid,
            supportingText = if (!isVpaLiveValid) {
                { Text("Invalid VPA format (expected name@bankhandle)") }
            } else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "With UPI ID → pre-filled Pay screen. With phone number only → copies number & opens your UPI app.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        validationError?.let { err ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val trimmedSender = senderLabel.trim()
                    val trimmedName = displayName.trim().ifBlank { trimmedSender }
                    val validVpa = trimmedVpa.takeIf { it.isNotEmpty() }
                    val validPhone = normalizedPhone

                    when {
                        trimmedSender.isBlank() || SafetyPolicy.isUnknownSender(trimmedSender) -> {
                            validationError = "Enter a valid non-unknown sender label"
                        }
                        validVpa != null && !SafetyPolicy.isValidVpa(validVpa) -> {
                            validationError = "Invalid UPI VPA format (expected name@bankhandle)"
                        }
                        isPhoneEntered && validPhone == null -> {
                            validationError = "Invalid 10-digit Indian mobile number"
                        }
                        validVpa == null && validPhone == null -> {
                            validationError = "Provide at least one of UPI ID (VPA) or 10-digit phone number"
                        }
                        else -> {
                            onSaveContact(editingId, selectedPkg, trimmedSender, trimmedName, validPhone, validVpa)
                            editingId = 0L
                            senderLabel = ""
                            displayName = ""
                            phoneInput = ""
                            vpaInput = ""
                            validationError = null
                        }
                    }
                }
            ) {
                Text(if (editingId != 0L) "Update Pinned Contact" else "Pin UPI Contact")
            }

            if (editingId != 0L) {
                OutlinedButton(onClick = {
                    editingId = 0L
                    senderLabel = ""
                    displayName = ""
                    phoneInput = ""
                    vpaInput = ""
                    validationError = null
                }) {
                    Text("Cancel Edit")
                }
            }
        }

        if (contacts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            for (contact in contacts) {
                val handleLabel = buildList {
                    contact.vpa?.takeIf { it.isNotBlank() }?.let { add(it) }
                    contact.phoneNumber?.takeIf { it.isNotBlank() }?.let {
                        add(SafetyPolicy.maskPhoneNumber(it))
                    }
                }.joinToString(" · ")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${contact.displayName} · $handleLabel",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${contact.sourceAppLabel} · ${contact.senderLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row {
                            TextButton(onClick = {
                                editingId = contact.id
                                selectedPkg = contact.sourcePackage
                                senderLabel = contact.senderLabel
                                displayName = contact.displayName
                                phoneInput = contact.phoneNumber.orEmpty()
                                vpaInput = contact.vpa.orEmpty()
                                validationError = null
                            }) {
                                Text("Edit")
                            }
                            TextButton(onClick = {
                                if (editingId == contact.id) editingId = 0L
                                onRemoveContact(contact.id)
                            }) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Explicit UPI payment draft confirmation dialog (Phase 9) displaying recipient name,
 * VPA or masked phone number, source app, sender label, and INR amount before launching UPI.
 */
@Composable
fun UpiConfirmDialog(
    command: ActionCommand.OpenUpiDraft,
    sourceAppLabel: String,
    senderLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val amountText = command.amountInr?.let {
        "₹${String.format(Locale.ENGLISH, "%.2f", it)}"
    } ?: "Open amount"
    val cmdVpa = command.vpa
    val cmdPhone = command.phoneNumber
    val targetLine = when {
        !cmdVpa.isNullOrBlank() -> "VPA: $cmdVpa"
        !cmdPhone.isNullOrBlank() -> "Phone: ${SafetyPolicy.maskPhoneNumber(cmdPhone)}"
        else -> "Target: Verified contact"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Confirm UPI Payment Draft") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Payee: ${command.payeeName}", fontWeight = FontWeight.SemiBold)
                Text(targetLine)
                Text("Amount: $amountText", fontWeight = FontWeight.SemiBold)
                Text("Source App: $sourceAppLabel")
                Text("Sender: $senderLabel")
                command.note?.takeIf { it.isNotBlank() }?.let {
                    Text("Note: $it", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = if (!command.vpa.isNullOrBlank()) {
                            "Opens your UPI app pre-filled. You still verify & enter UPI PIN inside the UPI app."
                        } else {
                            "Copies the verified 10-digit number and opens your UPI app. You verify & enter UPI PIN inside the UPI app."
                        },
                        modifier = Modifier.padding(8.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(if (!command.vpa.isNullOrBlank()) "Open UPI App" else "Copy & Open UPI")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
