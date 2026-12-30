package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.ui.theme.BrandEmeraldDeep
import com.example.ui.theme.BrandEmeraldGlow
import com.example.ui.theme.BrandEmeraldMidnight
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.BrandObsidian

enum class DashboardAlertType {
    SUCCESS,
    WARNING,
    ERROR,
    INFO
}

data class DashboardNotificationEntry(
    val id: String,
    val title: String,
    val message: String,
    val timeLabel: String,
    val type: DashboardAlertType,
    val onClick: (() -> Unit)? = null
) {
    fun toDialogMap(): Map<String, String> = mapOf(
        "title" to title,
        "message" to message,
        "time" to timeLabel,
        "type" to when (type) {
            DashboardAlertType.SUCCESS -> "success"
            DashboardAlertType.WARNING, DashboardAlertType.ERROR -> "warning"
            DashboardAlertType.INFO -> "info"
        }
    )
}

data class DashboardQuickAction(
    val id: String,
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
    val isAccent: Boolean = false,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
fun DashboardTopBar(
    userName: String,
    greetingSubtitle: String,
    isDark: Boolean,
    unreadCount: Int,
    onToggleTheme: () -> Unit,
    onNotificationsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = BrandEmeraldDeep,
            border = BorderStroke(1.5.dp, Brush.linearGradient(listOf(BrandGoldBright, BrandEmeraldGlow))),
            modifier = Modifier.size(46.dp)
        ) {
            AsyncImage(
                model = R.drawable.img_idmuslim_logo,
                contentDescription = stringResource(R.string.dashboard_logo_cd),
                placeholder = painterResource(R.drawable.img_idmuslim_logo),
                error = painterResource(R.drawable.img_idmuslim_logo),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = greetingSubtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = userName,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        ThemeToggleAnimatedButton(
            isDark = isDark,
            onToggle = onToggleTheme,
            modifier = Modifier.testTag("dashboard_theme_toggle_button")
        )

        IconButton(
            onClick = onNotificationsClick,
            modifier = Modifier.testTag("dashboard_notifications_button")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Notifications,
                    contentDescription = stringResource(R.string.dashboard_notifications_cd),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                if (unreadCount > 0) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(16.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (unreadCount > 9) "9+" else unreadCount.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onError
                            )
                        }
                    }
                }
            }
        }

        IconButton(
            onClick = onSettingsClick,
            modifier = Modifier.testTag("dashboard_settings_button")
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = stringResource(R.string.dashboard_settings_cd),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(23.dp)
            )
        }
    }
}

@Composable
fun DashboardIdentityStatusHeroCard(
    userName: String,
    memberId: String,
    communityName: String,
    verificationStatus: String,
    isVerified: Boolean,
    isSuspended: Boolean,
    membershipTier: String,
    isOnline: Boolean,
    isCardSyncing: Boolean,
    lastSyncLabel: String,
    cardThemeIndex: Int,
    isFrench: Boolean,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val normalizedStatus = when {
        isSuspended || verificationStatus.equals("SUSPENDED", true) || verificationStatus.equals("REVOKED", true) -> "SUSPENDED"
        isVerified || verificationStatus.equals("VERIFIED", true) -> "VERIFIED"
        verificationStatus.equals("PENDING", true) -> "PENDING"
        else -> "UNVERIFIED"
    }

    val statusColor = when (normalizedStatus) {
        "VERIFIED" -> BrandEmeraldGlow
        "PENDING" -> BrandGoldBright
        "SUSPENDED" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
    }
    val statusIcon = when (normalizedStatus) {
        "VERIFIED" -> Icons.Default.CheckCircle
        "PENDING" -> Icons.Default.Schedule
        "SUSPENDED" -> Icons.Default.Block
        else -> Icons.Default.Warning
    }
    val statusLabel = when (normalizedStatus) {
        "VERIFIED" -> if (isFrench) "Identité Vérifiée" else "Verified Identity"
        "PENDING" -> if (isFrench) "Vérification en cours" else "Verification Pending"
        "SUSPENDED" -> if (isFrench) "Compte Suspendu" else "Account Suspended"
        else -> if (isFrench) "Non vérifiée" else "Unverified"
    }
    val statusDescription = when (normalizedStatus) {
        "VERIFIED" -> if (isFrench) {
            "Votre carte numérique IDMuslim Shield est active et prête pour le contrôle QR/NFC."
        } else {
            "Your IDMuslim Shield digital ID is active and ready for QR/NFC verification."
        }
        "PENDING" -> if (isFrench) {
            "Vos justificatifs sont en cours de validation par l'équipe de vérification."
        } else {
            "Your verification documents are currently being reviewed."
        }
        "SUSPENDED" -> if (isFrench) {
            "L'usage de la carte est temporairement bloqué. Consultez les alertes de sécurité."
        } else {
            "Card usage is temporarily restricted. Please review your security alerts."
        }
        else -> if (isFrench) {
            "Complétez votre vérification d'identité pour activer votre badge émeraude et QR sécurisé."
        } else {
            "Complete identity verification to unlock your emerald badge and secure QR card."
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "dashboard_status_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dashboard_status_pulse_alpha"
    )

    val cardBrush = Brush.linearGradient(
        colors = listOf(
            BrandObsidian,
            BrandEmeraldMidnight,
            BrandEmeraldDeep
        )
    )

    Surface(
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(
            width = 1.25.dp,
            brush = Brush.linearGradient(
                listOf(
                    BrandGoldBright.copy(alpha = 0.65f),
                    BrandEmeraldGlow.copy(alpha = 0.35f),
                    BrandGold.copy(alpha = 0.25f)
                )
            )
        ),
        shadowElevation = 10.dp,
        color = Color.Transparent,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(cardBrush)
            .testTag("dashboard_identity_status_card")
    ) {
        Box {
            IslamicCardPatternBackground(
                themeIndex = cardThemeIndex,
                alphaMultiplier = 0.55f,
                modifier = Modifier.matchParentSize()
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = statusColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f)),
                        modifier = if (normalizedStatus == "PENDING") Modifier.alpha(pulseAlpha) else Modifier
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = BrandGold.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, BrandGold.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = membershipTier.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = BrandGoldBright,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = userName,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = memberId,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandGoldBright,
                        letterSpacing = 1.sp
                    )
                    if (communityName.isNotBlank()) {
                        Text(
                            text = "•",
                            color = Color.White.copy(alpha = 0.45f)
                        )
                        Text(
                            text = communityName,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = statusDescription,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.84f),
                    lineHeight = 20.sp
                )

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = when {
                            isCardSyncing -> Icons.Default.Sync
                            isOnline -> Icons.Default.CloudDone
                            else -> Icons.Default.CloudOff
                        },
                        contentDescription = null,
                        tint = if (isOnline) BrandEmeraldGlow else BrandGoldBright,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = lastSyncLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f)
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onPrimaryAction,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BrandGold,
                            contentColor = BrandObsidian
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1.15f)
                            .testTag("dashboard_hero_primary_button")
                    ) {
                        Icon(
                            imageVector = if (normalizedStatus == "VERIFIED") Icons.Default.QrCode2 else Icons.Default.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when (normalizedStatus) {
                                "VERIFIED" -> if (isFrench) "Carte QR" else "QR Card"
                                "SUSPENDED" -> if (isFrench) "Voir l'alerte" else "View Alert"
                                else -> if (isFrench) "Vérifier" else "Verify ID"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = onSecondaryAction,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dashboard_hero_profile_button")
                    ) {
                        Text(
                            text = if (isFrench) "Mon profil" else "My Profile",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DashboardMiniStatsRow(
    documentCount: Int,
    eventsCount: Int,
    isOnline: Boolean,
    isFrench: Boolean,
    onDocumentsClick: () -> Unit,
    onEventsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        DashboardStatTile(
            icon = Icons.Default.Folder,
            value = documentCount.toString(),
            label = if (isFrench) "Documents" else "Documents",
            tint = MaterialTheme.colorScheme.primary,
            testTag = "dashboard_stat_documents",
            onClick = onDocumentsClick,
            modifier = Modifier.weight(1f)
        )
        DashboardStatTile(
            icon = Icons.Default.Event,
            value = eventsCount.toString(),
            label = if (isFrench) "Événements" else "Events",
            tint = MaterialTheme.colorScheme.secondary,
            testTag = "dashboard_stat_events",
            onClick = onEventsClick,
            modifier = Modifier.weight(1f)
        )
        DashboardStatTile(
            icon = if (isOnline) Icons.Default.Shield else Icons.Default.CloudOff,
            value = if (isOnline) (if (isFrench) "Actif" else "Live") else (if (isFrench) "Local" else "Offline"),
            label = "IDMuslim",
            tint = if (isOnline) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
            testTag = "dashboard_stat_sync",
            onClick = null,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun DashboardStatTile(
    icon: ImageVector,
    value: String,
    label: String,
    tint: Color,
    testTag: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun DashboardQuickActionsSection(
    title: String,
    actions: List<DashboardQuickAction>,
    columns: Int,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )

        val rows = actions.chunked(columns.coerceAtLeast(1))
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowItems.forEach { action ->
                    DashboardQuickActionCard(
                        action = action,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat((columns - rowItems.size).coerceAtLeast(0)) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DashboardQuickActionCard(
    action: DashboardQuickAction,
    modifier: Modifier = Modifier
) {
    val containerColor = if (action.isAccent) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val iconTint = if (action.isAccent) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondary
    }
    val borderColor = if (action.isAccent) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = if (action.isAccent) 2.dp else 1.dp,
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = action.onClick)
            .testTag(action.testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = action.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = action.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun DashboardNotificationsSection(
    title: String,
    seeAllLabel: String,
    emptyTitle: String,
    emptySubtitle: String,
    notifications: List<DashboardNotificationEntry>,
    onSeeAllClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (notifications.isNotEmpty()) {
                TextButton(
                    onClick = onSeeAllClick,
                    modifier = Modifier.testTag("dashboard_notifications_see_all_button")
                ) {
                    Text(
                        text = seeAllLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 1.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_notifications_section_card")
        ) {
            if (notifications.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Notifications,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = emptyTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = emptySubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    notifications.take(4).forEachIndexed { index, entry ->
                        DashboardNotificationRow(entry = entry)
                        if (index < notifications.take(4).lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardNotificationRow(
    entry: DashboardNotificationEntry
) {
    val (accentColor, icon) = when (entry.type) {
        DashboardAlertType.SUCCESS -> MaterialTheme.colorScheme.primary to Icons.Default.CheckCircle
        DashboardAlertType.WARNING -> MaterialTheme.colorScheme.secondary to Icons.Default.Warning
        DashboardAlertType.ERROR -> MaterialTheme.colorScheme.error to Icons.Default.Block
        DashboardAlertType.INFO -> MaterialTheme.colorScheme.tertiary to Icons.Default.Info
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (entry.onClick != null) {
                    Modifier.clickable(onClick = entry.onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = entry.timeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 18.sp
            )
        }
    }
}
