package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.tasbih.DhikrEntity

@Composable
fun AddEditDhikrDialog(
    existing: DhikrEntity? = null,
    isFr: Boolean,
    onSave: (arabic: String, transliteration: String, translationFr: String, translationEn: String, target: Int) -> Unit,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var arabic by remember(existing) { mutableStateOf(existing?.arabic.orEmpty()) }
    var transliteration by remember(existing) { mutableStateOf(existing?.transliteration.orEmpty()) }
    var translation by remember(existing) {
        mutableStateOf(
            if (existing == null) ""
            else if (isFr) existing.translationFr
            else existing.translationEn
        )
    }
    var targetText by remember(existing) { mutableStateOf((existing?.targetCount ?: 33).toString()) }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when {
                    existing == null && isFr -> "Nouveau dhikr"
                    existing == null -> "New Dhikr"
                    isFr -> "Modifier le dhikr"
                    else -> "Edit Dhikr"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = transliteration,
                    onValueChange = {
                        transliteration = it
                        showError = false
                    },
                    label = { Text(if (isFr) "Translittération *" else "Transliteration *") },
                    singleLine = true,
                    isError = showError,
                    supportingText = if (showError) {
                        { Text(if (isFr) "Champ requis" else "Required field") }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dhikr_transliteration_input")
                )

                OutlinedTextField(
                    value = arabic,
                    onValueChange = { arabic = it },
                    label = { Text(if (isFr) "Texte arabe (optionnel)" else "Arabic text (optional)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dhikr_arabic_input")
                )

                OutlinedTextField(
                    value = translation,
                    onValueChange = { translation = it },
                    label = { Text(if (isFr) "Traduction / sens" else "Translation / meaning") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dhikr_translation_input")
                )

                OutlinedTextField(
                    value = targetText,
                    onValueChange = { input ->
                        if (input.all { it.isDigit() } && input.length <= 5) {
                            targetText = input
                        }
                    },
                    label = { Text(if (isFr) "Objectif (0 = infini)" else "Target (0 = infinite)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dhikr_target_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (transliteration.isBlank()) {
                        showError = true
                        return@Button
                    }
                    val parsedTarget = targetText.toIntOrNull()?.coerceIn(0, 10_000) ?: 33
                    val cleanTrans = translation.trim()
                    val frText = if (isFr) cleanTrans else existing?.translationFr?.ifBlank { cleanTrans } ?: cleanTrans
                    val enText = if (!isFr) cleanTrans else existing?.translationEn?.ifBlank { cleanTrans } ?: cleanTrans
                    onSave(arabic, transliteration, frText, enText, parsedTarget)
                    onDismiss()
                },
                modifier = Modifier.testTag("dhikr_save_button")
            ) {
                Text(if (isFr) "Enregistrer" else "Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (existing?.isCustom == true && onDelete != null) {
                    TextButton(
                        onClick = {
                            onDelete()
                            onDismiss()
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("dhikr_delete_button")
                    ) {
                        Text(if (isFr) "Supprimer" else "Delete")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(if (isFr) "Annuler" else "Cancel")
                }
            }
        }
    )
}

@Composable
fun CustomNumberDialog(
    title: String,
    label: String,
    initialValue: Int,
    minValue: Int = 0,
    maxValue: Int = 10_000,
    isFr: Boolean,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(initialValue) { mutableStateOf(initialValue.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { input ->
                    if (input.all { it.isDigit() } && input.length <= 5) {
                        text = input
                    }
                },
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_number_input")
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val value = (text.toIntOrNull() ?: initialValue).coerceIn(minValue, maxValue)
                    onConfirm(value)
                    onDismiss()
                },
                modifier = Modifier.testTag("custom_number_confirm_button")
            ) {
                Text(if (isFr) "Appliquer" else "Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isFr) "Annuler" else "Cancel")
            }
        }
    )
}

@Composable
fun TasbihReminderSettingsDialog(
    initialSettings: com.example.ui.viewmodels.TasbihReminderSettings,
    isFr: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onSendTestNotification: () -> Unit,
    onSave: (com.example.ui.viewmodels.TasbihReminderSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var notificationsEnabled by remember(initialSettings) { mutableStateOf(initialSettings.notificationsEnabled) }
    var morningEnabled by remember(initialSettings) { mutableStateOf(initialSettings.morningEnabled) }
    var morningHour by remember(initialSettings) { mutableIntStateOf(initialSettings.morningHour) }
    var morningMinute by remember(initialSettings) { mutableIntStateOf(initialSettings.morningMinute) }
    var eveningEnabled by remember(initialSettings) { mutableStateOf(initialSettings.eveningEnabled) }
    var eveningHour by remember(initialSettings) { mutableIntStateOf(initialSettings.eveningHour) }
    var eveningMinute by remember(initialSettings) { mutableIntStateOf(initialSettings.eveningMinute) }

    val morningPresets = listOf(6 to 30, 7 to 30, 8 to 30, 9 to 30)
    val eveningPresets = listOf(19 to 0, 20 to 30, 21 to 30, 22 to 0)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isFr) "Rappels & Protection de Série" else "Reminders & Streak Guard",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isFr) "Notifications quotidiennes" else "Daily notifications",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (isFr) "Alertes de rappel et d'objectif atteint" else "Goal milestone and reminder alerts",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = notificationsEnabled,
                        onCheckedChange = { enabled ->
                            notificationsEnabled = enabled
                            if (enabled) onRequestNotificationPermission()
                        },
                        modifier = Modifier.testTag("tasbih_reminders_master_switch")
                    )
                }

                HorizontalDivider()

                // Morning Adhkar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isFr) "Adhkar du matin" else "Morning adhkar",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Switch(
                        checked = morningEnabled,
                        enabled = notificationsEnabled,
                        onCheckedChange = { morningEnabled = it },
                        modifier = Modifier.testTag("tasbih_morning_switch")
                    )
                }
                if (notificationsEnabled && morningEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        morningPresets.forEach { (h, m) ->
                            val selected = morningHour == h && morningMinute == m
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    morningHour = h
                                    morningMinute = m
                                },
                                label = { Text("%02d:%02d".format(h, m)) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Evening Streak Guard
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isFr) "Garde-série du soir" else "Evening streak guard",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (isFr) "Seulement si l'objectif du jour n'est pas atteint" else "Only notifies if today's goal is unmet",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = eveningEnabled,
                        enabled = notificationsEnabled,
                        onCheckedChange = { eveningEnabled = it },
                        modifier = Modifier.testTag("tasbih_evening_switch")
                    )
                }
                if (notificationsEnabled && eveningEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        eveningPresets.forEach { (h, m) ->
                            val selected = eveningHour == h && eveningMinute == m
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    eveningHour = h
                                    eveningMinute = m
                                },
                                label = { Text("%02d:%02d".format(h, m)) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        onRequestNotificationPermission()
                        onSendTestNotification()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("tasbih_test_notification_button")
                ) {
                    Text(if (isFr) "Envoyer une notification test" else "Send test notification")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (notificationsEnabled) onRequestNotificationPermission()
                    onSave(
                        com.example.ui.viewmodels.TasbihReminderSettings(
                            notificationsEnabled = notificationsEnabled,
                            morningEnabled = morningEnabled,
                            morningHour = morningHour,
                            morningMinute = morningMinute,
                            eveningEnabled = eveningEnabled,
                            eveningHour = eveningHour,
                            eveningMinute = eveningMinute
                        )
                    )
                    onDismiss()
                },
                modifier = Modifier.testTag("tasbih_reminders_save_button")
            ) {
                Text(if (isFr) "Enregistrer" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isFr) "Fermer" else "Close")
            }
        }
    )
}
