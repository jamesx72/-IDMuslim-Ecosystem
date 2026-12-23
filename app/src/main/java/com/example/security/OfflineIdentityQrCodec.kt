package com.example.security

import com.example.utils.VerificationPortalHelper
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Validity presets for ECDSA P-256 signed digital identity QR codes.
 */
enum class OfflineQrValidity(
    val seconds: Long,
    val labelFr: String,
    val labelEn: String,
    val isRotating: Boolean
) {
    LIVE_30S(30L, "30 s", "30s", true),
    LIVE_60S(60L, "60 s", "60s", true),
    OFFLINE_24H(24L * 3600L, "24 h Hors-ligne", "24h Offline", false)
}

/**
 * Cryptographic verdict returned by [OfflineIdentityQrCodec.verify].
 */
enum class OfflineVerificationVerdict {
    VALID_DEVICE_KEY,
    VALID_EXTERNAL_KEY,
    EXPIRED,
    REVOKED_OR_SUSPENDED,
    INVALID_SIGNATURE,
    UNTRUSTED_SOURCE,
    MISSING_SIGNATURE,
    MALFORMED
}

/**
 * Privacy minimization options for data embedded inside the signed QR payload.
 * Birth date and residency default to false to protect member privacy.
 */
data class OfflineQrDisclosure(
    val includeCommunity: Boolean = true,
    val includeDob: Boolean = false,
    val includeResidency: Boolean = false
)

data class SignedOfflineIdentityQr(
    val qrContent: String,
    val compactToken: String,
    val memberId: String,
    val fullName: String,
    val verificationStatus: String,
    val community: String,
    val dateOfBirth: String,
    val residency: String,
    val issuedAtSeconds: Long,
    val expiresAtSeconds: Long,
    val nonce: String,
    val signatureBase64: String,
    val publicKeyBase64: String,
    val publicKeyFingerprint: String,
    val validity: OfflineQrValidity
)

data class OfflineVerificationResult(
    val verdict: OfflineVerificationVerdict,
    val memberId: String = "",
    val fullName: String = "",
    val status: String = "",
    val community: String = "",
    val dateOfBirth: String = "",
    val residency: String = "",
    val issuedAtSeconds: Long = 0L,
    val expiresAtSeconds: Long = 0L,
    val nonce: String = "",
    val publicKeyFingerprint: String = "",
    val protocolVersion: String = "",
    val reasonFr: String = "",
    val reasonEn: String = ""
) {
    val isCryptographicallyValid: Boolean
        get() = verdict == OfflineVerificationVerdict.VALID_DEVICE_KEY ||
            verdict == OfflineVerificationVerdict.VALID_EXTERNAL_KEY
}

/**
 * Pure API-24+ / JVM-safe ECDSA P-256 QR identity card codec compatible with
 * [VerificationPortalHelper] (protocol v3.0) for offline member verification.
 *
 * Security invariants:
 * - Signs using hardware-backed AndroidKeyStore ECDSA P-256 (`SHA256withECDSA`).
 * - Never embeds placeholder signatures or falls back to unkeyed SHA-256 hashes.
 * - Rejects `http://`, foreign hosts, unsigned URLs (`?id=...`), tampered payloads,
 *   expired tokens, and `SUSPENDED`/`REVOKED` member statuses.
 * - Clearly distinguishes a signature matching this device's Keystore key from a
 *   self-contained external key so offline verifiers never assume unverified CA trust.
 */
object OfflineIdentityQrCodec {

    const val PROTOCOL_VERSION = "3.0"
    const val TRUSTED_HOST = "verify.idmuslim.org"
    const val BASE_URL = VerificationPortalHelper.BASE_PORTAL_DOMAIN + VerificationPortalHelper.PORTAL_PATH

    private const val MAX_CLOCK_SKEW_SECONDS = 60L

    private val REVOKED_STATUS_TOKENS = setOf(
        "SUSPENDED",
        "REVOKED",
        "RÉVOQUÉ",
        "REVOQUE",
        "SUSPENDU",
        "BANNED",
        "DEACTIVATED"
    )

    fun buildCanonicalString(
        id: String,
        fullName: String,
        status: String,
        community: String,
        dob: String,
        residency: String,
        iat: Long,
        exp: Long,
        nonce: String
    ): String {
        return "v=$PROTOCOL_VERSION|id=$id|fn=$fullName|st=$status|cm=$community|dob=$dob|res=$residency|iat=$iat|exp=$exp|nonce=$nonce"
    }

    /**
     * Generates a cryptographically signed QR identity credential for a verified, active member.
     * Returns failure if the member is not verified, is suspended/revoked, or hardware signing fails.
     */
    fun issueSignedQr(
        memberId: String,
        fullName: String,
        verificationStatus: String,
        isVerified: Boolean,
        isAccountSuspended: Boolean,
        community: String = "IDMuslim Global Community",
        dateOfBirth: String = "",
        residency: String = "",
        disclosure: OfflineQrDisclosure = OfflineQrDisclosure(),
        validity: OfflineQrValidity = OfflineQrValidity.OFFLINE_24H,
        nowSeconds: Long = System.currentTimeMillis() / 1000L
    ): Result<SignedOfflineIdentityQr> {
        if (isAccountSuspended || isRevokedOrSuspended(verificationStatus)) {
            return Result.failure(IllegalStateException("REVOKED_OR_SUSPENDED"))
        }
        if (!isVerified) {
            return Result.failure(IllegalStateException("MEMBER_NOT_VERIFIED"))
        }

        val cleanId = memberId.trim().ifBlank { return Result.failure(IllegalArgumentException("MEMBER_ID_EMPTY")) }
        val cleanName = fullName.trim().ifBlank { "Membre IDMuslim" }
        val cleanStatus = verificationStatus.trim().ifBlank { "VERIFIED" }
        val sharedCommunity = if (disclosure.includeCommunity) community.trim() else ""
        val sharedDob = if (disclosure.includeDob) dateOfBirth.trim() else ""
        val sharedResidency = if (disclosure.includeResidency) residency.trim() else ""
        val exp = nowSeconds + validity.seconds
        val nonce = UUID.randomUUID().toString().replace("-", "").take(16)

        val canonical = buildCanonicalString(
            id = cleanId,
            fullName = cleanName,
            status = cleanStatus,
            community = sharedCommunity,
            dob = sharedDob,
            residency = sharedResidency,
            iat = nowSeconds,
            exp = exp,
            nonce = nonce
        )

        val sigB64 = KeystoreManager.signData(canonical)
            ?.takeIf { it.isNotBlank() }
            ?: return Result.failure(SecurityException("ECDSA_SIGNING_UNAVAILABLE"))
        val pubKeyB64 = KeystoreManager.getPublicKeyBase64()
            ?.takeIf { it.isNotBlank() }
            ?: return Result.failure(SecurityException("ECDSA_PUBLIC_KEY_UNAVAILABLE"))
        val fingerprint = EccCryptoEngine.decodePublicKeyBase64(pubKeyB64)
            .map { EccCryptoEngine.publicKeyFingerprintSha256(it) }
            .getOrDefault(KeystoreManager.getSigningKeyFingerprintSha256())

        val json = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("id", cleanId)
            put("fn", cleanName)
            put("st", cleanStatus)
            if (sharedCommunity.isNotEmpty()) put("cm", sharedCommunity)
            if (sharedDob.isNotEmpty()) put("dob", sharedDob)
            if (sharedResidency.isNotEmpty()) put("res", sharedResidency)
            put("iat", nowSeconds)
            put("exp", exp)
            put("nonce", nonce)
            put("sig", sigB64)
            put("pk", pubKeyB64)
        }

        val token = encodeBase64UrlNoPadding(json.toString().toByteArray(StandardCharsets.UTF_8))
        val encodedToken = URLEncoder.encode(token, "UTF-8")
        val qrUrl = "$BASE_URL?t=$encodedToken"

        return Result.success(
            SignedOfflineIdentityQr(
                qrContent = qrUrl,
                compactToken = token,
                memberId = cleanId,
                fullName = cleanName,
                verificationStatus = cleanStatus,
                community = sharedCommunity,
                dateOfBirth = sharedDob,
                residency = sharedResidency,
                issuedAtSeconds = nowSeconds,
                expiresAtSeconds = exp,
                nonce = nonce,
                signatureBase64 = sigB64,
                publicKeyBase64 = pubKeyB64,
                publicKeyFingerprint = fingerprint,
                validity = validity
            )
        )
    }

    /**
     * Verifies a QR URL, Base64URL token, or raw JSON credential completely offline.
     */
    fun verify(
        rawInput: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
        trustedDevicePublicKeyBase64: String? = KeystoreManager.getPublicKeyBase64()
    ): OfflineVerificationResult {
        val input = rawInput.trim()
        if (input.isEmpty()) {
            return OfflineVerificationResult(
                verdict = OfflineVerificationVerdict.MALFORMED,
                reasonFr = "Aucun code ou jeton fourni.",
                reasonEn = "No QR code or token provided."
            )
        }

        val json = when {
            input.startsWith("http://", ignoreCase = true) -> {
                return OfflineVerificationResult(
                    verdict = OfflineVerificationVerdict.UNTRUSTED_SOURCE,
                    reasonFr = "Lien HTTP non sécurisé refusé (HTTPS requis).",
                    reasonEn = "Insecure HTTP link rejected (HTTPS required)."
                )
            }
            input.startsWith("https://", ignoreCase = true) -> {
                val uri = try {
                    URI(input)
                } catch (_: Exception) {
                    return OfflineVerificationResult(
                        verdict = OfflineVerificationVerdict.MALFORMED,
                        reasonFr = "URL de vérification invalide.",
                        reasonEn = "Invalid verification URL."
                    )
                }
                if (!uri.host.equals(TRUSTED_HOST, ignoreCase = true)) {
                    return OfflineVerificationResult(
                        verdict = OfflineVerificationVerdict.UNTRUSTED_SOURCE,
                        reasonFr = "Domaine non autorisé : ${uri.host ?: "inconnu"}.",
                        reasonEn = "Untrusted domain: ${uri.host ?: "unknown"}."
                    )
                }
                val params = parseQueryParams(uri.rawQuery.orEmpty())
                val token = params["t"]
                if (token.isNullOrBlank()) {
                    return OfflineVerificationResult(
                        verdict = OfflineVerificationVerdict.MISSING_SIGNATURE,
                        memberId = params["id"].orEmpty(),
                        reasonFr = "Jeton signé absent de l'URL (les liens non signés sont refusés).",
                        reasonEn = "Signed token missing from URL (unsigned links are rejected)."
                    )
                }
                decodeTokenJson(token)
            }
            input.startsWith("{") && input.endsWith("}") -> {
                try {
                    JSONObject(input)
                } catch (_: Exception) {
                    null
                }
            }
            else -> decodeTokenJson(input)
        } ?: return OfflineVerificationResult(
            verdict = OfflineVerificationVerdict.MALFORMED,
            reasonFr = "Format de jeton illisible ou corrompu.",
            reasonEn = "Unreadable or corrupted token format."
        )

        val version = json.optString("v", "")
        val memberId = json.optString("id", "").trim()
        val fullName = json.optString("fn", "").trim()
        val status = json.optString("st", "").trim()
        val community = json.optString("cm", "").trim()
        val dob = json.optString("dob", "").trim()
        val residency = json.optString("res", "").trim()
        val iat = json.optLong("iat", 0L)
        val exp = json.optLong("exp", 0L)
        val nonce = json.optString("nonce", "").trim()
        val sig = json.optString("sig", "").trim()
        val pubKey = json.optString("pk", "").trim()

        val fingerprint = if (pubKey.isNotBlank()) {
            EccCryptoEngine.decodePublicKeyBase64(pubKey)
                .map { EccCryptoEngine.publicKeyFingerprintSha256(it) }
                .getOrDefault("")
        } else {
            ""
        }

        if (sig.isBlank() || pubKey.isBlank()) {
            return OfflineVerificationResult(
                verdict = OfflineVerificationVerdict.MISSING_SIGNATURE,
                memberId = memberId,
                fullName = fullName,
                status = status,
                community = community,
                dateOfBirth = dob,
                residency = residency,
                issuedAtSeconds = iat,
                expiresAtSeconds = exp,
                nonce = nonce,
                protocolVersion = version,
                reasonFr = "Signature ECDSA P-256 ou clé publique absente.",
                reasonEn = "Missing ECDSA P-256 signature or public key."
            )
        }

        if (version != PROTOCOL_VERSION || memberId.isBlank() || nonce.isBlank() || iat <= 0L || exp <= iat) {
            return OfflineVerificationResult(
                verdict = OfflineVerificationVerdict.MALFORMED,
                memberId = memberId,
                fullName = fullName,
                status = status,
                issuedAtSeconds = iat,
                expiresAtSeconds = exp,
                nonce = nonce,
                publicKeyFingerprint = fingerprint,
                protocolVersion = version,
                reasonFr = "Champs cryptographiques requis incomplets ou version non supportée.",
                reasonEn = "Required cryptographic fields missing or unsupported protocol version."
            )
        }

        val canonical = buildCanonicalString(
            id = memberId,
            fullName = fullName,
            status = status,
            community = community,
            dob = dob,
            residency = residency,
            iat = iat,
            exp = exp,
            nonce = nonce
        )

        val signatureValid = KeystoreManager.verifyWithPublicKeyBase64(canonical, sig, pubKey)
        if (!signatureValid) {
            return OfflineVerificationResult(
                verdict = OfflineVerificationVerdict.INVALID_SIGNATURE,
                memberId = memberId,
                fullName = fullName,
                status = status,
                community = community,
                dateOfBirth = dob,
                residency = residency,
                issuedAtSeconds = iat,
                expiresAtSeconds = exp,
                nonce = nonce,
                publicKeyFingerprint = fingerprint,
                protocolVersion = version,
                reasonFr = "Signature ECDSA P-256 invalide : le contenu a peut-être été altéré.",
                reasonEn = "Invalid ECDSA P-256 signature: payload may have been tampered with."
            )
        }

        if (isRevokedOrSuspended(status)) {
            return OfflineVerificationResult(
                verdict = OfflineVerificationVerdict.REVOKED_OR_SUSPENDED,
                memberId = memberId,
                fullName = fullName,
                status = status,
                community = community,
                dateOfBirth = dob,
                residency = residency,
                issuedAtSeconds = iat,
                expiresAtSeconds = exp,
                nonce = nonce,
                publicKeyFingerprint = fingerprint,
                protocolVersion = version,
                reasonFr = "Cette carte est suspendue ou révoquée.",
                reasonEn = "This identity card is suspended or revoked."
            )
        }

        if (iat > nowSeconds + MAX_CLOCK_SKEW_SECONDS || nowSeconds > exp) {
            return OfflineVerificationResult(
                verdict = OfflineVerificationVerdict.EXPIRED,
                memberId = memberId,
                fullName = fullName,
                status = status,
                community = community,
                dateOfBirth = dob,
                residency = residency,
                issuedAtSeconds = iat,
                expiresAtSeconds = exp,
                nonce = nonce,
                publicKeyFingerprint = fingerprint,
                protocolVersion = version,
                reasonFr = "Jeton expiré ou horloge de l'appareil désynchronisée.",
                reasonEn = "Token expired or device clock is out of sync."
            )
        }

        val matchesThisDeviceKey = !trustedDevicePublicKeyBase64.isNullOrBlank() &&
            pubKey == trustedDevicePublicKeyBase64.trim()

        return if (matchesThisDeviceKey) {
            OfflineVerificationResult(
                verdict = OfflineVerificationVerdict.VALID_DEVICE_KEY,
                memberId = memberId,
                fullName = fullName,
                status = status,
                community = community,
                dateOfBirth = dob,
                residency = residency,
                issuedAtSeconds = iat,
                expiresAtSeconds = exp,
                nonce = nonce,
                publicKeyFingerprint = fingerprint,
                protocolVersion = version,
                reasonFr = "Signature ECDSA P-256 valide et émise par le Keystore de cet appareil.",
                reasonEn = "Valid ECDSA P-256 signature issued by this device's Keystore."
            )
        } else {
            OfflineVerificationResult(
                verdict = OfflineVerificationVerdict.VALID_EXTERNAL_KEY,
                memberId = memberId,
                fullName = fullName,
                status = status,
                community = community,
                dateOfBirth = dob,
                residency = residency,
                issuedAtSeconds = iat,
                expiresAtSeconds = exp,
                nonce = nonce,
                publicKeyFingerprint = fingerprint,
                protocolVersion = version,
                reasonFr = "Signature intègre (clé externe). Vérifiez l'empreinte SHA-256 auprès de l'émetteur.",
                reasonEn = "Signature intact (external key). Confirm the SHA-256 fingerprint with the issuer."
            )
        }
    }

    fun isRevokedOrSuspended(status: String): Boolean {
        val upper = status.trim().uppercase()
        return REVOKED_STATUS_TOKENS.any { upper.contains(it) }
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery.split("&").mapNotNull { entry ->
            if (entry.isBlank()) return@mapNotNull null
            val parts = entry.split("=", limit = 2)
            if (parts.size == 2) {
                runCatching {
                    URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts[1], "UTF-8")
                }.getOrNull()
            } else null
        }.toMap()
    }

    private fun decodeTokenJson(token: String): JSONObject? {
        return try {
            val decoded = decodeBase64Flexible(token)
            JSONObject(String(decoded, StandardCharsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeBase64UrlNoPadding(bytes: ByteArray): String {
        return EccCryptoEngine.Base64Codec.encode(bytes)
            .replace('+', '-')
            .replace('/', '_')
            .trimEnd('=')
    }

    private fun decodeBase64Flexible(raw: String): ByteArray {
        val cleaned = raw.filterNot { it.isWhitespace() }
            .replace('-', '+')
            .replace('_', '/')
        val padLen = (4 - (cleaned.length % 4)) % 4
        val padded = cleaned + "=".repeat(padLen)
        return EccCryptoEngine.Base64Codec.decode(padded)
    }
}
