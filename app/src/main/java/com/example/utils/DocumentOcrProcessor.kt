package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Calendar
import java.util.regex.Pattern
import kotlin.coroutines.resume

data class ExtractedIdCredentials(
    val fullName: String = "",
    val dateOfBirth: String = "",
    val docNumber: String = "",
    val docType: String = "",
    val issuingCountry: String = "",
    val expiryDate: String = "",
    val rawText: String = "",
    val confidenceConfidenceScore: Float = 0.0f
)

object DocumentOcrProcessor {

    private const val TAG = "DocumentOcrProcessor"
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val ISO_COUNTRY_MAP = mapOf(
        "FRA" to "France",
        "BEL" to "Belgique",
        "CAN" to "Canada",
        "MAR" to "Maroc",
        "DZA" to "Algérie",
        "TUN" to "Tunisie",
        "SEN" to "Sénégal",
        "CIV" to "Côte d'Ivoire",
        "GBR" to "United Kingdom",
        "USA" to "USA",
        "DEU" to "Allemagne",
        "ESP" to "Espagne",
        "ITA" to "Italie",
        "CHE" to "Suisse",
        "NLD" to "Pays-Bas",
        "TUR" to "Turquie",
        "EGY" to "Égypte"
    )

    suspend fun extractCredentialsFromImageUri(context: Context, imageUri: Uri): ExtractedIdCredentials {
        return suspendCancellableCoroutine { continuation ->
            try {
                val inputImage = InputImage.fromFilePath(context, imageUri)
                recognizer.process(inputImage)
                    .addOnSuccessListener { visionText ->
                        if (continuation.isActive) {
                            continuation.resume(parseVisionText(visionText.text))
                        }
                    }
                    .addOnFailureListener { exception ->
                        Log.e(TAG, "OCR recognition failure: ${exception.javaClass.simpleName}")
                        if (continuation.isActive) {
                            continuation.resume(ExtractedIdCredentials(rawText = "Erreur OCR: ${exception.javaClass.simpleName}"))
                        }
                    }
            } catch (e: Exception) {
                Log.e(TAG, "Error preparing image for OCR: ${e.javaClass.simpleName}")
                if (continuation.isActive) {
                    continuation.resume(ExtractedIdCredentials(rawText = "Erreur fichier: ${e.javaClass.simpleName}"))
                }
            }
        }
    }

    suspend fun extractCredentialsFromBitmap(bitmap: Bitmap): ExtractedIdCredentials {
        return suspendCancellableCoroutine { continuation ->
            try {
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                recognizer.process(inputImage)
                    .addOnSuccessListener { visionText ->
                        if (continuation.isActive) {
                            continuation.resume(parseVisionText(visionText.text))
                        }
                    }
                    .addOnFailureListener { exception ->
                        Log.e(TAG, "OCR bitmap failure: ${exception.javaClass.simpleName}")
                        if (continuation.isActive) {
                            continuation.resume(ExtractedIdCredentials(rawText = "Erreur OCR: ${exception.javaClass.simpleName}"))
                        }
                    }
            } catch (e: Exception) {
                Log.e(TAG, "Error parsing bitmap for OCR: ${e.javaClass.simpleName}")
                if (continuation.isActive) {
                    continuation.resume(ExtractedIdCredentials(rawText = "Erreur: ${e.javaClass.simpleName}"))
                }
            }
        }
    }

    private fun resolveCountryName(codeOrName: String): String {
        val normalized = codeOrName.trim().uppercase()
        return ISO_COUNTRY_MAP[normalized] ?: codeOrName.trim()
    }

    private fun parseMrzDate(yymmdd: String, isExpiry: Boolean): String {
        if (yymmdd.length != 6 || !yymmdd.all { it.isDigit() }) return ""
        val yy = yymmdd.substring(0, 2).toIntOrNull() ?: return ""
        val mm = yymmdd.substring(2, 4).toIntOrNull() ?: return ""
        val dd = yymmdd.substring(4, 6).toIntOrNull() ?: return ""
        if (mm !in 1..12 || dd !in 1..31) return ""
        val currentYearTwoDigits = Calendar.getInstance().get(Calendar.YEAR) % 100
        val yyyy = if (isExpiry) {
            if (yy <= currentYearTwoDigits + 25) 2000 + yy else 1900 + yy
        } else {
            if (yy <= currentYearTwoDigits) 2000 + yy else 1900 + yy
        }
        return "%02d/%02d/%04d".format(dd, mm, yyyy)
    }

    private fun parseMrzNames(nameSection: String): String {
        val splitNames = nameSection.split("<<")
        val surname = splitNames.getOrNull(0)?.replace("<", " ")?.trim().orEmpty()
        val givenNames = splitNames.getOrNull(1)?.replace("<", " ")?.trim().orEmpty()
        return "$givenNames $surname".trim()
    }

    fun parseVisionText(rawText: String): ExtractedIdCredentials {
        if (rawText.isBlank()) return ExtractedIdCredentials()

        val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
        var detectedName = ""
        var detectedDob = ""
        var detectedDocNumber = ""
        var detectedDocType = "National ID"
        var detectedCountry = ""
        var detectedExpiry = ""

        // Normalize likely MRZ lines (remove stray spaces introduced by OCR)
        val mrzLines = lines
            .map { it.replace(" ", "").uppercase() }
            .filter { it.contains("<<") || (it.length >= 26 && it.count { c -> c == '<' } >= 2) }

        if (mrzLines.isNotEmpty()) {
            val td3Line1 = mrzLines.firstOrNull { it.startsWith("P<") && it.length >= 20 }
            val td1Line1 = mrzLines.firstOrNull { (it.startsWith("I<") || it.startsWith("ID")) && it.length >= 20 }

            if (td3Line1 != null) {
                detectedDocType = "Passport"
                val countryCode = td3Line1.substring(2, 5.coerceAtMost(td3Line1.length)).replace("<", "")
                if (countryCode.isNotBlank()) detectedCountry = resolveCountryName(countryCode)
                val namePart = td3Line1.substring(5.coerceAtMost(td3Line1.length))
                detectedName = parseMrzNames(namePart)

                // TD3 Line 2: [0..8] docNum, [9] check, [10..12] nationality, [13..18] DOB, [19] check, [20] sex, [21..26] expiry
                val td3Line2 = mrzLines.firstOrNull { it !== td3Line1 && it.length >= 28 && !it.startsWith("P<") }
                if (td3Line2 != null) {
                    val docNum = td3Line2.substring(0, 9).replace("<", "").trim()
                    if (docNum.length >= 6) detectedDocNumber = docNum
                    if (detectedCountry.isBlank()) {
                        val nat = td3Line2.substring(10, 13).replace("<", "")
                        if (nat.isNotBlank()) detectedCountry = resolveCountryName(nat)
                    }
                    val dobParsed = parseMrzDate(td3Line2.substring(13, 19), isExpiry = false)
                    if (dobParsed.isNotBlank()) detectedDob = dobParsed
                    val expParsed = parseMrzDate(td3Line2.substring(21, 27), isExpiry = true)
                    if (expParsed.isNotBlank()) detectedExpiry = expParsed
                }
            } else if (td1Line1 != null) {
                detectedDocType = "National ID"
                val countryCode = td1Line1.substring(2, 5.coerceAtMost(td1Line1.length)).replace("<", "")
                if (countryCode.isNotBlank()) detectedCountry = resolveCountryName(countryCode)
                val docNum = td1Line1.substring(5, 14.coerceAtMost(td1Line1.length)).replace("<", "").trim()
                if (docNum.length >= 6) detectedDocNumber = docNum

                // TD1 Line 2: [0..5] DOB, [7] sex, [8..13] expiry
                val td1Line2 = mrzLines.firstOrNull {
                    it !== td1Line1 && it.length >= 20 && !it.contains("<<") &&
                        it.take(6).all { c -> c.isDigit() }
                }
                if (td1Line2 != null) {
                    val dobParsed = parseMrzDate(td1Line2.substring(0, 6), isExpiry = false)
                    if (dobParsed.isNotBlank()) detectedDob = dobParsed
                    val expParsed = parseMrzDate(td1Line2.substring(8, 14), isExpiry = true)
                    if (expParsed.isNotBlank()) detectedExpiry = expParsed
                }
                // TD1 Line 3: names SURNAME<<GIVEN<NAMES
                val td1Line3 = mrzLines.firstOrNull { it !== td1Line1 && it !== td1Line2 && it.contains("<<") }
                if (td1Line3 != null) {
                    detectedName = parseMrzNames(td1Line3)
                }
            }

            // Fallback doc number scan across MRZ if still blank
            if (detectedDocNumber.isEmpty()) {
                for (mrz in mrzLines) {
                    val mrzClean = mrz.replace("<", " ").trim()
                    val docNumMatch = Pattern.compile("([A-Z0-9]{8,10})").matcher(mrzClean)
                    if (docNumMatch.find()) {
                        detectedDocNumber = docNumMatch.group(1) ?: ""
                        break
                    }
                }
            }
        }

        // Regex patterns for standard textual documents
        val dobPattern = Pattern.compile("(?:N[eé]\\(?e?\\)?\\s*le|Date of birth|DOB|D\\.O\\.B|Né\\(e\\)\\s*le|Born on)[:\\s]*([0-9]{2}[/.\\-][0-9]{2}[/.\\-][0-9]{4}|[0-9]{2}\\s+[A-Za-z]{3,9}\\s+[0-9]{4})", Pattern.CASE_INSENSITIVE)
        val expiryPattern = Pattern.compile("(?:Expire|Expiration|Expiry|Valid until|Valable jusqu'au|Date d'expiration)[:\\s]*([0-9]{2}[/.\\-][0-9]{2}[/.\\-][0-9]{4})", Pattern.CASE_INSENSITIVE)
        val namePattern = Pattern.compile("(?:Nom|Name|Nom / Surname|Full Name|Prénom|Given names?)[:\\s]+([A-Za-zÀ-ÿ\\-\\s]{3,35})", Pattern.CASE_INSENSITIVE)
        val docNumPattern = Pattern.compile("(?:N°|No\\.?|Document No|ID No|Passport No|Passeport n°)[:\\s]*([A-Z0-9\\-]{6,14})", Pattern.CASE_INSENSITIVE)
        val genericDatePattern = Pattern.compile("\\b([0-3]?[0-9][/.\\-][0-1]?[0-9][/.\\-](?:19|20)[0-9]{2})\\b")

        for (line in lines) {
            if (detectedDob.isEmpty()) {
                val dobMatcher = dobPattern.matcher(line)
                if (dobMatcher.find()) {
                    detectedDob = dobMatcher.group(1)?.replace("-", "/")?.replace(".", "/") ?: ""
                }
            }

            if (detectedExpiry.isEmpty()) {
                val expMatcher = expiryPattern.matcher(line)
                if (expMatcher.find()) {
                    detectedExpiry = expMatcher.group(1)?.replace("-", "/")?.replace(".", "/") ?: ""
                }
            }

            if (detectedName.isEmpty()) {
                val nameMatcher = namePattern.matcher(line)
                if (nameMatcher.find()) {
                    val potentialName = nameMatcher.group(1)?.trim() ?: ""
                    if (potentialName.isNotBlank() && !potentialName.equals("ID", ignoreCase = true) && !potentialName.equals("CARD", ignoreCase = true)) {
                        detectedName = potentialName
                    }
                }
            }

            if (detectedDocNumber.isEmpty()) {
                val numMatcher = docNumPattern.matcher(line)
                if (numMatcher.find()) {
                    detectedDocNumber = numMatcher.group(1)?.trim() ?: ""
                }
            }

            if (detectedCountry.isEmpty()) {
                when {
                    line.contains("FRANCAISE", ignoreCase = true) || line.contains("FRANCE", ignoreCase = true) -> detectedCountry = "France"
                    line.contains("BELGIQUE", ignoreCase = true) || line.contains("BELGIUM", ignoreCase = true) -> detectedCountry = "Belgique"
                    line.contains("CANADA", ignoreCase = true) -> detectedCountry = "Canada"
                    line.contains("MAROC", ignoreCase = true) || line.contains("MOROCCO", ignoreCase = true) -> detectedCountry = "Maroc"
                    line.contains("ALGERIE", ignoreCase = true) || line.contains("ALGERIA", ignoreCase = true) -> detectedCountry = "Algérie"
                    line.contains("TUNISIE", ignoreCase = true) || line.contains("TUNISIA", ignoreCase = true) -> detectedCountry = "Tunisie"
                    line.contains("SENEGAL", ignoreCase = true) -> detectedCountry = "Sénégal"
                    line.contains("COTE D'IVOIRE", ignoreCase = true) || line.contains("CÔTE D'IVOIRE", ignoreCase = true) -> detectedCountry = "Côte d'Ivoire"
                    line.contains("UNITED KINGDOM", ignoreCase = true) || line.contains("BRITISH", ignoreCase = true) -> detectedCountry = "United Kingdom"
                    line.contains("UNITED STATES", ignoreCase = true) || line.contains("USA", ignoreCase = true) -> detectedCountry = "USA"
                }
            }

            if (line.contains("PASSEPORT", ignoreCase = true) || line.contains("PASSPORT", ignoreCase = true)) {
                detectedDocType = "Passport"
            } else if (line.contains("CARTE NATIONALE", ignoreCase = true) || line.contains("IDENTITY CARD", ignoreCase = true) || line.contains("IDENTITE", ignoreCase = true)) {
                detectedDocType = "National ID"
            } else if (line.contains("PERMIS DE CONDUIRE", ignoreCase = true) || line.contains("DRIVING LICENCE", ignoreCase = true) || line.contains("DRIVER LICENSE", ignoreCase = true)) {
                detectedDocType = "Driver License"
            }
        }

        if (detectedDob.isEmpty()) {
            val dateMatcher = genericDatePattern.matcher(rawText)
            if (dateMatcher.find()) {
                detectedDob = dateMatcher.group(1)?.replace("-", "/")?.replace(".", "/") ?: ""
                if (dateMatcher.find() && detectedExpiry.isEmpty()) {
                    detectedExpiry = dateMatcher.group(1)?.replace("-", "/")?.replace(".", "/") ?: ""
                }
            }
        }

        detectedName = detectedName.split(" ")
            .filter { it.isNotBlank() && it.length > 1 }
            .joinToString(" ") { it.lowercase().replaceFirstChar { c -> c.uppercase() } }

        val matchedFields = listOf(
            detectedName.isNotBlank(),
            detectedDocNumber.isNotBlank(),
            detectedDob.isNotBlank(),
            detectedExpiry.isNotBlank(),
            detectedCountry.isNotBlank()
        ).count { it }

        val score = when {
            matchedFields >= 4 -> 0.96f
            matchedFields == 3 -> 0.85f
            matchedFields == 2 -> 0.70f
            matchedFields == 1 -> 0.48f
            else -> 0.25f
        }

        return ExtractedIdCredentials(
            fullName = detectedName,
            dateOfBirth = detectedDob,
            docNumber = detectedDocNumber,
            docType = detectedDocType,
            issuingCountry = detectedCountry,
            expiryDate = detectedExpiry,
            rawText = rawText,
            confidenceConfidenceScore = score
        )
    }
}
