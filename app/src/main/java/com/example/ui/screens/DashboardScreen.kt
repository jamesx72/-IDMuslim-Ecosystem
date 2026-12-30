package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.notifications.PushNotificationManager
import com.example.ui.components.DashboardAlertType
import com.example.ui.components.DashboardIdentityStatusHeroCard
import com.example.ui.components.DashboardMiniStatsRow
import com.example.ui.components.DashboardNotificationEntry
import com.example.ui.components.DashboardNotificationsSection
import com.example.ui.components.DashboardQuickAction
import com.example.ui.components.DashboardQuickActionsSection
import com.example.ui.components.DashboardTopBar
import com.example.ui.components.NotificationsDialog
import com.example.ui.viewmodels.EventViewModel
import com.google.firebase.auth.FirebaseAuth
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    viewModel: EventViewModel,
    isAdminOrModerator: Boolean,
    isDarkThemeActive: Boolean,
    onNavigateToProfile: () -> Unit,
    onNavigateToDigitalIdQr: () -> Unit,
    onNavigateToScanner: () -> Unit,
    onNavigateToDigitalWallet: () -> Unit,
    onNavigateToQibla: () -> Unit,
    onNavigateToTasbih: () -> Unit,
    onNavigateToHalalVerifier: () -> Unit,
    onNavigateToMap: () -> Unit,
    onNavigateToEvents: () -> Unit,
    onNavigateToVerificationHistory: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToAdmin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val language by viewModel.language.collectAsStateWithLifecycle()
    val isFrench = language.equals("fr", ignoreCase = true)

    val verificationStatus by viewModel.verificationStatus.collectAsStateWithLifecycle()
    val isUserVerified by viewModel.isUserVerified.collectAsStateWithLifecycle()
    val isAccountSuspended by viewModel.isAccountSuspended.collectAsStateWithLifecycle()
    val isDeviceCompromised by viewModel.isDeviceCompromised.collectAsStateWithLifecycle()
    val profileFullName by viewModel.profileFullName.collectAsStateWithLifecycle()
    val profileCommunity by viewModel.profileCommunityAffiliation.collectAsStateWithLifecycle()
    val cachedProfile by viewModel.cachedUserProfile.collectAsStateWithLifecycle()
    val membershipTier by viewModel.membershipTier.collectAsStateWithLifecycle()
    val cardTheme by viewModel.cardTheme.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val isCardSyncing by viewModel.isCardSyncing.collectAsStateWithLifecycle()
    val lastSyncTime by viewModel.lastBackgroundSyncTime.collectAsStateWithLifecycle()
    val fcmSyncState by viewModel.fcmSyncState.collectAsStateWithLifecycle()
    val userDocuments by viewModel.userDocuments.collectAsStateWithLifecycle()
    val allEvents by viewModel.allEvents.collectAsStateWithLifecycle()
    val userActivityLogs by viewModel.userActivityLogs.collectAsStateWithLifecycle()
    val localActivityLogs by viewModel.activityLogs.collectAsStateWithLifecycle()

    val currentUser = remember {
        runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
    }
    val resolvedName = remember(profileFullName, cachedProfile, currentUser, isFrench) {
        profileFullName?.takeIf { it.isNotBlank() }
            ?: cachedProfile?.fullName?.takeIf { it.isNotBlank() }
            ?: currentUser?.displayName?.takeIf { it.isNotBlank() }
            ?: if (isFrench) "Membre IDMuslim" else "IDMuslim Member"
    }
    val resolvedMemberId = remember(cachedProfile, currentUser) {
        cachedProfile?.idNumber?.takeIf { it.isNotBlank() }
            ?: currentUser?.uid?.let { "IDM-${it.take(8).uppercase()}" }
            ?: "IDM-LOCAL"
    }
    val resolvedCommunity = remember(profileCommunity, cachedProfile) {
        profileCommunity?.takeIf { it.isNotBlank() }
            ?: cachedProfile?.community?.takeIf { it.isNotBlank() }
            ?: ""
    }

    val lastSyncLabel = remember(lastSyncTime, isOnline, isCardSyncing, isFrench) {
        when {
            isCardSyncing -> if (isFrench) "Synchronisation en cours…" else "Syncing identity…"
            !isOnline -> if (isFrench) "Mode hors-ligne • Données locales chiffrées" else "Offline mode • Encrypted local cache"
            lastSyncTime > 0L -> {
                val formatted = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(lastSyncTime))
                if (isFrench) "Dernière synchro : $formatted" else "Last sync: $formatted"
            }
            else -> if (isFrench) "Synchronisation temps réel prête" else "Real-time sync ready"
        }
    }

    val notifications = remember(
        verificationStatus,
        isUserVerified,
        isAccountSuspended,
        isDeviceCompromised,
        isOnline,
        fcmSyncState,
        userActivityLogs,
        localActivityLogs,
        isFrench
    ) {
        buildDashboardNotifications(
            isFrench = isFrench,
            verificationStatus = verificationStatus,
            isVerified = isUserVerified,
            isSuspended = isAccountSuspended,
            isDeviceCompromised = isDeviceCompromised,
            isOnline = isOnline,
            fcmSyncState = fcmSyncState,
            remoteLogs = userActivityLogs,
            localLogs = localActivityLogs,
            onOpenProfile = onNavigateToProfile,
            onOpenVerificationHistory = onNavigateToVerificationHistory,
            onOpenSettings = onNavigateToSettings
        )
    }

    var showNotificationsDialog by remember { mutableStateOf(false) }
    var contentVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        contentVisible = true
    }

    val quickActions = remember(isFrench, isAdminOrModerator) {
        buildList {
            add(
                DashboardQuickAction(
                    id = "profile",
                    label = if (isFrench) "Carte ID" else "ID Card",
                    subtitle = if (isFrench) "Identité complète" else "Full identity",
                    icon = Icons.Default.Badge,
                    isAccent = true,
                    testTag = "dashboard_action_profile",
                    onClick = onNavigateToProfile
                )
            )
            add(
                DashboardQuickAction(
                    id = "qr",
                    label = if (isFrench) "QR Sécurisé" else "Secure QR",
                    subtitle = if (isFrench) "Présenter & NFC" else "Present & NFC",
                    icon = Icons.Default.QrCode2,
                    isAccent = true,
                    testTag = "dashboard_action_qr",
                    onClick = onNavigateToDigitalIdQr
                )
            )
            add(
                DashboardQuickAction(
                    id = "scanner",
                    label = if (isFrench) "Scanner" else "Scanner",
                    subtitle = if (isFrench) "Contrôler un code" else "Verify a code",
                    icon = Icons.Default.QrCodeScanner,
                    testTag = "dashboard_action_scanner",
                    onClick = onNavigateToScanner
                )
            )
            add(
                DashboardQuickAction(
                    id = "wallet",
                    label = if (isFrench) "Coffre-fort" else "Vault",
                    subtitle = if (isFrench) "Documents chiffrés" else "Encrypted docs",
                    icon = Icons.Default.EnhancedEncryption,
                    testTag = "dashboard_action_wallet",
                    onClick = onNavigateToDigitalWallet
                )
            )
            add(
                DashboardQuickAction(
                    id = "qibla",
                    label = if (isFrench) "Qibla" else "Qibla",
                    subtitle = if (isFrench) "Direction & prières" else "Direction & prayers",
                    icon = Icons.Default.Explore,
                    testTag = "dashboard_action_qibla",
                    onClick = onNavigateToQibla
                )
            )
            add(
                DashboardQuickAction(
                    id = "tasbih",
                    label = "Tasbih",
                    subtitle = if (isFrench) "Compteur dhikr" else "Dhikr counter",
                    icon = Icons.Default.TouchApp,
                    testTag = "dashboard_action_tasbih",
                    onClick = onNavigateToTasbih
                )
            )
            add(
                DashboardQuickAction(
                    id = "halal",
                    label = if (isFrench) "Vérif Halal" else "Halal Check",
                    subtitle = if (isFrench) "Certificats" else "Certificates",
                    icon = Icons.Default.Verified,
                    testTag = "dashboard_action_halal",
                    onClick = onNavigateToHalalVerifier
                )
            )
            add(
                DashboardQuickAction(
                    id = "map",
                    label = if (isFrench) "Mosquées" else "Mosques",
                    subtitle = if (isFrench) "Carte & annuaire" else "Map & directory",
                    icon = Icons.Default.LocationOn,
                    testTag = "dashboard_action_map",
                    onClick = onNavigateToMap
                )
            )
            add(
                DashboardQuickAction(
                    id = "history",
                    label = if (isFrench) "Historique" else "History",
                    subtitle = if (isFrench) "Contrôles QR" else "QR checks",
                    icon = Icons.Default.History,
                    testTag = "dashboard_action_history",
                    onClick = onNavigateToVerificationHistory
                )
            )
            if (isAdminOrModerator) {
                add(
                    DashboardQuickAction(
                        id = "admin",
                        label = "Admin",
                        subtitle = if (isFrench) "Modération" else "Moderation",
                        icon = Icons.Default.AdminPanelSettings,
                        testTag = "dashboard_action_admin",
                        onClick = onNavigateToAdmin
                    )
                )
            }
        }
    }

    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.surfaceContainerLow,
            MaterialTheme.colorScheme.background
        )
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .testTag("dashboard_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 1040.dp)
        ) {
            val isWideLayout = maxWidth >= 720.dp
            val quickActionColumns = if (maxWidth >= 600.dp) 3 else 2

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("dashboard_scroll_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                item(key = "header") {
                    DashboardTopBar(
                        userName = resolvedName,
                        greetingSubtitle = if (isFrench) "Assalamu Alaykum" else "Assalamu Alaykum",
                        isDark = isDarkThemeActive,
                        unreadCount = notifications.count {
                            it.type == DashboardAlertType.WARNING || it.type == DashboardAlertType.ERROR
                        }.ifZero { notifications.size.coerceAtMost(9) },
                        onToggleTheme = {
                            viewModel.updateDarkTheme(if (isDarkThemeActive) "light" else "dark")
                        },
                        onNotificationsClick = { showNotificationsDialog = true },
                        onSettingsClick = onNavigateToSettings
                    )
                }

                if (isWideLayout) {
                    item(key = "wide_hero_and_notifications") {
                        AnimatedVisibility(
                            visible = contentVisible,
                            enter = fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 12 }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(
                                    modifier = Modifier.weight(1.15f),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    DashboardIdentityStatusHeroCard(
                                        userName = resolvedName,
                                        memberId = resolvedMemberId,
                                        communityName = resolvedCommunity,
                                        verificationStatus = verificationStatus,
                                        isVerified = isUserVerified,
                                        isSuspended = isAccountSuspended,
                                        membershipTier = membershipTier,
                                        isOnline = isOnline,
                                        isCardSyncing = isCardSyncing,
                                        lastSyncLabel = lastSyncLabel,
                                        cardThemeIndex = cardTheme,
                                        isFrench = isFrench,
                                        onPrimaryAction = {
                                            when {
                                                isAccountSuspended -> showNotificationsDialog = true
                                                isUserVerified -> onNavigateToDigitalIdQr()
                                                else -> onNavigateToProfile()
                                            }
                                        },
                                        onSecondaryAction = onNavigateToProfile
                                    )
                                    DashboardMiniStatsRow(
                                        documentCount = userDocuments.size,
                                        eventsCount = allEvents.size,
                                        isOnline = isOnline,
                                        isFrench = isFrench,
                                        onDocumentsClick = onNavigateToDigitalWallet,
                                        onEventsClick = onNavigateToEvents
                                    )
                                }
                                DashboardNotificationsSection(
                                    title = if (isFrench) "Notifications" else "Notifications",
                                    seeAllLabel = if (isFrench) "Tout voir" else "See all",
                                    emptyTitle = if (isFrench) "Aucune alerte récente" else "No recent alerts",
                                    emptySubtitle = if (isFrench) "Votre identité IDMuslim est à jour." else "Your IDMuslim identity is up to date.",
                                    notifications = notifications,
                                    onSeeAllClick = { showNotificationsDialog = true },
                                    modifier = Modifier.weight(0.95f)
                                )
                            }
                        }
                    }
                } else {
                    item(key = "hero") {
                        AnimatedVisibility(
                            visible = contentVisible,
                            enter = fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 10 }
                        ) {
                            DashboardIdentityStatusHeroCard(
                                userName = resolvedName,
                                memberId = resolvedMemberId,
                                communityName = resolvedCommunity,
                                verificationStatus = verificationStatus,
                                isVerified = isUserVerified,
                                isSuspended = isAccountSuspended,
                                membershipTier = membershipTier,
                                isOnline = isOnline,
                                isCardSyncing = isCardSyncing,
                                lastSyncLabel = lastSyncLabel,
                                cardThemeIndex = cardTheme,
                                isFrench = isFrench,
                                onPrimaryAction = {
                                    when {
                                        isAccountSuspended -> showNotificationsDialog = true
                                        isUserVerified -> onNavigateToDigitalIdQr()
                                        else -> onNavigateToProfile()
                                    }
                                },
                                onSecondaryAction = onNavigateToProfile
                            )
                        }
                    }

                    item(key = "mini_stats") {
                        DashboardMiniStatsRow(
                            documentCount = userDocuments.size,
                            eventsCount = allEvents.size,
                            isOnline = isOnline,
                            isFrench = isFrench,
                            onDocumentsClick = onNavigateToDigitalWallet,
                            onEventsClick = onNavigateToEvents
                        )
                    }
                }

                item(key = "quick_actions") {
                    AnimatedVisibility(
                        visible = contentVisible,
                        enter = fadeIn(tween(300, delayMillis = 50)) + slideInVertically(tween(300, delayMillis = 50)) { it / 12 }
                    ) {
                        DashboardQuickActionsSection(
                            title = if (isFrench) "Accès rapides" else "Quick Access",
                            actions = quickActions,
                            columns = quickActionColumns
                        )
                    }
                }

                if (!isWideLayout) {
                    item(key = "notifications") {
                        DashboardNotificationsSection(
                            title = if (isFrench) "Notifications" else "Notifications",
                            seeAllLabel = if (isFrench) "Tout voir" else "See all",
                            emptyTitle = if (isFrench) "Aucune alerte récente" else "No recent alerts",
                            emptySubtitle = if (isFrench) "Votre identité IDMuslim est à jour." else "Your IDMuslim identity is up to date.",
                            notifications = notifications,
                            onSeeAllClick = { showNotificationsDialog = true }
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }

    if (showNotificationsDialog) {
        NotificationsDialog(
            notifications = notifications.map { it.toDialogMap() },
            onDismiss = { showNotificationsDialog = false }
        )
    }
}

private inline fun Int.ifZero(default: () -> Int): Int = if (this == 0) default() else this

private fun buildDashboardNotifications(
    isFrench: Boolean,
    verificationStatus: String,
    isVerified: Boolean,
    isSuspended: Boolean,
    isDeviceCompromised: Boolean,
    isOnline: Boolean,
    fcmSyncState: PushNotificationManager.FcmSyncState,
    remoteLogs: List<EventViewModel.FirestoreActivityLog>,
    localLogs: List<com.example.data.ActivityLogEntity>,
    onOpenProfile: () -> Unit,
    onOpenVerificationHistory: () -> Unit,
    onOpenSettings: () -> Unit
): List<DashboardNotificationEntry> {
    val entries = mutableListOf<DashboardNotificationEntry>()

    when {
        isSuspended || verificationStatus.equals("SUSPENDED", true) || verificationStatus.equals("REVOKED", true) -> {
            entries.add(
                DashboardNotificationEntry(
                    id = "status_suspended",
                    title = if (isFrench) "Identité suspendue" else "Identity suspended",
                    message = if (isFrench) {
                        "Votre carte numérique est temporairement restreinte. Contactez votre administration."
                    } else {
                        "Your digital ID is temporarily restricted. Please contact your administrator."
                    },
                    timeLabel = if (isFrench) "Maintenant" else "Now",
                    type = DashboardAlertType.ERROR,
                    onClick = onOpenVerificationHistory
                )
            )
        }
        isVerified || verificationStatus.equals("VERIFIED", true) -> {
            entries.add(
                DashboardNotificationEntry(
                    id = "status_verified",
                    title = if (isFrench) "Identité IDMuslim active" else "IDMuslim Identity active",
                    message = if (isFrench) {
                        "Votre profil est vérifié. Votre carte QR et NFC sont prêtes à l'emploi."
                    } else {
                        "Your profile is verified. Your QR and NFC ID card are ready to use."
                    },
                    timeLabel = if (isFrench) "Actif" else "Active",
                    type = DashboardAlertType.SUCCESS,
                    onClick = onOpenProfile
                )
            )
        }
        verificationStatus.equals("PENDING", true) -> {
            entries.add(
                DashboardNotificationEntry(
                    id = "status_pending",
                    title = if (isFrench) "Vérification en attente" else "Verification pending",
                    message = if (isFrench) {
                        "Votre dossier est en cours d'examen par un modérateur IDMuslim."
                    } else {
                        "Your application is currently being reviewed by an IDMuslim moderator."
                    },
                    timeLabel = if (isFrench) "En cours" else "In review",
                    type = DashboardAlertType.WARNING,
                    onClick = onOpenProfile
                )
            )
        }
        else -> {
            entries.add(
                DashboardNotificationEntry(
                    id = "status_unverified",
                    title = if (isFrench) "Action requise : vérification" else "Action required: verify ID",
                    message = if (isFrench) {
                        "Complétez la vérification pour obtenir votre badge émeraude et activer le QR sécurisé."
                    } else {
                        "Complete verification to unlock your emerald badge and secure QR code."
                    },
                    timeLabel = if (isFrench) "À faire" else "Pending",
                    type = DashboardAlertType.WARNING,
                    onClick = onOpenProfile
                )
            )
        }
    }

    if (isDeviceCompromised) {
        entries.add(
            DashboardNotificationEntry(
                id = "device_integrity",
                title = if (isFrench) "Alerte d'intégrité appareil" else "Device integrity alert",
                message = if (isFrench) {
                    "Environnement modifié ou déboguable détecté. Vérifiez vos paramètres de sécurité."
                } else {
                    "Rooted or debuggable environment detected. Review your security settings."
                },
                timeLabel = if (isFrench) "Sécurité" else "Security",
                type = DashboardAlertType.WARNING,
                onClick = onOpenSettings
            )
        )
    }

    if (!isOnline) {
        entries.add(
            DashboardNotificationEntry(
                id = "offline_mode",
                title = if (isFrench) "Mode hors-ligne actif" else "Offline mode active",
                message = if (isFrench) {
                    "Vos justificatifs locaux chiffrés restent disponibles sans connexion réseau."
                } else {
                    "Your encrypted local records remain accessible without a network connection."
                },
                timeLabel = if (isFrench) "Local" else "Local",
                type = DashboardAlertType.INFO,
                onClick = null
            )
        )
    }

    if (fcmSyncState is PushNotificationManager.FcmSyncState.PermissionRequired) {
        entries.add(
            DashboardNotificationEntry(
                id = "fcm_permission",
                title = if (isFrench) "Alertes push désactivées" else "Push alerts disabled",
                message = if (isFrench) {
                    "Activez les notifications pour recevoir les rappels de prière et alertes de sécurité."
                } else {
                    "Enable notifications to receive prayer reminders and security alerts."
                },
                timeLabel = if (isFrench) "Paramètres" else "Settings",
                type = DashboardAlertType.INFO,
                onClick = onOpenSettings
            )
        )
    }

    val combinedLogs = (
        remoteLogs.map { Triple(it.timestamp, it.actionType, it.description) } +
            localLogs.map { Triple(it.timestamp, it.actionType, it.description) }
        )
        .distinctBy { "${it.first}_${it.second}" }
        .sortedByDescending { it.first }
        .take(4)

    val timeFmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
    combinedLogs.forEachIndexed { idx, (ts, actionType, description) ->
        val readableTime = if (ts > 0L) timeFmt.format(Date(ts)) else ""
        val readableTitle = when (actionType.uppercase()) {
            "QR_VERIFIED" -> if (isFrench) "Vérification QR réussie" else "QR verification passed"
            "DOCUMENT_UPLOADED" -> if (isFrench) "Document ajouté" else "Document uploaded"
            "DOCUMENT_DELETED" -> if (isFrench) "Document supprimé" else "Document removed"
            "SYNC_RESOLVED" -> if (isFrench) "Synchronisation résolue" else "Sync conflict resolved"
            "WAITLIST_PROMOTED" -> if (isFrench) "Promotion liste d'attente" else "Waitlist promotion"
            "RESTORE_DATABASE_SUCCESS" -> if (isFrench) "Sauvegarde restaurée" else "Backup restored"
            else -> actionType.replace("_", " ").lowercase().replaceFirstChar { it.uppercase() }
        }
        entries.add(
            DashboardNotificationEntry(
                id = "log_${idx}_$ts",
                title = readableTitle,
                message = description,
                timeLabel = readableTime,
                type = DashboardAlertType.INFO,
                onClick = onOpenVerificationHistory
            )
        )
    }

    return entries
}
