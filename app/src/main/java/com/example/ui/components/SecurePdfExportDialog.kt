package com.example.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.security.OfflineIdentityQrCodec
import com.example.security.OfflineQrDisclosure
import com.example.security.OfflineQrValidity
import com.example.security.SignedOfflineIdentityQr
import com.example.ui.theme.BrandEmeraldDeep
import com.example.ui.theme.BrandEmeraldMidnight
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.onBackgroundDark
import com.example.ui.viewmodels.EventViewModel
import com.example.utils.PdfGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SecurePdfExportDialog(
    fullName: String,
    dateOfBirth: String,
    residency: String,
    community: String,
    passport: String,
    license: String,
    memberId: String,
    verificationStatus: String = "VERIFIED",
    expiryDate: String = "2029-12-31",
    photoBase64: String? = null,
    viewModel: EventViewModel? = null,
    signedQr: SignedOfflineIdentityQr? = null,
    language: String? = null,
    isVerified: Boolean? = null,
    isAccountSuspended: Boolean = false,
    disclosure: OfflineQrDisclosure = OfflineQrDisclosure(),
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val vmLanguage = viewModel?.language?.collectAsStateWithLifecycle()?.value
    val vmVerified = viewModel?.isUserVerified?.collectAsStateWithLifecycle()?.value
    val vmSuspended = viewModel?.isAccountSuspended?.collectAsStateWithLifecycle()?.value

    val effectiveLanguage = language ?: vmLanguage ?: "fr"
    val isFrench = effectiveLanguage.equals("fr", ignoreCase = true)
    val effectiveVerified = isVerified ?: vmVerified ?: verificationStatus.equals("VERIFIED", ignoreCase = true)
    val effectiveSuspended = isAccountSuspended || (vmSuspended == true) ||
        OfflineIdentityQrCodec.isRevokedOrSuspended(verificationStatus)

    val canEmbedSignedQr = effectiveVerified && !effectiveSuspended

    var isPasswordProtected by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf(generateStrongPdfPassword()) }
    var isPasswordVisible by remember { mutableStateOf(true) }
    var selectedLayoutMode by remember { mutableStateOf(PdfGenerator.PrintLayoutMode.CARD_AND_CERTIFICATE) }
    var selectedColorScheme by remember { mutableStateOf(PdfGenerator.PdfColorScheme.EMERALD_GOLD) }
    var includePhoto by remember { mutableStateOf(true) }
    var includeQrCode by remember { mutableStateOf(true) }
    var includeBarcode by remember { mutableStateOf(true) }
    var signLocally by remember { mutableStateOf(canEmbedSignedQr) }
    var customNote by remember { mutableStateOf("") }

    var isGenerating by remember { mutableStateOf(false) }
    var generatedResult by remember { mutableStateOf<PdfGenerator.GeneratedPdfResult?>(null) }
    var generationError by remember { mutableStateOf<String?>(null) }
    var savedToDevice by remember { mutableStateOf(false) }

    val saveAsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val file = generatedResult?.file ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                PdfGenerator.savePdfToUri(context, file, uri)
            }
            res.onSuccess {
                savedToDevice = true
                Toast.makeText(
                    context,
                    if (isFrench) "PDF enregistré avec succès." else "PDF saved successfully.",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    if (isFrench) "Erreur d'enregistrement : ${err.localizedMessage}"
                    else "Save failed: ${err.localizedMessage}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isGenerating) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.92f)
                .padding(vertical = 12.dp)
                .testTag("secure_pdf_export_dialog"),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                1.25.dp,
                Brush.linearGradient(listOf(BrandGoldBright.copy(alpha = 0.7f), MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)))
            ),
            shadowElevation = 10.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Luxury Emerald & Gold Dialog Header
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.linearGradient(listOf(BrandEmeraldDeep, BrandEmeraldMidnight)))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = BrandGold.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, BrandGold.copy(alpha = 0.6f)),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.PictureAsPdf,
                                        contentDescription = null,
                                        tint = BrandGoldBright,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = if (isFrench) "Export PDF Sécurisé" else "Secure PDF Export",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = onBackgroundDark
                                )
                                Text(
                                    text = if (isFrench) {
                                        "Carte signée & Certificat officiel (AES-256)"
                                    } else {
                                        "Signed ID Card & Official Certificate (AES-256)"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = BrandGoldBright.copy(alpha = 0.9f)
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            enabled = !isGenerating,
                            modifier = Modifier.testTag("pdf_dialog_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = if (isFrench) "Fermer" else "Close",
                                tint = onBackgroundDark
                            )
                        }
                    }
                }

                // Scrollable body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    generatedResult?.let { res ->
                        val file = res.file
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pdf_export_success_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    text = if (isFrench) "PDF Généré avec Succès" else "PDF Generated Successfully",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = buildString {
                                        append("${(file.length() / 1024) + 1} KB • ")
                                        append(if (isFrench) "${res.pageCount} page(s)" else "${res.pageCount} page(s)")
                                        if (res.isSignedQrEmbedded) append(" • ECDSA P-256")
                                        if (savedToDevice) append(if (isFrench) " • Enregistré" else " • Saved")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                                Text(
                                    text = "SHA-256: ${res.docHashSha256.take(24)}…",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                )

                                if (isPasswordProtected && password.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = if (isFrench) "Mot de passe PDF (AES-256)" else "PDF Password (AES-256)",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.secondary,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = password,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                            IconButton(
                                                onClick = { copySensitivePassword(context, password, isFrench) },
                                                modifier = Modifier.testTag("pdf_copy_password_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ContentCopy,
                                                    contentDescription = if (isFrench) "Copier le mot de passe" else "Copy password",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }

                                // Export Actions: Save (SAF) / Print / Share
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { saveAsLauncher.launch(file.name) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("pdf_save_as_button"),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isFrench) "Enregistrer" else "Save",
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { PdfGenerator.printPdf(context, file, pageCount = res.pageCount) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("pdf_print_button"),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Default.Print, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isFrench) "Imprimer" else "Print",
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { PdfGenerator.sharePdf(context, file, isPasswordProtected) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("pdf_share_button"),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.75f)),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isFrench) "Partager" else "Share",
                                            color = MaterialTheme.colorScheme.secondary,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    generationError?.let { err ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    // 1. Document Layout Selection
                    Text(
                        text = if (isFrench) "1. Format du Document" else "1. Document Format",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    FormatOptionCard(
                        title = if (isFrench) "Pack Complet : Carte + Certificat (2 pages)" else "Complete Bundle: Card + Certificate (2 pages)",
                        subtitle = if (isFrench) {
                            "Page 1 : Carte Recto/Verso découpable • Page 2 : Attestation A4 signée ECDSA"
                        } else {
                            "Page 1: Foldable Recto/Verso ID Card • Page 2: ECDSA-signed A4 Certificate"
                        },
                        icon = Icons.Default.AutoAwesome,
                        isSelected = selectedLayoutMode == PdfGenerator.PrintLayoutMode.CARD_AND_CERTIFICATE,
                        testTag = "pdf_format_bundle_option",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { selectedLayoutMode = PdfGenerator.PrintLayoutMode.CARD_AND_CERTIFICATE }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FormatOptionCard(
                            title = if (isFrench) "Carte Découpable" else "Wallet Card",
                            subtitle = if (isFrench) "Recto/Verso 85×54 mm" else "Recto/Verso 85×54 mm",
                            icon = Icons.Default.CreditCard,
                            isSelected = selectedLayoutMode == PdfGenerator.PrintLayoutMode.CARD_CUTOUT_WALLET,
                            testTag = "pdf_format_card_option",
                            modifier = Modifier.weight(1f),
                            onClick = { selectedLayoutMode = PdfGenerator.PrintLayoutMode.CARD_CUTOUT_WALLET }
                        )
                        FormatOptionCard(
                            title = if (isFrench) "Certificat A4" else "A4 Certificate",
                            subtitle = if (isFrench) "Attestation officielle" else "Official attestation",
                            icon = Icons.Default.Description,
                            isSelected = selectedLayoutMode == PdfGenerator.PrintLayoutMode.OFFICIAL_CERTIFICATE,
                            testTag = "pdf_format_certificate_option",
                            modifier = Modifier.weight(1f),
                            onClick = { selectedLayoutMode = PdfGenerator.PrintLayoutMode.OFFICIAL_CERTIFICATE }
                        )
                    }

                    // 2. Security & AES-256 Encryption
                    Text(
                        text = if (isFrench) "2. Chiffrement & Sécurité" else "2. Encryption & Security",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isPasswordProtected) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isPasswordProtected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = if (isPasswordProtected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = if (isFrench) "Protéger par mot de passe" else "Password protect PDF",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (isFrench) "Chiffrement PDF AES-256 (fail-closed)" else "AES-256 PDF encryption (fail-closed)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = isPasswordProtected,
                                    onCheckedChange = { isPasswordProtected = it },
                                    modifier = Modifier.testTag("pdf_password_toggle")
                                )
                            }

                            AnimatedVisibility(visible = isPasswordProtected) {
                                Column(
                                    modifier = Modifier.padding(top = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = password,
                                        onValueChange = { password = it },
                                        label = {
                                            Text(if (isFrench) "Mot de passe du PDF" else "PDF password")
                                        },
                                        singleLine = true,
                                        visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                        trailingIcon = {
                                            IconButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                                                Icon(
                                                    imageVector = if (isPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                    contentDescription = if (isFrench) "Afficher ou masquer" else "Show or hide"
                                                )
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("pdf_password_input"),
                                        shape = RoundedCornerShape(12.dp)
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TextButton(
                                            onClick = { password = generateStrongPdfPassword() },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(if (isFrench) "Régénérer" else "Regenerate")
                                        }

                                        val strong = password.length >= 10
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (strong) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.secondaryContainer
                                            }
                                        ) {
                                            Text(
                                                text = if (strong) {
                                                    if (isFrench) "Sécurité Forte" else "Strong"
                                                } else {
                                                    if (isFrench) "Sécurité Moyenne" else "Medium"
                                                },
                                                color = if (strong) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSecondaryContainer
                                                },
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. Visual Style & Elements
                    Text(
                        text = if (isFrench) "3. Thème & Contenu" else "3. Theme & Content",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemePill(
                            title = if (isFrench) "Émeraude" else "Emerald",
                            swatchColor = BrandEmeraldDeep,
                            isSelected = selectedColorScheme == PdfGenerator.PdfColorScheme.EMERALD_GOLD,
                            modifier = Modifier.weight(1f),
                            onClick = { selectedColorScheme = PdfGenerator.PdfColorScheme.EMERALD_GOLD }
                        )
                        ThemePill(
                            title = if (isFrench) "Bleu Nuit" else "Navy",
                            swatchColor = Color(0xFF1E293B),
                            isSelected = selectedColorScheme == PdfGenerator.PdfColorScheme.NAVY_PLATINUM,
                            modifier = Modifier.weight(1f),
                            onClick = { selectedColorScheme = PdfGenerator.PdfColorScheme.NAVY_PLATINUM }
                        )
                        ThemePill(
                            title = if (isFrench) "Noir & Blanc" else "Mono",
                            swatchColor = Color(0xFF333333),
                            isSelected = selectedColorScheme == PdfGenerator.PdfColorScheme.MONOCHROME_PRINT,
                            modifier = Modifier.weight(1f),
                            onClick = { selectedColorScheme = PdfGenerator.PdfColorScheme.MONOCHROME_PRINT }
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            OptionToggleRow(
                                label = if (isFrench) "Inclure photo de profil" else "Include profile photo",
                                checked = includePhoto,
                                onCheckedChange = { includePhoto = it }
                            )
                            OptionToggleRow(
                                label = if (isFrench) "Inclure QR Code signé (ECDSA P-256, 24 h)" else "Include signed QR code (ECDSA P-256, 24h)",
                                checked = includeQrCode,
                                onCheckedChange = { includeQrCode = it }
                            )
                            OptionToggleRow(
                                label = if (isFrench) "Inclure code-barres membre" else "Include member barcode",
                                checked = includeBarcode,
                                onCheckedChange = { includeBarcode = it }
                            )
                            OptionToggleRow(
                                label = if (isFrench) "Apposer signature cryptographique locale" else "Embed local cryptographic signature",
                                sublabel = if (canEmbedSignedQr) {
                                    if (isFrench) "Un jeton hors-ligne 24 h est signé via AndroidKeyStore." else "A 24h offline token is signed via AndroidKeyStore."
                                } else {
                                    if (isFrench) "Profil non vérifié ou suspendu : export informatif uniquement." else "Unverified or suspended profile: informational export only."
                                },
                                checked = signLocally && canEmbedSignedQr,
                                enabled = canEmbedSignedQr,
                                onCheckedChange = { signLocally = it }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = customNote,
                        onValueChange = { if (it.length <= 90) customNote = it },
                        label = {
                            Text(if (isFrench) "Note d'archivage (optionnel)" else "Archive note (optional)")
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pdf_custom_note_input"),
                        shape = RoundedCornerShape(12.dp)
                    )

                    // Metadata summary box
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Verified,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isFrench) "Aperçu de l'export" else "Export summary",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "• ${if (isFrench) "Titulaire" else "Holder"}: $fullName ($memberId)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "• ${if (isFrench) "Statut" else "Status"}: $verificationStatus • ${if (isFrench) "Exp." else "Exp."}: $expiryDate",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (canEmbedSignedQr && signLocally) {
                                    if (isFrench) "• Preuve : QR signé ECDSA P-256 (protocole v3.0, valide 24 h)"
                                    else "• Proof: ECDSA P-256 signed QR (protocol v3.0, valid 24h)"
                                } else {
                                    if (isFrench) "• Preuve : export informatif sans jeton ECDSA"
                                    else "• Proof: informational export without ECDSA token"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Footer action buttons
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isGenerating,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(if (isFrench) "Fermer" else "Close")
                    }

                    Button(
                        onClick = {
                            if (isPasswordProtected && password.isBlank()) {
                                Toast.makeText(
                                    context,
                                    if (isFrench) "Saisissez un mot de passe ou désactivez la protection."
                                    else "Enter a password or disable protection.",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@Button
                            }
                            isGenerating = true
                            generationError = null
                            savedToDevice = false

                            scope.launch {
                                val resolvedError: String?
                                val result = withContext(Dispatchers.IO) {
                                    // Prefer a 24h offline ECDSA-signed QR so printed PDFs stay verifiable after export
                                    val exportSignedQr: SignedOfflineIdentityQr? = if (signLocally && canEmbedSignedQr) {
                                        if (signedQr != null && !signedQr.validity.isRotating) {
                                            signedQr
                                        } else {
                                            OfflineIdentityQrCodec.issueSignedQr(
                                                memberId = memberId,
                                                fullName = fullName,
                                                verificationStatus = verificationStatus,
                                                isVerified = effectiveVerified,
                                                isAccountSuspended = effectiveSuspended,
                                                community = community,
                                                dateOfBirth = dateOfBirth,
                                                residency = residency,
                                                disclosure = disclosure,
                                                validity = OfflineQrValidity.OFFLINE_24H
                                            ).getOrNull() ?: signedQr
                                        }
                                    } else {
                                        null
                                    }

                                    val localSig = exportSignedQr?.signatureBase64 ?: if (signLocally && canEmbedSignedQr) {
                                        val payloadToSign = "$memberId|$fullName|$verificationStatus|${System.currentTimeMillis()}"
                                        com.example.utils.CryptoSigner.signPayload(payloadToSign)
                                    } else {
                                        null
                                    }

                                    var errMsg: String? = null
                                    val pdfOptions = PdfGenerator.PdfGenerationOptions(
                                        password = if (isPasswordProtected) password else "",
                                        isPasswordProtected = isPasswordProtected,
                                        layoutMode = selectedLayoutMode,
                                        colorScheme = selectedColorScheme,
                                        includeQrCode = includeQrCode,
                                        includeBarcode = includeBarcode,
                                        includePhoto = includePhoto,
                                        customNote = customNote.trim(),
                                        digitalSignature = localSig,
                                        signedQr = exportSignedQr,
                                        language = effectiveLanguage,
                                        isVerified = canEmbedSignedQr
                                    )

                                    val gen = PdfGenerator.generateSecurePdfDetailed(
                                        context = context,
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
                                        options = pdfOptions,
                                        onError = { errMsg = it }
                                    )
                                    gen to errMsg
                                }

                                isGenerating = false
                                resolvedError = result.second
                                val gen = result.first
                                if (gen != null) {
                                    generatedResult = gen
                                    viewModel?.logActivity(
                                        if (isFrench) "Export PDF Sécurisé" else "Secure PDF Export",
                                        "${gen.file.name} (${gen.pageCount}p)"
                                    )
                                    Toast.makeText(
                                        context,
                                        if (isFrench) "PDF prêt ! Utilisez Enregistrer, Imprimer ou Partager."
                                        else "PDF ready! Use Save, Print, or Share.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    generationError = resolvedError ?: if (isFrench) "Échec de génération du PDF." else "Failed to generate PDF."
                                }
                            }
                        },
                        enabled = !isGenerating,
                        modifier = Modifier
                            .weight(1.8f)
                            .heightIn(min = 48.dp)
                            .testTag("pdf_generate_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isGenerating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isFrench) "Génération..." else "Generating...")
                        } else {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isFrench) "Générer le PDF" else "Generate PDF",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun generateStrongPdfPassword(): String {
    val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val part1 = (1000..9999).random()
    val part2 = (1..4).map { chars.random() }.joinToString("")
    return "IDM-$part1-$part2"
}

private fun copySensitivePassword(context: Context, password: String, isFrench: Boolean) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText("IDMuslim PDF Password", password)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    clipboard.setPrimaryClip(clip)
    Toast.makeText(
        context,
        if (isFrench) "Mot de passe copié !" else "Password copied!",
        Toast.LENGTH_SHORT
    ).show()
}

@Composable
private fun OptionToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    sublabel: String? = null,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!sublabel.isNullOrBlank()) {
                Text(
                    text = sublabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun FormatOptionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isSelected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .testTag(testTag)
            .clickable { onClick() }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
private fun ThemePill(
    title: String,
    swatchColor: Color,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(swatchColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
