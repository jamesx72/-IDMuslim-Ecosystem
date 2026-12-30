package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.security.OfflineQrValidity
import com.example.security.SignedOfflineIdentityQr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val QrEmeraldDeep = Color(0xFF064E3B)
private val QrEmeraldMid = Color(0xFF047857)
private val QrEmeraldBright = Color(0xFF10B981)
private val QrGoldSoft = Color(0xFFFDE68A)
private val QrGoldRich = Color(0xFFD97706)

/**
 * High-contrast emerald & gold digital identity QR card with animated border shimmer,
 * countdown validity ring, and cryptographic SHA-256 Keystore fingerprint.
 */
@Composable
fun DigitalIdQrCard(
    signedQr: SignedOfflineIdentityQr?,
    qrBitmap: Bitmap?,
    isGenerating: Boolean,
    memberId: String,
    fullName: String,
    tier: String,
    secondsLeft: Long,
    totalSeconds: Long,
    isFrench: Boolean,
    isOnline: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shimmerTransition = rememberInfiniteTransition(label = "qr_card_shimmer")
    val shimmerAlpha by shimmerTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "qr_gold_border_alpha"
    )

    val initials = fullName.trim()
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.take(1).uppercase() }
        .ifBlank { "ID" }

    val progress = if (totalSeconds > 0L) {
        (secondsLeft.toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val validUntilFormatted = signedQr?.let {
        val locale = if (isFrench) Locale.FRENCH else Locale.ENGLISH
        val fmt = SimpleDateFormat(if (isFrench) "dd MMM HH:mm" else "MMM dd, HH:mm", locale)
        fmt.format(Date(it.expiresAtSeconds * 1000L))
    }.orEmpty()

    val isRotating = signedQr?.validity?.isRotating == true

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = Color.Transparent,
        border = BorderStroke(
            width = 1.5.dp,
            brush = Brush.linearGradient(
                listOf(
                    QrGoldSoft.copy(alpha = shimmerAlpha),
                    QrGoldRich.copy(alpha = 0.8f),
                    QrEmeraldBright.copy(alpha = 0.65f),
                    QrGoldSoft.copy(alpha = shimmerAlpha)
                )
            )
        ),
        shadowElevation = 12.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("digital_id_qr_card")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(QrEmeraldDeep, QrEmeraldMid, Color(0xFF065F46))
                    )
                )
        ) {
            IslamicCardPatternBackground(
                themeIndex = 0,
                alphaMultiplier = 0.8f,
                modifier = Modifier.matchParentSize()
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Top Brand & Offline-Ready Pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = QrGoldSoft.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, QrGoldSoft.copy(alpha = 0.6f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = if (isFrench) "Membre vérifié" else "Verified member",
                                tint = QrGoldSoft,
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(18.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "IDMUSLIM",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.6.sp,
                                color = QrGoldSoft
                            )
                            Text(
                                text = if (isFrench) "IDENTITÉ NUMÉRIQUE" else "DIGITAL IDENTITY",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.2.sp,
                                color = Color.White.copy(alpha = 0.78f)
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.Black.copy(alpha = 0.25f),
                        border = BorderStroke(
                            1.dp,
                            if (isRotating) QrEmeraldBright.copy(alpha = 0.75f) else QrGoldSoft.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.testTag(if (isRotating) "dynamic_qr_live_badge" else "offline_ready_badge")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = when {
                                    isRotating -> Icons.Default.Sync
                                    isOnline -> Icons.Default.Wifi
                                    else -> Icons.Default.WifiOff
                                },
                                contentDescription = null,
                                tint = when {
                                    isRotating && secondsLeft <= 8L -> QrGoldSoft
                                    isRotating || isOnline -> Color(0xFF6EE7B7)
                                    else -> QrGoldSoft
                                },
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = when {
                                    isRotating && isFrench -> "DYNAMIQUE • ${secondsLeft}s"
                                    isRotating -> "LIVE • ${secondsLeft}s"
                                    isFrench -> "HORS-LIGNE PRÊT"
                                    else -> "OFFLINE READY"
                                },
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.6.sp,
                                color = QrGoldSoft
                            )
                        }
                    }
                }

                // Member Identity Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        border = BorderStroke(1.5.dp, QrGoldSoft.copy(alpha = 0.85f)),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = initials,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = QrGoldSoft
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = fullName.ifBlank { if (isFrench) "Membre IDMuslim" else "IDMuslim Member" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = memberId.ifBlank { "IDM-PENDING" },
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = QrGoldSoft.copy(alpha = 0.92f)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = QrGoldRich.copy(alpha = 0.28f),
                        border = BorderStroke(1.dp, QrGoldSoft.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = tier.uppercase().ifBlank { "STANDARD" },
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp,
                            color = QrGoldSoft,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // High-contrast QR container with countdown progress bar
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color.White,
                    border = BorderStroke(2.dp, QrGoldSoft.copy(alpha = 0.9f)),
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(220.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                isGenerating -> {
                                    CircularProgressIndicator(
                                        color = QrEmeraldMid,
                                        strokeWidth = 3.dp
                                    )
                                }
                                qrBitmap != null -> {
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = if (isFrench) {
                                            "QR Code d'identité numérique signé ECDSA P-256"
                                        } else {
                                            "ECDSA P-256 signed digital identity QR code"
                                        },
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("digital_id_qr_image")
                                    )
                                }
                                else -> {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.QrCode2,
                                            contentDescription = null,
                                            tint = QrEmeraldMid.copy(alpha = 0.5f),
                                            modifier = Modifier.size(56.dp)
                                        )
                                        TextButton(
                                            onClick = onRefresh,
                                            modifier = Modifier.testTag("retry_generate_qr_button")
                                        ) {
                                            Text(if (isFrench) "Régénérer" else "Regenerate")
                                        }
                                    }
                                }
                            }
                        }

                        // Countdown bar (rotating mode) or Offline 24h validity pill
                        if (isRotating) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    color = if (secondsLeft <= 8L) QrGoldRich else QrEmeraldMid,
                                    trackColor = QrEmeraldMid.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Timer,
                                            contentDescription = null,
                                            tint = QrEmeraldDeep,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (isFrench) {
                                                "Renouvellement dans ${secondsLeft}s"
                                            } else {
                                                "Refreshes in ${secondsLeft}s"
                                            },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = QrEmeraldDeep
                                        )
                                    }
                                    Text(
                                        text = "ECDSA P-256",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = QrEmeraldMid
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.OfflinePin,
                                        contentDescription = null,
                                        tint = QrEmeraldMid,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = if (isFrench) {
                                            "Valide jusqu'au $validUntilFormatted"
                                        } else {
                                            "Valid until $validUntilFormatted"
                                        },
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = QrEmeraldDeep
                                    )
                                }
                                Text(
                                    text = "v3.0",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = QrEmeraldMid
                                )
                            }
                        }
                    }
                }

                // Fingerprint Footer
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.22f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fingerprint,
                                contentDescription = null,
                                tint = QrGoldSoft,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = signedQr?.publicKeyFingerprint?.takeIf { it.isNotBlank() }
                                    ?: "ECDSA P-256 SHA-256",
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color.White.copy(alpha = 0.92f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (signedQr != null) {
                            Text(
                                text = "#${signedQr.nonce.take(6).uppercase()}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = QrGoldSoft
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Shown on the My QR tab when the member is not yet verified or their account is suspended.
 * Prevents generating misleading "verified" credentials.
 */
@Composable
fun UnverifiedQrLockedCard(
    isSuspended: Boolean,
    isFrench: Boolean,
    onOpenVerifierTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (isSuspended) MaterialTheme.colorScheme.error else QrGoldRich
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.25.dp, accent.copy(alpha = 0.6f)),
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("qr_locked_status_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = accent.copy(alpha = 0.14f),
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isSuspended) Icons.Default.GppBad else Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Text(
                text = when {
                    isSuspended && isFrench -> "Carte d'identité suspendue"
                    isSuspended -> "Identity card suspended"
                    isFrench -> "Vérification requise"
                    else -> "Verification required"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = when {
                    isSuspended && isFrench ->
                        "Ce compte est suspendu ou révoqué. Aucun QR code d'identité vérifiée ne peut être généré."
                    isSuspended ->
                        "This account is suspended or revoked. A verified identity QR code cannot be issued."
                    isFrench ->
                        "Le QR code sécurisé hors-ligne est réservé aux membres IDMuslim vérifiés. Finalisez votre vérification d'identité depuis votre profil."
                    else ->
                        "The offline signed QR identity card is restricted to verified IDMuslim members. Complete identity verification from your profile first."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onOpenVerifierTab,
                colors = ButtonDefaults.buttonColors(
                    containerColor = QrEmeraldDeep,
                    contentColor = QrGoldSoft
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("open_verifier_from_locked_button")
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isFrench) "Vérifier une autre carte hors-ligne" else "Verify another card offline",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
