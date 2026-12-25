package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.nfc.ProfileApduService
import com.example.security.BiometricHelper
import com.example.utils.QRCodeGenerator
import com.example.utils.VerificationPortalHelper
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerificationTokenDialog(
    memberId: String,
    fullName: String,
    verificationStatus: String,
    isFrench: Boolean = true,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val canAuthenticate = remember(context) { BiometricHelper.canAuthenticate(context) }

    var isUnlocked by remember { mutableStateOf(false) }
    var isAuthenticating by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    var secondsLeft by remember { mutableIntStateOf(30) }
    var qrBitmapState by remember { mutableStateOf<Bitmap?>(null) }
    var tokenSignature by remember { mutableStateOf("") }
    var currentPortalUrl by remember { mutableStateOf("") }

    fun lockAndClearSensitivePayload() {
        isUnlocked = false
        qrBitmapState = null
        tokenSignature = ""
        currentPortalUrl = ""
        ProfileApduService.clearActivePayload()
    }

    fun requestBiometricUnlock() {
        if (!canAuthenticate || activity == null) {
            isUnlocked = false
            authError = if (isFrench) {
                "Aucune authentification forte (biométrie ou code appareil) disponible."
            } else {
                "No strong authentication (biometric or device credential) is available."
            }
            return
        }
        isAuthenticating = true
        authError = null
        BiometricHelper.authenticate(
            activity = activity,
            title = if (isFrench) "Déverrouiller le QR Code" else "Unlock QR Code",
            subtitle = if (isFrench) {
                "Confirmez votre identité (empreinte, visage ou code) pour afficher votre jeton."
            } else {
                "Confirm your identity (fingerprint, face, or device code) to reveal your token."
            },
            onSuccess = {
                isAuthenticating = false
                authError = null
                isUnlocked = true
            },
            onError = { error ->
                isAuthenticating = false
                isUnlocked = false
                authError = error
            }
        )
    }

    fun generateNewToken() {
        val portal = VerificationPortalHelper.generatePortalUrl(
            memberId = memberId,
            fullName = fullName,
            verificationStatus = verificationStatus,
            durationSeconds = 30L
        )
        currentPortalUrl = portal.url
        tokenSignature = portal.signature

        val securePayload = """
            {
              "id": "$memberId",
              "status": "${verificationStatus.ifEmpty { "UNVERIFIED" }}",
              "name": "$fullName",
              "issuedAt": ${portal.payload.issuedAtSeconds},
              "expiresIn": 30,
              "sig": "$tokenSignature",
              "portalUrl": "${portal.url}",
              "alg": "SHA-256"
            }
        """.trimIndent()

        qrBitmapState = QRCodeGenerator.generateQRCode(portal.url, 512)
        ProfileApduService.activePayload = securePayload
    }

    DisposableEffect(Unit) {
        onDispose {
            ProfileApduService.clearActivePayload()
        }
    }

    RelockOnBackground(
        enabled = !isAuthenticating,
        onRelock = { lockAndClearSensitivePayload() }
    )

    // Automatically prompt biometric authentication when the dialog opens.
    LaunchedEffect(Unit) {
        if (canAuthenticate && activity != null) {
            requestBiometricUnlock()
        }
    }

    // Only generate the signed QR code and expose the NFC payload after biometric unlock.
    LaunchedEffect(isUnlocked, memberId, fullName, verificationStatus) {
        if (!isUnlocked) {
            qrBitmapState = null
            tokenSignature = ""
            currentPortalUrl = ""
            ProfileApduService.clearActivePayload()
            return@LaunchedEffect
        }
        secondsLeft = 30
        generateNewToken()
        while (true) {
            delay(1000L)
            if (secondsLeft > 1) {
                secondsLeft -= 1
            } else {
                generateNewToken()
                secondsLeft = 30
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .padding(vertical = 24.dp),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Header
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
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.VerifiedUser,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = if (isFrench) "Vérification d'Identité" else "Identity Verification",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isUnlocked) {
                            IconButton(
                                onClick = { lockAndClearSensitivePayload() },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("verification_token_lock_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = if (isFrench) "Verrouiller le jeton" else "Lock token",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("verification_token_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = if (isFrench) "Fermer" else "Close",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                if (!isUnlocked) {
                    BiometricLockCard(
                        title = if (isFrench) "Jeton QR verrouillé" else "QR token locked",
                        subtitle = if (isFrench) {
                            "Authentifiez-vous par empreinte digitale, reconnaissance faciale ou code de l'appareil pour révéler ce QR Code d'identité."
                        } else {
                            "Authenticate with fingerprint, face unlock, or your device passcode to reveal this identity QR code."
                        },
                        unlockButtonLabel = if (isFrench) "Déverrouiller (Biométrie)" else "Unlock (Biometrics)",
                        canAuthenticate = canAuthenticate,
                        isAuthenticating = isAuthenticating,
                        errorMessage = authError,
                        isFrench = isFrench,
                        onUnlockClick = { requestBiometricUnlock() },
                        cardTestTag = "verification_token_lock_card",
                        buttonTestTag = "verification_token_unlock_button"
                    )
                } else {
                    Text(
                        text = if (isFrench) {
                            "Présentez ce QR Code cryptographique à l'agent vérificateur."
                        } else {
                            "Present this cryptographic QR code to the verifying agent."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // QR Code Display with Countdown Ring
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(240.dp)
                    ) {
                        CircularProgressIndicator(
                            progress = { secondsLeft / 30f },
                            modifier = Modifier.size(240.dp),
                            color = if (secondsLeft <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            strokeWidth = 4.dp,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )

                        Card(
                            shape = RoundedCornerShape(16.dp),
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            modifier = Modifier.size(200.dp)
                        ) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                qrBitmapState?.let { bmp ->
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = if (isFrench) "Token de Vérification Dynamique" else "Dynamic Verification Token",
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(12.dp)
                                            .testTag("verification_token_qr_image")
                                    )
                                } ?: CircularProgressIndicator()
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // Timer info
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(32.dp))
                            .background(if (secondsLeft <= 5) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = null,
                            tint = if (secondsLeft <= 5) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isFrench) {
                                "Renouvellement automatique dans ${secondsLeft}s"
                            } else {
                                "Auto-refresh in ${secondsLeft}s"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (secondsLeft <= 5) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Web Portal URL Display & Copy
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = currentPortalUrl.isNotBlank()) {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clip = ClipData.newPlainText("IDMuslim Portal URL", currentPortalUrl)
                                clipboard?.setPrimaryClip(clip)
                                Toast.makeText(
                                    context,
                                    if (isFrench) "Lien du portail web copié !" else "Web portal link copied!",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Public,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Portail Web : verify.idmuslim.org/portal",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Security notice
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Nfc,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isFrench) "Partage sans contact (NFC) actif" else "Contactless NFC sharing active",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isFrench) {
                                "Accès tiers via navigateur web sans installer l'application"
                            } else {
                                "Third-party verification via web browser without installing the app"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
