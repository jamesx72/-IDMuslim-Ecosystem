package com.example.ui.components

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GridOff
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.theme.BrandEmeraldDeep
import com.example.ui.theme.BrandEmeraldGlow
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.BrandObsidian
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Reusable, lifecycle-safe CameraX preview with tap-to-focus ring, pinch-to-zoom,
 * torch control, dynamic front/back lens switching, and optional ImageAnalysis / ImageCapture.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun IdMuslimCameraPreview(
    modifier: Modifier = Modifier,
    lensFacing: Int = CameraSelector.LENS_FACING_BACK,
    isTorchEnabled: Boolean = false,
    zoomRatio: Float = 1f,
    imageCapture: ImageCapture? = null,
    analyzer: ImageAnalysis.Analyzer? = null,
    onZoomRatioChanged: ((Float) -> Unit)? = null,
    onCameraBound: ((Camera?) -> Unit)? = null,
    onHasFlashChanged: ((Boolean) -> Unit)? = null,
    onBindError: ((Exception) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }

    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var focusTapNonce by remember { mutableStateOf(0) }
    var maxZoomRatio by remember { mutableFloatStateOf(4f) }
    var minZoomRatio by remember { mutableFloatStateOf(1f) }

    val currentZoomChanged by rememberUpdatedState(onZoomRatioChanged)
    val currentCameraBound by rememberUpdatedState(onCameraBound)
    val currentHasFlash by rememberUpdatedState(onHasFlashChanged)
    val currentBindError by rememberUpdatedState(onBindError)

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        }
    }

    // Pinch-to-zoom + tap-to-focus attached directly to PreviewView
    DisposableEffect(previewView) {
        val scaleDetector = ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val cam = cameraRef ?: return false
                    val current = cam.cameraInfo.zoomState.value?.zoomRatio ?: 1f
                    val next = (current * detector.scaleFactor).coerceIn(minZoomRatio, maxZoomRatio)
                    cam.cameraControl.setZoomRatio(next)
                    currentZoomChanged?.invoke(next)
                    return true
                }
            }
        )

        previewView.setOnTouchListener { view, event ->
            scaleDetector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP && !scaleDetector.isInProgress) {
                val cam = cameraRef
                if (cam != null) {
                    val factory = previewView.meteringPointFactory
                    val point = factory.createPoint(event.x, event.y)
                    val action = FocusMeteringAction.Builder(
                        point,
                        FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                    )
                        .setAutoCancelDuration(3, TimeUnit.SECONDS)
                        .build()
                    cam.cameraControl.startFocusAndMetering(action)
                    focusTapOffset = Offset(event.x, event.y)
                    focusTapNonce++
                }
                view.performClick()
            }
            true
        }

        onDispose {
            previewView.setOnTouchListener(null)
        }
    }

    // Bind camera whenever lifecycleOwner, lens, analyzer, or imageCapture changes
    DisposableEffect(lifecycleOwner, lensFacing, imageCapture, analyzer) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var boundProvider: ProcessCameraProvider? = null
        var isDisposed = false

        val listener = Runnable {
            if (isDisposed) return@Runnable
            try {
                val provider = providerFuture.get()
                boundProvider = provider
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val selector = CameraSelector.Builder()
                    .requireLensFacing(lensFacing)
                    .build()

                val safeSelector = if (provider.hasCamera(selector)) {
                    selector
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                val useCases = buildList {
                    add(preview)
                    if (imageCapture != null) add(imageCapture)
                    if (analyzer != null) {
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                            .build()
                            .also { it.setAnalyzer(cameraExecutor, analyzer) }
                        add(analysis)
                    }
                }

                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    lifecycleOwner,
                    safeSelector,
                    *useCases.toTypedArray()
                )
                cameraRef = camera
                val zoomState = camera.cameraInfo.zoomState.value
                minZoomRatio = zoomState?.minZoomRatio ?: 1f
                maxZoomRatio = (zoomState?.maxZoomRatio ?: 4f).coerceAtMost(6f)
                currentHasFlash?.invoke(camera.cameraInfo.hasFlashUnit())
                currentCameraBound?.invoke(camera)
            } catch (e: Exception) {
                cameraRef = null
                currentHasFlash?.invoke(false)
                currentCameraBound?.invoke(null)
                currentBindError?.invoke(e)
            }
        }
        providerFuture.addListener(listener, ContextCompat.getMainExecutor(context))

        onDispose {
            isDisposed = true
            try {
                cameraRef?.cameraControl?.enableTorch(false)
            } catch (_: Exception) {
            }
            try {
                boundProvider?.unbindAll()
            } catch (_: Exception) {
            }
            cameraRef = null
            currentCameraBound?.invoke(null)
        }
    }

    // Shut down executor only when composable fully leaves composition
    DisposableEffect(Unit) {
        onDispose {
            cameraExecutor.shutdown()
        }
    }

    // Apply torch state safely
    LaunchedEffect(cameraRef, isTorchEnabled, lensFacing) {
        val cam = cameraRef ?: return@LaunchedEffect
        try {
            if (cam.cameraInfo.hasFlashUnit()) {
                cam.cameraControl.enableTorch(isTorchEnabled && lensFacing == CameraSelector.LENS_FACING_BACK)
            }
        } catch (_: Exception) {
        }
    }

    // Apply requested zoom ratio smoothly when changed externally (e.g., 1x / 2x toggle chip)
    LaunchedEffect(cameraRef, zoomRatio) {
        val cam = cameraRef ?: return@LaunchedEffect
        try {
            val clamped = zoomRatio.coerceIn(minZoomRatio, maxZoomRatio)
            cam.cameraControl.setZoomRatio(clamped)
        } catch (_: Exception) {
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        // Animated tap-to-focus champagne gold ring
        val tapPos = focusTapOffset
        if (tapPos != null) {
            FocusReticleRing(
                position = tapPos,
                nonce = focusTapNonce,
                onFinished = { focusTapOffset = null }
            )
        }
    }
}

@Composable
private fun FocusReticleRing(
    position: Offset,
    nonce: Int,
    onFinished: () -> Unit
) {
    val scale = remember(nonce) { Animatable(1.45f) }
    val alpha = remember(nonce) { Animatable(1f) }
    val ringSizePx = with(LocalDensity.current) { 72.dp.toPx() }

    LaunchedEffect(nonce) {
        scale.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        delay(650)
        alpha.animateTo(0f, tween(280))
        onFinished()
    }

    Canvas(
        modifier = Modifier
            .size(72.dp)
            .offset {
                IntOffset(
                    x = (position.x - ringSizePx / 2f).roundToInt(),
                    y = (position.y - ringSizePx / 2f).roundToInt()
                )
            }
    ) {
        val radius = (size.minDimension / 2f) * scale.value
        val color = BrandGoldBright.copy(alpha = alpha.value)
        drawCircle(
            color = color,
            radius = radius,
            style = Stroke(width = 2.dp.toPx())
        )
        drawCircle(
            color = BrandEmeraldGlow.copy(alpha = alpha.value * 0.8f),
            radius = 3.dp.toPx()
        )
    }
}

/**
 * Full-bleed vignette reticle with emerald/gold corner brackets and sweeping scan laser.
 */
@Composable
fun IdMuslimQrReticleOverlay(
    modifier: Modifier = Modifier,
    frameSize: Dp = 264.dp,
    cornerRadius: Dp = 24.dp,
    isPaused: Boolean = false,
    isLocked: Boolean = false
) {
    val transition = rememberInfiniteTransition(label = "idmuslim_scan_line")
    val lineProgress by transition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1950, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scan_line_progress"
    )

    val cornerColor = when {
        isLocked -> MaterialTheme.colorScheme.error
        isPaused -> BrandGoldBright
        else -> BrandEmeraldGlow
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val boxPx = frameSize.toPx().coerceAtMost(size.minDimension * 0.82f)
        val radiusPx = cornerRadius.toPx()
        val left = (size.width - boxPx) / 2f
        val top = (size.height - boxPx) / 2f
        val right = left + boxPx
        val bottom = top + boxPx

        // Dark obsidian vignette with rounded cutout
        val scrimPath = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(
                RoundRect(
                    rect = Rect(left, top, right, bottom),
                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                )
            )
        }
        drawPath(path = scrimPath, color = BrandObsidian.copy(alpha = 0.58f))

        // Subtle inner hairline frame
        drawRoundRect(
            color = cornerColor.copy(alpha = 0.28f),
            topLeft = Offset(left, top),
            size = Size(boxPx, boxPx),
            cornerRadius = CornerRadius(radiusPx, radiusPx),
            style = Stroke(width = 1.2.dp.toPx())
        )

        // Sculpted corner brackets
        val stroke = 4.5.dp.toPx()
        val arm = 34.dp.toPx()
        // Top-left
        drawLine(cornerColor, Offset(left, top + radiusPx * 0.55f), Offset(left, top + arm), stroke, StrokeCap.Round)
        drawLine(cornerColor, Offset(left + radiusPx * 0.55f, top), Offset(left + arm, top), stroke, StrokeCap.Round)
        // Top-right
        drawLine(cornerColor, Offset(right - arm, top), Offset(right - radiusPx * 0.55f, top), stroke, StrokeCap.Round)
        drawLine(cornerColor, Offset(right, top + radiusPx * 0.55f), Offset(right, top + arm), stroke, StrokeCap.Round)
        // Bottom-left
        drawLine(cornerColor, Offset(left, bottom - arm), Offset(left, bottom - radiusPx * 0.55f), stroke, StrokeCap.Round)
        drawLine(cornerColor, Offset(left + radiusPx * 0.55f, bottom), Offset(left + arm, bottom), stroke, StrokeCap.Round)
        // Bottom-right
        drawLine(cornerColor, Offset(right - arm, bottom), Offset(right - radiusPx * 0.55f, bottom), stroke, StrokeCap.Round)
        drawLine(cornerColor, Offset(right, bottom - arm), Offset(right, bottom - radiusPx * 0.55f), stroke, StrokeCap.Round)

        // Sweeping emerald-gold laser line when actively scanning
        if (!isPaused && !isLocked) {
            val y = top + boxPx * lineProgress
            val inset = 14.dp.toPx()
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        BrandEmeraldGlow.copy(alpha = 0.22f),
                        Color.Transparent
                    ),
                    startY = y - 20.dp.toPx(),
                    endY = y + 20.dp.toPx()
                ),
                topLeft = Offset(left + inset, y - 20.dp.toPx()),
                size = Size(boxPx - inset * 2f, 40.dp.toPx())
            )
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        BrandEmeraldGlow,
                        BrandGoldBright,
                        BrandEmeraldGlow,
                        Color.Transparent
                    ),
                    startX = left + inset,
                    endX = right - inset
                ),
                start = Offset(left + inset, y),
                end = Offset(right - inset, y),
                strokeWidth = 2.8.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Smart low-light chip prompting the user to activate the flashlight when ambient luminance drops.
 */
@Composable
fun IdMuslimLowLightChip(
    visible: Boolean,
    isFrench: Boolean,
    onEnableTorch: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.9f),
        exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.92f),
        modifier = modifier
    ) {
        Surface(
            onClick = onEnableTorch,
            shape = RoundedCornerShape(24.dp),
            color = BrandObsidian.copy(alpha = 0.88f),
            border = BorderStroke(1.dp, BrandGold.copy(alpha = 0.75f)),
            modifier = Modifier.testTag("camera_low_light_chip")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.WbSunny,
                    contentDescription = null,
                    tint = BrandGoldBright,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isFrench) "Faible luminosité • Activer le flash" else "Low light • Turn on flash",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = BrandGoldBright
                )
            }
        }
    }
}

/**
 * Frosted obsidian-emerald control dock with >=48dp touch targets for torch, zoom, gallery, grid, and lens flip.
 */
@Composable
fun IdMuslimCameraControlDock(
    modifier: Modifier = Modifier,
    isFrench: Boolean = true,
    showTorch: Boolean = true,
    isTorchOn: Boolean = false,
    onToggleTorch: (() -> Unit)? = null,
    torchTestTag: String = "camera_torch_button",
    zoomRatio: Float = 1f,
    onToggleZoom: (() -> Unit)? = null,
    onPickFromGallery: (() -> Unit)? = null,
    galleryContentDescription: String = if (isFrench) "Importer depuis la galerie" else "Import from gallery",
    galleryTestTag: String = "camera_gallery_button",
    showGridToggle: Boolean = false,
    isGridEnabled: Boolean = false,
    onToggleGrid: (() -> Unit)? = null,
    onFlipCamera: (() -> Unit)? = null
) {
    val isZoomed = zoomRatio >= 1.5f
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(30.dp),
        color = BrandObsidian.copy(alpha = 0.80f),
        border = BorderStroke(1.dp, BrandEmeraldGlow.copy(alpha = 0.30f)),
        tonalElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (showTorch && onToggleTorch != null) {
                IconButton(
                    onClick = onToggleTorch,
                    modifier = Modifier.testTag(torchTestTag)
                ) {
                    Icon(
                        imageVector = if (isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = if (isFrench) "Lampe torche" else "Flashlight",
                        tint = if (isTorchOn) BrandGoldBright else Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (onToggleZoom != null) {
                Surface(
                    onClick = onToggleZoom,
                    shape = CircleShape,
                    color = if (isZoomed) BrandGold.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f),
                    border = BorderStroke(
                        1.dp,
                        if (isZoomed) BrandGoldBright else Color.White.copy(alpha = 0.18f)
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("camera_zoom_toggle")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isZoomed) String.format(java.util.Locale.US, "%.1f×", zoomRatio) else "1×",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isZoomed) BrandGoldBright else Color.White
                        )
                    }
                }
            }

            if (showGridToggle && onToggleGrid != null) {
                IconButton(
                    onClick = onToggleGrid,
                    modifier = Modifier.testTag("camera_grid_toggle")
                ) {
                    Icon(
                        imageVector = if (isGridEnabled) Icons.Default.GridOn else Icons.Default.GridOff,
                        contentDescription = if (isFrench) "Grille de cadrage" else "Framing grid",
                        tint = if (isGridEnabled) BrandEmeraldGlow else Color.White.copy(alpha = 0.82f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (onPickFromGallery != null) {
                IconButton(
                    onClick = onPickFromGallery,
                    modifier = Modifier.testTag(galleryTestTag)
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = galleryContentDescription,
                        tint = BrandEmeraldGlow,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (onFlipCamera != null) {
                IconButton(
                    onClick = onFlipCamera,
                    modifier = Modifier.testTag("camera_flip_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = if (isFrench) "Changer de caméra" else "Switch camera",
                        tint = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

/**
 * Brief white shutter flash animation displayed on still photo capture.
 */
@Composable
fun IdMuslimShutterFlash(triggerCount: Int, modifier: Modifier = Modifier) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(triggerCount) {
        if (triggerCount > 0) {
            alpha.snapTo(0.85f)
            alpha.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
        }
    }
    if (alpha.value > 0.01f) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.White.copy(alpha = alpha.value))
        )
    }
}

/**
 * Theme-aligned camera permission card for Obsidian-Emerald dark & Ivory light themes.
 */
@Composable
fun IdMuslimCameraPermissionCard(
    title: String,
    description: String,
    primaryLabel: String,
    onRequestPermission: () -> Unit,
    primaryTestTag: String = "camera_permission_request_button",
    secondaryLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    secondaryTestTag: String = "camera_permission_secondary_button"
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    BrandEmeraldGlow.copy(alpha = 0.25f),
                                    BrandEmeraldDeep.copy(alpha = 0.35f)
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(22.dp))
                Button(
                    onClick = onRequestPermission,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag(primaryTestTag)
                ) {
                    Text(primaryLabel, fontWeight = FontWeight.Bold)
                }
                if (secondaryLabel != null && onSecondaryAction != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onSecondaryAction,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag(secondaryTestTag)
                    ) {
                        Text(secondaryLabel)
                    }
                }
            }
        }
    }
}
