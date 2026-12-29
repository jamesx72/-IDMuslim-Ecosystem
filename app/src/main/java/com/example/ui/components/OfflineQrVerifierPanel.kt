package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.security.OfflineVerificationResult
import com.example.security.OfflineVerificationVerdict
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val VerifierEmeraldDeep = Color(0xFF064E3B)
private val VerifierEmeraldMid = Color(0xFF047857)
private val VerifierGoldSoft = Color(0xFFFDE68A)
private val VerifierGoldRich = Color(0xFFD97706)

/**
 * Offline ECDSA P-256 QR credential verifier panel.
 * Allows pasting a signed URL/token, self-verifying the currently displayed card,
 * or jumping to the live camera scanner.
 */
@Composable
fun OfflineQrVerifierPanel(
    rawTokenInput: String,
    onRawTokenChange: (String) -> Unit,
    verificationResult: OfflineVerificationResult?,
    hasCurrentToken: Boolean,
    isFrench: Boolean,
    onVerifyInput: () -> Unit,
    onVerifyCurrentToken: () -> Unit,
    onClearInput: () -> Unit,
    onOpenCameraScanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, VerifierEmeraldMid.copy(alpha = 0.28f)),
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = VerifierEmeraldDeep.copy(alpha = 0.1f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Verified,
                                contentDescription = null,
                                tint = VerifierEmeraldDeep,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = if (isFrench) "Vérificateur Hors-Ligne" else "Offline Verifier",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (isFrench) {
                                "Contrôle ECDSA P-256 local sans connexion Internet."
                            } else {
                                "Local ECDSA P-256 verification with zero internet needed."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                OutlinedTextField(
                    value = rawTokenInput,
                    onValueChange = onRawTokenChange,
                    label = {
                        Text(
                            if (isFrench) "URL ou jeton signé (v3.0)" else "Signed URL or token (v3.0)"
                        )
                    },
                    placeholder = {
                        Text("https://verify.idmuslim.org/portal?t=...")
                    },
                    minLines = 3,
                    maxLines = 5,
                    trailingIcon = {
                        if (rawTokenInput.isNotBlank()) {
                            IconButton(onClick = onClearInput) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = if (isFrench) "Effacer" else "Clear"
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_verifier_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onVerifyInput,
                        enabled = rawTokenInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VerifierEmeraldDeep,
                            contentColor = VerifierGoldSoft
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("verify_token_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isFrench) "Vérifier" else "Verify",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = onOpenCameraScanner,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.2.dp, VerifierEmeraldMid),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_camera_scanner_button")
                    ) {
                        Icon(
                            Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            tint = VerifierEmeraldDeep,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isFrench) "Scanner" else "Scan",
                            fontWeight = FontWeight.SemiBold,
                            color = VerifierEmeraldDeep
                        )
                    }
                }

                if (hasCurrentToken) {
                    TextButton(
                        onClick = onVerifyCurrentToken,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("verify_current_token_button")
                    ) {
                        Icon(
                            Icons.Default.Shield,
                            contentDescription = null,
                            tint = VerifierEmeraldMid,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isFrench) {
                                "Vérifier ma carte actuelle"
                            } else {
                                "Verify my current card"
                            },
                            fontWeight = FontWeight.SemiBold,
                            color = VerifierEmeraldMid
                        )
                    }
                }
            }
        }

        AnimatedVisibility(visible = verificationResult != null) {
            verificationResult?.let { result ->
                VerificationVerdictCard(
                    result = result,
                    isFrench = isFrench
                )
            }
        }

        // Honest trust model disclosure
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = VerifierGoldSoft.copy(alpha = 0.22f),
            border = BorderStroke(1.dp, VerifierGoldRich.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = VerifierGoldRich,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(18.dp)
                )
                Text(
                    text = if (isFrench) {
                        "Vérification cryptographique locale : comparez toujours l'empreinte SHA-256 affichée avec celle du membre ou de l'autorité émettrice lorsque la clé provient d'un autre appareil."
                    } else {
                        "Local cryptographic check: when a credential comes from another device, always confirm the displayed SHA-256 fingerprint matches the member or trusted issuer."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun VerificationVerdictCard(
    result: OfflineVerificationResult,
    isFrench: Boolean
) {
    val (accentColor, badgeLabel, icon) = when (result.verdict) {
        OfflineVerificationVerdict.VALID_DEVICE_KEY -> Triple(
            VerifierEmeraldMid,
            if (isFrench) "VALIDE • CLÉ APPAREIL" else "VALID • DEVICE KEY",
            Icons.Default.VerifiedUser
        )
        OfflineVerificationVerdict.VALID_EXTERNAL_KEY -> Triple(
            VerifierGoldRich,
            if (isFrench) "INTÈGRE • CLÉ EXTERNE" else "INTACT • EXTERNAL KEY",
            Icons.Default.Shield
        )
        OfflineVerificationVerdict.EXPIRED -> Triple(
            VerifierGoldRich,
            if (isFrench) "EXPIRÉ" else "EXPIRED",
            Icons.Default.TimerOff
        )
        OfflineVerificationVerdict.REVOKED_OR_SUSPENDED -> Triple(
            MaterialTheme.colorScheme.error,
            if (isFrench) "RÉVOQUÉ / SUSPENDU" else "REVOKED / SUSPENDED",
            Icons.Default.GppBad
        )
        OfflineVerificationVerdict.INVALID_SIGNATURE -> Triple(
            MaterialTheme.colorScheme.error,
            if (isFrench) "SIGNATURE INVALIDE" else "INVALID SIGNATURE",
            Icons.Default.Dangerous
        )
        OfflineVerificationVerdict.UNTRUSTED_SOURCE -> Triple(
            MaterialTheme.colorScheme.error,
            if (isFrench) "SOURCE NON AUTORISÉE" else "UNTRUSTED SOURCE",
            Icons.Default.LinkOff
        )
        OfflineVerificationVerdict.MISSING_SIGNATURE -> Triple(
            MaterialTheme.colorScheme.error,
            if (isFrench) "SIGNATURE ABSENTE" else "MISSING SIGNATURE",
            Icons.Default.NoEncryption
        )
        OfflineVerificationVerdict.MALFORMED -> Triple(
            MaterialTheme.colorScheme.error,
            if (isFrench) "FORMAT INVALIDE" else "MALFORMED TOKEN",
            Icons.Default.ErrorOutline
        )
    }

    val locale = if (isFrench) Locale.FRENCH else Locale.ENGLISH
    val dateFmt = SimpleDateFormat(if (isFrench) "dd MMM yyyy HH:mm:ss" else "MMM dd, yyyy HH:mm:ss", locale)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, accentColor),
        shadowElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_verification_result_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = accentColor.copy(alpha = 0.14f),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(24.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = badgeLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp,
                        color = accentColor
                    )
                    Text(
                        text = if (isFrench) result.reasonFr else result.reasonEn,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (result.memberId.isNotBlank() || result.fullName.isNotBlank()) {
                HorizontalDivider(color = accentColor.copy(alpha = 0.2f))
                VerificationFieldRow(if (isFrench) "Membre" else "Member", result.fullName.ifBlank { "—" })
                VerificationFieldRow(if (isFrench) "Identifiant" else "Member ID", result.memberId.ifBlank { "—" }, mono = true)
                VerificationFieldRow(if (isFrench) "Statut" else "Status", result.status.ifBlank { "—" })
                if (result.community.isNotBlank()) {
                    VerificationFieldRow(if (isFrench) "Communauté" else "Community", result.community)
                }
                if (result.dateOfBirth.isNotBlank()) {
                    VerificationFieldRow(if (isFrench) "Date de naissance" else "Date of birth", result.dateOfBirth)
                }
                if (result.residency.isNotBlank()) {
                    VerificationFieldRow(if (isFrench) "Résidence" else "Residency", result.residency)
                }
                if (result.issuedAtSeconds > 0L) {
                    VerificationFieldRow(
                        if (isFrench) "Émis le" else "Issued",
                        dateFmt.format(Date(result.issuedAtSeconds * 1000L))
                    )
                }
                if (result.expiresAtSeconds > 0L) {
                    VerificationFieldRow(
                        if (isFrench) "Expire le" else "Expires",
                        dateFmt.format(Date(result.expiresAtSeconds * 1000L))
                    )
                }
                if (result.publicKeyFingerprint.isNotBlank()) {
                    VerificationFieldRow(
                        "SHA-256",
                        result.publicKeyFingerprint,
                        mono = true
                    )
                }
                if (result.nonce.isNotBlank()) {
                    VerificationFieldRow("Nonce", result.nonce, mono = true)
                }
            }
        }
    }
}

@Composable
private fun VerificationFieldRow(
    label: String,
    value: String,
    mono: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
