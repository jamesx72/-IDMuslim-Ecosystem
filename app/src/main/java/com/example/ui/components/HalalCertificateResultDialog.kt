package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Verified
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.security.HalalCertificateResult
import com.example.security.HalalCertificateVerifier
import com.example.security.HalalVerificationStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class HalalStatusStyle(
    val labelFr: String,
    val labelEn: String,
    val bgColor: Color,
    val accentColor: Color,
    val textColor: Color,
    val icon: ImageVector
)

fun halalStatusStyle(status: HalalVerificationStatus): HalalStatusStyle = when (status) {
    HalalVerificationStatus.CRYPTO_VERIFIED -> HalalStatusStyle(
        labelFr = "SIGNATURE VÉRIFIÉE",
        labelEn = "SIGNATURE VERIFIED",
        bgColor = Color(0xFFECFDF5),
        accentColor = Color(0xFF047857),
        textColor = Color(0xFF064E3B),
        icon = Icons.Default.Verified
    )
    HalalVerificationStatus.INTEGRITY_OK_EXTERNAL_KEY -> HalalStatusStyle(
        labelFr = "INTÉGRITÉ OK • CLÉ EXTERNE",
        labelEn = "INTACT • EXTERNAL KEY",
        bgColor = Color(0xFFFFFBEB),
        accentColor = Color(0xFFD97706),
        textColor = Color(0xFF92400E),
        icon = Icons.Default.Shield
    )
    HalalVerificationStatus.UNSIGNED_STRUCTURED_INFO -> HalalStatusStyle(
        labelFr = "NON SIGNÉ • À CONFIRMER",
        labelEn = "UNSIGNED • CONFIRM ISSUER",
        bgColor = Color(0xFFFFFBEB),
        accentColor = Color(0xFFD97706),
        textColor = Color(0xFF92400E),
        icon = Icons.Default.Warning
    )
    HalalVerificationStatus.EXTERNAL_PORTAL_UNVERIFIED -> HalalStatusStyle(
        labelFr = "PORTAIL EXTERNE HTTPS",
        labelEn = "EXTERNAL HTTPS PORTAL",
        bgColor = Color(0xFFEFF6FF),
        accentColor = Color(0xFF1D4ED8),
        textColor = Color(0xFF1E3A8A),
        icon = Icons.Default.OpenInBrowser
    )
    HalalVerificationStatus.EXPIRED -> HalalStatusStyle(
        labelFr = "CERTIFICAT EXPIRÉ",
        labelEn = "CERTIFICATE EXPIRED",
        bgColor = Color(0xFFFEF2F2),
        accentColor = Color(0xFFDC2626),
        textColor = Color(0xFF991B1B),
        icon = Icons.Default.Warning
    )
    HalalVerificationStatus.REVOKED_OR_SUSPENDED -> HalalStatusStyle(
        labelFr = "RÉVOQUÉ / SUSPENDU",
        labelEn = "REVOKED / SUSPENDED",
        bgColor = Color(0xFFFEF2F2),
        accentColor = Color(0xFFB91C1C),
        textColor = Color(0xFF7F1D1D),
        icon = Icons.Default.ErrorOutline
    )
    HalalVerificationStatus.INVALID_SIGNATURE -> HalalStatusStyle(
        labelFr = "SIGNATURE INVALIDE",
        labelEn = "INVALID SIGNATURE",
        bgColor = Color(0xFFFEF2F2),
        accentColor = Color(0xFFDC2626),
        textColor = Color(0xFF991B1B),
        icon = Icons.Default.ErrorOutline
    )
    HalalVerificationStatus.MALFORMED -> HalalStatusStyle(
        labelFr = "FORMAT NON RECONNU",
        labelEn = "UNRECOGNIZED FORMAT",
        bgColor = Color(0xFFF1F5F9),
        accentColor = Color(0xFF475569),
        textColor = Color(0xFF1E293B),
        icon = Icons.Default.ErrorOutline
    )
}

fun formatUtcDate(millis: Long?): String {
    if (millis == null || millis <= 0L) return "—"
    val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return sdf.format(Date(millis))
}

fun formatUtcDateTime(millis: Long): String {
    val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm 'UTC'", Locale.getDefault()).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return sdf.format(Date(millis))
}

@Composable
fun HalalCertificateResultDialog(
    result: HalalCertificateResult,
    isFrench: Boolean,
    onDismiss: () -> Unit,
    onScanAgain: () -> Unit
) {
    val context = LocalContext.current
    val style = remember(result.status) { halalStatusStyle(result.status) }
    val safeUrl = remember(result.verificationUrl) {
        HalalCertificateVerifier.validateHttpsUrl(result.verificationUrl)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 20.dp,
            border = BorderStroke(1.5.dp, style.accentColor.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .testTag("halal_result_dialog")
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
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
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(style.bgColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = style.icon,
                                contentDescription = if (isFrench) style.labelFr else style.labelEn,
                                tint = style.accentColor,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = if (isFrench) style.labelFr else style.labelEn,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Black,
                                color = style.textColor,
                                letterSpacing = 0.4.sp
                            )
                            Text(
                                text = formatUtcDateTime(result.scannedAtMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("halal_result_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = if (isFrench) "Fermer" else "Close"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = style.bgColor,
                    border = BorderStroke(1.dp, style.accentColor.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isFrench) result.reasonFr else result.reasonEn,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = style.textColor,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                HalalDetailRow(
                    label = if (isFrench) "Établissement / Produit" else "Establishment / Product",
                    value = result.establishmentName
                )
                HalalDetailRow(
                    label = if (isFrench) "Organisme certificateur" else "Certifying body",
                    value = result.certifierName
                )
                HalalDetailRow(
                    label = if (isFrench) "N° de certificat" else "Certificate ID",
                    value = result.certificateId,
                    isMonospace = true
                )
                HalalDetailRow(
                    label = if (isFrench) "Catégorie / Portée" else "Category / Scope",
                    value = result.category
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        HalalDetailRow(
                            label = if (isFrench) "Émis le" else "Issued",
                            value = formatUtcDate(result.issuedAtMillis),
                            isMonospace = true
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        HalalDetailRow(
                            label = if (isFrench) "Expire le" else "Expires",
                            value = formatUtcDate(result.expiresAtMillis),
                            isMonospace = true
                        )
                    }
                }

                if (!result.publicKeyFingerprint.isNullOrBlank()) {
                    HalalDetailRow(
                        label = if (isFrench) "Empreinte clé publique" else "Public key fingerprint",
                        value = result.publicKeyFingerprint,
                        isMonospace = true
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isFrench) "EMPREINTE SHA-256" else "SHA-256 DIGEST",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${result.sha256Digest.take(20).uppercase(Locale.ROOT)}…",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cb?.setPrimaryClip(ClipData.newPlainText("SHA-256", result.sha256Digest))
                            Toast.makeText(
                                context,
                                if (isFrench) "Empreinte SHA-256 copiée" else "SHA-256 digest copied",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier.testTag("halal_result_copy_hash_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = if (isFrench) "Copier SHA-256" else "Copy SHA-256"
                        )
                    }
                }

                if (safeUrl != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(
                                    context,
                                    if (isFrench) "Impossible d'ouvrir le lien HTTPS." else "Unable to open HTTPS link.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("halal_result_open_portal_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInBrowser,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isFrench) "Ouvrir le portail officiel" else "Open official portal",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("halal_result_done_button")
                    ) {
                        Text(if (isFrench) "Fermer" else "Done")
                    }
                    Button(
                        onClick = onScanAgain,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF047857)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("halal_result_scan_again_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isFrench) "Scanner" else "Scan")
                    }
                }
            }
        }
    }
}

@Composable
private fun HalalDetailRow(
    label: String,
    value: String,
    isMonospace: Boolean = false
) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(
            text = label.uppercase(Locale.getDefault()),
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.5.sp
        )
        Text(
            text = value.ifBlank { "—" },
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
