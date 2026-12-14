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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontFamily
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
 * Simple, zero-jargon Trusted People for UPI tab view (L1, Phase 9).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrustedUpiContactsSection(
    availableApps: List<Pair<String, String>>,
    contacts: List<TrustedUpiContactUiItem>,
    @Suppress("UNUSED_PARAMETER") recentSenders: List<Pair<String, String>> = emptyList(),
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
    var customDisplayName by remember { mutableStateOf("") }
    var phoneInput by remember { mutableStateOf("") }
    var vpaInput by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(importedDraft?.requestToken) {
        if (importedDraft != null) {
            senderLabel = importedDraft.displayName
            customDisplayName = importedDraft.displayName
            phoneInput = importedDraft.normalizedPhone.orEmpty()
            validationError = if (importedDraft.normalizedPhone == null) {
                "No 10-digit mobile number found on this contact — enter a number or UPI ID below."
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
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        if (contacts.isNotEmpty()) {
            ModernSectionCard {
                Text(
                    text = "Saved people (${contacts.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                contacts.forEachIndexed { idx, contact ->
                    if (idx > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    }
                    val handleLabel = buildList {
                        contact.vpa?.takeIf { it.isNotBlank() }?.let { add(it) }
                        contact.phoneNumber?.takeIf { it.isNotBlank() }?.let {
                            add(SafetyPolicy.maskPhoneNumber(it))
                        }
                    }.joinToString(" · ")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = contact.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "$handleLabel · ${contact.sourceAppLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row {
                            TextButton(
                                onClick = {
                                    editingId = contact.id
                                    selectedPkg = contact.sourcePackage
                                    senderLabel = contact.senderLabel
                                    customDisplayName = contact.displayName
                                    phoneInput = contact.phoneNumber.orEmpty()
                                    vpaInput = contact.vpa.orEmpty()
                                    validationError = null
                                },
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                Text("Edit")
                            }
                            TextButton(
                                onClick = {
                                    if (editingId == contact.id) editingId = 0L
                                    onRemoveContact(contact.id)
                                },
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }

        ModernSectionCard {
            Text(
                text = if (editingId != 0L) "Edit trusted person" else "Add someone",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Pick a contact safely or type their name and UPI details.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onImportFromContactsClick,
                shape = PillShape,
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text("+ Pick a contact")
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (availableApps.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for ((pkg, label) in availableApps) {
                        FilterChip(
                            selected = selectedPkg == pkg,
                            onClick = { selectedPkg = pkg },
                            shape = PillShape,
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            OutlinedTextField(
                value = senderLabel,
                onValueChange = {
                    senderLabel = it
                    validationError = null
                },
                label = { Text("Name in chat") },
                placeholder = { Text("e.g. Rahul Sharma") },
                singleLine = true,
                shape = InputShape,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = phoneInput,
                onValueChange = {
                    phoneInput = it
                    validationError = null
                },
                label = { Text("Phone number (optional)") },
                isError = !isPhoneLiveValid,
                supportingText = if (!isPhoneLiveValid) {
                    { Text("Enter a valid 10-digit Indian mobile number") }
                } else null,
                singleLine = true,
                shape = InputShape,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = vpaInput,
                onValueChange = {
                    vpaInput = it
                    validationError = null
                },
                label = { Text("UPI ID (optional)") },
                placeholder = { Text("like rahul@okhdfcbank") },
                isError = !isVpaLiveValid,
                supportingText = if (!isVpaLiveValid) {
                    { Text("Check UPI ID format (like rahul@okhdfcbank)") }
                } else null,
                singleLine = true,
                shape = InputShape,
                modifier = Modifier.fillMaxWidth()
            )

            validationError?.let { err ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = err,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        val trimmedSender = senderLabel.trim()
                        val trimmedName = customDisplayName.trim().ifBlank { trimmedSender }
                        val validVpa = trimmedVpa.takeIf { it.isNotEmpty() }
                        val validPhone = normalizedPhone

                        when {
                            trimmedSender.isBlank() || SafetyPolicy.isUnknownSender(trimmedSender) -> {
                                validationError = "Enter their name as shown in your chat"
                            }
                            validVpa != null && !SafetyPolicy.isValidVpa(validVpa) -> {
                                validationError = "Enter a valid UPI ID (like rahul@okhdfcbank)"
                            }
                            isPhoneEntered && validPhone == null -> {
                                validationError = "Enter a valid 10-digit Indian mobile number"
                            }
                            validVpa == null && validPhone == null -> {
                                validationError = "Add a phone number or UPI ID"
                            }
                            else -> {
                                onSaveContact(editingId, selectedPkg, trimmedSender, trimmedName, validPhone, validVpa)
                                editingId = 0L
                                senderLabel = ""
                                customDisplayName = ""
                                phoneInput = ""
                                vpaInput = ""
                                validationError = null
                            }
                        }
                    },
                    shape = PillShape,
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(if (editingId != 0L) "Save changes" else "Save")
                }

                if (editingId != 0L) {
                    OutlinedButton(
                        onClick = {
                            editingId = 0L
                            senderLabel = ""
                            customDisplayName = ""
                            phoneInput = ""
                            vpaInput = ""
                            validationError = null
                        },
                        shape = PillShape,
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text("Cancel")
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            ExpandableDetailsRow(title = "More options") {
                OutlinedTextField(
                    value = customDisplayName,
                    onValueChange = { customDisplayName = it },
                    label = { Text("Nickname for receipts (optional)") },
                    singleLine = true,
                    shape = InputShape,
                    modifier = Modifier.fillMaxWidth()
                )
                if (installedUpiApps.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Preferred UPI app",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedUpiAppPackage == null,
                            onClick = { onSelectUpiApp(null) },
                            shape = PillShape,
                            label = { Text("Auto (${installedUpiApps.first().second})", style = MaterialTheme.typography.labelSmall) }
                        )
                        for ((upiPkg, upiLabel) in installedUpiApps) {
                            FilterChip(
                                selected = selectedUpiAppPackage == upiPkg,
                                onClick = { onSelectUpiApp(upiPkg) },
                                shape = PillShape,
                                label = { Text(upiLabel, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "With a UPI ID, ScreenSense pre-fills the Pay screen. With only a phone number, it copies the number and opens your UPI app.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Calm payment confirmation dialog for amounts above ₹500.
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
        !cmdVpa.isNullOrBlank() -> "UPI ID: $cmdVpa"
        !cmdPhone.isNullOrBlank() -> "Phone: ${SafetyPolicy.maskPhoneNumber(cmdPhone)}"
        else -> "Trusted contact"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = PillShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "Check before paying",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
                Text(
                    text = if (command.amountInr != null) "Pay $amountText?" else "Double-check before paying",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Review details carefully before opening your UPI app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = InputShape,
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "TRUSTED CONTACT",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = command.payeeName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = targetLine,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Source: $sourceAppLabel · $senderLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        command.note?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                text = "Note: $it",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Text(
                    text = if (!command.vpa.isNullOrBlank()) {
                        "Opens your UPI app to verify name & enter PIN. Nothing pays automatically."
                    } else {
                        "Copies their 10-digit number and opens your UPI app. Nothing pays automatically."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Button(
                    onClick = onConfirm,
                    shape = PillShape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                ) {
                    Text(if (!command.vpa.isNullOrBlank()) "Open UPI App" else "Copy & Open UPI")
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    )
}
