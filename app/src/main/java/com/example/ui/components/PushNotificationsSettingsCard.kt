package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.notifications.PushNotificationManager
import com.example.notifications.PushNotificationManager.FcmSyncState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PushNotificationsSettingsCard(
    allowNotifications: Boolean,
    prayerPushEnabled: Boolean,
    securityAlertsPushEnabled: Boolean,
    prePrayerReminderMinutes: Int,
    fcmSyncState: FcmSyncState,
    fcmTokenLastSyncedAt: Long,
    isTestInFlight: Boolean,
    onPrayerPushChanged: (Boolean) -> Unit,
    onSecurityAlertsPushChanged: (Boolean) -> Unit,
    onPrePrayerMinutesChanged: (Int) -> Unit,
    onSyncTokenClick: (forceRefresh: Boolean) -> Unit,
    onSendTestClick: (category: String, onResult: (Result<String>) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(PushNotificationManager.hasNotificationPermission(context))
    }
    var lastTestFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (granted) {
            onSyncTokenClick(false)
        } else {
            Toast.makeText(
                context,
                "Permission de notification refusée. Activez-la dans les réglages système.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    LaunchedEffect(allowNotifications, prayerPushEnabled, securityAlertsPushEnabled) {
        hasPermission = PushNotificationManager.hasNotificationPermission(context)
    }

    val statusText: String
    val statusColor = when {
        !allowNotifications || (!prayerPushEnabled && !securityAlertsPushEnabled) -> {
            statusText = "Désactivé"
            MaterialTheme.colorScheme.outline
        }
        !hasPermission -> {
            statusText = "Permission requise"
            MaterialTheme.colorScheme.error
        }
        fcmSyncState is FcmSyncState.Syncing -> {
            statusText = "Synchronisation..."
            MaterialTheme.colorScheme.primary
        }
        fcmSyncState is FcmSyncState.Active -> {
            statusText = "Actif"
            MaterialTheme.colorScheme.primary
        }
        fcmSyncState is FcmSyncState.Error -> {
            statusText = "Erreur"
            MaterialTheme.colorScheme.error
        }
        else -> {
            statusText = "En attente"
            MaterialTheme.colorScheme.secondary
        }
    }

    val dateFormatter = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE) }
    val reminderOptions = remember { listOf(0, 5, 10, 15, 30) }
    val deviceTimezone = remember { TimeZone.getDefault().id }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("push_notifications_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = androidx.compose.foundation.BorderStroke(
            0.85.dp,
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header with live status pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (hasPermission && allowNotifications) {
                            Icons.Default.NotificationsActive
                        } else {
                            Icons.Default.NotificationsOff
                        },
                        contentDescription = null,
                        tint = statusColor
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Notifications push Firebase",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Prières & sécurité d'identité en temps réel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Runtime permission prompt for Android 13+
            if (!hasPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Autorisez les notifications Android pour recevoir les alertes de sécurité et les rappels de prière même lorsque l'application est fermée.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                                modifier = Modifier.testTag("push_permission_button"),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                )
                            ) {
                                Text("Autoriser")
                            }
                            TextButton(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    }
                                    runCatching { context.startActivity(intent) }
                                },
                                modifier = Modifier.testTag("push_open_system_settings_button")
                            ) {
                                Text(
                                    "Réglages système",
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
            Spacer(modifier = Modifier.height(12.dp))

            // 1. Prayer reminders push toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Rappels de prières (Push FCM)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Fuseau : $deviceTimezone (position arrondie ~11 km si partagée)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = prayerPushEnabled && allowNotifications,
                    enabled = allowNotifications,
                    onCheckedChange = onPrayerPushChanged,
                    modifier = Modifier.testTag("push_prayer_toggle")
                )
            }

            if (prayerPushEnabled && allowNotifications) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Rappel anticipé avant la prière",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    reminderOptions.forEach { minutes ->
                        val label = if (minutes == 0) "À l'heure" else "${minutes} min"
                        FilterChip(
                            selected = prePrayerReminderMinutes == minutes,
                            onClick = { onPrePrayerMinutesChanged(minutes) },
                            label = { Text(label) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("push_pre_reminder_${minutes}_chip")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
            Spacer(modifier = Modifier.height(12.dp))

            // 2. Digital identity security alerts toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Alertes de sécurité de l'identité",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Scan QR, révocation, suspension, changement de rôle et vérification",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = securityAlertsPushEnabled && allowNotifications,
                    enabled = allowNotifications,
                    onCheckedChange = onSecurityAlertsPushChanged,
                    modifier = Modifier.testTag("push_security_toggle")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
            Spacer(modifier = Modifier.height(10.dp))

            // Token sync info
            val syncInfo = when (fcmSyncState) {
                is FcmSyncState.Active -> {
                    val timeLabel = if (fcmSyncState.lastSyncedAt > 0L) {
                        dateFormatter.format(Date(fcmSyncState.lastSyncedAt))
                    } else ""
                    "Jeton FCM : ${fcmSyncState.tokenPreview}${if (timeLabel.isNotEmpty()) " • $timeLabel" else ""}"
                }
                is FcmSyncState.Syncing -> "Synchronisation du jeton FCM avec Firebase..."
                is FcmSyncState.Error -> fcmSyncState.message
                is FcmSyncState.PermissionRequired -> "Permission POST_NOTIFICATIONS requise."
                is FcmSyncState.Disabled -> "Service push FCM en pause."
                is FcmSyncState.Idle -> {
                    if (fcmTokenLastSyncedAt > 0L) {
                        "Dernière synchro : ${dateFormatter.format(Date(fcmTokenLastSyncedAt))}"
                    } else {
                        "Jeton FCM non encore synchronisé."
                    }
                }
            }
            Text(
                text = syncInfo,
                style = MaterialTheme.typography.bodySmall,
                color = if (fcmSyncState is FcmSyncState.Error) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Sync + real FCM test buttons
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onSyncTokenClick(true) },
                    enabled = allowNotifications && hasPermission && fcmSyncState !is FcmSyncState.Syncing,
                    modifier = Modifier.testTag("push_sync_token_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (fcmSyncState is FcmSyncState.Syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Synchroniser")
                }

                OutlinedButton(
                    onClick = {
                        lastTestFeedback = null
                        onSendTestClick("prayer") { res ->
                            val pair = res.fold(
                                onSuccess = { true to it },
                                onFailure = { false to (it.localizedMessage ?: "Échec d'envoi FCM.") }
                            )
                            lastTestFeedback = pair
                            Toast.makeText(context, pair.second, Toast.LENGTH_LONG).show()
                        }
                    },
                    enabled = allowNotifications && hasPermission && !isTestInFlight && prayerPushEnabled,
                    modifier = Modifier.testTag("push_test_prayer_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Tester prière")
                }

                OutlinedButton(
                    onClick = {
                        lastTestFeedback = null
                        onSendTestClick("security") { res ->
                            val pair = res.fold(
                                onSuccess = { true to it },
                                onFailure = { false to (it.localizedMessage ?: "Échec d'envoi FCM.") }
                            )
                            lastTestFeedback = pair
                            Toast.makeText(context, pair.second, Toast.LENGTH_LONG).show()
                        }
                    },
                    enabled = allowNotifications && hasPermission && !isTestInFlight && securityAlertsPushEnabled,
                    modifier = Modifier.testTag("push_test_security_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        Icons.Default.Security,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Tester sécurité")
                }
            }

            if (isTestInFlight) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        "Envoi via Firebase Cloud Functions...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            lastTestFeedback?.let { (success, message) ->
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = if (success) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}
