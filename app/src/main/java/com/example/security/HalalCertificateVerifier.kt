package com.example.security

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

enum class HalalVerificationStatus {
    CRYPTO_VERIFIED,
    INTEGRITY_OK_EXTERNAL_KEY,
    UNSIGNED_STRUCTURED_INFO,
    EXTERNAL_PORTAL_UNVERIFIED,
    EXPIRED,
    REVOKED_OR_SUSPENDED,
    INVALID_SIGNATURE,
    MALFORMED
}

enum class HalalPayloadFormat {
    JSON,
    PREFIXED_URI,
    HTTPS_URL,
    UNKNOWN
}

data class HalalCertificateResult(
    val status: HalalVerificationStatus,
    val format: HalalPayloadFormat,
    val isCryptographicallyIntact: Boolean,
    val certificateId: String,
    val establishmentName: String,
    val certifierName: String,
    val category: String,
    val declaredStatus: String,
    val issuedAtMillis: Long?,
    val expiresAtMillis: Long?,
    val sha256Digest: String,
    val publicKeyFingerprint: String?,
    val verificationUrl: String?,
    val reasonFr: String,
    val reasonEn: String,
    val scannedAtMillis: Long,
    val rawPayload: String
)

/**
 * Pure parser and cryptographic integrity verifier for Halal certificate QR codes.
 *
 * Security model:
 * - Never auto-marks an unpinned self-signed payload or bare HTTPS link as fully trusted.
 * - Verifies ECDSA P-256 signatures via [signatureVerifier] (defaults to [KeystoreManager.verifyWithPublicKeyBase64]).
 * - Strictly rejects non-HTTPS URLs (http, javascript, intent, file, data) to prevent phishing/XSS/deep-link abuse.
 * - Computes a deterministic SHA-256 digest of the raw payload for tamper-evident audit logging.
 */
object HalalCertificateVerifier {

    const val MAX_PAYLOAD_LENGTH = 8192

    private val REVOKED_STATUS_VALUES = setOf(
        "REVOKED", "SUSPENDED", "REVOQUE", "REVOKED_BY_CERTIFIER",
        "SUSPENDU", "CANCELLED", "CANCELED", "ANNULE", "WITHDRAWN", "RETIRE"
    )

    private val JSON_TYPE_MARKERS = setOf(
        "HALAL_CERT", "HALAL_CERTIFICATE", "HALAL", "CERT_HALAL", "IDMUSLIM_HALAL"
    )

    private val PREFIXED_HEADERS = listOf(
        "IDMUSLIM:HALAL:",
        "HALAL_CERT:",
        "HALAL:"
    )

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun computeKeyFingerprint(publicKeyBase64: String): String {
        return sha256Hex(publicKeyBase64.trim()).take(16).uppercase(Locale.ROOT)
    }

    fun buildCanonicalPayload(
        certificateId: String,
        establishmentName: String,
        certifierName: String,
        category: String,
        declaredStatus: String,
        issuedAtRaw: String,
        expiresAtRaw: String
    ): String {
        return listOf(
            "HALAL_CERT",
            certificateId.trim(),
            establishmentName.trim(),
            certifierName.trim(),
            category.trim(),
            declaredStatus.trim().uppercase(Locale.ROOT),
            issuedAtRaw.trim(),
            expiresAtRaw.trim()
        ).joinToString("|")
    }

    fun validateHttpsUrl(rawUrl: String?): String? {
        val candidate = rawUrl?.trim().orEmpty()
        if (candidate.isEmpty() || candidate.length > 2048) return null
        return try {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.trim().orEmpty()
            if (scheme == "https" && host.isNotEmpty() && host.contains(".") && !host.contains(" ")) {
                candidate
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parseDateToMillis(raw: String?): Long? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        // Numeric epoch seconds or milliseconds
        trimmed.toLongOrNull()?.let { numeric ->
            return when {
                numeric <= 0L -> null
                numeric < 100_000_000_000L -> numeric * 1000L
                else -> numeric
            }
        }

        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd",
            "dd/MM/yyyy"
        )
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.ROOT).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = sdf.parse(trimmed)
                if (parsed != null) {
                    // Treat date-only formats as end-of-day UTC (23:59:59.999) so valid-until date remains valid all day.
                    return if (pattern == "yyyy-MM-dd" || pattern == "dd/MM/yyyy") {
                        parsed.time + 86_399_999L
                    } else {
                        parsed.time
                    }
                }
            } catch (_: Exception) {
                // Try next format
            }
        }
        return null
    }

    fun verify(
        rawPayload: String,
        nowMillis: Long = System.currentTimeMillis(),
        trustedKeyFingerprints: Set<String> = emptySet(),
        signatureVerifier: (canonical: String, signatureBase64: String, publicKeyBase64: String) -> Boolean = { canonical, sig, pk ->
            try {
                KeystoreManager.verifyWithPublicKeyBase64(canonical, sig, pk)
            } catch (_: Exception) {
                false
            }
        }
    ): HalalCertificateResult {
        val trimmed = rawPayload.trim()
        val digest = sha256Hex(trimmed)

        if (trimmed.isEmpty() || trimmed.length > MAX_PAYLOAD_LENGTH) {
            return malformedResult(
                rawPayload = trimmed.take(256),
                digest = digest,
                nowMillis = nowMillis,
                reasonFr = "Code QR vide ou dépassant la taille maximale autorisée.",
                reasonEn = "QR code is empty or exceeds the maximum allowed size."
            )
        }

        // 1. JSON payload
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            return verifyJsonPayload(trimmed, digest, nowMillis, trustedKeyFingerprints, signatureVerifier)
        }

        // 2. Prefixed structured payload (IDMUSLIM:HALAL:... / HALAL_CERT:... / HALAL:...)
        val matchedPrefix = PREFIXED_HEADERS.firstOrNull { trimmed.startsWith(it, ignoreCase = true) }
        if (matchedPrefix != null) {
            val body = trimmed.substring(matchedPrefix.length).trim()
            return verifyPrefixedPayload(body, trimmed, digest, nowMillis, trustedKeyFingerprints, signatureVerifier)
        }

        // 3. URL payload (only HTTPS allowed; reject http/javascript/intent/file/etc.)
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("http://") || lower.startsWith("javascript:") ||
            lower.startsWith("file:") || lower.startsWith("data:") || lower.startsWith("intent:")
        ) {
            return malformedResult(
                rawPayload = trimmed,
                digest = digest,
                nowMillis = nowMillis,
                reasonFr = "Lien non sécurisé refusé. Seuls les portails HTTPS vérifiables sont acceptés.",
                reasonEn = "Unsafe link rejected. Only verifiable HTTPS portals are allowed."
            )
        }

        if (lower.startsWith("https://")) {
            return verifyHttpsUrlPayload(trimmed, digest, nowMillis)
        }

        return malformedResult(
            rawPayload = trimmed,
            digest = digest,
            nowMillis = nowMillis,
            reasonFr = "Format de certificat halal non reconnu. Scannez un QR JSON, IDMUSLIM:HALAL ou un lien HTTPS officiel.",
            reasonEn = "Unrecognized halal certificate format. Scan a JSON, IDMUSLIM:HALAL, or official HTTPS QR code."
        )
    }

    private fun verifyJsonPayload(
        raw: String,
        digest: String,
        nowMillis: Long,
        trustedKeyFingerprints: Set<String>,
        signatureVerifier: (String, String, String) -> Boolean
    ): HalalCertificateResult {
        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return malformedResult(
                rawPayload = raw,
                digest = digest,
                nowMillis = nowMillis,
                reasonFr = "Contenu JSON invalide ou corrompu.",
                reasonEn = "Invalid or corrupted JSON payload."
            )
        }

        val typeValue = json.optString("type", "").trim().uppercase(Locale.ROOT)
        val certId = firstNonBlank(json, "certId", "certificateId", "id", "numero", "ref")
        val establishment = firstNonBlank(json, "establishment", "establishmentName", "merchant", "product", "name", "etablissement")
        val certifier = firstNonBlank(json, "certifier", "certifierName", "authority", "issuer", "organisme")
        val category = firstNonBlank(json, "category", "scope", "typeProduit", "categorie")
        val declaredStatus = firstNonBlank(json, "status", "statut", "state").ifBlank { "ACTIVE" }.uppercase(Locale.ROOT)
        val issuedAtRaw = firstNonBlank(json, "issuedAt", "iat", "issueDate", "dateEmission")
        val expiresAtRaw = firstNonBlank(json, "expiresAt", "exp", "validUntil", "expiration", "dateExpiration")
        val signature = firstNonBlank(json, "sig", "signature")
        val publicKey = firstNonBlank(json, "pk", "publicKey", "pubKey")
        val urlRaw = firstNonBlank(json, "url", "verifyUrl", "verificationUrl", "portal")
        val explicitCanonical = json.optString("canonical", "").takeIf { it.isNotBlank() }

        val hasHalalMarker = typeValue in JSON_TYPE_MARKERS ||
            certId.isNotBlank() && (certifier.isNotBlank() || establishment.isNotBlank())
        if (!hasHalalMarker) {
            return malformedResult(
                rawPayload = raw,
                digest = digest,
                nowMillis = nowMillis,
                reasonFr = "Ce QR code JSON ne contient pas les champs d'un certificat halal.",
                reasonEn = "This JSON QR code does not contain halal certificate fields."
            )
        }

        val canonical = explicitCanonical ?: buildCanonicalPayload(
            certificateId = certId,
            establishmentName = establishment,
            certifierName = certifier,
            category = category,
            declaredStatus = declaredStatus,
            issuedAtRaw = issuedAtRaw,
            expiresAtRaw = expiresAtRaw
        )

        return evaluateCertificate(
            format = HalalPayloadFormat.JSON,
            rawPayload = raw,
            digest = digest,
            certId = certId,
            establishment = establishment,
            certifier = certifier,
            category = category,
            declaredStatus = declaredStatus,
            issuedAtRaw = issuedAtRaw,
            expiresAtRaw = expiresAtRaw,
            signature = signature,
            publicKey = publicKey,
            canonical = canonical,
            urlRaw = urlRaw,
            nowMillis = nowMillis,
            trustedKeyFingerprints = trustedKeyFingerprints,
            signatureVerifier = signatureVerifier
        )
    }

    private fun verifyPrefixedPayload(
        body: String,
        raw: String,
        digest: String,
        nowMillis: Long,
        trustedKeyFingerprints: Set<String>,
        signatureVerifier: (String, String, String) -> Boolean
    ): HalalCertificateResult {
        if (body.isEmpty()) {
            return malformedResult(
                rawPayload = raw,
                digest = digest,
                nowMillis = nowMillis,
                reasonFr = "En-tête IDMUSLIM:HALAL détecté sans données de certificat.",
                reasonEn = "IDMUSLIM:HALAL header found with no certificate data."
            )
        }

        // Key-value format (e.g., certId=HAL-2026-01;establishment=Boucherie;certifier=AVS;exp=2027-01-01)
        val map = mutableMapOf<String, String>()
        if (body.contains("=")) {
            val parts = body.split(";", "&", "|")
            parts.forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) {
                    val k = part.substring(0, idx).trim().lowercase(Locale.ROOT)
                    val v = part.substring(idx + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
                }
            }
        } else {
            // Colon-delimited shorthand: CERT_ID:ESTABLISHMENT:CERTIFIER:EXPIRY[:STATUS[:SIG[:PK]]]
            val parts = body.split(":")
            if (parts.isNotEmpty()) map["certid"] = parts[0].trim()
            if (parts.size > 1) map["establishment"] = parts[1].trim()
            if (parts.size > 2) map["certifier"] = parts[2].trim()
            if (parts.size > 3) map["exp"] = parts[3].trim()
            if (parts.size > 4) map["status"] = parts[4].trim()
            if (parts.size > 5) map["sig"] = parts[5].trim()
            if (parts.size > 6) map["pk"] = parts[6].trim()
        }

        val certId = map["certid"] ?: map["id"] ?: map["ref"].orEmpty()
        val establishment = map["establishment"] ?: map["merchant"] ?: map["name"] ?: map["product"].orEmpty()
        val certifier = map["certifier"] ?: map["authority"] ?: map["issuer"].orEmpty()
        val category = map["category"] ?: map["scope"].orEmpty()
        val declaredStatus = (map["status"] ?: map["statut"] ?: "ACTIVE").uppercase(Locale.ROOT)
        val issuedAtRaw = map["iat"] ?: map["issuedat"].orEmpty()
        val expiresAtRaw = map["exp"] ?: map["expiresat"] ?: map["validuntil"].orEmpty()
        val signature = map["sig"] ?: map["signature"].orEmpty()
        val publicKey = map["pk"] ?: map["publickey"].orEmpty()
        val urlRaw = map["url"] ?: map["verifyurl"].orEmpty()

        if (certId.isBlank() && establishment.isBlank()) {
            return malformedResult(
                rawPayload = raw,
                digest = digest,
                nowMillis = nowMillis,
                reasonFr = "Identifiant de certificat manquant dans le code scanné.",
                reasonEn = "Certificate identifier is missing from the scanned code."
            )
        }

        val canonical = buildCanonicalPayload(
            certificateId = certId,
            establishmentName = establishment,
            certifierName = certifier,
            category = category,
            declaredStatus = declaredStatus,
            issuedAtRaw = issuedAtRaw,
            expiresAtRaw = expiresAtRaw
        )

        return evaluateCertificate(
            format = HalalPayloadFormat.PREFIXED_URI,
            rawPayload = raw,
            digest = digest,
            certId = certId,
            establishment = establishment,
            certifier = certifier,
            category = category,
            declaredStatus = declaredStatus,
            issuedAtRaw = issuedAtRaw,
            expiresAtRaw = expiresAtRaw,
            signature = signature,
            publicKey = publicKey,
            canonical = canonical,
            urlRaw = urlRaw,
            nowMillis = nowMillis,
            trustedKeyFingerprints = trustedKeyFingerprints,
            signatureVerifier = signatureVerifier
        )
    }

    private fun verifyHttpsUrlPayload(
        raw: String,
        digest: String,
        nowMillis: Long
    ): HalalCertificateResult {
        val validUrl = validateHttpsUrl(raw)
            ?: return malformedResult(
                rawPayload = raw,
                digest = digest,
                nowMillis = nowMillis,
                reasonFr = "URL HTTPS invalide ou malformée.",
                reasonEn = "Invalid or malformed HTTPS URL."
            )

        val uri = URI(validUrl)
        val host = uri.host.orEmpty()
        val queryMap = mutableMapOf<String, String>()
        uri.rawQuery?.split("&")?.forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = pair.substring(0, idx).lowercase(Locale.ROOT)
                val value = java.net.URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                queryMap[key] = value
            }
        }
        val certId = queryMap["certid"] ?: queryMap["cert"] ?: queryMap["id"] ?: queryMap["ref"].orEmpty()
        val establishment = queryMap["name"] ?: queryMap["establishment"].orEmpty()
        val expRaw = queryMap["exp"] ?: queryMap["expiresat"].orEmpty()
        val expMillis = parseDateToMillis(expRaw)

        if (expMillis != null && expMillis < nowMillis) {
            return HalalCertificateResult(
                status = HalalVerificationStatus.EXPIRED,
                format = HalalPayloadFormat.HTTPS_URL,
                isCryptographicallyIntact = false,
                certificateId = certId.ifBlank { "—" },
                establishmentName = establishment.ifBlank { host },
                certifierName = host,
                category = "Portail externe",
                declaredStatus = "EXPIRED",
                issuedAtMillis = null,
                expiresAtMillis = expMillis,
                sha256Digest = digest,
                publicKeyFingerprint = null,
                verificationUrl = validUrl,
                reasonFr = "La date d'expiration mentionnée dans le lien est dépassée.",
                reasonEn = "The expiration date listed in this link has passed.",
                scannedAtMillis = nowMillis,
                rawPayload = raw
            )
        }

        return HalalCertificateResult(
            status = HalalVerificationStatus.EXTERNAL_PORTAL_UNVERIFIED,
            format = HalalPayloadFormat.HTTPS_URL,
            isCryptographicallyIntact = false,
            certificateId = certId.ifBlank { "—" },
            establishmentName = establishment.ifBlank { "Vérification via portail externe" },
            certifierName = host,
            category = "Lien HTTPS",
            declaredStatus = "EXTERNAL",
            issuedAtMillis = null,
            expiresAtMillis = expMillis,
            sha256Digest = digest,
            publicKeyFingerprint = null,
            verificationUrl = validUrl,
            reasonFr = "Lien HTTPS valide vers $host. Aucune signature locale présente : vérifiez le certificat directement sur le portail officiel.",
            reasonEn = "Valid HTTPS link to $host. No local signature present: confirm the certificate directly on the official portal.",
            scannedAtMillis = nowMillis,
            rawPayload = raw
        )
    }

    private fun evaluateCertificate(
        format: HalalPayloadFormat,
        rawPayload: String,
        digest: String,
        certId: String,
        establishment: String,
        certifier: String,
        category: String,
        declaredStatus: String,
        issuedAtRaw: String,
        expiresAtRaw: String,
        signature: String,
        publicKey: String,
        canonical: String,
        urlRaw: String,
        nowMillis: Long,
        trustedKeyFingerprints: Set<String>,
        signatureVerifier: (String, String, String) -> Boolean
    ): HalalCertificateResult {
        val issuedAtMillis = parseDateToMillis(issuedAtRaw)
        val expiresAtMillis = parseDateToMillis(expiresAtRaw)
        val safeUrl = validateHttpsUrl(urlRaw)
        val keyFingerprint = if (publicKey.isNotBlank()) computeKeyFingerprint(publicKey) else null

        val hasSignature = signature.isNotBlank() || publicKey.isNotBlank()
        val sigVerified = if (signature.isNotBlank() && publicKey.isNotBlank()) {
            signatureVerifier(canonical, signature, publicKey)
        } else {
            false
        }

        // Priority 1: Explicit cryptographic signature failure
        if (hasSignature && !sigVerified) {
            return HalalCertificateResult(
                status = HalalVerificationStatus.INVALID_SIGNATURE,
                format = format,
                isCryptographicallyIntact = false,
                certificateId = certId.ifBlank { "—" },
                establishmentName = establishment.ifBlank { "Non renseigné" },
                certifierName = certifier.ifBlank { "Non renseigné" },
                category = category.ifBlank { "Non précisé" },
                declaredStatus = declaredStatus,
                issuedAtMillis = issuedAtMillis,
                expiresAtMillis = expiresAtMillis,
                sha256Digest = digest,
                publicKeyFingerprint = keyFingerprint,
                verificationUrl = safeUrl,
                reasonFr = "Signature cryptographique invalide ou incomplète. Ce certificat a peut-être été modifié.",
                reasonEn = "Cryptographic signature is invalid or incomplete. This certificate may have been tampered with.",
                scannedAtMillis = nowMillis,
                rawPayload = rawPayload
            )
        }

        // Priority 2: Revoked / suspended status
        if (declaredStatus in REVOKED_STATUS_VALUES) {
            return HalalCertificateResult(
                status = HalalVerificationStatus.REVOKED_OR_SUSPENDED,
                format = format,
                isCryptographicallyIntact = sigVerified,
                certificateId = certId.ifBlank { "—" },
                establishmentName = establishment.ifBlank { "Non renseigné" },
                certifierName = certifier.ifBlank { "Non renseigné" },
                category = category.ifBlank { "Non précisé" },
                declaredStatus = declaredStatus,
                issuedAtMillis = issuedAtMillis,
                expiresAtMillis = expiresAtMillis,
                sha256Digest = digest,
                publicKeyFingerprint = keyFingerprint,
                verificationUrl = safeUrl,
                reasonFr = "Ce certificat halal est déclaré révoqué ou suspendu ($declaredStatus).",
                reasonEn = "This halal certificate is marked revoked or suspended ($declaredStatus).",
                scannedAtMillis = nowMillis,
                rawPayload = rawPayload
            )
        }

        // Priority 3: Expired certificate
        if (expiresAtMillis != null && expiresAtMillis < nowMillis) {
            return HalalCertificateResult(
                status = HalalVerificationStatus.EXPIRED,
                format = format,
                isCryptographicallyIntact = sigVerified,
                certificateId = certId.ifBlank { "—" },
                establishmentName = establishment.ifBlank { "Non renseigné" },
                certifierName = certifier.ifBlank { "Non renseigné" },
                category = category.ifBlank { "Non précisé" },
                declaredStatus = "EXPIRED",
                issuedAtMillis = issuedAtMillis,
                expiresAtMillis = expiresAtMillis,
                sha256Digest = digest,
                publicKeyFingerprint = keyFingerprint,
                verificationUrl = safeUrl,
                reasonFr = "La période de validité de ce certificat halal est expirée.",
                reasonEn = "This halal certificate has expired.",
                scannedAtMillis = nowMillis,
                rawPayload = rawPayload
            )
        }

        // Priority 4: Signature verified
        if (sigVerified) {
            val isPinned = keyFingerprint != null &&
                trustedKeyFingerprints.any { it.equals(keyFingerprint, ignoreCase = true) }

            return if (isPinned) {
                HalalCertificateResult(
                    status = HalalVerificationStatus.CRYPTO_VERIFIED,
                    format = format,
                    isCryptographicallyIntact = true,
                    certificateId = certId.ifBlank { "—" },
                    establishmentName = establishment.ifBlank { "Non renseigné" },
                    certifierName = certifier.ifBlank { "Autorité épinglée" },
                    category = category.ifBlank { "Certificat halal" },
                    declaredStatus = declaredStatus,
                    issuedAtMillis = issuedAtMillis,
                    expiresAtMillis = expiresAtMillis,
                    sha256Digest = digest,
                    publicKeyFingerprint = keyFingerprint,
                    verificationUrl = safeUrl,
                    reasonFr = "Signature ECDSA P-256 valide et clé émettrice reconnue. Certificat intègre et en cours de validité.",
                    reasonEn = "Valid ECDSA P-256 signature from a recognized issuer key. Certificate is intact and valid.",
                    scannedAtMillis = nowMillis,
                    rawPayload = rawPayload
                )
            } else {
                HalalCertificateResult(
                    status = HalalVerificationStatus.INTEGRITY_OK_EXTERNAL_KEY,
                    format = format,
                    isCryptographicallyIntact = true,
                    certificateId = certId.ifBlank { "—" },
                    establishmentName = establishment.ifBlank { "Non renseigné" },
                    certifierName = certifier.ifBlank { "Organisme externe" },
                    category = category.ifBlank { "Certificat halal" },
                    declaredStatus = declaredStatus,
                    issuedAtMillis = issuedAtMillis,
                    expiresAtMillis = expiresAtMillis,
                    sha256Digest = digest,
                    publicKeyFingerprint = keyFingerprint,
                    verificationUrl = safeUrl,
                    reasonFr = "Signature intacte avec une clé publique externe non épinglée. Vérifiez l'empreinte de l'organisme certificateur ou son portail officiel.",
                    reasonEn = "Signature is intact using an unpinned external public key. Verify the certifier fingerprint or official portal.",
                    scannedAtMillis = nowMillis,
                    rawPayload = rawPayload
                )
            }
        }

        // Priority 5: Structured info without signature
        return HalalCertificateResult(
            status = HalalVerificationStatus.UNSIGNED_STRUCTURED_INFO,
            format = format,
            isCryptographicallyIntact = false,
            certificateId = certId.ifBlank { "—" },
            establishmentName = establishment.ifBlank { "Non renseigné" },
            certifierName = certifier.ifBlank { "Non renseigné" },
            category = category.ifBlank { "Certificat halal" },
            declaredStatus = declaredStatus,
            issuedAtMillis = issuedAtMillis,
            expiresAtMillis = expiresAtMillis,
            sha256Digest = digest,
            publicKeyFingerprint = null,
            verificationUrl = safeUrl,
            reasonFr = "Informations de certificat lisibles mais aucune signature cryptographique présente. Confirmez la validité auprès de l'organisme émetteur.",
            reasonEn = "Certificate details parsed, but no cryptographic signature is present. Confirm validity with the issuing certifier.",
            scannedAtMillis = nowMillis,
            rawPayload = rawPayload
        )
    }

    private fun malformedResult(
        rawPayload: String,
        digest: String,
        nowMillis: Long,
        reasonFr: String,
        reasonEn: String
    ): HalalCertificateResult {
        return HalalCertificateResult(
            status = HalalVerificationStatus.MALFORMED,
            format = HalalPayloadFormat.UNKNOWN,
            isCryptographicallyIntact = false,
            certificateId = "—",
            establishmentName = "—",
            certifierName = "—",
            category = "—",
            declaredStatus = "INVALID",
            issuedAtMillis = null,
            expiresAtMillis = null,
            sha256Digest = digest,
            publicKeyFingerprint = null,
            verificationUrl = null,
            reasonFr = reasonFr,
            reasonEn = reasonEn,
            scannedAtMillis = nowMillis,
            rawPayload = rawPayload
        )
    }

    private fun firstNonBlank(json: JSONObject, vararg keys: String): String {
        for (key in keys) {
            if (json.has(key) && !json.isNull(key)) {
                val value = json.optString(key, "").trim()
                if (value.isNotEmpty()) return value
            }
        }
        return ""
    }
}
