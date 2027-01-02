package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.security.BiometricHelper
import com.example.security.OfflineIdentityQrCodec
import com.example.security.OfflineQrDisclosure
import com.example.security.OfflineQrValidity
import com.example.security.OfflineVerificationResult
import com.example.security.SignedOfflineIdentityQr
import com.example.ui.components.BiometricLockCard
import com.example.ui.components.DigitalIdQrCard
import com.example.ui.components.OfflineQrVerifierPanel
import com.example.ui.components.RelockOnBackground
import com.example.ui.components.UnverifiedQrLockedCard
import com.example.ui.components.findFragmentActivity
import com.example.ui.theme.BrandEmeraldDeep
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.BrandGoldMuted
import com.example.ui.viewmodels.EventViewModel
import com.example.utils.QRCodeGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ScreenEmeraldDeep = BrandEmeraldDeep
private val ScreenEmeraldMid = BrandEmeraldDeep
private val ScreenGoldSoft = BrandGoldBright
private val ScreenGoldRich = BrandGoldMuted

private enum class DigitalIdQrTab {
    MY_CARD,
    VERIFY_OFFLINE
}

/**
 * Full-screen secure QR code digital identity card screen for verified IDMuslim members,
 * backed by ECDSA P-256 hardware-signed credentials with built-in offline verification.
 */
@Composable
fun DigitalIdQrScreen(
    viewModel: EventViewModel,
    onNavigateBack: () -> Unit,
    onOpenCameraScanner: () -> Unit = {}
) {
    val context = LocalContext.current
    val language by viewModel.language.collectAsStateWithLifecycle()
    val isVerified by viewModel.isUserVerified.collectAsStateWithLifecycle()
    val isAccountSuspended by viewModel.isAccountSuspended.collectAsStateWithLifecycle()
    val verificationStatus by viewModel.verificationStatus.collectAsStateWithLifecycle()
    val membershipTier by viewModel.membershipTier.collectAsStateWithLifecycle()
    val cachedProfile by viewModel.cachedUserProfile.collectAsStateWithLifecycle()
    val profileFullName by viewModel.profileFullName.collectAsStateWithLifecycle()
    val profileDob by viewModel.profileDob.collectAsStateWithLifecycle()
    val profileResidency by viewModel.profileResidency.collectAsStateWithLifecycle()
    val profileCommunity by viewModel.profileCommunityAffiliation.collectAsStateWithLifecycle()
    val profilePhotoBase64 by viewModel.profilePhotoBase64.collectAsStateWithLifecycle()
    val profilePassport by viewModel.profilePassportNumber.collectAsStateWithLifecycle()
    val profileLicense by viewModel.profileLicenseNumber.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val screenSecurityEnabled by viewModel.screenSecurityEnabled.collectAsStateWithLifecycle()

    val firebaseUser = remember(context) {
        runCatching {
            if (com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
    }

    val resolvedMemberId = remember(cachedProfile, firebaseUser) {
        cachedProfile?.idNumber?.takeIf { it.isNotBlank() }
            ?: firebaseUser?.uid?.let { "IDM-${it.take(8).uppercase()}" }
            ?: "IDM-MEMBER"
    }
    val resolvedName = remember(profileFullName, cachedProfile, firebaseUser, language) {
        profileFullName?.takeIf { it.isNotBlank() }
            ?: cachedProfile?.fullName?.takeIf { it.isNotBlank() }
            ?: firebaseUser?.displayName?.takeIf { it.isNotBlank() }
            ?: firebaseUser?.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: if (language.equals("fr", true)) "Membre IDMuslim" else "IDMuslim Member"
    }
    val resolvedCommunity = profileCommunity?.takeIf { it.isNotBlank() }
        ?: cachedProfile?.community?.takeIf { it.isNotBlank() }
        ?: "IDMuslim Global Community"
    val resolvedDob = profileDob?.takeIf { it.isNotBlank() } ?: cachedProfile?.dob.orEmpty()
    val resolvedResidency = profileResidency?.takeIf { it.isNotBlank() } ?: cachedProfile?.residency.orEmpty()
    val resolvedExpiry = cachedProfile?.expiryDate?.takeIf { it.isNotBlank() } ?: "2029-12-31"

    DigitalIdQrContent(
        memberId = resolvedMemberId,
        fullName = resolvedName,
        verificationStatus = verificationStatus.ifBlank { if (isVerified) "VERIFIED" else "UNVERIFIED" },
        tier = membershipTier,
        isVerified = isVerified,
        isAccountSuspended = isAccountSuspended,
        community = resolvedCommunity,
        dateOfBirth = resolvedDob,
        residency = resolvedResidency,
        passport = profilePassport.orEmpty(),
        license = profileLicense.orEmpty(),
        expiryDate = resolvedExpiry,
        photoBase64 = profilePhotoBase64,
        viewModel = viewModel,
        language = language,
        isOnline = isOnline,
        defaultSecureWindow = screenSecurityEnabled,
        onNavigateBack = onNavigateBack,
        onOpenCameraScanner = onOpenCameraScanner
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DigitalIdQrContent(
    memberId: String,
    fullName: String,
    verificationStatus: String,
    tier: String,
    isVerified: Boolean,
    isAccountSuspended: Boolean,
    community: String = "IDMuslim Global Community",
    dateOfBirth: String = "",
    residency: String = "",
    passport: String = "",
    license: String = "",
    expiryDate: String = "2029-12-31",
    photoBase64: String? = null,
    viewModel: EventViewModel? = null,
    language: String = "fr",
    isOnline: Boolean = true,
    defaultSecureWindow: Boolean = true,
    requireBiometricUnlock: Boolean = true,
    onNavigateBack: () -> Unit,
    onOpenCameraScanner: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val fragmentActivity = remember(context) { context.findFragmentActivity() }
    val canAuthenticate = remember(context) { BiometricHelper.canAuthenticate(context) }
    val isFrench = language.equals("fr", ignoreCase = true)

    BackHandler(onBack = onNavigateBack)

    var selectedTab by remember { mutableStateOf(DigitalIdQrTab.MY_CARD) }
    var selectedValidity by remember(isOnline) {
        mutableStateOf(if (isOnline) OfflineQrValidity.LIVE_30S else OfflineQrValidity.OFFLINE_24H)
    }
    var disclosure by remember { mutableStateOf(OfflineQrDisclosure()) }
    var brightnessBoost by remember { mutableStateOf(false) }

    var isBiometricUnlocked by remember(requireBiometricUnlock) { mutableStateOf(!requireBiometricUnlock) }
    var isAuthenticating by remember { mutableStateOf(false) }
    var biometricError by remember { mutableStateOf<String?>(null) }
    var hasAutoPrompted by remember { mutableStateOf(false) }

    var signedQr by remember { mutableStateOf<SignedOfflineIdentityQr?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isGenerating by remember { mutableStateOf(false) }
    var generationError by remember { mutableStateOf<String?>(null) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var secondsLeft by remember { mutableLongStateOf(selectedValidity.seconds) }
    var selfVerifyResult by remember { mutableStateOf<OfflineVerificationResult?>(null) }

    var verifierInput by remember { mutableStateOf("") }
    var verificationResult by remember { mutableStateOf<OfflineVerificationResult?>(null) }
    var showPdfExportDialog by remember { mutableStateOf(false) }

    val canIssueVerifiedQr = isVerified &&
        !isAccountSuspended &&
        !OfflineIdentityQrCodec.isRevokedOrSuspended(verificationStatus)

    fun requestBiometricUnlock() {
        if (!requireBiometricUnlock) {
            isBiometricUnlocked = true
            return
        }
        if (!canAuthenticate || fragmentActivity == null) {
            isBiometricUnlocked = false
            biometricError = if (isFrench) {
                "Aucune authentification forte (biométrie ou code appareil) disponible."
            } else {
                "No strong authentication (biometric or device credential) is available."
            }
            return
        }
        isAuthenticating = true
        biometricError = null
        BiometricHelper.authenticate(
            activity = fragmentActivity,
            title = if (isFrench) "Déverrouiller la Carte QR" else "Unlock QR ID Card",
            subtitle = if (isFrench) {
                "Confirmez votre identité pour afficher votre carte QR signée."
            } else {
                "Confirm your identity to display your signed QR ID card."
            },
            onSuccess = {
                isAuthenticating = false
                biometricError = null
                isBiometricUnlocked = true
            },
            onError = { error ->
                isAuthenticating = false
                isBiometricUnlocked = false
                biometricError = error
            }
        )
    }

    RelockOnBackground(
        enabled = requireBiometricUnlock && !isAuthenticating && !showPdfExportDialog,
        onRelock = {
            isBiometricUnlocked = false
            signedQr = null
            qrBitmap = null
            brightnessBoost = false
        }
    )

    LaunchedEffect(selectedTab, canIssueVerifiedQr, isBiometricUnlocked) {
        if (requireBiometricUnlock &&
            selectedTab == DigitalIdQrTab.MY_CARD &&
            canIssueVerifiedQr &&
            !isBiometricUnlocked &&
            !hasAutoPrompted &&
            canAuthenticate &&
            fragmentActivity != null
        ) {
            hasAutoPrompted = true
            requestBiometricUnlock()
        }
    }

    // Optional FLAG_SECURE window protection while displaying live QR credentials
    DisposableEffect(activity, defaultSecureWindow) {
        val window = activity?.window
        val hadSecureFlag = if (window != null) {
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        } else false
        if (defaultSecureWindow && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (defaultSecureWindow && !hadSecureFlag && window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    // Brightness boost for effortless outdoor checkpoint scanning (restored on exit)
    DisposableEffect(activity, brightnessBoost) {
        val window = activity?.window
        val previousBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window != null && brightnessBoost) {
            val attrs = window.attributes
            attrs.screenBrightness = 1.0f
            window.attributes = attrs
        }
        onDispose {
            if (window != null && brightnessBoost) {
                val attrs = window.attributes
                attrs.screenBrightness = previousBrightness
                window.attributes = attrs
            }
        }
    }

    // Generate signed QR off the main thread only after biometric unlock
    LaunchedEffect(
        canIssueVerifiedQr,
        isBiometricUnlocked,
        memberId,
        fullName,
        verificationStatus,
        community,
        dateOfBirth,
        residency,
        disclosure,
        selectedValidity,
        refreshNonce
    ) {
        if (!canIssueVerifiedQr || !isBiometricUnlocked) {
            signedQr = null
            qrBitmap = null
            generationError = null
            return@LaunchedEffect
        }
        isGenerating = true
        generationError = null
        val result = withContext(Dispatchers.Default) {
            val issued = OfflineIdentityQrCodec.issueSignedQr(
                memberId = memberId,
                fullName = fullName,
                verificationStatus = verificationStatus,
                isVerified = isVerified,
                isAccountSuspended = isAccountSuspended,
                community = community,
                dateOfBirth = dateOfBirth,
                residency = residency,
                disclosure = disclosure,
                validity = selectedValidity
            )
            issued.map { qr ->
                val bmp = QRCodeGenerator.generateQRCode(qr.qrContent, size = 640)
                qr to bmp
            }
        }
        result
            .onSuccess { (qr, bmp) ->
                signedQr = qr
                qrBitmap = bmp
                secondsLeft = selectedValidity.seconds
                selfVerifyResult = null
            }
            .onFailure { err ->
                signedQr = null
                qrBitmap = null
                generationError = when (err.message) {
                    "ECDSA_SIGNING_UNAVAILABLE", "ECDSA_PUBLIC_KEY_UNAVAILABLE" ->
                        if (isFrench) "AndroidKeyStore indisponible pour signer le QR code."
                        else "AndroidKeyStore is unavailable to sign the QR code."
                    else ->
                        if (isFrench) "Impossible de générer le QR code sécurisé."
                        else "Unable to generate the secure QR code."
                }
            }
        isGenerating = false
    }

    // Auto-rotation countdown for short-lived 30s / 60s modes
    LaunchedEffect(signedQr, selectedValidity) {
        val current = signedQr ?: return@LaunchedEffect
        if (!selectedValidity.isRotating) return@LaunchedEffect
        while (true) {
            val remaining = (current.expiresAtSeconds - (System.currentTimeMillis() / 1000L)).coerceAtLeast(0L)
            secondsLeft = remaining
            if (remaining <= 0L) {
                refreshNonce += 1
                break
            }
            delay(1000L)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isFrench) "Carte QR Sécurisée" else "Secure QR ID Card",
                        fontWeight = FontWeight.Bold,
                        color = ScreenGoldSoft
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("digital_id_qr_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isFrench) "Retour" else "Back",
                            tint = ScreenGoldSoft
                        )
                    }
                },
                actions = {
                    if (canIssueVerifiedQr && isBiometricUnlocked && selectedTab == DigitalIdQrTab.MY_CARD) {
                        if (requireBiometricUnlock) {
                            IconButton(
                                onClick = {
                                    isBiometricUnlocked = false
                                    signedQr = null
                                    qrBitmap = null
                                    brightnessBoost = false
                                },
                                modifier = Modifier.testTag("digital_id_qr_lock_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = if (isFrench) "Verrouiller la carte" else "Lock card",
                                    tint = ScreenGoldSoft
                                )
                            }
                        }
                        IconButton(
                            onClick = { brightnessBoost = !brightnessBoost },
                            modifier = Modifier.testTag("toggle_brightness_boost_button")
                        ) {
                            Icon(
                                imageVector = if (brightnessBoost) Icons.Default.BrightnessHigh else Icons.Default.BrightnessMedium,
                                contentDescription = if (isFrench) "Luminosité maximale" else "Max brightness",
                                tint = if (brightnessBoost) ScreenGoldSoft else Color.White.copy(alpha = 0.85f)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ScreenEmeraldDeep
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            ScreenEmeraldDeep.copy(alpha = 0.08f),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Pill Tab Switcher (48dp touch targets)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        QrTabChip(
                            label = if (isFrench) "Ma Carte QR" else "My QR Card",
                            icon = Icons.Default.QrCode2,
                            selected = selectedTab == DigitalIdQrTab.MY_CARD,
                            testTag = "tab_my_qr_card",
                            onClick = { selectedTab = DigitalIdQrTab.MY_CARD },
                            modifier = Modifier.weight(1f)
                        )
                        QrTabChip(
                            label = if (isFrench) "Vérifier Hors-Ligne" else "Verify Offline",
                            icon = Icons.Default.Verified,
                            selected = selectedTab == DigitalIdQrTab.VERIFY_OFFLINE,
                            testTag = "tab_verify_offline",
                            onClick = { selectedTab = DigitalIdQrTab.VERIFY_OFFLINE },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Crossfade(
                    targetState = selectedTab,
                    animationSpec = tween(durationMillis = 220),
                    label = "qr_screen_tab_transition"
                ) { tab ->
                    when (tab) {
                        DigitalIdQrTab.MY_CARD -> {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                if (!canIssueVerifiedQr) {
                                    UnverifiedQrLockedCard(
                                        isSuspended = isAccountSuspended || OfflineIdentityQrCodec.isRevokedOrSuspended(verificationStatus),
                                        isFrench = isFrench,
                                        onOpenVerifierTab = { selectedTab = DigitalIdQrTab.VERIFY_OFFLINE }
                                    )
                                } else if (!isBiometricUnlocked) {
                                    BiometricLockCard(
                                        title = if (isFrench) "Carte QR protégée" else "Protected QR ID Card",
                                        subtitle = if (isFrench) {
                                            "Authentifiez-vous par empreinte digitale, reconnaissance faciale ou code de l'appareil pour afficher votre carte d'identité signée."
                                        } else {
                                            "Authenticate with fingerprint, face unlock, or your device passcode to display your signed identity card."
                                        },
                                        unlockButtonLabel = if (isFrench) "Déverrouiller ma Carte QR" else "Unlock QR ID Card",
                                        canAuthenticate = canAuthenticate,
                                        isAuthenticating = isAuthenticating,
                                        errorMessage = biometricError,
                                        isFrench = isFrench,
                                        onUnlockClick = { requestBiometricUnlock() },
                                        secondaryActionLabel = if (isFrench) "Ouvrir le vérificateur hors-ligne" else "Open offline verifier",
                                        onSecondaryAction = { selectedTab = DigitalIdQrTab.VERIFY_OFFLINE },
                                        cardTestTag = "digital_id_qr_biometric_lock_card",
                                        buttonTestTag = "digital_id_qr_unlock_button"
                                    )
                                } else {
                                    DigitalIdQrCard(
                                        signedQr = signedQr,
                                        qrBitmap = qrBitmap,
                                        isGenerating = isGenerating,
                                        memberId = memberId,
                                        fullName = fullName,
                                        tier = tier,
                                        secondsLeft = secondsLeft,
                                        totalSeconds = selectedValidity.seconds,
                                        isFrench = isFrench,
                                        isOnline = isOnline,
                                        onRefresh = { refreshNonce += 1 }
                                    )

                                    generationError?.let { err ->
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.errorContainer,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = err,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.padding(12.dp)
                                            )
                                        }
                                    }

                                    // Validity Selector
                                    SectionHeaderLabel(
                                        text = if (isFrench) "Validité du QR Code" else "QR Code Validity"
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OfflineQrValidity.entries.forEach { preset ->
                                            FilterChip(
                                                selected = selectedValidity == preset,
                                                onClick = { selectedValidity = preset },
                                                label = {
                                                    Text(
                                                        text = if (isFrench) preset.labelFr else preset.labelEn,
                                                        fontWeight = if (selectedValidity == preset) FontWeight.Bold else FontWeight.Medium
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = if (preset.isRotating) Icons.Default.Timer else Icons.Default.OfflinePin,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = ScreenEmeraldDeep,
                                                    selectedLabelColor = ScreenGoldSoft,
                                                    selectedLeadingIconColor = ScreenGoldSoft
                                                ),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("validity_chip_${preset.name.lowercase()}")
                                            )
                                        }
                                    }

                                    // Privacy Minimization Controls
                                    SectionHeaderLabel(
                                        text = if (isFrench) "Données incluses (minimisation vie privée)" else "Disclosed fields (privacy minimized)"
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        FilterChip(
                                            selected = disclosure.includeCommunity,
                                            onClick = {
                                                disclosure = disclosure.copy(includeCommunity = !disclosure.includeCommunity)
                                            },
                                            label = { Text(if (isFrench) "Communauté" else "Community") },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("disclosure_community_chip")
                                        )
                                        FilterChip(
                                            selected = disclosure.includeDob,
                                            onClick = {
                                                disclosure = disclosure.copy(includeDob = !disclosure.includeDob)
                                            },
                                            label = { Text(if (isFrench) "Naissance" else "Birth Date") },
                                            enabled = dateOfBirth.isNotBlank(),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("disclosure_dob_chip")
                                        )
                                        FilterChip(
                                            selected = disclosure.includeResidency,
                                            onClick = {
                                                disclosure = disclosure.copy(includeResidency = !disclosure.includeResidency)
                                            },
                                            label = { Text(if (isFrench) "Résidence" else "Residency") },
                                            enabled = residency.isNotBlank(),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("disclosure_residency_chip")
                                        )
                                    }

                                    // Action Row (single-line labels with 48dp touch targets)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { refreshNonce += 1 },
                                            shape = RoundedCornerShape(14.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                            border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("refresh_qr_button")
                                        ) {
                                            Icon(
                                                Icons.Default.Refresh,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(5.dp))
                                            Text(
                                                text = if (isFrench) "Actualiser" else "Refresh",
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                val url = signedQr?.qrContent ?: return@OutlinedButton
                                                copySensitiveText(context, url, isFrench)
                                            },
                                            enabled = signedQr != null,
                                            shape = RoundedCornerShape(14.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                            border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("copy_qr_token_button")
                                        ) {
                                            Icon(
                                                Icons.Default.ContentCopy,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(5.dp))
                                            Text(
                                                text = if (isFrench) "Copier" else "Copy",
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        Button(
                                            onClick = {
                                                val url = signedQr?.qrContent ?: return@Button
                                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_SUBJECT, "IDMuslim QR ($memberId)")
                                                    putExtra(Intent.EXTRA_TEXT, url)
                                                }
                                                context.startActivity(
                                                    Intent.createChooser(
                                                        sendIntent,
                                                        if (isFrench) "Partager la carte vérifiable" else "Share verifiable card"
                                                    )
                                                )
                                            },
                                            enabled = signedQr != null,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = ScreenEmeraldDeep,
                                                contentColor = ScreenGoldSoft
                                            ),
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("share_qr_button")
                                        ) {
                                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(5.dp))
                                            Text(
                                                text = if (isFrench) "Partager" else "Share",
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    // Export Signed Digital ID Card & Certificate as Secure PDF
                                    OutlinedButton(
                                        onClick = { showPdfExportDialog = true },
                                        enabled = signedQr != null,
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.25.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.85f)),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
                                            contentColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("export_signed_pdf_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PictureAsPdf,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (isFrench) {
                                                "Exporter Carte & Certificat en PDF (AES-256)"
                                            } else {
                                                "Export Card & Certificate as PDF (AES-256)"
                                            },
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    // Interactive Cryptographic Signature Details & Self-Check
                                    signedQr?.let { qr ->
                                        QrSignatureDetailsCard(
                                            signedQr = qr,
                                            selfVerifyResult = selfVerifyResult,
                                            isFrench = isFrench,
                                            onCopySignature = {
                                                copySensitiveText(context, qr.signatureBase64, isFrench)
                                            },
                                            onSelfVerify = {
                                                selfVerifyResult = OfflineIdentityQrCodec.verify(qr.qrContent)
                                            }
                                        )
                                    }

                                    // Security indicator footer
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = if (defaultSecureWindow) Icons.Default.PhonelinkLock else Icons.Default.Security,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = if (isFrench) {
                                                    "Signature matérielle ECDSA P-256 (protocole v3.0). Rotation dynamique automatique et vérification hors-ligne intégrée."
                                                } else {
                                                    "Hardware-backed ECDSA P-256 signature (protocol v3.0). Automatic dynamic rotation with built-in offline verification."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        DigitalIdQrTab.VERIFY_OFFLINE -> {
                            OfflineQrVerifierPanel(
                                rawTokenInput = verifierInput,
                                onRawTokenChange = { verifierInput = it },
                                verificationResult = verificationResult,
                                hasCurrentToken = signedQr != null,
                                isFrench = isFrench,
                                onVerifyInput = {
                                    verificationResult = OfflineIdentityQrCodec.verify(verifierInput)
                                },
                                onVerifyCurrentToken = {
                                    val currentUrl = signedQr?.qrContent ?: return@OfflineQrVerifierPanel
                                    verifierInput = currentUrl
                                    verificationResult = OfflineIdentityQrCodec.verify(currentUrl)
                                },
                                onClearInput = {
                                    verifierInput = ""
                                    verificationResult = null
                                },
                                onOpenCameraScanner = onOpenCameraScanner
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showPdfExportDialog) {
        com.example.ui.components.SecurePdfExportDialog(
            fullName = fullName,
            dateOfBirth = dateOfBirth,
            residency = residency,
            community = community,
            passport = passport,
            license = license,
            memberId = memberId,
            verificationStatus = verificationStatus,
            expiryDate = expiryDate,
            photoBase64 = photoBase64,
            viewModel = viewModel,
            signedQr = signedQr,
            language = language,
            isVerified = isVerified,
            isAccountSuspended = isAccountSuspended,
            disclosure = disclosure,
            onDismiss = { showPdfExportDialog = false }
        )
    }
}

@Composable
private fun QrTabChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) ScreenEmeraldDeep else Color.Transparent,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) ScreenGoldSoft else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) ScreenGoldSoft else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SectionHeaderLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun QrSignatureDetailsCard(
    signedQr: SignedOfflineIdentityQr,
    selfVerifyResult: OfflineVerificationResult?,
    isFrench: Boolean,
    onCopySignature: () -> Unit,
    onSelfVerify: () -> Unit
) {
    val timeFormatter = remember(isFrench) {
        SimpleDateFormat("HH:mm:ss", if (isFrench) Locale.FRENCH else Locale.ENGLISH)
    }
    val issuedLabel = remember(signedQr.issuedAtSeconds, timeFormatter) {
        timeFormatter.format(Date(signedQr.issuedAtSeconds * 1000L))
    }
    val expiresLabel = remember(signedQr.expiresAtSeconds, timeFormatter) {
        timeFormatter.format(Date(signedQr.expiresAtSeconds * 1000L))
    }
    val signaturePreview = remember(signedQr.signatureBase64) {
        val sig = signedQr.signatureBase64
        if (sig.length > 26) "${sig.take(14)}…${sig.takeLast(8)}" else sig
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("qr_signature_details_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (isFrench) "Signature cryptographique" else "Cryptographic signature",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = "SHA256withECDSA",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            SignatureMetaRow(
                label = if (isFrench) "Empreinte clé" else "Key fingerprint",
                value = signedQr.publicKeyFingerprint
            )
            SignatureMetaRow(
                label = if (isFrench) "Signature" else "Signature",
                value = signaturePreview
            )
            SignatureMetaRow(
                label = if (isFrench) "Nonce / Émission" else "Nonce / Issued",
                value = "#${signedQr.nonce.take(8).uppercase()} • $issuedLabel → $expiresLabel"
            )

            selfVerifyResult?.let { result ->
                val isValid = result.isCryptographicallyValid
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isValid) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("qr_self_verify_result_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isValid) Icons.Default.Verified else Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = if (isValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isFrench) result.reasonFr else result.reasonEn,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isValid) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onCopySignature,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("copy_qr_signature_button")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isFrench) "Copier sig." else "Copy sig.",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = onSelfVerify,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("self_verify_qr_button")
                ) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isFrench) "Vérifier" else "Verify",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SignatureMetaRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun copySensitiveText(context: Context, value: String, isFrench: Boolean) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText("IDMuslim Signed QR Token", value).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(
        context,
        if (isFrench) "Jeton signé copié dans le presse-papiers." else "Signed token copied to clipboard.",
        Toast.LENGTH_SHORT
    ).show()
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
