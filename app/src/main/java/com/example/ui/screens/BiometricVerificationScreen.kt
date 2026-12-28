package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.rememberAsyncImagePainter
import com.example.ui.components.IdMuslimCameraPermissionCard
import com.example.ui.components.IdMuslimCameraPreview
import com.example.ui.components.IdMuslimShutterFlash
import com.example.ui.theme.BrandEmeraldGlow
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.BrandObsidian
import com.example.utils.HapticHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

@Composable
fun BiometricVerificationScreen(
    onDismiss: () -> Unit,
    onVerificationComplete: (selfieUri: Uri) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isFrench = remember { Locale.getDefault().language.startsWith("fr", ignoreCase = true) }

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
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_FRONT) }
    var isRingLightOn by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    var shutterFlashCount by remember { mutableIntStateOf(0) }
    var previewUri by remember { mutableStateOf<Uri?>(null) }

    BackHandler {
        if (previewUri != null) {
            previewUri = null
        } else {
            onDismiss()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasPermission = isGranted
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!hasPermission) {
        Box(modifier = Modifier.fillMaxSize()) {
            IdMuslimCameraPermissionCard(
                title = if (isFrench) "Autorisation caméra requise" else "Camera permission required",
                description = if (isFrench) {
                    "Autorisez la caméra pour effectuer la vérification faciale IDMuslim."
                } else {
                    "Allow camera access to complete the IDMuslim liveness check."
                },
                primaryLabel = if (isFrench) "Autoriser la caméra" else "Allow camera",
                onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                primaryTestTag = "biometric_permission_button",
                secondaryLabel = if (isFrench) "Fermer" else "Close",
                onSecondaryAction = onDismiss,
                secondaryTestTag = "biometric_permission_close_button"
            )
        }
        return
    }

    if (previewUri != null) {
        val uri = previewUri!!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BrandObsidian)
        ) {
            Image(
                painter = rememberAsyncImagePainter(uri),
                contentDescription = if (isFrench) "Aperçu du selfie" else "Selfie preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(BrandObsidian.copy(alpha = 0.85f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
                    .align(Alignment.TopCenter)
            ) {
                Text(
                    text = if (isFrench) "Vérifiez votre portrait" else "Review your selfie",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, BrandObsidian.copy(alpha = 0.92f))
                        )
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { previewUri = null },
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("biometric_retake_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isFrench) "Reprendre" else "Retake")
                }

                Button(
                    onClick = {
                        HapticHelper.performAuthSuccess(context, haptic)
                        onVerificationComplete(uri)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandEmeraldGlow,
                        contentColor = BrandObsidian
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("biometric_confirm_button")
                ) {
                    Icon(Icons.Default.Check, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (isFrench) "Confirmer" else "Confirm",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandObsidian)
            .then(
                if (isRingLightOn) {
                    Modifier.border(width = 18.dp, color = Color(0xFFFFF7E6).copy(alpha = 0.92f))
                } else {
                    Modifier
                }
            )
    ) {
        IdMuslimCameraPreview(
            modifier = Modifier
                .fillMaxSize()
                .testTag("biometric_camera_preview"),
            lensFacing = lensFacing,
            imageCapture = imageCapture
        )

        FaceOvalGuideOverlay(modifier = Modifier.fillMaxSize())
        IdMuslimShutterFlash(triggerCount = shutterFlashCount)

        // Header instructions + close button
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 12.dp, start = 16.dp, end = 16.dp)
                .align(Alignment.TopCenter)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = BrandObsidian.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, BrandEmeraldGlow.copy(alpha = 0.38f)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 48.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isFrench) "Vérification faciale" else "Liveness Check",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = BrandGoldBright
                    )
                    Text(
                        text = if (isFrench) {
                            "Centrez votre visage dans l'ovale"
                        } else {
                            "Center your face inside the oval"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        textAlign = TextAlign.Center
                    )
                }
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .background(BrandObsidian.copy(alpha = 0.7f), CircleShape)
                    .testTag("biometric_close_button")
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = if (isFrench) "Fermer" else "Close",
                    tint = Color.White
                )
            }
        }

        // Bottom controls: screen ring-light, shutter, lens flip
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 32.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            IconButton(
                onClick = { isRingLightOn = !isRingLightOn },
                modifier = Modifier
                    .size(52.dp)
                    .background(
                        if (isRingLightOn) BrandGoldBright.copy(alpha = 0.25f) else BrandObsidian.copy(alpha = 0.75f),
                        CircleShape
                    )
                    .testTag("biometric_ring_light_button")
            ) {
                Icon(
                    imageVector = if (isRingLightOn) Icons.Default.LightMode else Icons.Outlined.LightMode,
                    contentDescription = if (isFrench) "Éclairage écran" else "Screen ring light",
                    tint = if (isRingLightOn) BrandGoldBright else Color.White
                )
            }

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
                            "selfie_" + SimpleDateFormat("yyyy-MM-dd-HH-mm-ss-SSS", Locale.US)
                                .format(System.currentTimeMillis()) + ".jpg"
                        )
                        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()
                        imageCapture.takePicture(
                            outputOptions,
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onError(exc: ImageCaptureException) {
                                    Log.e("Camera", "Photo capture failed: ${exc.javaClass.simpleName}")
                                    HapticHelper.performAuthError(context, haptic)
                                    Toast.makeText(
                                        context,
                                        if (isFrench) "Échec de la capture. Réessayez." else "Capture failed. Please retry.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    isCapturing = false
                                }

                                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                    isRingLightOn = false
                                    previewUri = Uri.fromFile(photoFile)
                                    isCapturing = false
                                }
                            }
                        )
                    },
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.25f),
                    border = BorderStroke(3.dp, BrandEmeraldGlow),
                    modifier = Modifier
                        .size(80.dp)
                        .testTag("biometric_capture_button")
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
                            contentDescription = if (isFrench) "Prendre le selfie" else "Capture selfie",
                            tint = BrandObsidian,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
            }

            IconButton(
                onClick = {
                    lensFacing = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                        CameraSelector.LENS_FACING_BACK
                    } else {
                        CameraSelector.LENS_FACING_FRONT
                    }
                },
                modifier = Modifier
                    .size(52.dp)
                    .background(BrandObsidian.copy(alpha = 0.75f), CircleShape)
                    .testTag("biometric_flip_camera_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Cameraswitch,
                    contentDescription = if (isFrench) "Changer de caméra" else "Switch camera",
                    tint = Color.White
                )
            }
        }
    }
}

@Composable
private fun FaceOvalGuideOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val ovalWidth = (size.width * 0.68f).coerceAtMost(290.dp.toPx())
        val ovalHeight = ovalWidth * 1.32f
        val left = (size.width - ovalWidth) / 2f
        val top = (size.height - ovalHeight) / 2f - 28.dp.toPx()

        val scrim = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addOval(Rect(left, top, left + ovalWidth, top + ovalHeight))
        }
        drawPath(scrim, color = BrandObsidian.copy(alpha = 0.56f))

        drawOval(
            brush = Brush.verticalGradient(
                listOf(BrandGoldBright, BrandEmeraldGlow, BrandGoldBright)
            ),
            topLeft = Offset(left, top),
            size = Size(ovalWidth, ovalHeight),
            style = Stroke(width = 3.dp.toPx())
        )
    }
}
