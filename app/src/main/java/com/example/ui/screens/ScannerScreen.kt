package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import com.example.ui.components.IdMuslimCameraControlDock
import com.example.ui.components.IdMuslimCameraPermissionCard
import com.example.ui.components.IdMuslimCameraPreview
import com.example.ui.components.IdMuslimLowLightChip
import com.example.ui.components.IdMuslimQrReticleOverlay
import com.example.ui.components.ReticleFeedbackState
import com.example.ui.theme.BrandEmeraldGlow
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.BrandObsidian
import com.example.utils.IdMuslimCameraUtils
import com.example.utils.QrCodeAnalyzer
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import androidx.compose.ui.platform.testTag
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.app.Activity
import android.os.Bundle
import android.nfc.NfcAdapter
import android.nfc.tech.IsoDep
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.viewmodels.EventViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VerificationResult(
    val isValid: Boolean,
    val memberId: String,
    val fullName: String,
    val status: String,
    val tierLevel: String, // "Niveau 3 - Émeraude", "Niveau 2 - Argent", "Niveau 1 - Bronze", "Invalide"
    val community: String,
    val dateOfBirth: String,
    val residency: String,
    val issuedAt: Long,
    val signature: String,
    val securityRemarks: String,
    val timestamp: Long = System.currentTimeMillis(),
    val nfcUid: String? = null,
    val cryptoHash: String? = null
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalPermissionsApi::class)
@Composable
fun ScannerScreen(viewModel: EventViewModel? = null) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val isAccountSuspended by viewModel?.isAccountSuspended?.collectAsState() ?: remember { 
        mutableStateOf(com.example.network.ApiClient.getSessionManager().isAccountSuspended()) 
    }
    val verificationStatus by viewModel?.verificationStatus?.collectAsState() ?: remember { 
        mutableStateOf(com.example.network.ApiClient.getSessionManager().getVerificationStatus()) 
    }

    val isSuspendedOrRevoked = isAccountSuspended || 
        verificationStatus.equals("SUSPENDED", ignoreCase = true) || 
        verificationStatus.equals("REVOKED", ignoreCase = true) ||
        verificationStatus.equals("RÉVOQUÉ", ignoreCase = true) ||
        verificationStatus.equals("SUSPENDU", ignoreCase = true)

    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Scanner Caméra", "Saisie Manuelle", "Lecteur NFC", "Historique")

    val cameraPermissionState = rememberPermissionState(Manifest.permission.CAMERA)
    
    LaunchedEffect(Unit) {
        if (!cameraPermissionState.status.isGranted) {
            cameraPermissionState.launchPermissionRequest()
        }
    }

    var isFlashOn by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(true) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var isLowLight by remember { mutableStateOf(false) }
    var isDecodingGallery by remember { mutableStateOf(false) }
    var manualInput by remember { mutableStateOf("") }
    var scanHistory by remember { mutableStateOf(listOf<VerificationResult>()) }
    var activeVerificationResult by remember { mutableStateOf<VerificationResult?>(null) }
    var showResultDialog by remember { mutableStateOf(false) }
    var reticleFeedback by remember { mutableStateOf(ReticleFeedbackState.SCANNING) }
    var feedbackNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(feedbackNonce) {
        if (feedbackNonce > 0) {
            delay(1100)
            if (!showResultDialog && !isDecodingGallery) {
                reticleFeedback = ReticleFeedbackState.SCANNING
            }
        }
    }

    // Verification algorithm
    fun parseAndVerifyPayload(rawPayload: String): VerificationResult {
        try {
            val trimmed = rawPayload.trim()

            // Check if it's a web verification portal URL or token
            val parsedPortal = com.example.utils.VerificationPortalHelper.parseVerificationUrl(trimmed)
            if (parsedPortal != null) {
                val tier = when {
                    parsedPortal.status.contains("Émeraude", ignoreCase = true) || parsedPortal.status.contains("Premium", ignoreCase = true) || parsedPortal.status.contains("LEVEL 3", ignoreCase = true) -> "Niveau 3 - Émeraude"
                    parsedPortal.status.contains("Vérifié", ignoreCase = true) || parsedPortal.status.contains("VERIFIED", ignoreCase = true) -> "Niveau 2 - Argent"
                    else -> "Niveau 1 - Bronze"
                }

                return VerificationResult(
                    isValid = parsedPortal.isValid,
                    memberId = parsedPortal.memberId,
                    fullName = parsedPortal.fullName,
                    status = if (parsedPortal.isExpired) "Jeton Expiré" else parsedPortal.status,
                    tierLevel = if (parsedPortal.isValid) tier else "Expiré / Invalide",
                    community = parsedPortal.community.ifEmpty { "Réseau IDMuslim" },
                    dateOfBirth = parsedPortal.dateOfBirth.ifEmpty { "Certifiée" },
                    residency = parsedPortal.residency.ifEmpty { "Conforme" },
                    issuedAt = parsedPortal.issuedAtSeconds,
                    signature = parsedPortal.signature.ifEmpty { "HMAC-SHA256-AUTHENTICATED" },
                    securityRemarks = if (parsedPortal.isExpired) "Lien de vérification web expiré. Demandez un nouveau QR code au titulaire." else "Certificat web IDMuslim vérifié en ligne avec succès.",
                    nfcUid = null,
                    cryptoHash = "SHA256:${parsedPortal.signature.take(16)}"
                )
            }

            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                val json = JSONObject(trimmed)
                val id = json.optString("id", "IDM-UNKNOWN")
                val status = json.optString("status", json.optString("st", "NON_VERIFIED"))
                val name = json.optString("name", json.optString("fn", "Membre IDMuslim"))
                val dob = json.optString("dob", "Non communiqué")
                val residency = json.optString("residency", json.optString("res", "Non communiqué"))
                val community = json.optString("community", json.optString("cm", "Réseau IDMuslim"))
                val issuedAt = json.optLong("issuedAt", json.optLong("iat", 0L))
                val expiresAt = json.optLong("exp", if (issuedAt > 0L) issuedAt + 3600L else 0L)
                val sig = json.optString("sig", "")
                val pubKey = json.optString("pk", "")
                val nfcUid = if (json.has("nfcUid")) json.optString("nfcUid") else null
                val cryptoHash = if (json.has("cryptoHash")) json.optString("cryptoHash") else null

                val nowSec = System.currentTimeMillis() / 1000
                val isExpired = expiresAt <= 0L || nowSec > expiresAt
                val canonical = json.optString("canonical", "")
                val hasLocalSelfSignedFormat = sig.isNotBlank() && pubKey.isNotBlank() && canonical.isNotBlank() &&
                    com.example.security.KeystoreManager.verifyWithPublicKeyBase64(canonical, sig, pubKey)
                val isValid = false

                return VerificationResult(
                    isValid = isValid,
                    memberId = id,
                    fullName = name,
                    status = when {
                        isExpired -> "Expiré"
                        !hasLocalSelfSignedFormat -> "Signature invalide"
                        else -> "Vérification serveur requise"
                    },
                    tierLevel = "Non vérifié",
                    community = community,
                    dateOfBirth = dob,
                    residency = residency,
                    issuedAt = issuedAt,
                    signature = sig.ifBlank { "MISSING" },
                    securityRemarks = when {
                        isExpired -> "Certificat expiré. Demandez un nouveau QR code temporaire au titulaire."
                        !hasLocalSelfSignedFormat -> "Signature ECDSA P-256 absente ou non conforme."
                        else -> "Intégrité locale cohérente, mais clé auto-déclarée non approuvée. Utilisez un jeton officiel IDMQ1 vérifié côté serveur (verifyMemberQrToken)."
                    },
                    nfcUid = nfcUid,
                    cryptoHash = cryptoHash
                )
            } else {
                return VerificationResult(
                    isValid = false,
                    memberId = if (trimmed.startsWith("IDM-")) trimmed.take(32) else "ERR-FORMAT",
                    fullName = "Vérification serveur requise",
                    status = "Non vérifié",
                    tierLevel = "Invalide",
                    community = "Inconnu",
                    dateOfBirth = "-",
                    residency = "-",
                    issuedAt = 0L,
                    signature = "N/A",
                    securityRemarks = "Un identifiant seul ne suffit pas à authentifier une carte. Scannez un jeton QR signé (v3.0 ou IDMQ1)."
                )
            }
        } catch (e: Exception) {
            return VerificationResult(
                isValid = false,
                memberId = "ERR",
                fullName = "Erreur de lecture",
                status = "Erreur",
                tierLevel = "Invalide",
                community = "Inconnu",
                dateOfBirth = "-",
                residency = "-",
                issuedAt = 0L,
                signature = "N/A",
                securityRemarks = "Erreur d'analyse cryptographique: ${e.javaClass.simpleName}"
            )
        }
    }

    fun triggerVerification(payload: String) {
        if (isSuspendedOrRevoked) {
            Toast.makeText(context, "Capacité de scanner désactivée : Compte suspendu ou révoqué par l'administration", Toast.LENGTH_LONG).show()
            com.example.utils.HapticHelper.performAuthError(context)
            return
        }
        val res = parseAndVerifyPayload(payload)
        activeVerificationResult = res
        scanHistory = listOf(res) + scanHistory.take(20)
        showResultDialog = true
        if (res.isValid) {
            reticleFeedback = ReticleFeedbackState.SUCCESS
            com.example.utils.HapticHelper.performScanSuccess(context)
        } else {
            reticleFeedback = ReticleFeedbackState.ERROR
            com.example.utils.HapticHelper.performAuthError(context)
        }
        feedbackNonce++
        viewModel?.logActivity("VERIFICATION_SCAN", "Scanned member ID: ${res.memberId} - Status: ${res.status}")
    }

    val galleryQrPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                isDecodingGallery = true
                val decoded = IdMuslimCameraUtils.decodeQrFromUri(context, uri)
                isDecodingGallery = false
                if (!decoded.isNullOrBlank()) {
                    triggerVerification(decoded)
                } else {
                    com.example.utils.HapticHelper.performAuthError(context)
                    Toast.makeText(
                        context,
                        "Aucun QR code détecté dans cette image.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    val currentShowDialog by rememberUpdatedState(showResultDialog)
    val currentDecoding by rememberUpdatedState(isDecodingGallery)
    val currentSuspended by rememberUpdatedState(isSuspendedOrRevoked)
    val currentSelectedTab by rememberUpdatedState(selectedTab)

    val qrAnalyzer = remember {
        QrCodeAnalyzer(
            isPaused = { currentShowDialog || currentDecoding || currentSuspended || currentSelectedTab != 0 },
            onLuminanceUpdated = { avgLuma ->
                isLowLight = IdMuslimCameraUtils.shouldSuggestTorch(avgLuma, isLowLight)
            },
            onQrCodeScanned = { qrText ->
                coroutineScope.launch {
                    if (!currentShowDialog && !currentSuspended && currentSelectedTab == 0) {
                        triggerVerification(qrText)
                    }
                }
            }
        )
    }

    val activity = context as? Activity
    DisposableEffect(selectedTab) {
        val nfcAdapter = NfcAdapter.getDefaultAdapter(context)
        if (selectedTab == 2 && nfcAdapter != null && activity != null) {
            val options = Bundle()
            options.putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250)
            nfcAdapter.enableReaderMode(
                activity,
                { tag ->
                    val isoDep = IsoDep.get(tag)
                    if (isoDep != null) {
                        try {
                            isoDep.connect()
                            val selectApdu = byteArrayOf(
                                0x00.toByte(), 0xA4.toByte(), 0x04.toByte(), 0x00.toByte(),
                                0x07.toByte(), 0xF0.toByte(), 0x01.toByte(), 0x02.toByte(),
                                0x03.toByte(), 0x04.toByte(), 0x05.toByte(), 0x06.toByte()
                            )
                            val response = isoDep.transceive(selectApdu)
                            if (response.size >= 2 && response[response.size - 2] == 0x90.toByte() && response[response.size - 1] == 0x00.toByte()) {
                                val payloadBytes = response.copyOfRange(0, response.size - 2)
                                val payload = String(payloadBytes, Charsets.UTF_8)
                                activity.runOnUiThread {
                                    if (!showResultDialog) {
                                        triggerVerification(payload)
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("ScannerScreen", "NFC IsoDep read error: ${e.javaClass.simpleName}")
                        } finally {
                            try { isoDep.close() } catch (_: Exception) {}
                        }
                    }
                },
                NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
                options
            )
        }
        onDispose {
            if (nfcAdapter != null && activity != null) {
                nfcAdapter.disableReaderMode(activity)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Terminal de Vérification", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        Text("IDMuslim Shield • Contrôle de Validité", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                },
                actions = {
                    if (selectedTab == 0 && cameraPermissionState.status.isGranted && hasFlashUnit && lensFacing == CameraSelector.LENS_FACING_BACK && !isSuspendedOrRevoked) {
                        IconButton(
                            onClick = { isFlashOn = !isFlashOn },
                            modifier = Modifier.testTag("scanner_flash_button")
                        ) {
                            Icon(
                                imageVector = if (isFlashOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                contentDescription = "Lampe torche",
                                tint = if (isFlashOn) BrandGoldBright else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = {
                            selectedTab = index
                            if (index != 0) isFlashOn = false
                        },
                        text = { Text(title, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }

            when (selectedTab) {
                0 -> {
                    // Full-bleed IDMuslim CameraX Viewport
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(BrandObsidian),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            isSuspendedOrRevoked -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(24.dp),
                                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(24.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Lock,
                                                contentDescription = "Scanner Verrouillé",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(56.dp)
                                            )
                                            Spacer(modifier = Modifier.height(14.dp))
                                            Text(
                                                "SCANNER DÉSACTIVÉ • COMPTE SUSPENDU",
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                fontWeight = FontWeight.Black,
                                                fontSize = 14.sp,
                                                letterSpacing = 1.sp,
                                                textAlign = TextAlign.Center
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                "La validation et le scan de QR codes sont désactivés par l'administration.",
                                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                                                style = MaterialTheme.typography.bodySmall,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                }
                            }

                            !cameraPermissionState.status.isGranted -> {
                                IdMuslimCameraPermissionCard(
                                    title = "Autorisation caméra requise",
                                    description = "Autorisez la caméra pour scanner instantanément les QR codes IDMuslim, ou importez une capture depuis la galerie.",
                                    primaryLabel = "Autoriser la caméra",
                                    onRequestPermission = { cameraPermissionState.launchPermissionRequest() },
                                    primaryTestTag = "scanner_request_camera_button",
                                    secondaryLabel = "Importer un QR depuis la galerie",
                                    onSecondaryAction = {
                                        galleryQrPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    secondaryTestTag = "scanner_import_qr_button"
                                )
                            }

                            else -> {
                                IdMuslimCameraPreview(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("scanner_camera_preview"),
                                    lensFacing = lensFacing,
                                    isTorchEnabled = isFlashOn,
                                    zoomRatio = zoomRatio,
                                    analyzer = qrAnalyzer,
                                    onZoomRatioChanged = { zoomRatio = it },
                                    onHasFlashChanged = { hasFlashUnit = it }
                                )

                                IdMuslimQrReticleOverlay(
                                    frameSize = 264.dp,
                                    cornerRadius = 26.dp,
                                    feedbackState = when {
                                        isDecodingGallery -> ReticleFeedbackState.PAUSED
                                        showResultDialog -> reticleFeedback
                                        reticleFeedback == ReticleFeedbackState.SUCCESS || reticleFeedback == ReticleFeedbackState.ERROR -> reticleFeedback
                                        else -> ReticleFeedbackState.SCANNING
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )

                                // Top instruction pill + low-light flash chip
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = 18.dp, start = 20.dp, end = 20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(22.dp),
                                        color = BrandObsidian.copy(alpha = 0.80f),
                                        border = BorderStroke(1.dp, BrandEmeraldGlow.copy(alpha = 0.45f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.QrCodeScanner,
                                                contentDescription = null,
                                                tint = BrandEmeraldGlow,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Alignez le QR code IDMuslim • Touchez pour la mise au point",
                                                color = Color.White,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    IdMuslimLowLightChip(
                                        visible = isLowLight && !isFlashOn && hasFlashUnit && lensFacing == CameraSelector.LENS_FACING_BACK,
                                        isFrench = true,
                                        onEnableTorch = { isFlashOn = true }
                                    )
                                }

                                if (isDecodingGallery) {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = BrandObsidian.copy(alpha = 0.88f),
                                        border = BorderStroke(1.dp, BrandGoldBright.copy(alpha = 0.5f)),
                                        modifier = Modifier.align(Alignment.Center)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                color = BrandEmeraldGlow,
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                "Analyse du QR code...",
                                                color = Color.White,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }

                                // Bottom control dock + optional debug button
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                        .padding(bottom = 20.dp, start = 20.dp, end = 20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    IdMuslimCameraControlDock(
                                        isFrench = true,
                                        showTorch = hasFlashUnit && lensFacing == CameraSelector.LENS_FACING_BACK,
                                        isTorchOn = isFlashOn,
                                        onToggleTorch = { isFlashOn = !isFlashOn },
                                        torchTestTag = "scanner_dock_torch_button",
                                        zoomRatio = zoomRatio,
                                        onToggleZoom = {
                                            zoomRatio = when {
                                                zoomRatio < 1.3f -> 1.5f
                                                zoomRatio < 2.2f -> 2.5f
                                                else -> 1f
                                            }
                                        },
                                        onPickFromGallery = {
                                            galleryQrPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        galleryContentDescription = "Importer un QR code depuis la galerie",
                                        galleryTestTag = "scanner_gallery_qr_button",
                                        onFlipCamera = {
                                            isFlashOn = false
                                            zoomRatio = 1f
                                            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                                                CameraSelector.LENS_FACING_FRONT
                                            } else {
                                                CameraSelector.LENS_FACING_BACK
                                            }
                                        }
                                    )

                                    if (com.example.BuildConfig.DEBUG) {
                                        OutlinedButton(
                                            onClick = {
                                                val fakePayload = """
                                                    {
                                                      "id": "IDM-FAKE-000",
                                                      "status": "Non Vérifié",
                                                      "name": "Test Signature Invalide",
                                                      "sig": "sig-failed-pki"
                                                    }
                                                """.trimIndent()
                                                triggerVerification(fakePayload)
                                            },
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = BrandObsidian.copy(alpha = 0.75f),
                                                contentColor = MaterialTheme.colorScheme.error
                                            ),
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.height(48.dp)
                                        ) {
                                            Text("Tester Rejet Signature (Debug)", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    // Manual Token / Hash Entry
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (isSuspendedOrRevoked) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF7F1D1D).copy(alpha = 0.95f),
                                border = BorderStroke(1.5.dp, Color(0xFFEF4444)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFFCA5A5), modifier = Modifier.size(24.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        "Vérification manuelle désactivée (Compte suspendu ou révoqué).",
                                        color = Color.White,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Vérification par Identifiant ou Token", fontWeight = FontWeight.Bold)
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    "Collez ici le JSON complet du QR code ou tapez l'identifiant membre (ex: IDM-12345).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        OutlinedTextField(
                            value = manualInput,
                            onValueChange = { manualInput = it },
                            label = { Text("Charge utile JSON ou Numéro ID") },
                            placeholder = { Text("Coller le contenu scanné ou ID...") },
                            enabled = !isSuspendedOrRevoked,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            shape = RoundedCornerShape(16.dp),
                            trailingIcon = {
                                if (manualInput.isNotEmpty()) {
                                    IconButton(onClick = { manualInput = "" }) {
                                        Icon(Icons.Default.Clear, contentDescription = "Effacer")
                                    }
                                }
                            }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val item = clipboard.primaryClip?.getItemAt(0)
                                    val pasteText = item?.text?.toString() ?: ""
                                    if (pasteText.isNotEmpty()) {
                                        manualInput = pasteText
                                        Toast.makeText(context, "Données collées depuis le presse-papier", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                enabled = !isSuspendedOrRevoked,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Coller")
                            }

                            Button(
                                onClick = {
                                    if (manualInput.isNotBlank()) {
                                        triggerVerification(manualInput)
                                    } else {
                                        Toast.makeText(context, "Veuillez entrer un code ou identifiant", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                enabled = !isSuspendedOrRevoked,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Vérifier")
                            }
                        }
                    }
                }

                2 -> {
                    // NFC Badge Emulation & Reader Mode
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            modifier = Modifier.size(140.dp),
                            shape = CircleShape,
                            color = if (isSuspendedOrRevoked) Color(0xFFEF4444).copy(alpha = 0.2f) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Nfc,
                                    contentDescription = "NFC",
                                    tint = if (isSuspendedOrRevoked) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(72.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))
                        Text(
                            if (isSuspendedOrRevoked) "Lecteur NFC Désactivé" else "Approchez la carte ou le téléphone", 
                            style = MaterialTheme.typography.titleMedium, 
                            fontWeight = FontWeight.Bold,
                            color = if (isSuspendedOrRevoked) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            if (isSuspendedOrRevoked) 
                                "Le terminal sans contact NFC est bloqué car le statut de ce compte a été révoqué ou suspendu."
                            else 
                                "Le lecteur NFC écoute les trames HCE émises par l'application IDMuslim du membre pour authentifier son badge sans contact.",
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (com.example.BuildConfig.DEBUG) {
                            Spacer(modifier = Modifier.height(32.dp))
                            Button(
                                onClick = {
                                    val nfcPayload = com.example.nfc.ProfileApduService.activePayload
                                    if (nfcPayload == "{}" || nfcPayload.isBlank()) {
                                        Toast.makeText(context, "Aucune charge utile NFC active à tester.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        triggerVerification(nfcPayload)
                                    }
                                },
                                enabled = !isSuspendedOrRevoked,
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.Sensors, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Tester charge NFC active (Debug)")
                            }
                        }
                    }
                }

                3 -> {
                    // History Log
                    if (scanHistory.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Aucun contrôle effectué récemment", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${scanHistory.size} contrôles enregistrés", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                    TextButton(onClick = { scanHistory = emptyList() }) {
                                        Text("Effacer", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }

                            items(scanHistory) { item ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            activeVerificationResult = item
                                            showResultDialog = true
                                        },
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (item.isValid) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (item.isValid) Icons.Default.CheckCircle else Icons.Default.Cancel,
                                            contentDescription = null,
                                            tint = if (item.isValid) Color(0xFF059669) else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(32.dp)
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.fullName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                                            Text("ID: ${item.memberId} • ${item.tierLevel}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(
                                                SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date(item.timestamp)),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Modal Certificate / Verification Report Dialog
    if (showResultDialog && activeVerificationResult != null) {
        val res = activeVerificationResult!!
        AlertDialog(
            onDismissRequest = { showResultDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (res.isValid) Icons.Default.VerifiedUser else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (res.isValid) Color(0xFF059669) else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        if (res.isValid) "Identité Authentique Certifiée" else "Contrôle Non Conforme",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (res.isValid) Color(0xFF059669).copy(alpha = 0.15f) else MaterialTheme.colorScheme.errorContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Statut : ${res.status}",
                                fontWeight = FontWeight.Bold,
                                color = if (res.isValid) Color(0xFF059669) else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text("• Nom Complet : ${res.fullName}", fontWeight = FontWeight.SemiBold)
                    Text("• Identifiant : ${res.memberId}")
                    Text("• Niveau : ${res.tierLevel}")
                    Text("• Mosquée / Communauté : ${res.community}")
                    Text("• Date de Naissance : ${res.dateOfBirth}")
                    Text("• Pays de Résidence : ${res.residency}")
                    if (res.nfcUid != null) {
                        Text("• UID NFC : ${res.nfcUid}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    if (res.cryptoHash != null) {
                        Text("• Hash Sécurisé : ${res.cryptoHash.take(20)}...", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Text("• Empreinte : ${res.signature.take(16)}...", fontFamily = FontFamily.Monospace, fontSize = 11.sp)

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        res.securityRemarks,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        Toast.makeText(context, "Contrôle validé et journalisé", Toast.LENGTH_SHORT).show()
                        showResultDialog = false
                    }
                ) {
                    Text("Fermer & Enregistrer")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val shareText = "Certificat IDMuslim\nMembre: ${res.fullName}\nID: ${res.memberId}\nStatut: ${res.status}\nSignature: ${res.signature}"
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("IDMuslim Verification", shareText))
                        Toast.makeText(context, "Preuve copiée dans le presse-papier", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("Copier Preuve")
                }
            }
        )
    }
}
