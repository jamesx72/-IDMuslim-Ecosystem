package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.rememberAsyncImagePainter
import android.graphics.Matrix
import androidx.compose.ui.draw.clip
import androidx.compose.material3.LinearProgressIndicator
import com.example.ui.components.IdMuslimCameraControlDock
import com.example.ui.components.IdMuslimCameraPermissionCard
import com.example.ui.components.IdMuslimCameraPreview
import com.example.ui.components.IdMuslimLowLightChip
import com.example.ui.components.IdMuslimShutterFlash
import com.example.ui.theme.BrandEmeraldGlow
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.BrandObsidian
import com.example.ui.viewmodels.EventViewModel
import com.example.utils.DocumentOcrProcessor
import com.example.utils.ExtractedIdCredentials
import com.example.utils.HapticHelper
import com.example.utils.IdMuslimCameraUtils
import com.example.utils.LuminanceAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScannerScreen(
    viewModel: EventViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var isCapturing by remember { mutableStateOf(false) }
    var isUploading by remember { mutableStateOf(false) }
    var isScanningOcr by remember { mutableStateOf(false) }
    var isTorchOn by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(true) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var isGridEnabled by remember { mutableStateOf(true) }
    var isLowLight by remember { mutableStateOf(false) }
    var shutterFlashCount by remember { mutableIntStateOf(0) }
    var ocrRefreshNonce by remember { mutableIntStateOf(0) }

    var capturedUri by remember { mutableStateOf<Uri?>(null) }
    var rotationAngle by remember { mutableFloatStateOf(0f) }
    var isCropApplied by remember { mutableStateOf(false) }
    var extractedOcrData by remember { mutableStateOf<ExtractedIdCredentials?>(null) }
    var showOcrDetailsDialog by remember { mutableStateOf(false) }

    val luminanceAnalyzer = remember {
        LuminanceAnalyzer(
            isPaused = { capturedUri != null || isCapturing || !hasPermission },
            onLuminanceUpdated = { avgLuma ->
                isLowLight = IdMuslimCameraUtils.shouldSuggestTorch(avgLuma, isLowLight)
            }
        )
    }

    BackHandler {
        if (capturedUri != null) {
            capturedUri = null
            rotationAngle = 0f
            isCropApplied = false
            extractedOcrData = null
        } else {
            onNavigateBack()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasPermission = isGranted
    }

    // Zero-permission Android Photo Picker (Google Play compliant)
    val galleryPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            isTorchOn = false
            rotationAngle = 0f
            isCropApplied = false
            capturedUri = uri
        }
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Rotation-aware OCR: runs on URI change, manual re-scan, or after rotating sideways captures
    LaunchedEffect(capturedUri, rotationAngle, ocrRefreshNonce) {
        val uri = capturedUri
        if (uri != null) {
            isScanningOcr = true
            try {
                val normalized = ((rotationAngle % 360f) + 360f) % 360f
                val result = if (normalized == 0f) {
                    DocumentOcrProcessor.extractCredentialsFromImageUri(context, uri)
                } else {
                    val rotatedBitmap = withContext(Dispatchers.IO) {
                        val base = IdMuslimCameraUtils.decodeSampledBitmap(context, uri, maxDimension = 1800)
                            ?: return@withContext null
                        val matrix = Matrix().apply { postRotate(normalized) }
                        val rotated = android.graphics.Bitmap.createBitmap(
                            base, 0, 0, base.width, base.height, matrix, true
                        )
                        if (rotated !== base) base.recycle()
                        rotated
                    }
                    if (rotatedBitmap != null) {
                        try {
                            DocumentOcrProcessor.extractCredentialsFromBitmap(rotatedBitmap)
                        } finally {
                            if (!rotatedBitmap.isRecycled) rotatedBitmap.recycle()
                        }
                    } else {
                        DocumentOcrProcessor.extractCredentialsFromImageUri(context, uri)
                    }
                }
                extractedOcrData = result
                if (result.fullName.isNotBlank() || result.docNumber.isNotBlank()) {
                    HapticHelper.performSuccess(context, haptic)
                }
            } catch (e: Exception) {
                Log.e("ScannerOCR", "Error extracting text: ${e.javaClass.simpleName}")
            } finally {
                isScanningOcr = false
            }
        } else {
            extractedOcrData = null
        }
    }

    if (capturedUri != null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Aperçu & Reconnaissance OCR") },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                capturedUri = null
                                rotationAngle = 0f
                                isCropApplied = false
                                extractedOcrData = null
                            },
                            modifier = Modifier.testTag("doc_scanner_retake_nav")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Reprendre")
                        }
                    },
                    actions = {
                        if (extractedOcrData != null && (extractedOcrData?.fullName?.isNotBlank() == true || extractedOcrData?.docNumber?.isNotBlank() == true)) {
                            IconButton(
                                onClick = { showOcrDetailsDialog = true },
                                modifier = Modifier.testTag("doc_scanner_ocr_details_button")
                            ) {
                                Icon(
                                    Icons.Default.DocumentScanner,
                                    contentDescription = "Détails OCR",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                    )
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(BrandObsidian),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = rememberAsyncImagePainter(capturedUri),
                        contentDescription = "Aperçu de la pièce",
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (isCropApplied) Modifier.clip(RoundedCornerShape(16.dp)) else Modifier)
                            .graphicsLayer(
                                rotationZ = rotationAngle,
                                scaleX = if (isCropApplied) 1.12f else 1.0f,
                                scaleY = if (isCropApplied) 1.12f else 1.0f
                            ),
                        contentScale = if (isCropApplied) ContentScale.Crop else ContentScale.Fit
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .fillMaxHeight(0.75f)
                            .border(
                                width = 2.dp,
                                color = if (extractedOcrData?.fullName?.isNotBlank() == true || extractedOcrData?.docNumber?.isNotBlank() == true) {
                                    BrandEmeraldGlow
                                } else {
                                    Color.White.copy(alpha = 0.5f)
                                },
                                shape = RoundedCornerShape(16.dp)
                            )
                    )

                    if (isScanningOcr) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = BrandObsidian.copy(alpha = 0.88f),
                            border = BorderStroke(1.dp, BrandEmeraldGlow.copy(alpha = 0.4f)),
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = BrandEmeraldGlow,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    "Reconnaissance de texte OCR en cours...",
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        extractedOcrData?.let { ocr ->
                            if (ocr.fullName.isNotBlank() || ocr.docNumber.isNotBlank() || ocr.dateOfBirth.isNotBlank() || ocr.expiryDate.isNotBlank() || ocr.issuingCountry.isNotBlank()) {
                                val pct = (ocr.confidenceConfidenceScore * 100).toInt().coerceIn(0, 100)
                                val barColor = if (ocr.confidenceConfidenceScore >= 0.75f) BrandEmeraldGlow else BrandGoldBright
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    Icons.Default.AutoAwesome,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    "Données détectées par OCR",
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                            Text(
                                                text = "$pct%",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = barColor
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        LinearProgressIndicator(
                                            progress = { ocr.confidenceConfidenceScore.coerceIn(0f, 1f) },
                                            color = barColor,
                                            trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        if (ocr.fullName.isNotBlank()) {
                                            Text(
                                                "• Nom : ${ocr.fullName}",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                        if (ocr.docNumber.isNotBlank()) {
                                            Text(
                                                "• N° Doc : ${ocr.docNumber} (${ocr.docType})",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                        if (ocr.dateOfBirth.isNotBlank()) {
                                            Text(
                                                "• Date de naissance : ${ocr.dateOfBirth}",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                        if (ocr.expiryDate.isNotBlank()) {
                                            Text(
                                                "• Expiration : ${ocr.expiryDate}",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                        if (ocr.issuingCountry.isNotBlank()) {
                                            Text(
                                                "• Pays émetteur : ${ocr.issuingCountry}",
                                                fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.SpaceAround,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    capturedUri = null
                                    rotationAngle = 0f
                                    isCropApplied = false
                                    extractedOcrData = null
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("doc_scanner_retake_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Reprendre")
                            }

                            IconButton(
                                onClick = { rotationAngle = (rotationAngle + 90f) % 360f },
                                modifier = Modifier.testTag("doc_scanner_rotate_button")
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.RotateRight,
                                    contentDescription = "Pivoter de 90°",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }

                            IconButton(
                                onClick = { ocrRefreshNonce++ },
                                enabled = !isScanningOcr,
                                modifier = Modifier.testTag("doc_scanner_rescan_ocr_button")
                            ) {
                                Icon(
                                    Icons.Default.DocumentScanner,
                                    contentDescription = "Relancer OCR",
                                    tint = if (isScanningOcr) {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                            }

                            IconButton(
                                onClick = { isCropApplied = !isCropApplied },
                                modifier = Modifier.testTag("doc_scanner_crop_button")
                            ) {
                                Icon(
                                    Icons.Default.Crop,
                                    contentDescription = "Recadrer la pièce",
                                    tint = if (isCropApplied) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }

                        Button(
                            onClick = {
                                if (isUploading) return@Button
                                val uri = capturedUri ?: return@Button
                                isUploading = true

                                // Auto-fill profile fields if detected by OCR
                                extractedOcrData?.let { ocr ->
                                    val sessionManager = com.example.network.ApiClient.getSessionManager()
                                    if (ocr.fullName.isNotBlank()) {
                                        sessionManager.saveProfileFullName(ocr.fullName)
                                    }
                                    if (ocr.dateOfBirth.isNotBlank()) {
                                        sessionManager.saveProfileDob(ocr.dateOfBirth)
                                    }
                                    if (ocr.docNumber.isNotBlank()) {
                                        sessionManager.saveDocNumber(ocr.docNumber)
                                        if (ocr.docType.contains("Passport", ignoreCase = true)) {
                                            sessionManager.savePassportNumber(ocr.docNumber)
                                        }
                                    }
                                    if (ocr.docType.isNotBlank()) {
                                        sessionManager.saveDocType(ocr.docType)
                                    }
                                    if (ocr.issuingCountry.isNotBlank()) {
                                        sessionManager.saveIssuingCountry(ocr.issuingCountry)
                                    }
                                    if (ocr.expiryDate.isNotBlank()) {
                                        sessionManager.saveExpiryDate(ocr.expiryDate)
                                    }
                                }

                                coroutineScope.launch {
                                    try {
                                        val processedUri = IdMuslimCameraUtils.processAndSaveDocumentImage(
                                            context = context,
                                            sourceUri = uri,
                                            userRotationDegrees = rotationAngle,
                                            applyCrop = isCropApplied
                                        ) ?: uri
                                        viewModel.uploadDocumentForVerification(processedUri, context)
                                    } catch (e: Exception) {
                                        Log.e("Preview", "Error processing photo: ${e.javaClass.simpleName}")
                                        viewModel.uploadDocumentForVerification(uri, context)
                                    } finally {
                                        isUploading = false
                                        onNavigateBack()
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("doc_scanner_submit_button"),
                            shape = RoundedCornerShape(14.dp),
                            enabled = !isUploading
                        ) {
                            if (isUploading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.Check, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Valider & Remplir les Identifiants", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (showOcrDetailsDialog && extractedOcrData != null) {
            AlertDialog(
                onDismissRequest = { showOcrDetailsDialog = false },
                title = { Text("Texte Intégral Détecté (ML Kit OCR)") },
                text = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            text = extractedOcrData?.rawText ?: "Aucun texte détecté.",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showOcrDetailsDialog = false }) {
                        Text("Fermer")
                    }
                }
            )
        }
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Scanner un document", fontWeight = FontWeight.Bold)
                            Text(
                                "Cadrage ID-1 • OCR haute précision",
                                style = MaterialTheme.typography.labelSmall,
                                color = BrandGoldBright.copy(alpha = 0.9f)
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("doc_scanner_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                        }
                    },
                    actions = {
                        if (hasPermission && hasFlashUnit) {
                            IconButton(
                                onClick = { isTorchOn = !isTorchOn },
                                modifier = Modifier.testTag("doc_scanner_flash_button")
                            ) {
                                Icon(
                                    imageVector = if (isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                    contentDescription = "Lampe torche",
                                    tint = if (isTorchOn) BrandGoldBright else Color.White
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                galleryPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier.testTag("doc_scanner_top_gallery_button")
                        ) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = "Importer depuis la galerie", tint = Color.White)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = BrandObsidian.copy(alpha = 0.72f),
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White
                    )
                )
            }
        ) { innerPadding ->
            if (hasPermission) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(BrandObsidian)
                ) {
                    IdMuslimCameraPreview(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("doc_scanner_camera_preview"),
                        isFrench = true,
                        lensFacing = CameraSelector.LENS_FACING_BACK,
                        isTorchEnabled = isTorchOn,
                        zoomRatio = zoomRatio,
                        imageCapture = imageCapture,
                        analyzer = luminanceAnalyzer,
                        onZoomRatioChanged = { zoomRatio = it },
                        onHasFlashChanged = { hasFlashUnit = it }
                    )

                    DocumentFrameOverlay(
                        showGrid = isGridEnabled,
                        modifier = Modifier.fillMaxSize()
                    )

                    IdMuslimShutterFlash(triggerCount = shutterFlashCount)

                    // Top guidance pill + smart low-light flash chip
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = innerPadding.calculateTopPadding() + 14.dp, start = 20.dp, end = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = BrandObsidian.copy(alpha = 0.80f),
                            border = BorderStroke(1.dp, BrandEmeraldGlow.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "Placez la pièce d'identité ou passeport dans le cadre",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }

                        IdMuslimLowLightChip(
                            visible = isLowLight && !isTorchOn && hasFlashUnit,
                            isFrench = true,
                            onEnableTorch = { isTorchOn = true }
                        )
                    }

                    // Bottom camera dock + shutter button
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 24.dp, start = 20.dp, end = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        IdMuslimCameraControlDock(
                            isFrench = true,
                            showTorch = hasFlashUnit,
                            isTorchOn = isTorchOn,
                            onToggleTorch = { isTorchOn = !isTorchOn },
                            torchTestTag = "doc_scanner_dock_torch_button",
                            zoomRatio = zoomRatio,
                            onToggleZoom = {
                                zoomRatio = when {
                                    zoomRatio < 1.3f -> 1.5f
                                    zoomRatio < 2.2f -> 2.5f
                                    else -> 1f
                                }
                            },
                            showGridToggle = true,
                            isGridEnabled = isGridEnabled,
                            onToggleGrid = { isGridEnabled = !isGridEnabled },
                            onPickFromGallery = {
                                galleryPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            galleryContentDescription = "Importer une pièce depuis la galerie",
                            galleryTestTag = "doc_scanner_gallery_button"
                        )

                        if (isCapturing) {
                            CircularProgressIndicator(
                                color = BrandEmeraldGlow,
                                modifier = Modifier.size(56.dp),
                                strokeWidth = 3.dp
                            )
                        } else {
                            Surface(
                                onClick = {
                                    isCapturing = true
                                    shutterFlashCount++
                                    HapticHelper.performClick(context, haptic)
                                    val photoFile = File(
                                        context.cacheDir,
                                        "doc_scan_" + SimpleDateFormat("yyyy-MM-dd-HH-mm-ss-SSS", Locale.US)
                                            .format(System.currentTimeMillis()) + ".jpg"
                                    )
                                    val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()
                                    imageCapture.takePicture(
                                        outputOptions,
                                        ContextCompat.getMainExecutor(context),
                                        object : ImageCapture.OnImageSavedCallback {
                                            override fun onError(exc: ImageCaptureException) {
                                                Log.e("CameraX", "Photo capture failed: ${exc.javaClass.simpleName}")
                                                HapticHelper.performAuthError(context, haptic)
                                                Toast.makeText(
                                                    context,
                                                    "Échec de la capture. Réessayez.",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                isCapturing = false
                                            }

                                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                                isTorchOn = false
                                                capturedUri = Uri.fromFile(photoFile)
                                                isCapturing = false
                                            }
                                        }
                                    )
                                },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.25f),
                                border = BorderStroke(3.dp, BrandEmeraldGlow),
                                modifier = Modifier
                                    .size(78.dp)
                                    .testTag("doc_scanner_shutter_button")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(7.dp)
                                        .background(Color.White, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.CameraAlt,
                                        contentDescription = "Prendre une photo",
                                        tint = BrandObsidian,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                IdMuslimCameraPermissionCard(
                    title = "Autorisation caméra requise",
                    description = "Autorisez l'accès à la caméra pour numériser votre pièce d'identité, ou importez une photo depuis la galerie.",
                    primaryLabel = "Autoriser la caméra",
                    onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    primaryTestTag = "doc_scanner_permission_button",
                    secondaryLabel = "Importer depuis la galerie",
                    onSecondaryAction = {
                        galleryPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    secondaryTestTag = "doc_scanner_permission_gallery_button"
                )
            }
        }
    }
}

@Composable
private fun DocumentFrameOverlay(
    showGrid: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val horizontalPadding = 24.dp.toPx()
        val frameWidth = (size.width - horizontalPadding * 2f).coerceAtLeast(100f)
        val frameHeight = (frameWidth / 1.586f).coerceAtMost(size.height * 0.45f)
        val left = (size.width - frameWidth) / 2f
        val top = (size.height - frameHeight) / 2f - 18.dp.toPx()
        val right = left + frameWidth
        val bottom = top + frameHeight
        val cornerPx = 18.dp.toPx()

        // Dark vignette cutout around ID-1 card frame
        val scrim = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(
                RoundRect(
                    rect = Rect(left, top, right, bottom),
                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                )
            )
        }
        drawPath(scrim, color = BrandObsidian.copy(alpha = 0.62f))

        // Optional rule-of-thirds alignment grid
        if (showGrid) {
            val gridColor = Color.White.copy(alpha = 0.22f)
            val strokeW = 1.dp.toPx()
            drawLine(gridColor, Offset(left + frameWidth / 3f, top), Offset(left + frameWidth / 3f, bottom), strokeW)
            drawLine(gridColor, Offset(left + frameWidth * 2f / 3f, top), Offset(left + frameWidth * 2f / 3f, bottom), strokeW)
            drawLine(gridColor, Offset(left, top + frameHeight / 3f), Offset(right, top + frameHeight / 3f), strokeW)
            drawLine(gridColor, Offset(left, top + frameHeight * 2f / 3f), Offset(right, top + frameHeight * 2f / 3f), strokeW)
        }

        // Hairline ID border
        drawRoundRect(
            color = BrandEmeraldGlow.copy(alpha = 0.45f),
            topLeft = Offset(left, top),
            size = Size(frameWidth, frameHeight),
            cornerRadius = CornerRadius(cornerPx, cornerPx),
            style = Stroke(width = 1.5.dp.toPx())
        )

        // Gold corner brackets
        val arm = 28.dp.toPx()
        val stroke = 4.dp.toPx()
        val accent = BrandGoldBright
        drawLine(accent, Offset(left, top + cornerPx * 0.6f), Offset(left, top + arm), stroke, StrokeCap.Round)
        drawLine(accent, Offset(left + cornerPx * 0.6f, top), Offset(left + arm, top), stroke, StrokeCap.Round)
        drawLine(accent, Offset(right - arm, top), Offset(right - cornerPx * 0.6f, top), stroke, StrokeCap.Round)
        drawLine(accent, Offset(right, top + cornerPx * 0.6f), Offset(right, top + arm), stroke, StrokeCap.Round)
        drawLine(accent, Offset(left, bottom - arm), Offset(left, bottom - cornerPx * 0.6f), stroke, StrokeCap.Round)
        drawLine(accent, Offset(left + cornerPx * 0.6f, bottom), Offset(left + arm, bottom), stroke, StrokeCap.Round)
        drawLine(accent, Offset(right - arm, bottom), Offset(right - cornerPx * 0.6f, bottom), stroke, StrokeCap.Round)
        drawLine(accent, Offset(right, bottom - arm), Offset(right, bottom - cornerPx * 0.6f), stroke, StrokeCap.Round)
    }
}
