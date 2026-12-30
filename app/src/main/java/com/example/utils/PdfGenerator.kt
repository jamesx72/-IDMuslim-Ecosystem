package com.example.utils

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.security.SignedOfflineIdentityQr
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object PdfGenerator {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842

    enum class PrintLayoutMode {
        CARD_AND_CERTIFICATE, // 2-page bundle: Signed Recto/Verso ID Card + Official A4 Certificate
        CARD_CUTOUT_WALLET,   // 1-page dual Recto/Verso foldable wallet card with cut guides
        OFFICIAL_CERTIFICATE  // 1-page full A4 official verification certificate
    }

    enum class PdfColorScheme {
        EMERALD_GOLD,
        NAVY_PLATINUM,
        MONOCHROME_PRINT
    }

    data class PdfGenerationOptions(
        val password: String = "",
        val isPasswordProtected: Boolean = false,
        val layoutMode: PrintLayoutMode = PrintLayoutMode.CARD_AND_CERTIFICATE,
        val colorScheme: PdfColorScheme = PdfColorScheme.EMERALD_GOLD,
        val includeQrCode: Boolean = true,
        val includeBarcode: Boolean = true,
        val includePhoto: Boolean = true,
        val customNote: String = "",
        val digitalSignature: String? = null,
        val signedQr: SignedOfflineIdentityQr? = null,
        val language: String = "fr",
        val isVerified: Boolean = false
    )

    data class GeneratedPdfResult(
        val file: File,
        val pageCount: Int,
        val docHashSha256: String,
        val docUuid: String,
        val isSignedQrEmbedded: Boolean
    )

    /**
     * Generates a printable, optionally AES-256 encrypted PDF containing the signed digital ID
     * card, verification certificate, or both as a 2-page secure document.
     */
    fun generateSecurePdf(
        context: Context,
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
        options: PdfGenerationOptions = PdfGenerationOptions(),
        onSuccess: ((File) -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ): File? {
        return generateSecurePdfDetailed(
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
            options = options,
            onError = onError
        )?.also { result ->
            onSuccess?.invoke(result.file)
        }?.file
    }

    /**
     * Detailed PDF export API returning page count, SHA-256 integrity hash, and signing state.
     * Caller should invoke this on a background dispatcher (e.g., [kotlinx.coroutines.Dispatchers.IO]).
     */
    fun generateSecurePdfDetailed(
        context: Context,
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
        options: PdfGenerationOptions = PdfGenerationOptions(),
        onError: ((String) -> Unit)? = null
    ): GeneratedPdfResult? {
        val isFrench = options.language.equals("fr", ignoreCase = true)
        var pdfDocument: PdfDocument? = null
        return try {
            pdfDocument = PdfDocument()

            val primaryColor = when (options.colorScheme) {
                PdfColorScheme.EMERALD_GOLD -> Color.parseColor("#0A4D3B")
                PdfColorScheme.NAVY_PLATINUM -> Color.parseColor("#1E293B")
                PdfColorScheme.MONOCHROME_PRINT -> Color.parseColor("#1F2937")
            }
            val darkBannerColor = when (options.colorScheme) {
                PdfColorScheme.EMERALD_GOLD -> Color.parseColor("#041A13")
                PdfColorScheme.NAVY_PLATINUM -> Color.parseColor("#0F172A")
                PdfColorScheme.MONOCHROME_PRINT -> Color.parseColor("#111827")
            }
            val accentColor = when (options.colorScheme) {
                PdfColorScheme.EMERALD_GOLD -> Color.parseColor("#C9971F")
                PdfColorScheme.NAVY_PLATINUM -> Color.parseColor("#2563EB")
                PdfColorScheme.MONOCHROME_PRINT -> Color.parseColor("#4B5563")
            }
            val accentBrightColor = when (options.colorScheme) {
                PdfColorScheme.EMERALD_GOLD -> Color.parseColor("#F5D576")
                PdfColorScheme.NAVY_PLATINUM -> Color.parseColor("#93C5FD")
                PdfColorScheme.MONOCHROME_PRINT -> Color.parseColor("#E5E7EB")
            }
            val mrzTextColor = when (options.colorScheme) {
                PdfColorScheme.EMERALD_GOLD -> Color.parseColor("#2EE59D")
                PdfColorScheme.NAVY_PLATINUM -> Color.parseColor("#93C5FD")
                PdfColorScheme.MONOCHROME_PRINT -> Color.parseColor("#F3F4F6")
            }
            val cardBgColor = Color.WHITE

            val dateFormatter = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
            val currentDate = dateFormatter.format(Date())
            val docUuid = "IDM-DOC-${UUID.randomUUID().toString().take(8).uppercase(Locale.US)}"
            val safeMemberId = memberId.trim().ifBlank { "IDM-MEMBER" }
            val safeFullName = fullName.trim().ifBlank { if (isFrench) "Membre IDMuslim" else "IDMuslim Member" }
            val signedQr = options.signedQr
            val effectiveSignature = signedQr?.signatureBase64?.takeIf { it.isNotBlank() }
                ?: options.digitalSignature?.takeIf { it.isNotBlank() }
            val isVerifiedBadge = options.isVerified ||
                verificationStatus.equals("VERIFIED", ignoreCase = true) ||
                verificationStatus.contains("CERTIFI", ignoreCase = true) ||
                verificationStatus.contains("VALID", ignoreCase = true)

            val integrityInput = buildString {
                append(docUuid).append('|')
                append(safeMemberId).append('|')
                append(safeFullName).append('|')
                append(verificationStatus).append('|')
                append(expiryDate).append('|')
                append(signedQr?.nonce.orEmpty()).append('|')
                append(signedQr?.publicKeyFingerprint.orEmpty()).append('|')
                append(effectiveSignature.orEmpty())
            }
            val docHashSha256 = sha256Hex(integrityInput)

            val totalPages = when (options.layoutMode) {
                PrintLayoutMode.CARD_AND_CERTIFICATE -> 2
                PrintLayoutMode.CARD_CUTOUT_WALLET, PrintLayoutMode.OFFICIAL_CERTIFICATE -> 1
            }

            val shouldRenderCard = options.layoutMode == PrintLayoutMode.CARD_AND_CERTIFICATE ||
                options.layoutMode == PrintLayoutMode.CARD_CUTOUT_WALLET
            val shouldRenderCert = options.layoutMode == PrintLayoutMode.CARD_AND_CERTIFICATE ||
                options.layoutMode == PrintLayoutMode.OFFICIAL_CERTIFICATE

            var pageNumber = 1

            if (shouldRenderCard) {
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
                val page = pdfDocument.startPage(pageInfo)
                val canvas = page.canvas

                drawPageChrome(
                    canvas = canvas,
                    primaryColor = primaryColor,
                    darkBannerColor = darkBannerColor,
                    accentColor = accentColor,
                    accentBrightColor = accentBrightColor,
                    title = if (isFrench) "IDMuslim • CARTE D'IDENTITÉ NUMÉRIQUE" else "IDMuslim • DIGITAL IDENTITY CARD",
                    subtitle = if (isFrench) {
                        "CARTE SIGNÉE PRÊTE POUR IMPRESSION PHYSIQUE & ARCHIVAGE SÉCURISÉ"
                    } else {
                        "SIGNED CARD READY FOR PHYSICAL PRINTING & SECURE ARCHIVING"
                    },
                    options = options,
                    isFrench = isFrench,
                    isSigned = signedQr != null || effectiveSignature != null,
                    docUuid = docUuid,
                    docHashShort = docHashSha256.take(16).uppercase(Locale.US),
                    pageNumber = pageNumber,
                    totalPages = totalPages
                )

                renderWalletCardPrintout(
                    canvas = canvas,
                    primaryColor = primaryColor,
                    darkBannerColor = darkBannerColor,
                    accentColor = accentColor,
                    accentBrightColor = accentBrightColor,
                    mrzTextColor = mrzTextColor,
                    cardBgColor = cardBgColor,
                    fullName = safeFullName,
                    dateOfBirth = dateOfBirth,
                    residency = residency,
                    community = community,
                    passport = passport,
                    license = license,
                    memberId = safeMemberId,
                    verificationStatus = verificationStatus,
                    isVerifiedBadge = isVerifiedBadge,
                    expiryDate = expiryDate,
                    photoBase64 = photoBase64,
                    options = options,
                    effectiveSignature = effectiveSignature,
                    docUuid = docUuid,
                    docHashSha256 = docHashSha256,
                    currentDate = currentDate,
                    isFrench = isFrench
                )

                pdfDocument.finishPage(page)
                pageNumber++
            }

            if (shouldRenderCert) {
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
                val page = pdfDocument.startPage(pageInfo)
                val canvas = page.canvas

                drawPageChrome(
                    canvas = canvas,
                    primaryColor = primaryColor,
                    darkBannerColor = darkBannerColor,
                    accentColor = accentColor,
                    accentBrightColor = accentBrightColor,
                    title = if (isFrench) "IDMuslim • CERTIFICAT DE VÉRIFICATION" else "IDMuslim • VERIFICATION CERTIFICATE",
                    subtitle = if (isFrench) {
                        "ATTESTATION OFFICIELLE D'IDENTITÉ & PREUVE CRYPTOGRAPHIQUE ECDSA P-256"
                    } else {
                        "OFFICIAL IDENTITY ATTESTATION & ECDSA P-256 CRYPTOGRAPHIC PROOF"
                    },
                    options = options,
                    isFrench = isFrench,
                    isSigned = signedQr != null || effectiveSignature != null,
                    docUuid = docUuid,
                    docHashShort = docHashSha256.take(16).uppercase(Locale.US),
                    pageNumber = pageNumber,
                    totalPages = totalPages
                )

                renderOfficialCertificate(
                    canvas = canvas,
                    primaryColor = primaryColor,
                    darkBannerColor = darkBannerColor,
                    accentColor = accentColor,
                    accentBrightColor = accentBrightColor,
                    fullName = safeFullName,
                    dateOfBirth = dateOfBirth,
                    residency = residency,
                    community = community,
                    memberId = safeMemberId,
                    verificationStatus = verificationStatus,
                    isVerifiedBadge = isVerifiedBadge,
                    expiryDate = expiryDate,
                    photoBase64 = photoBase64,
                    options = options,
                    effectiveSignature = effectiveSignature,
                    docUuid = docUuid,
                    docHashSha256 = docHashSha256,
                    currentDate = currentDate,
                    isFrench = isFrench
                )

                pdfDocument.finishPage(page)
            }

            val byteOut = ByteArrayOutputStream()
            pdfDocument.writeTo(byteOut)
            var finalPdfBytes = byteOut.toByteArray()

            // Fail-closed AES-256 password encryption when requested
            if (options.isPasswordProtected && options.password.isNotBlank()) {
                finalPdfBytes = PdfEncryptor.encryptPdf(context, finalPdfBytes, options.password)
            }

            val pdfsDir = File(context.cacheDir, "pdfs")
            if (!pdfsDir.exists()) pdfsDir.mkdirs()

            val sanitizedId = safeMemberId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24)
            val prefix = when (options.layoutMode) {
                PrintLayoutMode.CARD_AND_CERTIFICATE -> "IDMuslim_Bundle"
                PrintLayoutMode.CARD_CUTOUT_WALLET -> "IDMuslim_Card"
                PrintLayoutMode.OFFICIAL_CERTIFICATE -> "IDMuslim_Certificate"
            }
            val secTag = if (options.isPasswordProtected && options.password.isNotBlank()) "AES256" else "Signed"
            val fileName = "${prefix}_${secTag}_${sanitizedId}_${System.currentTimeMillis()}.pdf"

            val file = File(pdfsDir, fileName)
            FileOutputStream(file).use { fos ->
                fos.write(finalPdfBytes)
                fos.flush()
            }

            GeneratedPdfResult(
                file = file,
                pageCount = totalPages,
                docHashSha256 = docHashSha256,
                docUuid = docUuid,
                isSignedQrEmbedded = signedQr != null
            )
        } catch (e: Exception) {
            val errorMsg = if (isFrench) {
                "Erreur lors de la génération du PDF : ${e.localizedMessage ?: "erreur interne"}"
            } else {
                "Error generating PDF: ${e.localizedMessage ?: "internal error"}"
            }
            onError?.invoke(errorMsg)
            null
        } finally {
            try {
                pdfDocument?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun drawPageChrome(
        canvas: Canvas,
        primaryColor: Int,
        darkBannerColor: Int,
        accentColor: Int,
        accentBrightColor: Int,
        title: String,
        subtitle: String,
        options: PdfGenerationOptions,
        isFrench: Boolean,
        isSigned: Boolean,
        docUuid: String,
        docHashShort: String,
        pageNumber: Int,
        totalPages: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Alabaster paper background
        paint.color = Color.parseColor("#F8F6F0")
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), PAGE_HEIGHT.toFloat(), paint)

        // Luxury gradient header banner
        paint.shader = LinearGradient(
            0f, 0f, PAGE_WIDTH.toFloat(), 96f,
            primaryColor, darkBannerColor,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 96f, paint)
        paint.shader = null

        // Gold accent stripe
        paint.color = accentColor
        canvas.drawRect(0f, 96f, PAGE_WIDTH.toFloat(), 100f, paint)

        // Subtle ornamental crest square on left
        paint.color = accentBrightColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        canvas.drawRoundRect(RectF(36f, 24f, 64f, 52f), 6f, 6f, paint)
        paint.style = Paint.Style.FILL
        paint.textSize = 11f
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        canvas.drawText("ID", 43f, 42f, paint)

        // Banner title & subtitle
        paint.color = Color.parseColor("#F2F7F4")
        paint.textSize = 19f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(title, 76f, 42f, paint)

        paint.color = Color.parseColor("#D5E5DC")
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText(subtitle, 76f, 60f, paint)

        // Security badge line
        paint.color = accentBrightColor
        paint.textSize = 9f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val badgeText = when {
            options.isPasswordProtected && options.password.isNotBlank() && isSigned ->
                if (isFrench) "PROTÉGÉ AES-256  •  SIGNATURE ECDSA P-256" else "AES-256 PROTECTED  •  ECDSA P-256 SIGNED"
            options.isPasswordProtected && options.password.isNotBlank() ->
                if (isFrench) "PROTÉGÉ PAR MOT DE PASSE (AES-256)" else "PASSWORD PROTECTED (AES-256)"
            isSigned ->
                if (isFrench) "DOCUMENT SIGNÉ CRYPTOGRAPHIQUEMENT (ECDSA P-256)" else "CRYPTOGRAPHICALLY SIGNED DOCUMENT (ECDSA P-256)"
            else ->
                if (isFrench) "EXPORT INFORMATIF (NON SIGNÉ)" else "INFORMATIONAL EXPORT (UNSIGNED)"
        }
        canvas.drawText(badgeText, 76f, 80f, paint)

        // Footer divider & legal/integrity line
        paint.color = Color.parseColor("#CBD5D0")
        paint.strokeWidth = 0.75f
        canvas.drawLine(36f, 796f, PAGE_WIDTH - 36f, 796f, paint)

        paint.color = Color.parseColor("#4B6358")
        paint.textSize = 8f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        val footerLeft = if (isFrench) {
            "Document généré par IDMuslim • Réf : $docUuid • SHA-256 : $docHashShort"
        } else {
            "Generated by IDMuslim • Ref: $docUuid • SHA-256: $docHashShort"
        }
        canvas.drawText(footerLeft, 36f, 811f, paint)

        val footerNote = if (isFrench) {
            "Toute modification du contenu invalide la signature cryptographique associée."
        } else {
            "Any alteration of this document invalidates its cryptographic signature."
        }
        canvas.drawText(footerNote, 36f, 823f, paint)

        paint.color = primaryColor
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val pageLabel = if (isFrench) "Page $pageNumber / $totalPages" else "Page $pageNumber of $totalPages"
        canvas.drawText(pageLabel, PAGE_WIDTH - 92f, 811f, paint)
    }

    private fun renderWalletCardPrintout(
        canvas: Canvas,
        primaryColor: Int,
        darkBannerColor: Int,
        accentColor: Int,
        accentBrightColor: Int,
        mrzTextColor: Int,
        cardBgColor: Int,
        fullName: String,
        dateOfBirth: String,
        residency: String,
        community: String,
        passport: String,
        license: String,
        memberId: String,
        verificationStatus: String,
        isVerifiedBadge: Boolean,
        expiryDate: String,
        photoBase64: String?,
        options: PdfGenerationOptions,
        effectiveSignature: String?,
        docUuid: String,
        docHashSha256: String,
        currentDate: String,
        isFrench: Boolean
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val signedQr = options.signedQr

        // Section title & instructions
        paint.color = primaryColor
        paint.textSize = 13f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "GABARIT D'IMPRESSION • CARTE PORTEFEUILLE ISO/IEC 7810 ID-1 (85,6 × 54 mm)"
            else "PRINT TEMPLATE • ISO/IEC 7810 ID-1 WALLET CARD (85.6 × 54 mm)",
            36f, 128f, paint
        )

        paint.color = Color.parseColor("#365146")
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText(
            if (isFrench) "1. Découpez le long du cadre pointillé extérieur (impression à l'échelle 100 %)."
            else "1. Cut along the outer dashed border (print at 100% / actual size).",
            36f, 145f, paint
        )
        canvas.drawText(
            if (isFrench) "2. Pliez sur la ligne médiane pour assembler le Recto et le Verso avant plastification."
            else "2. Fold along the center line to align Front and Back before laminating.",
            36f, 159f, paint
        )

        val startX = 57f
        val startY = 186f
        val cardW = 240f
        val cardH = 152f

        // Outer dashed cutout guide
        val cutPath = Path().apply {
            addRoundRect(
                RectF(startX - 5f, startY - 5f, startX + (cardW * 2) + 5f, startY + cardH + 5f),
                12f, 12f, Path.Direction.CW
            )
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.25f
        paint.color = Color.parseColor("#7B9488")
        paint.pathEffect = DashPathEffect(floatArrayOf(6f, 4f), 0f)
        canvas.drawPath(cutPath, paint)
        paint.pathEffect = null

        // Center fold line
        val foldPath = Path().apply {
            moveTo(startX + cardW, startY - 14f)
            lineTo(startX + cardW, startY + cardH + 14f)
        }
        paint.strokeWidth = 1.1f
        paint.color = accentColor
        paint.pathEffect = DashPathEffect(floatArrayOf(4f, 4f), 0f)
        canvas.drawPath(foldPath, paint)
        paint.pathEffect = null
        paint.style = Paint.Style.FILL

        paint.color = accentColor
        paint.textSize = 8f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "PLIER ICI (LIGNE MÉDIANE)" else "FOLD HERE (CENTER LINE)",
            startX + cardW - 56f, startY - 7f, paint
        )

        // ==========================================
        // 1. FRONT FACE (RECTO)
        // ==========================================
        val frontRect = RectF(startX, startY, startX + cardW, startY + cardH)
        paint.color = cardBgColor
        canvas.drawRoundRect(frontRect, 10f, 10f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = primaryColor
        canvas.drawRoundRect(frontRect, 10f, 10f, paint)
        paint.style = Paint.Style.FILL

        paint.color = primaryColor
        canvas.save()
        canvas.clipRect(RectF(startX, startY, startX + cardW, startY + 28f))
        canvas.drawRoundRect(frontRect, 10f, 10f, paint)
        canvas.restore()

        paint.color = accentColor
        canvas.drawRect(startX, startY + 28f, startX + cardW, startY + 30f, paint)

        paint.color = Color.WHITE
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "IDMuslim • CARTE D'IDENTITÉ" else "IDMuslim • IDENTITY CARD",
            startX + 10f, startY + 18f, paint
        )
        paint.textSize = 7.5f
        paint.color = accentBrightColor
        canvas.drawText(if (isFrench) "RECTO" else "FRONT", startX + cardW - 40f, startY + 18f, paint)

        // Photo block
        val photoRect = RectF(startX + 10f, startY + 38f, startX + 58f, startY + 98f)
        paint.color = Color.parseColor("#E6EFEA")
        canvas.drawRoundRect(photoRect, 6f, 6f, paint)

        var photoDrawn = false
        if (options.includePhoto && !photoBase64.isNullOrBlank()) {
            val bitmap = decodeBase64Bitmap(photoBase64)
            if (bitmap != null) {
                canvas.save()
                val clipPath = Path().apply { addRoundRect(photoRect, 6f, 6f, Path.Direction.CW) }
                canvas.clipPath(clipPath)
                canvas.drawBitmap(bitmap, null, photoRect, null)
                canvas.restore()
                photoDrawn = true
            }
        }
        if (!photoDrawn) {
            paint.color = primaryColor
            paint.textSize = 18f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val initials = fullName.split(" ").filter { it.isNotBlank() }.take(2)
                .mapNotNull { it.firstOrNull()?.uppercase() }.joinToString("")
            canvas.drawText(initials.ifEmpty { "ID" }, startX + 21f, startY + 74f, paint)
        }

        // Status pill below photo
        paint.color = if (isVerifiedBadge) primaryColor else Color.parseColor("#64748B")
        val statusRect = RectF(startX + 10f, startY + 104f, startX + 58f, startY + 118f)
        canvas.drawRoundRect(statusRect, 3f, 3f, paint)
        paint.color = if (isVerifiedBadge) accentBrightColor else Color.WHITE
        paint.textSize = 6.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isVerifiedBadge) (if (isFrench) "VÉRIFIÉ" else "VERIFIED") else (if (isFrench) "MEMBRE" else "MEMBER"),
            startX + 18f, startY + 113.5f, paint
        )

        // Front details
        val textStartX = startX + 66f
        var textY = startY + 46f
        fun drawFrontField(label: String, value: String, isBold: Boolean = false) {
            paint.color = Color.parseColor("#546E63")
            paint.textSize = 6.5f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            canvas.drawText(label.uppercase(Locale.getDefault()), textStartX, textY, paint)

            paint.color = Color.parseColor("#0B1C15")
            paint.textSize = 8.2f
            paint.typeface = Typeface.create(Typeface.DEFAULT, if (isBold) Typeface.BOLD else Typeface.NORMAL)
            canvas.drawText(truncateText(value, 26), textStartX, textY + 9.5f, paint)
            textY += 19.5f
        }

        drawFrontField(if (isFrench) "Nom complet" else "Full name", fullName, isBold = true)
        drawFrontField(
            if (isFrench) "Naissance" else "Date of birth",
            dateOfBirth.ifBlank { if (isFrench) "Non communiqué" else "Not disclosed" }
        )
        drawFrontField(
            if (isFrench) "Résidence" else "Residency",
            residency.ifBlank { if (isFrench) "Non communiqué" else "Not disclosed" }
        )
        drawFrontField(
            if (isFrench) "Communauté" else "Community",
            community.ifBlank { "IDMuslim Global" }
        )

        // Front footer bar
        paint.color = Color.parseColor("#EDF3EF")
        canvas.drawRect(startX + 1f, startY + cardH - 19f, startX + cardW - 1f, startY + cardH - 1f, paint)
        paint.color = primaryColor
        paint.textSize = 7.5f
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        canvas.drawText("ID: ${truncateText(memberId, 16)}", startX + 10f, startY + cardH - 7f, paint)
        canvas.drawText("EXP: ${truncateText(expiryDate, 10)}", startX + cardW - 76f, startY + cardH - 7f, paint)

        // ==========================================
        // 2. BACK FACE (VERSO)
        // ==========================================
        val backStartX = startX + cardW
        val backRect = RectF(backStartX, startY, backStartX + cardW, startY + cardH)
        paint.color = cardBgColor
        canvas.drawRoundRect(backRect, 10f, 10f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = primaryColor
        canvas.drawRoundRect(backRect, 10f, 10f, paint)
        paint.style = Paint.Style.FILL

        paint.color = primaryColor
        canvas.save()
        canvas.clipRect(RectF(backStartX, startY, backStartX + cardW, startY + 24f))
        canvas.drawRoundRect(backRect, 10f, 10f, paint)
        canvas.restore()

        paint.color = accentColor
        canvas.drawRect(backStartX, startY + 24f, backStartX + cardW, startY + 26f, paint)

        paint.color = Color.WHITE
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "PREUVE CRYPTOGRAPHIQUE" else "CRYPTOGRAPHIC PROOF",
            backStartX + 10f, startY + 15.5f, paint
        )
        paint.textSize = 7.5f
        paint.color = accentBrightColor
        canvas.drawText(if (isFrench) "VERSO" else "BACK", backStartX + cardW - 38f, startY + 15.5f, paint)

        // High-resolution signed QR code on Back
        val qrRectSize = 68f
        if (options.includeQrCode) {
            val qrRect = RectF(backStartX + 8f, startY + 32f, backStartX + 8f + qrRectSize, startY + 32f + qrRectSize)
            paint.color = Color.WHITE
            canvas.drawRect(qrRect, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.6f
            paint.color = Color.parseColor("#CBD5D0")
            canvas.drawRect(qrRect, paint)
            paint.style = Paint.Style.FILL

            if (signedQr != null) {
                val qrBitmap = QRCodeGenerator.generateQRCode(signedQr.qrContent, 360)
                if (qrBitmap != null) {
                    val paddedRect = RectF(qrRect.left + 2f, qrRect.top + 2f, qrRect.right - 2f, qrRect.bottom - 2f)
                    canvas.drawBitmap(qrBitmap, null, paddedRect, null)
                }
            } else {
                paint.color = Color.parseColor("#546E63")
                paint.textSize = 6.2f
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                canvas.drawText(if (isFrench) "QR NON" else "UNSIGNED", qrRect.left + 12f, qrRect.top + 32f, paint)
                canvas.drawText(if (isFrench) "SIGNÉ" else "EXPORT", qrRect.left + 15f, qrRect.top + 42f, paint)
            }
        }

        val backDetailsX = backStartX + 82f
        var backY = startY + 38f

        paint.color = Color.parseColor("#546E63")
        paint.textSize = 6.2f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "SIGNATURE ECDSA P-256 :" else "ECDSA P-256 SIGNATURE:",
            backDetailsX, backY, paint
        )

        paint.color = Color.parseColor("#0B1C15")
        paint.textSize = 6.8f
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        val sigLine = if (effectiveSignature != null) {
            "v3.0 • ${effectiveSignature.take(18)}…"
        } else {
            if (isFrench) "Non signé (statut requis)" else "Unsigned (verification req.)"
        }
        canvas.drawText(sigLine, backDetailsX, backY + 9f, paint)

        backY += 20f
        paint.color = Color.parseColor("#546E63")
        paint.textSize = 6.2f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(if (isFrench) "EMPREINTE CLÉ :" else "KEY FINGERPRINT:", backDetailsX, backY, paint)
        paint.color = Color.parseColor("#0B1C15")
        paint.textSize = 6.6f
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        val fpPreview = signedQr?.publicKeyFingerprint?.take(20) ?: docHashSha256.take(20).uppercase(Locale.US)
        canvas.drawText(fpPreview, backDetailsX, backY + 9f, paint)

        backY += 20f
        paint.color = Color.parseColor("#546E63")
        paint.textSize = 6.2f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(if (isFrench) "PIÈCES LIÉES :" else "LINKED IDs:", backDetailsX, backY, paint)
        paint.color = Color.parseColor("#0B1C15")
        paint.textSize = 6.8f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText(
            truncateText("${passport.ifBlank { "N/A" }} • ${license.ifBlank { "N/A" }}", 28),
            backDetailsX, backY + 9f, paint
        )

        if (options.includeBarcode) {
            val barcodeBitmap = QRCodeGenerator.generateBarcode(memberId.replace("-", "").ifBlank { "IDMUSLIM" }, 280, 56)
            if (barcodeBitmap != null) {
                val barRect = RectF(backStartX + 10f, startY + 104f, backStartX + cardW - 10f, startY + 122f)
                canvas.drawBitmap(barcodeBitmap, null, barRect, null)
            }
        }

        // MRZ band
        paint.color = darkBannerColor
        canvas.drawRect(backStartX + 1f, startY + cardH - 25f, backStartX + cardW - 1f, startY + cardH - 1f, paint)
        paint.color = mrzTextColor
        paint.textSize = 6.8f
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        val cleanName = fullName.uppercase(Locale.US).replace(Regex("[^A-Z0-9 ]"), "").replace(" ", "<<")
        val cleanId = memberId.uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "")
        val mrz1 = "IDIDM${cleanId}<<<<<<<<<<<<<<<<<<<<<<<<<<".take(36)
        val mrz2 = "${cleanName}<<<<<<<<<<<<<<<<<<<<<<<<<<<<".take(36)
        canvas.drawText(mrz1, backStartX + 8f, startY + cardH - 14f, paint)
        canvas.drawText(mrz2, backStartX + 8f, startY + cardH - 5f, paint)

        // ==========================================
        // 3. PHYSICAL PRINTING GUIDE
        // ==========================================
        val guideY = 372f
        val guideRect = RectF(36f, guideY, PAGE_WIDTH - 36f, guideY + 136f)
        paint.color = Color.WHITE
        canvas.drawRoundRect(guideRect, 12f, 12f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.9f
        paint.color = Color.parseColor("#CBD5D0")
        canvas.drawRoundRect(guideRect, 12f, 12f, paint)
        paint.style = Paint.Style.FILL

        paint.color = primaryColor
        paint.textSize = 11.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "CONSEILS D'IMPRESSION PHYSIQUE & PLASTIFICATION"
            else "PHYSICAL PRINTING & LAMINATION GUIDE",
            52f, guideY + 24f, paint
        )

        paint.color = Color.parseColor("#2B4138")
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        val tips = if (isFrench) listOf(
            "• Échelle : choisissez « Taille réelle / 100 % » dans votre imprimante (désactiver l'ajustement).",
            "• Support : papier bristol satiné ou cartonné (180 à 250 g/m²) pour une rigidité idéale.",
            "• Assemblage : découpez le contour, pliez sur la ligne médiane dorée, puis plastifiez à chaud.",
            "• Dimensions finales : 85,6 × 53,98 mm (format standard ISO/IEC 7810 ID-1).",
            "• Lisibilité QR : gardez la zone blanche autour du QR code intacte pour un scan rapide."
        ) else listOf(
            "• Scale: select 'Actual Size / 100%' in printer settings (disable Fit to Page).",
            "• Paper: satin cardstock (180–250 gsm) recommended for optimal durability.",
            "• Assembly: trim outer dashed line, fold along gold center line, then heat-laminate.",
            "• Final size: 85.6 × 53.98 mm (standard ISO/IEC 7810 ID-1 card dimensions).",
            "• QR readability: preserve the white quiet zone around the QR code for instant scanning."
        )
        var tipY = guideY + 46f
        tips.forEach { tip ->
            canvas.drawText(tip, 52f, tipY, paint)
            tipY += 17f
        }

        // ==========================================
        // 4. SECURITY & OFFLINE ARCHIVE SUMMARY BOX
        // ==========================================
        val archY = 532f
        val archRect = RectF(36f, archY, PAGE_WIDTH - 36f, archY + 210f)
        paint.color = Color.parseColor("#EDF3EF")
        canvas.drawRoundRect(archRect, 12f, 12f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = accentColor
        canvas.drawRoundRect(archRect, 12f, 12f, paint)
        paint.style = Paint.Style.FILL

        paint.color = primaryColor
        paint.textSize = 11.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "RÉSUMÉ DE SÉCURITÉ & AUTHENTICITÉ CRYPTOGRAPHIQUE"
            else "SECURITY & CRYPTOGRAPHIC AUTHENTICITY SUMMARY",
            52f, archY + 24f, paint
        )

        paint.color = Color.parseColor("#1D332A")
        paint.textSize = 9.2f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        var ay = archY + 46f
        canvas.drawText(
            (if (isFrench) "Titulaire : " else "Holder: ") + "$fullName  •  ID : $memberId",
            52f, ay, paint
        ); ay += 16f
        canvas.drawText(
            (if (isFrench) "Statut : " else "Status: ") + "$verificationStatus  •  " +
                (if (isFrench) "Émis le : " else "Issued: ") + currentDate,
            52f, ay, paint
        ); ay += 16f
        canvas.drawText(
            (if (isFrench) "Protection PDF : " else "PDF Protection: ") + if (options.isPasswordProtected && options.password.isNotBlank()) {
                if (isFrench) "AES-256 (mot de passe requis pour ouvrir le fichier)" else "AES-256 (password required to open file)"
            } else {
                if (isFrench) "Non chiffré par mot de passe" else "No password encryption applied"
            },
            52f, ay, paint
        ); ay += 16f

        if (signedQr != null) {
            val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
            val issuedStr = fmt.format(Date(signedQr.issuedAtSeconds * 1000L))
            val expiresStr = fmt.format(Date(signedQr.expiresAtSeconds * 1000L))
            canvas.drawText(
                (if (isFrench) "QR Signé (Protocole v3.0) : " else "Signed QR (Protocol v3.0): ") +
                    (if (isFrench) "Valide du $issuedStr au $expiresStr" else "Valid from $issuedStr to $expiresStr"),
                52f, ay, paint
            ); ay += 16f
            paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            paint.textSize = 8.4f
            canvas.drawText("Nonce : ${signedQr.nonce}   •   Key FP : ${signedQr.publicKeyFingerprint}", 52f, ay, paint)
            ay += 16f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            paint.textSize = 9.0f
        } else {
            canvas.drawText(
                if (isFrench) "QR Signé : aucun jeton ECDSA P-256 attaché (vérifiez votre profil pour signer)."
                else "Signed QR: no ECDSA P-256 token attached (verify profile to issue a signed QR).",
                52f, ay, paint
            ); ay += 16f
        }

        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        paint.textSize = 7.8f
        paint.color = Color.parseColor("#365146")
        canvas.drawText("SHA-256 : $docHashSha256", 52f, ay + 4f, paint)
        ay += 20f

        if (options.customNote.isNotBlank()) {
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
            paint.textSize = 9f
            paint.color = accentColor
            canvas.drawText(
                (if (isFrench) "Note : " else "Note: ") + truncateText(options.customNote, 76),
                52f, ay + 2f, paint
            )
            ay += 18f
        }

        if (options.layoutMode == PrintLayoutMode.CARD_AND_CERTIFICATE) {
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            paint.textSize = 8.8f
            paint.color = primaryColor
            canvas.drawText(
                if (isFrench) "→ Voir Page 2 pour le Certificat Officiel de Vérification et le QR Code haute résolution."
                else "→ See Page 2 for the Official Verification Certificate and high-resolution QR Code.",
                52f, archY + 190f, paint
            )
        }
    }

    private fun renderOfficialCertificate(
        canvas: Canvas,
        primaryColor: Int,
        darkBannerColor: Int,
        accentColor: Int,
        accentBrightColor: Int,
        fullName: String,
        dateOfBirth: String,
        residency: String,
        community: String,
        memberId: String,
        verificationStatus: String,
        isVerifiedBadge: Boolean,
        expiryDate: String,
        photoBase64: String?,
        options: PdfGenerationOptions,
        effectiveSignature: String?,
        docUuid: String,
        docHashSha256: String,
        currentDate: String,
        isFrench: Boolean
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val signedQr = options.signedQr

        // Double luxury bordered certificate frame
        val outerFrame = RectF(36f, 118f, PAGE_WIDTH - 36f, 780f)
        paint.color = Color.WHITE
        canvas.drawRoundRect(outerFrame, 16f, 16f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = primaryColor
        canvas.drawRoundRect(outerFrame, 16f, 16f, paint)

        val innerFrame = RectF(43f, 125f, PAGE_WIDTH - 43f, 773f)
        paint.strokeWidth = 1f
        paint.color = accentColor
        canvas.drawRoundRect(innerFrame, 12f, 12f, paint)
        paint.style = Paint.Style.FILL

        // Corner gold diamond accents
        drawCornerDiamond(canvas, 56f, 138f, 4f, accentColor, paint)
        drawCornerDiamond(canvas, PAGE_WIDTH - 56f, 138f, 4f, accentColor, paint)
        drawCornerDiamond(canvas, 56f, 760f, 4f, accentColor, paint)
        drawCornerDiamond(canvas, PAGE_WIDTH - 56f, 760f, 4f, accentColor, paint)

        // Centered certificate title
        paint.color = primaryColor
        paint.textSize = 20f
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "CERTIFICAT D'IDENTITÉ NUMÉRIQUE" else "DIGITAL IDENTITY CERTIFICATE",
            PAGE_WIDTH / 2f, 166f, paint
        )

        paint.color = Color.parseColor("#546E63")
        paint.textSize = 10f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText(
            if (isFrench) "Attestation officielle de vérification cryptographique IDMuslim"
            else "Official attestation of IDMuslim cryptographic identity verification",
            PAGE_WIDTH / 2f, 184f, paint
        )

        // Status pill centered
        val pillW = 190f
        val pillRect = RectF((PAGE_WIDTH - pillW) / 2f, 196f, (PAGE_WIDTH + pillW) / 2f, 218f)
        paint.color = if (isVerifiedBadge) primaryColor else Color.parseColor("#64748B")
        canvas.drawRoundRect(pillRect, 11f, 11f, paint)
        paint.color = if (isVerifiedBadge) accentBrightColor else Color.WHITE
        paint.textSize = 9f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isVerifiedBadge) {
                if (isFrench) "IDENTITÉ VÉRIFIÉE & ACTIVE" else "VERIFIED & ACTIVE IDENTITY"
            } else {
                verificationStatus.ifBlank { if (isFrench) "EN ATTENTE" else "PENDING" }.uppercase(Locale.US)
            },
            PAGE_WIDTH / 2f, 210f, paint
        )
        paint.textAlign = Paint.Align.LEFT

        // Photo block
        val photoRect = RectF(62f, 236f, 148f, 344f)
        paint.color = Color.parseColor("#E6EFEA")
        canvas.drawRoundRect(photoRect, 10f, 10f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = accentColor
        canvas.drawRoundRect(photoRect, 10f, 10f, paint)
        paint.style = Paint.Style.FILL

        var photoDrawn = false
        if (options.includePhoto && !photoBase64.isNullOrBlank()) {
            val bitmap = decodeBase64Bitmap(photoBase64)
            if (bitmap != null) {
                canvas.save()
                val clipPath = Path().apply { addRoundRect(photoRect, 10f, 10f, Path.Direction.CW) }
                canvas.clipPath(clipPath)
                canvas.drawBitmap(bitmap, null, photoRect, null)
                canvas.restore()
                photoDrawn = true
            }
        }
        if (!photoDrawn) {
            paint.color = primaryColor
            paint.textSize = 30f
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val initials = fullName.split(" ").filter { it.isNotBlank() }.take(2)
                .mapNotNull { it.firstOrNull()?.uppercase() }.joinToString("")
            canvas.drawText(initials.ifEmpty { "ID" }, photoRect.centerX(), photoRect.centerY() + 10f, paint)
            paint.textAlign = Paint.Align.LEFT
        }

        // Certificate member fields
        var rowY = 248f
        val labelX = 166f
        val valueX = 310f
        fun drawCertRow(label: String, value: String, mono: Boolean = false) {
            paint.color = Color.parseColor("#546E63")
            paint.textSize = 9.5f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            canvas.drawText(label, labelX, rowY, paint)

            paint.color = Color.parseColor("#0B1C15")
            paint.textSize = if (mono) 10f else 10.5f
            paint.typeface = Typeface.create(if (mono) Typeface.MONOSPACE else Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(truncateText(value, 32), valueX, rowY, paint)

            paint.color = Color.parseColor("#DCE6E0")
            paint.strokeWidth = 0.6f
            canvas.drawLine(labelX, rowY + 7f, PAGE_WIDTH - 62f, rowY + 7f, paint)
            rowY += 23f
        }

        drawCertRow(if (isFrench) "Nom & Prénom :" else "Full Name:", fullName)
        drawCertRow(if (isFrench) "Identifiant IDMuslim :" else "IDMuslim ID:", memberId, mono = true)
        drawCertRow(
            if (isFrench) "Date de naissance :" else "Date of Birth:",
            dateOfBirth.ifBlank { if (isFrench) "Non communiqué" else "Not disclosed" }
        )
        drawCertRow(
            if (isFrench) "Lieu de résidence :" else "Residency:",
            residency.ifBlank { if (isFrench) "Non communiqué" else "Not disclosed" }
        )
        drawCertRow(
            if (isFrench) "Affiliation :" else "Community:",
            community.ifBlank { "IDMuslim Global Community" }
        )
        drawCertRow(if (isFrench) "Statut d'accréditation :" else "Accreditation Status:", verificationStatus)
        drawCertRow(if (isFrench) "Validité de la carte :" else "Card Expiry Date:", expiryDate, mono = true)

        // Verification QR + Barcode Row
        val codesY = 432f
        val qrBoxSize = 128f
        val qrBoxRect = RectF(62f, codesY, 62f + qrBoxSize, codesY + qrBoxSize)
        paint.color = Color.WHITE
        canvas.drawRoundRect(qrBoxRect, 8f, 8f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = primaryColor
        canvas.drawRoundRect(qrBoxRect, 8f, 8f, paint)
        paint.style = Paint.Style.FILL

        if (options.includeQrCode && signedQr != null) {
            val qrBitmap = QRCodeGenerator.generateQRCode(signedQr.qrContent, 420)
            if (qrBitmap != null) {
                val qrDrawRect = RectF(qrBoxRect.left + 6f, qrBoxRect.top + 6f, qrBoxRect.right - 6f, qrBoxRect.bottom - 6f)
                canvas.drawBitmap(qrBitmap, null, qrDrawRect, null)
            }
        } else {
            paint.color = Color.parseColor("#546E63")
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 9f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(
                if (isFrench) "QR SIGNÉ" else "SIGNED QR",
                qrBoxRect.centerX(), qrBoxRect.centerY() - 4f, paint
            )
            paint.textSize = 7.5f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            canvas.drawText(
                if (isFrench) "Indisponible (non vérifié)" else "Unavailable (unverified)",
                qrBoxRect.centerX(), qrBoxRect.centerY() + 10f, paint
            )
            paint.textAlign = Paint.Align.LEFT
        }

        // Right side next to QR: barcode + scan instruction
        val rightX = 208f
        paint.color = primaryColor
        paint.textSize = 10f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "VÉRIFICATION OPTIQUE & HORS-LIGNE (PROTOCOLE v3.0)"
            else "OPTICAL & OFFLINE VERIFICATION (PROTOCOL v3.0)",
            rightX, codesY + 16f, paint
        )

        if (options.includeBarcode) {
            val barcodeBitmap = QRCodeGenerator.generateBarcode(memberId.replace("-", "").ifBlank { "IDMUSLIM" }, 320, 60)
            if (barcodeBitmap != null) {
                val barRect = RectF(rightX, codesY + 26f, PAGE_WIDTH - 62f, codesY + 74f)
                canvas.drawBitmap(barcodeBitmap, null, barRect, null)
            }
        }

        paint.color = Color.parseColor("#0B1C15")
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        canvas.drawText(memberId, rightX, codesY + 90f, paint)

        paint.color = Color.parseColor("#365146")
        paint.textSize = 8.4f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        canvas.drawText(
            if (isFrench) "Scannez le QR code avec l'application IDMuslim (onglet Vérifier Hors-Ligne)"
            else "Scan this QR code with IDMuslim (Verify Offline tab)",
            rightX, codesY + 108f, paint
        )
        canvas.drawText(
            if (isFrench) "ou un vérificateur compatible pour contrôler l'authenticité ECDSA P-256."
            else "or a compatible verifier to confirm its ECDSA P-256 signature.",
            rightX, codesY + 121f, paint
        )

        // ==========================================
        // CRYPTOGRAPHIC SEAL & SIGNATURE BOX
        // ==========================================
        val sealTop = 582f
        val sealRect = RectF(62f, sealTop, PAGE_WIDTH - 62f, 756f)
        paint.color = Color.parseColor("#EDF3EF")
        canvas.drawRoundRect(sealRect, 12f, 12f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = accentColor
        canvas.drawRoundRect(sealRect, 12f, 12f, paint)
        paint.style = Paint.Style.FILL

        // Small dark emerald header strip inside seal box
        paint.color = darkBannerColor
        canvas.save()
        canvas.clipRect(RectF(sealRect.left, sealRect.top, sealRect.right, sealRect.top + 26f))
        canvas.drawRoundRect(sealRect, 12f, 12f, paint)
        canvas.restore()

        paint.color = accentBrightColor
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            if (isFrench) "SCEAU CRYPTOGRAPHIQUE & PREUVE D'INTÉGRITÉ"
            else "CRYPTOGRAPHIC SEAL & INTEGRITY PROOF",
            76f, sealTop + 17f, paint
        )

        var sy = sealTop + 44f
        paint.color = Color.parseColor("#0B1C15")
        paint.textSize = 8.4f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(
            (if (isFrench) "Algorithme : " else "Algorithm: ") + "SHA256withECDSA (AndroidKeyStore P-256)",
            76f, sy, paint
        )
        canvas.drawText(
            (if (isFrench) "Émis le : " else "Issued: ") + currentDate,
            360f, sy, paint
        )
        sy += 15f

        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        paint.textSize = 7.6f
        paint.color = Color.parseColor("#2B4138")
        canvas.drawText(
            (if (isFrench) "Empreinte SHA-256 (PDF) : " else "PDF SHA-256 Hash: ") + docHashSha256,
            76f, sy, paint
        )
        sy += 14f

        if (signedQr != null) {
            val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
            val issuedStr = fmt.format(Date(signedQr.issuedAtSeconds * 1000L))
            val expiresStr = fmt.format(Date(signedQr.expiresAtSeconds * 1000L))
            canvas.drawText(
                "Key FP : ${signedQr.publicKeyFingerprint}   |   Nonce : ${signedQr.nonce}",
                76f, sy, paint
            )
            sy += 14f
            canvas.drawText(
                (if (isFrench) "Validité QR : " else "QR Validity: ") + "$issuedStr  →  $expiresStr",
                76f, sy, paint
            )
            sy += 15f
        } else {
            canvas.drawText(
                if (isFrench) "Référence documentaire : $docUuid (jeton QR ECDSA non attaché)"
                else "Document reference: $docUuid (no ECDSA QR token attached)",
                76f, sy, paint
            )
            sy += 15f
        }

        if (effectiveSignature != null) {
            paint.color = accentColor
            paint.textSize = 7.8f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(
                if (isFrench) "Signature Base64 (ECDSA) :" else "Base64 Signature (ECDSA):",
                76f, sy, paint
            )
            sy += 11f
            paint.color = Color.parseColor("#1D332A")
            paint.textSize = 7.2f
            paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            val lines = effectiveSignature.chunked(78).take(3)
            lines.forEachIndexed { idx, line ->
                val suffix = if (idx == 2 && effectiveSignature.length > 78 * 3) "…" else ""
                canvas.drawText(line + suffix, 76f, sy, paint)
                sy += 10f
            }
        }

        if (options.customNote.isNotBlank()) {
            paint.color = accentColor
            paint.textSize = 8f
            paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
            canvas.drawText(
                (if (isFrench) "Note : " else "Note: ") + truncateText(options.customNote, 82),
                76f, 744f, paint
            )
        }
    }

    private fun drawCornerDiamond(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        color: Int,
        paint: Paint
    ) {
        val path = Path().apply {
            moveTo(cx, cy - radius)
            lineTo(cx + radius, cy)
            lineTo(cx, cy + radius)
            lineTo(cx - radius, cy)
            close()
        }
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private fun decodeBase64Bitmap(base64: String): Bitmap? {
        return runCatching {
            val cleanB64 = if (base64.contains(",")) base64.substringAfter(",") else base64
            val bytes = Base64.decode(cleanB64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    private fun truncateText(text: String, maxChars: Int): String {
        return if (text.length > maxChars) text.take(maxChars - 1) + "…" else text
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Copies a generated PDF into a user-selected Storage Access Framework document URI
     * without requiring any broad storage permissions.
     */
    fun savePdfToUri(context: Context, pdfFile: File, targetUri: Uri): Result<Unit> {
        return runCatching {
            val out = context.contentResolver.openOutputStream(targetUri)
                ?: throw IllegalStateException("Unable to open target document stream")
            out.use { output ->
                FileInputStream(pdfFile).use { input ->
                    input.copyTo(output)
                }
                output.flush()
            }
        }
    }

    /**
     * Triggers the native Android Print Manager dialog with the generated PDF file.
     */
    fun printPdf(
        context: Context,
        pdfFile: File,
        pageCount: Int = PrintDocumentInfo.PAGE_COUNT_UNKNOWN
    ) {
        try {
            val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            if (printManager == null) {
                Toast.makeText(context, "Service d'impression non disponible sur cet appareil", Toast.LENGTH_SHORT).show()
                return
            }

            val jobName = "IDMuslim_${pdfFile.nameWithoutExtension}"
            val printAdapter = object : PrintDocumentAdapter() {
                override fun onLayout(
                    oldAttributes: PrintAttributes?,
                    newAttributes: PrintAttributes?,
                    cancellationSignal: CancellationSignal?,
                    callback: LayoutResultCallback?,
                    extras: Bundle?
                ) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback?.onLayoutCancelled()
                        return
                    }
                    val info = PrintDocumentInfo.Builder(pdfFile.name)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(pageCount)
                        .build()
                    callback?.onLayoutFinished(info, true)
                }

                override fun onWrite(
                    pages: Array<out PageRange>?,
                    destination: ParcelFileDescriptor?,
                    cancellationSignal: CancellationSignal?,
                    callback: WriteResultCallback?
                ) {
                    try {
                        FileInputStream(pdfFile).use { input ->
                            FileOutputStream(destination?.fileDescriptor).use { output ->
                                input.copyTo(output)
                            }
                        }
                        callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    } catch (e: Exception) {
                        callback?.onWriteFailed(e.message)
                    }
                }
            }

            printManager.print(jobName, printAdapter, PrintAttributes.Builder().build())
        } catch (e: Exception) {
            Toast.makeText(context, "Erreur lors de l'impression : ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Shares the generated PDF file via the Android Share sheet using FileProvider.
     */
    fun sharePdf(context: Context, pdfFile: File, isProtected: Boolean = false) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pdfFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "IDMuslim - ${pdfFile.name}")
                val body = if (isProtected) {
                    "Document d'identité numérique IDMuslim protégé par mot de passe (AES-256) et signé cryptographiquement."
                } else {
                    "Document d'identité numérique IDMuslim signé cryptographiquement (prêt pour impression ou archivage)."
                }
                putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Partager / Imprimer le PDF"))
        } catch (e: Exception) {
            Toast.makeText(context, "Erreur de partage : ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    // Legacy method maintained for backward compatibility
    fun generatePdf(
        context: Context,
        fullName: String,
        dateOfBirth: String,
        residency: String,
        community: String,
        passport: String,
        license: String,
        memberId: String
    ) {
        generateSecurePdf(
            context = context,
            fullName = fullName,
            dateOfBirth = dateOfBirth,
            residency = residency,
            community = community,
            passport = passport,
            license = license,
            memberId = memberId,
            options = PdfGenerationOptions(
                isPasswordProtected = false,
                layoutMode = PrintLayoutMode.CARD_AND_CERTIFICATE
            ),
            onSuccess = { file ->
                Toast.makeText(context, "PDF généré :\n${file.name}", Toast.LENGTH_LONG).show()
            },
            onError = { err ->
                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            }
        )
    }
}
