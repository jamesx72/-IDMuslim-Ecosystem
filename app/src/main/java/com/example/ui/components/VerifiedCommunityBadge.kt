package com.example.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.security.CommunityBadgeProof
import com.example.security.CommunityBadgeState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class BadgeVisualSpec(
    val icon: ImageVector,
    val titleFr: String,
    val titleEn: String,
    val statusPillFr: String,
    val statusPillEn: String
)

private fun resolveBadgeVisualSpec(state: CommunityBadgeState): BadgeVisualSpec = when (state) {
    CommunityBadgeState.VERIFIED_PROOF -> BadgeVisualSpec(
        icon = Icons.Default.Verified,
        titleFr = "Badge Communauté Vérifié",
        titleEn = "Verified Community Badge",
        statusPillFr = "Preuve ECDSA P-256 Vérifiée",
        statusPillEn = "ECDSA P-256 Proof Verified"
    )
    CommunityBadgeState.PENDING_VERIFICATION -> BadgeVisualSpec(
        icon = Icons.Default.HourglassTop,
        titleFr = "Badge Communauté",
        titleEn = "Community Badge",
        statusPillFr = "Vérification en attente",
        statusPillEn = "Verification Pending"
    )
    CommunityBadgeState.REVOKED_OR_SUSPENDED -> BadgeVisualSpec(
        icon = Icons.Default.GppBad,
        titleFr = "Badge Communauté Révoqué",
        titleEn = "Community Badge Revoked",
        statusPillFr = "Statut Révoqué",
        statusPillEn = "Revoked"
    )
    CommunityBadgeState.UNATTESTED_NO_COMMUNITY -> BadgeVisualSpec(
        icon = Icons.Default.Groups,
        titleFr = "Badge Communauté",
        titleEn = "Community Badge",
        statusPillFr = "Communauté requise",
        statusPillEn = "Community Required"
    )
    CommunityBadgeState.PROOF_FAILED -> BadgeVisualSpec(
        icon = Icons.Default.GppBad,
        titleFr = "Preuve Cryptographique Échouée",
        titleEn = "Cryptographic Proof Failed",
        statusPillFr = "Preuve Invalide",
        statusPillEn = "Proof Failed"
    )
}

/**
 * Displays the member's community badge along with its live ECDSA P-256
 * cryptographic proof verification status inside the profile screen.
 */
@Composable
fun VerifiedCommunityBadgeCard(
    proof: CommunityBadgeProof?,
    isVerifying: Boolean,
    isFrench: Boolean,
    onClick: () -> Unit,
    onReverify: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state = proof?.state ?: CommunityBadgeState.PENDING_VERIFICATION
    val spec = resolveBadgeVisualSpec(state)

    val containerColor by animateColorAsState(
        targetValue = when (state) {
            CommunityBadgeState.VERIFIED_PROOF -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
            CommunityBadgeState.REVOKED_OR_SUSPENDED,
            CommunityBadgeState.PROOF_FAILED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
            CommunityBadgeState.PENDING_VERIFICATION,
            CommunityBadgeState.UNATTESTED_NO_COMMUNITY -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        },
        animationSpec = tween(250),
        label = "community_badge_container_color"
    )

    val accentColor by animateColorAsState(
        targetValue = when (state) {
            CommunityBadgeState.VERIFIED_PROOF -> MaterialTheme.colorScheme.primary
            CommunityBadgeState.REVOKED_OR_SUSPENDED,
            CommunityBadgeState.PROOF_FAILED -> MaterialTheme.colorScheme.error
            CommunityBadgeState.PENDING_VERIFICATION,
            CommunityBadgeState.UNATTESTED_NO_COMMUNITY -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(250),
        label = "community_badge_accent_color"
    )

    val badgeIconContainerColor = when (state) {
        CommunityBadgeState.VERIFIED_PROOF -> MaterialTheme.colorScheme.primary
        CommunityBadgeState.REVOKED_OR_SUSPENDED,
        CommunityBadgeState.PROOF_FAILED -> MaterialTheme.colorScheme.error
        CommunityBadgeState.PENDING_VERIFICATION,
        CommunityBadgeState.UNATTESTED_NO_COMMUNITY -> MaterialTheme.colorScheme.secondaryContainer
    }

    val badgeIconTint = when (state) {
        CommunityBadgeState.VERIFIED_PROOF -> MaterialTheme.colorScheme.onPrimary
        CommunityBadgeState.REVOKED_OR_SUSPENDED,
        CommunityBadgeState.PROOF_FAILED -> MaterialTheme.colorScheme.onError
        CommunityBadgeState.PENDING_VERIFICATION,
        CommunityBadgeState.UNATTESTED_NO_COMMUNITY -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .testTag("community_badge_card"),
        shape = RoundedCornerShape(20.dp),
        tonalElevation = if (state == CommunityBadgeState.VERIFIED_PROOF) 4.dp else 1.dp,
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (state == CommunityBadgeState.VERIFIED_PROOF) 0.45f else 0.25f)),
        color = containerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            containerColor,
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                        )
                    )
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = badgeIconContainerColor,
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isVerifying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = badgeIconTint
                            )
                        } else {
                            Icon(
                                imageVector = spec.icon,
                                contentDescription = stringResource(R.string.community_badge_icon_cd),
                                tint = badgeIconTint,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = if (isFrench) spec.titleFr else spec.titleEn,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = proof?.communityName?.takeIf { it.isNotBlank() }
                            ?: if (isFrench) "Aucune communauté renseignée" else "No community assigned",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onReverify,
                    enabled = !isVerifying,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("community_badge_quick_reverify_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = if (isFrench) "Re-vérifier la preuve cryptographique" else "Re-verify cryptographic proof",
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accentColor.copy(alpha = 0.14f),
                    modifier = Modifier.testTag("community_badge_status_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (state == CommunityBadgeState.VERIFIED_PROOF) Icons.Default.VerifiedUser else spec.icon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isVerifying) {
                                if (isFrench) "Vérification ECDSA…" else "Verifying ECDSA…"
                            } else {
                                if (isFrench) spec.statusPillFr else spec.statusPillEn
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accentColor
                        )
                    }
                }

                if (proof?.isProofVerified == true && proof.keyFingerprintSha256.isNotBlank()) {
                    Text(
                        text = "SHA-256 ${proof.keyFingerprintSha256.take(11)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("community_badge_fingerprint")
                    )
                }
            }
        }
    }
}

/**
 * Detailed cryptographic proof inspector dialog for the member's community badge.
 */
@Composable
fun CommunityBadgeProofDialog(
    proof: CommunityBadgeProof,
    isVerifying: Boolean,
    isFrench: Boolean,
    onReverify: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val spec = resolveBadgeVisualSpec(proof.state)
    val accentColor = when (proof.state) {
        CommunityBadgeState.VERIFIED_PROOF -> MaterialTheme.colorScheme.primary
        CommunityBadgeState.REVOKED_OR_SUSPENDED,
        CommunityBadgeState.PROOF_FAILED -> MaterialTheme.colorScheme.error
        CommunityBadgeState.PENDING_VERIFICATION,
        CommunityBadgeState.UNATTESTED_NO_COMMUNITY -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(vertical = 24.dp)
                .testTag("community_badge_proof_dialog"),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = accentColor.copy(alpha = 0.14f),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = spec.icon,
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = if (isFrench) spec.titleFr else spec.titleEn,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (isFrench) spec.statusPillFr else spec.statusPillEn,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("community_badge_dialog_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = if (isFrench) "Fermer" else "Close",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (proof.isProofVerified) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    } else if (proof.state == CommunityBadgeState.PROOF_FAILED || proof.state == CommunityBadgeState.REVOKED_OR_SUSPENDED) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isFrench) proof.detailFr else proof.detailEn,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(14.dp)
                    )
                }

                HorizontalDivider()

                ProofDetailRow(
                    label = if (isFrench) "Communauté" else "Community",
                    value = proof.communityName.ifBlank { "—" }
                )
                ProofDetailRow(
                    label = if (isFrench) "ID Membre" else "Member ID",
                    value = proof.memberId.ifBlank { "—" },
                    monospace = true
                )
                ProofDetailRow(
                    label = if (isFrench) "Algorithme" else "Algorithm",
                    value = proof.algorithm,
                    monospace = true
                )
                ProofDetailRow(
                    label = if (isFrench) "Protocole" else "Protocol",
                    value = "v${proof.protocolVersion}",
                    monospace = true
                )

                if (proof.keyFingerprintSha256.isNotBlank()) {
                    ProofDetailRow(
                        label = if (isFrench) "Empreinte Clé SHA-256" else "Key Fingerprint SHA-256",
                        value = proof.keyFingerprintSha256,
                        monospace = true
                    )
                }
                if (proof.signaturePreview.isNotBlank()) {
                    ProofDetailRow(
                        label = if (isFrench) "Signature ECDSA" else "ECDSA Signature",
                        value = proof.signaturePreview,
                        monospace = true
                    )
                }
                if (proof.nonce.isNotBlank()) {
                    ProofDetailRow(
                        label = "Nonce",
                        value = proof.nonce,
                        monospace = true
                    )
                }
                if (proof.issuedAtSeconds > 0L) {
                    ProofDetailRow(
                        label = if (isFrench) "Émis le" else "Issued at",
                        value = formatEpochSeconds(proof.issuedAtSeconds)
                    )
                }
                if (proof.expiresAtSeconds > 0L) {
                    ProofDetailRow(
                        label = if (isFrench) "Expire le" else "Expires at",
                        value = formatEpochSeconds(proof.expiresAtSeconds)
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onReverify,
                        enabled = !isVerifying,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("community_badge_reverify_button")
                    ) {
                        if (isVerifying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isFrench) "Vérifier" else "Re-verify")
                    }

                    if (proof.isProofVerified && proof.signedTokenUrl.isNotBlank()) {
                        Button(
                            onClick = {
                                copySensitiveProofToken(context, proof.signedTokenUrl, isFrench)
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("community_badge_copy_proof_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isFrench) "Copier" else "Copy Proof")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProofDetailRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun formatEpochSeconds(epochSeconds: Long): String {
    val formatter = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
    return formatter.format(Date(epochSeconds * 1000L))
}

private fun copySensitiveProofToken(context: Context, tokenUrl: String, isFrench: Boolean) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText("IDMuslim Community Badge Proof", tokenUrl).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(
        context,
        if (isFrench) "Preuve signée copiée dans le presse-papiers." else "Signed proof copied to clipboard.",
        Toast.LENGTH_SHORT
    ).show()
}
