package com.example.ui.screens

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.security.HalalCertificateResult
import com.example.security.HalalCertificateVerifier
import com.example.security.HalalVerificationStatus
import com.example.ui.components.HalalCertificateResultDialog
import com.example.ui.components.formatUtcDateTime
import com.example.ui.components.halalStatusStyle
import com.example.ui.viewmodels.EventViewModel
import com.example.utils.HapticHelper
import com.example.utils.QrCodeAnalyzer
import java.util.concurrent.Executors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HalalCertificateVerifierScreen(
    viewModel: EventViewModel,
    onNavigateBack: () -> Unit
) {
    BackHandler(onBack = onNavigateBack)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val language by viewModel.language.collectAsState()
    val isFrench = language.startsWith("fr", ignoreCase = true)

    var selectedTab by remember { mutableIntStateOf(0) }
    var isFlashOn by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var manualInput by remember { mutableStateOf("") }
    var activeResult by remember { mutableStateOf<HalalCertificateResult?>(null) }
    var isScanningPaused by remember { mutableStateOf(false) }
    var lastRawScanned by remember { mutableStateOf<String?>(null) }
    val scanHistory = remember { mutableStateListOf<HalalCertificateResult>() }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(isFlashOn, cameraRef) {
        try {
            cameraRef?.cameraControl?.enableTorch(isFlashOn)
        } catch (_: Exception) {
            // Device may lack torch hardware
        }
    }

    fun handleVerification(raw: String, sourceLabel: String) {
        val result = HalalCertificateVerifier.verify(rawPayload = raw)
        activeResult = result
        isScanningPaused = true
        scanHistory.add(0, result)
        if (scanHistory.size > 50) {
            scanHistory.removeAt(scanHistory.lastIndex)
        }

        val isPositive = result.status == HalalVerificationStatus.CRYPTO_VERIFIED ||
            result.status == HalalVerificationStatus.INTEGRITY_OK_EXTERNAL_KEY
        if (isPositive) {
            HapticHelper.performScanSuccess(context)
        } else {
            HapticHelper.performAuthError(context)
        }

        val desc = buildString {
            append("Status: ").append(result.status.name)
            append(" | Cert: ").append(result.certificateId)
            append(" | Org: ").append(result.certifierName)
            append(" | Target: ").append(result.establishmentName)
            append(" | SHA256: ").append(result.sha256Digest.take(12).uppercase())
        }
        viewModel.logActivity(
            actionType = "HALAL_CERT_SCAN",
            description = desc,
            location = sourceLabel
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (isFrench) "Vérification Halal" else "Halal Verification",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isFrench) "Scan QR • Contrôle d'authenticité" else "QR Scan • Authenticity check",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("halal_verifier_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isFrench) "Retour" else "Back"
                        )
                    }
                },
                actions = {
                    if (selectedTab == 0 && hasCameraPermission) {
                        IconButton(
                            onClick = { isFlashOn = !isFlashOn },
                            modifier = Modifier.testTag("halal_verifier_flash_button")
                        ) {
                            Icon(
                                imageVector = if (isFlashOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                contentDescription = if (isFrench) "Lampe torche" else "Flashlight"
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF064E3B),
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color(0xFFFDE68A)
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
                contentColor = Color(0xFF047857)
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = {
                        selectedTab = 0
                        isScanningPaused = false
                        lastRawScanned = null
                    },
                    text = { Text(if (isFrench) "Caméra" else "Camera", fontWeight = FontWeight.SemiBold) },
                    icon = { Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("halal_tab_camera")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = {
                        selectedTab = 1
                        isFlashOn = false
                    },
                    text = { Text(if (isFrench) "Coller" else "Paste", fontWeight = FontWeight.SemiBold) },
                    icon = { Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("halal_tab_manual")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = {
                        selectedTab = 2
                        isFlashOn = false
                    },
                    text = { Text(if (isFrench) "Historique" else "History", fontWeight = FontWeight.SemiBold) },
                    icon = { Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("halal_tab_history")
                )
            }

            when (selectedTab) {
                0 -> {
                    if (hasCameraPermission) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            HalalCameraPreview(
                                isPaused = isScanningPaused,
                                onCameraBound = { cameraRef = it },
                                onQrDetected = { raw ->
                                    if (!isScanningPaused && raw != lastRawScanned) {
                                        lastRawScanned = raw
                                        handleVerification(raw, "QR Caméra (Carte IDMuslim)")
                                    }
                                }
                            )

                            HalalScannerReticleOverlay(
                                isFrench = isFrench,
                                isPaused = isScanningPaused,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        CameraPermissionCard(
                            isFrench = isFrench,
                            onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            onSwitchToManual = { selectedTab = 1 }
                        )
                    }
                }
                1 -> {
                    ManualVerificationTab(
                        input = manualInput,
                        isFrench = isFrench,
                        onInputChange = { manualInput = it },
                        onPasteClipboard = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clipText = cb?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            if (clipText.isNotBlank()) {
                                manualInput = clipText
                            } else {
                                Toast.makeText(
                                    context,
                                    if (isFrench) "Presse-papiers vide" else "Clipboard is empty",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onVerify = {
                            handleVerification(manualInput, "Saisie manuelle")
                        }
                    )
                }
                2 -> {
                    HalalScanHistoryTab(
                        entries = scanHistory,
                        isFrench = isFrench,
                        onSelectEntry = { activeResult = it }
                    )
                }
            }
        }
    }

    // Also release torch when leaving screen
    DisposableEffect(lifecycleOwner) {
        onDispose {
            try {
                cameraRef?.cameraControl?.enableTorch(false)
            } catch (_: Exception) {
            }
        }
    }

    activeResult?.let { result ->
        HalalCertificateResultDialog(
            result = result,
            isFrench = isFrench,
            onDismiss = {
                activeResult = null
            },
            onScanAgain = {
                activeResult = null
                lastRawScanned = null
                isScanningPaused = false
                selectedTab = 0
            }
        )
    }
}

@Composable
private fun HalalCameraPreview(
    isPaused: Boolean,
    onCameraBound: (Camera?) -> Unit,
    onQrDetected: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentPaused by androidx.compose.runtime.rememberUpdatedState(isPaused)
    val currentOnQrDetected by androidx.compose.runtime.rememberUpdatedState(onQrDetected)
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            try {
                val cameraProvider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { imgAnalysis ->
                        imgAnalysis.setAnalyzer(
                            cameraExecutor,
                            QrCodeAnalyzer { raw ->
                                if (!currentPaused) {
                                    previewView.post {
                                        if (!currentPaused) currentOnQrDetected(raw)
                                    }
                                }
                            }
                        )
                    }
                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
                onCameraBound(camera)
            } catch (_: Exception) {
                onCameraBound(null)
            }
        }
        providerFuture.addListener(listener, ContextCompat.getMainExecutor(context))

        onDispose {
            try {
                providerFuture.get().unbindAll()
            } catch (_: Exception) {
            }
            onCameraBound(null)
            cameraExecutor.shutdown()
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier
            .fillMaxSize()
            .testTag("halal_camera_preview")
    )
}

@Composable
private fun HalalScannerReticleOverlay(
    isFrench: Boolean,
    isPaused: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "halal_scan_line")
    val lineProgress by transition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scan_line_y"
    )

    Box(modifier = modifier) {
        // Soft scrim banner at top
        Surface(
            color = Color(0xFF064E3B).copy(alpha = 0.84f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color(0xFFFDE68A).copy(alpha = 0.5f)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 20.dp, start = 20.dp, end = 20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Verified,
                    contentDescription = null,
                    tint = Color(0xFFFDE68A),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isFrench) {
                        "Placez le QR code du certificat halal dans le cadre"
                    } else {
                        "Align the halal certificate QR code inside the frame"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
        }

        // Corner-bracket reticle with animated scan line
        Box(
            modifier = Modifier
                .size(250.dp)
                .align(Alignment.Center)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 5.dp.toPx()
                val cornerLen = 36.dp.toPx()
                val accent = if (isPaused) Color(0xFFFDE68A) else Color(0xFF34D399)

                // Top-left
                drawLine(accent, Offset(0f, 0f), Offset(cornerLen, 0f), stroke, StrokeCap.Round)
                drawLine(accent, Offset(0f, 0f), Offset(0f, cornerLen), stroke, StrokeCap.Round)
                // Top-right
                drawLine(accent, Offset(size.width - cornerLen, 0f), Offset(size.width, 0f), stroke, StrokeCap.Round)
                drawLine(accent, Offset(size.width, 0f), Offset(size.width, cornerLen), stroke, StrokeCap.Round)
                // Bottom-left
                drawLine(accent, Offset(0f, size.height), Offset(cornerLen, size.height), stroke, StrokeCap.Round)
                drawLine(accent, Offset(0f, size.height - cornerLen), Offset(0f, size.height), stroke, StrokeCap.Round)
                // Bottom-right
                drawLine(accent, Offset(size.width - cornerLen, size.height), Offset(size.width, size.height), stroke, StrokeCap.Round)
                drawLine(accent, Offset(size.width, size.height - cornerLen), Offset(size.width, size.height), stroke, StrokeCap.Round)

                if (!isPaused) {
                    val y = size.height * lineProgress
                    drawLine(
                        color = Color(0xFFFDE68A),
                        start = Offset(12.dp.toPx(), y),
                        end = Offset(size.width - 12.dp.toPx(), y),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        // Bottom supported formats hint
        Surface(
            color = Color.Black.copy(alpha = 0.65f),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 24.dp, start = 20.dp, end = 20.dp)
        ) {
            Text(
                text = if (isFrench) {
                    "Formats : JSON signé (ECDSA P-256), IDMUSLIM:HALAL, portail HTTPS"
                } else {
                    "Formats: signed JSON (ECDSA P-256), IDMUSLIM:HALAL, HTTPS portal"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.9f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun CameraPermissionCard(
    isFrench: Boolean,
    onRequestPermission: () -> Unit,
    onSwitchToManual: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, Color(0xFF047857).copy(alpha = 0.3f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFECFDF5)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = null,
                        tint = Color(0xFF047857),
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = if (isFrench) "Autorisation caméra requise" else "Camera permission required",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (isFrench) {
                        "Autorisez l'accès à la caméra pour scanner les QR codes des certificats halal, ou utilisez la saisie manuelle."
                    } else {
                        "Allow camera access to scan halal certificate QR codes, or switch to manual paste."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onRequestPermission,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF047857)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("halal_request_camera_button")
                ) {
                    Text(if (isFrench) "Autoriser la caméra" else "Allow camera")
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onSwitchToManual,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("halal_switch_manual_button")
                ) {
                    Text(if (isFrench) "Coller un code manuellement" else "Paste code manually")
                }
            }
        }
    }
}

@Composable
private fun ManualVerificationTab(
    input: String,
    isFrench: Boolean,
    onInputChange: (String) -> Unit,
    onPasteClipboard: () -> Unit,
    onVerify: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFFECFDF5),
            border = BorderStroke(1.dp, Color(0xFF047857).copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = null,
                    tint = Color(0xFF047857),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = if (isFrench) {
                        "Collez le contenu brut d'un certificat halal (JSON signé, IDMUSLIM:HALAL:... ou URL HTTPS officielle) pour vérifier son intégrité."
                    } else {
                        "Paste raw halal certificate content (signed JSON, IDMUSLIM:HALAL:..., or official HTTPS URL) to verify its integrity."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF064E3B)
                )
            }
        }

        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            label = { Text(if (isFrench) "Contenu QR du certificat halal" else "Halal certificate QR payload") },
            placeholder = { Text("{\"type\":\"HALAL_CERT\",\"certId\":\"...\"}") },
            minLines = 5,
            maxLines = 10,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("halal_manual_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onPasteClipboard,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("halal_paste_clipboard_button")
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isFrench) "Coller" else "Paste")
            }
            Button(
                onClick = onVerify,
                enabled = input.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF047857)),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("halal_manual_verify_button")
            ) {
                Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isFrench) "Vérifier" else "Verify")
            }
        }
    }
}

@Composable
private fun HalalScanHistoryTab(
    entries: List<HalalCertificateResult>,
    isFrench: Boolean,
    onSelectEntry: (HalalCertificateResult) -> Unit
) {
    if (entries.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(56.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = if (isFrench) "Aucun scan durant cette session" else "No scans in this session yet",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (isFrench) {
                        "Chaque vérification est aussi journalisée dans l'Historique des Vérifications."
                    } else {
                        "Every check is also logged inside Verification History."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("halal_history_list")
    ) {
        items(entries) { entry ->
            val style = halalStatusStyle(entry.status)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, style.accentColor.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectEntry(entry) }
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(style.bgColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = style.icon,
                            contentDescription = if (isFrench) style.labelFr else style.labelEn,
                            tint = style.accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.establishmentName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${entry.certifierName} • ${entry.certificateId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${if (isFrench) style.labelFr else style.labelEn} • ${formatUtcDateTime(entry.scannedAtMillis)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = style.accentColor
                        )
                    }
                }
            }
        }
    }
}
