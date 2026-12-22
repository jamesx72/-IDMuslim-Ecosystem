package com.example.utils

import android.util.Log
import com.example.security.EccCryptoEngine
import com.example.security.KeystoreManager
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * Manages unique, ECDSA P-256 cryptographically signed URLs for temporary verification portals.
 * Enables third parties (authorities, event organizers, community partners) to verify
 * ID authenticity without exposing unnecessary personal data by default.
 *
 * Security notes:
 * - Never falls back to unkeyed SHA-256 or hashCode() pseudo-signatures.
 * - Never accepts unsigned URLs (`?id=...`) as valid.
 * - Minimizes PII by default (`includeDob = false`, `includeResidency = false`, `includePhoto = false`).
 */
object VerificationPortalHelper {

    private const val TAG = "VerificationPortal"
    const val BASE_PORTAL_DOMAIN = "https://verify.idmuslim.org"
    const val PORTAL_PATH = "/portal"

    enum class ExpirationPreset(val label: String, val seconds: Long) {
        MINUTES_15("15 Minutes (Scan Unique)", 15 * 60L),
        HOURS_1("1 Heure (Accès Temporaire)", 60 * 60L),
        HOURS_4("4 Heures (Événement / Rassemblement)", 4 * 3600L),
        HOURS_24("24 Heures (Pass Journalier)", 24 * 3600L),
        DAYS_7("7 Jours (Mission / Délégation)", 7 * 86400L)
    }

    data class PortalPayload(
        val memberId: String,
        val fullName: String,
        val verificationStatus: String,
        val communityAffiliation: String,
        val dateOfBirth: String = "",
        val residency: String = "",
        val photoBase64: String? = null,
        val issuedAtSeconds: Long = System.currentTimeMillis() / 1000,
        val expirationSeconds: Long = (System.currentTimeMillis() / 1000) + 900L,
        val nonce: String = UUID.randomUUID().toString().take(12),
        val customFieldsIncluded: Map<String, Boolean> = emptyMap()
    )

    data class GeneratedPortalUrl(
        val url: String,
        val token: String,
        val signature: String,
        val cryptoHash: String,
        val expiresAtSeconds: Long,
        val payload: PortalPayload
    )

    private var currentActivePortal: GeneratedPortalUrl? = null

    private fun buildCanonicalString(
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
        return "v=3.0|id=$id|fn=$fullName|st=$status|cm=$community|dob=$dob|res=$residency|iat=$iat|exp=$exp|nonce=$nonce"
    }

    fun generatePortalUrl(
        memberId: String,
        fullName: String,
        verificationStatus: String,
        community: String = "IDMuslim Global Community",
        dateOfBirth: String = "",
        residency: String = "",
        photoBase64: String? = null,
        durationSeconds: Long = 900L,
        includeDob: Boolean = false,
        includeResidency: Boolean = false,
        includePhoto: Boolean = false,
        includeCommunity: Boolean = true
    ): GeneratedPortalUrl {
        val now = System.currentTimeMillis() / 1000
        val exp = now + durationSeconds.coerceIn(60L, 7 * 86400L)
        val nonce = UUID.randomUUID().toString().replace("-", "").take(16)

        val cleanId = memberId.trim().ifBlank { "IDM-UNKNOWN" }
        val cleanName = fullName.trim().ifBlank { "Membre IDMuslim" }
        val cleanStatus = verificationStatus.trim().ifBlank { "NON_VERIFIED" }
        val sharedCommunity = if (includeCommunity) community.trim() else ""
        val sharedDob = if (includeDob) dateOfBirth.trim() else ""
        val sharedResidency = if (includeResidency) residency.trim() else ""

        val canonicalString = buildCanonicalString(
            id = cleanId,
            fullName = cleanName,
            status = cleanStatus,
            community = sharedCommunity,
            dob = sharedDob,
            residency = sharedResidency,
            iat = now,
            exp = exp,
            nonce = nonce
        )

        val digestHex = try {
            val md = MessageDigest.getInstance("SHA-256")
            md.digest(canonicalString.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            ""
        }

        val signature = KeystoreManager.signData(canonicalString).orEmpty()
        val publicKeyBase64 = if (signature.isNotBlank()) KeystoreManager.getPublicKeyBase64().orEmpty() else ""

        val tokenJson = JSONObject().apply {
            put("id", cleanId)
            put("fn", cleanName)
            put("st", cleanStatus)
            put("cm", sharedCommunity)
            put("dob", sharedDob)
            put("res", sharedResidency)
            put("iat", now)
            put("exp", exp)
            put("nonce", nonce)
            put("sig", signature)
            put("pk", publicKeyBase64)
            put("v", "3.0")
        }

        val base64Token = encodeBase64UrlNoPadding(
            tokenJson.toString().toByteArray(StandardCharsets.UTF_8)
        )

        val fullUrl = "$BASE_PORTAL_DOMAIN$PORTAL_PATH?t=${java.net.URLEncoder.encode(base64Token, "UTF-8")}"

        val payload = PortalPayload(
            memberId = cleanId,
            fullName = cleanName,
            verificationStatus = cleanStatus,
            communityAffiliation = sharedCommunity,
            dateOfBirth = sharedDob,
            residency = sharedResidency,
            photoBase64 = if (includePhoto) photoBase64 else null,
            issuedAtSeconds = now,
            expirationSeconds = exp,
            nonce = nonce,
            customFieldsIncluded = mapOf(
                "dob" to includeDob,
                "res" to includeResidency,
                "photo" to includePhoto,
                "community" to includeCommunity
            )
        )

        val generated = GeneratedPortalUrl(
            url = fullUrl,
            token = base64Token,
            signature = signature,
            cryptoHash = if (digestHex.isNotEmpty()) "SHA256:${digestHex.take(16).uppercase()}" else "UNAVAILABLE",
            expiresAtSeconds = exp,
            payload = payload
        )

        currentActivePortal = generated
        return generated
    }

    fun getOrCreateActivePortal(
        memberId: String,
        fullName: String,
        verificationStatus: String,
        community: String = "IDMuslim Global Community"
    ): GeneratedPortalUrl {
        val current = currentActivePortal
        val now = System.currentTimeMillis() / 1000
        if (current != null && current.expiresAtSeconds > now + 30 && current.payload.memberId == memberId && current.signature.isNotBlank()) {
            return current
        }
        return generatePortalUrl(
            memberId = memberId,
            fullName = fullName,
            verificationStatus = verificationStatus,
            community = community,
            durationSeconds = 900L
        )
    }

    fun parseVerificationUrl(rawUrlOrToken: String): ParsedPortalResult? {
        try {
            val input = rawUrlOrToken.trim()
            if (input.isEmpty()) return null

            var tokenStr: String? = null
            if (input.startsWith("http://", ignoreCase = true)) {
                return ParsedPortalResult(
                    isValid = false,
                    isExpired = false,
                    memberId = "UNKNOWN",
                    fullName = "URL non sécurisée",
                    status = "INSECURE_HTTP_REJECTED",
                    community = "",
                    dateOfBirth = "",
                    residency = "",
                    issuedAtSeconds = 0L,
                    expiresAtSeconds = 0L,
                    signature = "",
                    rawToken = rawUrlOrToken
                )
            }
            if (input.startsWith("https://", ignoreCase = true)) {
                val parsedUri = java.net.URI(input)
                if (!parsedUri.host.equals("verify.idmuslim.org", ignoreCase = true)) {
                    return ParsedPortalResult(
                        isValid = false,
                        isExpired = false,
                        memberId = "UNKNOWN",
                        fullName = "Domaine non autorisé",
                        status = "UNTRUSTED_HOST",
                        community = "",
                        dateOfBirth = "",
                        residency = "",
                        issuedAtSeconds = 0L,
                        expiresAtSeconds = 0L,
                        signature = "",
                        rawToken = rawUrlOrToken
                    )
                }
                val query = parsedUri.rawQuery.orEmpty()
                val params = query.split("&").mapNotNull { param ->
                    if (param.isBlank()) return@mapNotNull null
                    val parts = param.split("=", limit = 2)
                    if (parts.size == 2) {
                        java.net.URLDecoder.decode(parts[0], "UTF-8") to java.net.URLDecoder.decode(parts[1], "UTF-8")
                    } else null
                }.toMap()
                tokenStr = params["t"]
                if (tokenStr.isNullOrBlank()) {
                    return ParsedPortalResult(
                        isValid = false,
                        isExpired = false,
                        memberId = params["id"].orEmpty().ifBlank { "UNKNOWN" },
                        fullName = "Jeton non signé",
                        status = "SIGNATURE_MISSING",
                        community = "",
                        dateOfBirth = "",
                        residency = "",
                        issuedAtSeconds = 0L,
                        expiresAtSeconds = 0L,
                        signature = "",
                        rawToken = rawUrlOrToken
                    )
                }
            } else if (input.startsWith("{") && input.endsWith("}")) {
                val json = JSONObject(input)
                return parseJsonToResult(json)
            } else {
                tokenStr = input
            }

            val decodedBytes = decodeBase64Flexible(tokenStr)
            val json = JSONObject(String(decodedBytes, StandardCharsets.UTF_8))
            return parseJsonToResult(json)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse verification portal payload: ${e.javaClass.simpleName}")
        }
        return null
    }

    private fun parseJsonToResult(json: JSONObject): ParsedPortalResult {
        val now = System.currentTimeMillis() / 1000
        val exp = json.optLong("exp", 0L)
        val iat = json.optLong("iat", 0L)
        val memberId = json.optString("id", "")
        val fullName = json.optString("fn", "")
        val status = json.optString("st", "")
        val community = json.optString("cm", "")
        val dob = json.optString("dob", "")
        val residency = json.optString("res", "")
        val nonce = json.optString("nonce", "")
        val sig = json.optString("sig", "")
        val pubKey = json.optString("pk", "")
        val version = json.optString("v", "")

        val hasValidTimestamps = iat > 0L && exp > iat && iat <= now + 60L
        val isExpired = exp <= 0L || now > exp

        val isSignatureValid = if (
            version == "3.0" &&
            sig.isNotBlank() &&
            pubKey.isNotBlank() &&
            memberId.isNotBlank() &&
            nonce.isNotBlank() &&
            hasValidTimestamps
        ) {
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
            KeystoreManager.verifyWithPublicKeyBase64(canonical, sig, pubKey)
        } else {
            false
        }

        val isValid = !isExpired && isSignatureValid

        return ParsedPortalResult(
            isValid = isValid,
            isExpired = isExpired,
            memberId = memberId.ifBlank { "IDM-UNKNOWN" },
            fullName = fullName.ifBlank { "Membre IDMuslim" },
            status = when {
                isExpired -> "EXPIRED"
                !isSignatureValid -> "INVALID_SIGNATURE"
                else -> status.ifBlank { "NON_VERIFIED" }
            },
            community = community,
            dateOfBirth = dob,
            residency = residency,
            issuedAtSeconds = iat,
            expiresAtSeconds = exp,
            signature = sig,
            rawToken = json.toString()
        )
    }

    data class ParsedPortalResult(
        val isValid: Boolean,
        val isExpired: Boolean,
        val memberId: String,
        val fullName: String,
        val status: String,
        val community: String,
        val dateOfBirth: String,
        val residency: String,
        val issuedAtSeconds: Long,
        val expiresAtSeconds: Long,
        val signature: String,
        val rawToken: String
    )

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
