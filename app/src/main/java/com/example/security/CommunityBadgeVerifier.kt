package com.example.security

/**
 * Cryptographic verification state for a member's verified community badge.
 */
enum class CommunityBadgeState {
    VERIFIED_PROOF,
    PENDING_VERIFICATION,
    REVOKED_OR_SUSPENDED,
    UNATTESTED_NO_COMMUNITY,
    PROOF_FAILED
}

/**
 * Verified community badge attestation backed by real ECDSA P-256 (SHA256withECDSA)
 * proof generation and immediate offline signature re-verification.
 */
data class CommunityBadgeProof(
    val state: CommunityBadgeState,
    val communityName: String,
    val memberId: String,
    val tier: String = "STANDARD",
    val algorithm: String = "ECDSA P-256 (SHA256withECDSA)",
    val protocolVersion: String = OfflineIdentityQrCodec.PROTOCOL_VERSION,
    val keyFingerprintSha256: String = "",
    val nonce: String = "",
    val issuedAtSeconds: Long = 0L,
    val expiresAtSeconds: Long = 0L,
    val signaturePreview: String = "",
    val signedTokenUrl: String = "",
    val verdict: OfflineVerificationVerdict? = null,
    val detailFr: String = "",
    val detailEn: String = ""
) {
    val isProofVerified: Boolean
        get() = state == CommunityBadgeState.VERIFIED_PROOF
}

/**
 * Generates and cryptographically verifies community badge attestations using the
 * canonical AndroidKeyStore ECDSA P-256 stack ([OfflineIdentityQrCodec] + [KeystoreManager]).
 *
 * Security invariant: never returns [CommunityBadgeState.VERIFIED_PROOF] unless
 * the member is verified, active, affiliated with a non-blank community, AND the
 * ECDSA P-256 signature verifies against this device's Keystore public key.
 */
object CommunityBadgeVerifier {

    fun evaluateAndVerify(
        memberId: String,
        fullName: String,
        communityAffiliation: String,
        verificationStatus: String,
        isVerified: Boolean,
        isAccountSuspended: Boolean,
        tier: String = "STANDARD",
        nowSeconds: Long = System.currentTimeMillis() / 1000L
    ): CommunityBadgeProof {
        val cleanId = memberId.trim()
        val cleanCommunity = communityAffiliation.trim()
        val cleanTier = tier.trim().ifBlank { "STANDARD" }

        if (isAccountSuspended || OfflineIdentityQrCodec.isRevokedOrSuspended(verificationStatus)) {
            return CommunityBadgeProof(
                state = CommunityBadgeState.REVOKED_OR_SUSPENDED,
                communityName = cleanCommunity,
                memberId = cleanId,
                tier = cleanTier,
                verdict = OfflineVerificationVerdict.REVOKED_OR_SUSPENDED,
                detailFr = "Ce badge communautaire est suspendu ou révoqué.",
                detailEn = "This community badge is suspended or revoked."
            )
        }

        if (!isVerified) {
            return CommunityBadgeProof(
                state = CommunityBadgeState.PENDING_VERIFICATION,
                communityName = cleanCommunity,
                memberId = cleanId,
                tier = cleanTier,
                detailFr = "Finalisez la vérification de votre identité pour obtenir une preuve cryptographique.",
                detailEn = "Complete identity verification to obtain a cryptographic community proof."
            )
        }

        if (cleanCommunity.isBlank()) {
            return CommunityBadgeProof(
                state = CommunityBadgeState.UNATTESTED_NO_COMMUNITY,
                communityName = "",
                memberId = cleanId,
                tier = cleanTier,
                detailFr = "Renseignez votre affiliation communautaire pour générer une attestation signée.",
                detailEn = "Add your community affiliation to generate a signed attestation."
            )
        }

        val issuedResult = OfflineIdentityQrCodec.issueSignedQr(
            memberId = cleanId,
            fullName = fullName.ifBlank { "Membre IDMuslim" },
            verificationStatus = verificationStatus.ifBlank { "VERIFIED" },
            isVerified = true,
            isAccountSuspended = false,
            community = cleanCommunity,
            disclosure = OfflineQrDisclosure(
                includeCommunity = true,
                includeDob = false,
                includeResidency = false
            ),
            validity = OfflineQrValidity.OFFLINE_24H,
            nowSeconds = nowSeconds
        )

        val issuedQr = issuedResult.getOrElse { err ->
            return CommunityBadgeProof(
                state = CommunityBadgeState.PROOF_FAILED,
                communityName = cleanCommunity,
                memberId = cleanId,
                tier = cleanTier,
                verdict = OfflineVerificationVerdict.INVALID_SIGNATURE,
                detailFr = "Signature ECDSA P-256 impossible (${err.javaClass.simpleName}).",
                detailEn = "ECDSA P-256 signing unavailable (${err.javaClass.simpleName})."
            )
        }

        val verification = OfflineIdentityQrCodec.verify(
            rawInput = issuedQr.qrContent,
            nowSeconds = nowSeconds
        )

        val matchesExpectedFields = verification.memberId == cleanId &&
            verification.community == cleanCommunity

        return if (verification.verdict == OfflineVerificationVerdict.VALID_DEVICE_KEY && matchesExpectedFields) {
            CommunityBadgeProof(
                state = CommunityBadgeState.VERIFIED_PROOF,
                communityName = cleanCommunity,
                memberId = cleanId,
                tier = cleanTier,
                keyFingerprintSha256 = verification.publicKeyFingerprint.ifBlank { issuedQr.publicKeyFingerprint },
                nonce = issuedQr.nonce,
                issuedAtSeconds = issuedQr.issuedAtSeconds,
                expiresAtSeconds = issuedQr.expiresAtSeconds,
                signaturePreview = formatSignaturePreview(issuedQr.signatureBase64),
                signedTokenUrl = issuedQr.qrContent,
                verdict = verification.verdict,
                detailFr = "Attestation communautaire signée et vérifiée par Android Keystore (ECDSA P-256).",
                detailEn = "Community attestation signed and verified via Android Keystore (ECDSA P-256)."
            )
        } else {
            CommunityBadgeProof(
                state = CommunityBadgeState.PROOF_FAILED,
                communityName = cleanCommunity,
                memberId = cleanId,
                tier = cleanTier,
                keyFingerprintSha256 = verification.publicKeyFingerprint.ifBlank { issuedQr.publicKeyFingerprint },
                nonce = issuedQr.nonce,
                issuedAtSeconds = issuedQr.issuedAtSeconds,
                expiresAtSeconds = issuedQr.expiresAtSeconds,
                verdict = verification.verdict,
                detailFr = verification.reasonFr.ifBlank { "La preuve cryptographique n'a pas pu être validée." },
                detailEn = verification.reasonEn.ifBlank { "The cryptographic proof could not be validated." }
            )
        }
    }

    /**
     * Verifies an existing signed community badge token URL, compact token, or JSON payload
     * against the expected memberId and community affiliation.
     */
    fun verifyExistingToken(
        rawToken: String,
        expectedMemberId: String,
        expectedCommunity: String,
        tier: String = "STANDARD",
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
        trustedDevicePublicKeyBase64: String? = KeystoreManager.getPublicKeyBase64()
    ): CommunityBadgeProof {
        val cleanMemberId = expectedMemberId.trim()
        val cleanCommunity = expectedCommunity.trim()
        val result = OfflineIdentityQrCodec.verify(
            rawInput = rawToken,
            nowSeconds = nowSeconds,
            trustedDevicePublicKeyBase64 = trustedDevicePublicKeyBase64
        )

        if (result.verdict == OfflineVerificationVerdict.REVOKED_OR_SUSPENDED) {
            return CommunityBadgeProof(
                state = CommunityBadgeState.REVOKED_OR_SUSPENDED,
                communityName = cleanCommunity.ifBlank { result.community },
                memberId = cleanMemberId.ifBlank { result.memberId },
                tier = tier,
                keyFingerprintSha256 = result.publicKeyFingerprint,
                nonce = result.nonce,
                issuedAtSeconds = result.issuedAtSeconds,
                expiresAtSeconds = result.expiresAtSeconds,
                verdict = result.verdict,
                detailFr = result.reasonFr,
                detailEn = result.reasonEn
            )
        }

        val matchesIdentity = result.memberId == cleanMemberId &&
            result.community.equals(cleanCommunity, ignoreCase = false)

        return if (result.verdict == OfflineVerificationVerdict.VALID_DEVICE_KEY && matchesIdentity) {
            CommunityBadgeProof(
                state = CommunityBadgeState.VERIFIED_PROOF,
                communityName = result.community,
                memberId = result.memberId,
                tier = tier,
                keyFingerprintSha256 = result.publicKeyFingerprint,
                nonce = result.nonce,
                issuedAtSeconds = result.issuedAtSeconds,
                expiresAtSeconds = result.expiresAtSeconds,
                verdict = result.verdict,
                signedTokenUrl = rawToken,
                detailFr = result.reasonFr,
                detailEn = result.reasonEn
            )
        } else {
            val mismatchFr = if (!matchesIdentity && result.isCryptographicallyValid) {
                "La preuve ne correspond pas au membre ou à la communauté attendue."
            } else result.reasonFr.ifBlank { "Preuve cryptographique invalide." }
            val mismatchEn = if (!matchesIdentity && result.isCryptographicallyValid) {
                "Proof does not match the expected member or community affiliation."
            } else result.reasonEn.ifBlank { "Invalid cryptographic proof." }

            CommunityBadgeProof(
                state = CommunityBadgeState.PROOF_FAILED,
                communityName = cleanCommunity.ifBlank { result.community },
                memberId = cleanMemberId.ifBlank { result.memberId },
                tier = tier,
                keyFingerprintSha256 = result.publicKeyFingerprint,
                nonce = result.nonce,
                issuedAtSeconds = result.issuedAtSeconds,
                expiresAtSeconds = result.expiresAtSeconds,
                verdict = result.verdict,
                detailFr = mismatchFr,
                detailEn = mismatchEn
            )
        }
    }

    internal fun formatSignaturePreview(signatureBase64: String): String {
        val clean = signatureBase64.trim()
        if (clean.length <= 24) return clean
        return "${clean.take(14)}…${clean.takeLast(8)}"
    }
}
