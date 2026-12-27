package com.example

import com.example.security.HalalCertificateVerifier
import com.example.security.HalalPayloadFormat
import com.example.security.HalalVerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HalalCertificateVerifierTest {

    // Fixed UTC reference: 2026-06-15T12:00:00Z
    private val fixedNowMillis = 1_781_524_800_000L

    @Test
    fun `json certificate with valid pinned signature returns CRYPTO_VERIFIED`() {
        val pk = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtestkey"
        val fingerprint = HalalCertificateVerifier.computeKeyFingerprint(pk)
        val payload = """
            {
              "type": "HALAL_CERT",
              "certId": "HAL-2026-0042",
              "establishment": "Boucherie Al-Baraka",
              "certifier": "Organisme Exemple",
              "category": "Viandes & Volailles",
              "status": "ACTIVE",
              "issuedAt": "2026-01-01",
              "expiresAt": "2027-01-01",
              "pk": "$pk",
              "sig": "MEUCIQDvalid",
              "url": "https://verify.example.org/cert/HAL-2026-0042"
            }
        """.trimIndent()

        val result = HalalCertificateVerifier.verify(
            rawPayload = payload,
            nowMillis = fixedNowMillis,
            trustedKeyFingerprints = setOf(fingerprint),
            signatureVerifier = { canonical, sig, pub ->
                canonical.contains("HAL-2026-0042") && sig == "MEUCIQDvalid" && pub == pk
            }
        )

        assertEquals(HalalVerificationStatus.CRYPTO_VERIFIED, result.status)
        assertEquals(HalalPayloadFormat.JSON, result.format)
        assertTrue(result.isCryptographicallyIntact)
        assertEquals("HAL-2026-0042", result.certificateId)
        assertEquals("Boucherie Al-Baraka", result.establishmentName)
        assertEquals(fingerprint, result.publicKeyFingerprint)
        assertEquals("https://verify.example.org/cert/HAL-2026-0042", result.verificationUrl)
        assertEquals(64, result.sha256Digest.length)
    }

    @Test
    fun `json certificate with valid unpinned external key warns INTEGRITY_OK_EXTERNAL_KEY`() {
        val payload = """
            {
              "type": "HALAL_CERT",
              "certId": "HAL-2026-0099",
              "establishment": "Restaurant Medina",
              "certifier": "Externe Cert",
              "expiresAt": "2027-12-31",
              "pk": "unpinnedPublicKeyBase64",
              "sig": "validSigBase64"
            }
        """.trimIndent()

        val result = HalalCertificateVerifier.verify(
            rawPayload = payload,
            nowMillis = fixedNowMillis,
            trustedKeyFingerprints = emptySet(),
            signatureVerifier = { _, _, _ -> true }
        )

        assertEquals(HalalVerificationStatus.INTEGRITY_OK_EXTERNAL_KEY, result.status)
        assertTrue(result.isCryptographicallyIntact)
        assertNotNull(result.publicKeyFingerprint)
    }

    @Test
    fun `json certificate with failed signature returns INVALID_SIGNATURE`() {
        val payload = """
            {
              "type": "HALAL_CERT",
              "certId": "HAL-2026-TAMPER",
              "establishment": "Fake Shop",
              "certifier": "AVS",
              "expiresAt": "2027-12-31",
              "pk": "someKey",
              "sig": "tamperedSig"
            }
        """.trimIndent()

        val result = HalalCertificateVerifier.verify(
            rawPayload = payload,
            nowMillis = fixedNowMillis,
            signatureVerifier = { _, _, _ -> false }
        )

        assertEquals(HalalVerificationStatus.INVALID_SIGNATURE, result.status)
        assertFalse(result.isCryptographicallyIntact)
    }

    @Test
    fun `expired json certificate returns EXPIRED`() {
        val payload = """
            {
              "type": "HALAL_CERT",
              "certId": "HAL-2024-OLD",
              "establishment": "Épicerie Orient",
              "certifier": "Certifier X",
              "expiresAt": "2025-12-31"
            }
        """.trimIndent()

        val result = HalalCertificateVerifier.verify(
            rawPayload = payload,
            nowMillis = fixedNowMillis
        )

        assertEquals(HalalVerificationStatus.EXPIRED, result.status)
        assertFalse(result.isCryptographicallyIntact)
    }

    @Test
    fun `revoked json certificate returns REVOKED_OR_SUSPENDED`() {
        val payload = """
            {
              "type": "HALAL_CERT",
              "certId": "HAL-2026-REV",
              "establishment": "Snack Exemple",
              "certifier": "Certifier X",
              "status": "REVOKED",
              "expiresAt": "2027-12-31"
            }
        """.trimIndent()

        val result = HalalCertificateVerifier.verify(
            rawPayload = payload,
            nowMillis = fixedNowMillis
        )

        assertEquals(HalalVerificationStatus.REVOKED_OR_SUSPENDED, result.status)
    }

    @Test
    fun `prefixed key value payload parses as UNSIGNED_STRUCTURED_INFO`() {
        val payload = "IDMUSLIM:HALAL:certId=HAL-777;establishment=Boulangerie Salam;certifier=CertifHalal;exp=2027-06-30"

        val result = HalalCertificateVerifier.verify(
            rawPayload = payload,
            nowMillis = fixedNowMillis
        )

        assertEquals(HalalVerificationStatus.UNSIGNED_STRUCTURED_INFO, result.status)
        assertEquals(HalalPayloadFormat.PREFIXED_URI, result.format)
        assertEquals("HAL-777", result.certificateId)
        assertEquals("Boulangerie Salam", result.establishmentName)
        assertEquals("CertifHalal", result.certifierName)
    }

    @Test
    fun `https url returns EXTERNAL_PORTAL_UNVERIFIED and extracts query id`() {
        val url = "https://portal.halal-example.org/verify?certId=HC-55&exp=2027-05-01"

        val result = HalalCertificateVerifier.verify(
            rawPayload = url,
            nowMillis = fixedNowMillis
        )

        assertEquals(HalalVerificationStatus.EXTERNAL_PORTAL_UNVERIFIED, result.status)
        assertEquals(HalalPayloadFormat.HTTPS_URL, result.format)
        assertEquals("HC-55", result.certificateId)
        assertEquals(url, result.verificationUrl)
        assertFalse(result.isCryptographicallyIntact)
    }

    @Test
    fun `unsafe url schemes and malformed inputs are rejected`() {
        assertEquals(
            HalalVerificationStatus.MALFORMED,
            HalalCertificateVerifier.verify("http://insecure.example.org/cert", fixedNowMillis).status
        )
        assertEquals(
            HalalVerificationStatus.MALFORMED,
            HalalCertificateVerifier.verify("javascript:alert(1)", fixedNowMillis).status
        )
        assertEquals(
            HalalVerificationStatus.MALFORMED,
            HalalCertificateVerifier.verify("   ", fixedNowMillis).status
        )
        assertEquals(
            HalalVerificationStatus.MALFORMED,
            HalalCertificateVerifier.verify("random text not a certificate", fixedNowMillis).status
        )
        assertNull(HalalCertificateVerifier.validateHttpsUrl("http://example.org"))
        assertNull(HalalCertificateVerifier.validateHttpsUrl("https://nodot"))
    }
}
