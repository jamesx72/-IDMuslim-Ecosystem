package com.example

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.security.EccCryptoEngine
import com.example.security.KeystoreManager
import com.example.security.OfflineIdentityQrCodec
import com.example.security.OfflineQrDisclosure
import com.example.security.OfflineQrValidity
import com.example.security.OfflineVerificationVerdict
import com.example.ui.screens.DigitalIdQrContent
import com.example.ui.theme.IDMuslimTheme
import com.example.utils.VerificationPortalHelper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OfflineIdentityQrTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `signed offline qr round trips with default privacy minimization and matches portal helper`() {
        val now = 1_766_000_000L
        val issued = OfflineIdentityQrCodec.issueSignedQr(
            memberId = "IDM-998877",
            fullName = "Youssef Benali",
            verificationStatus = "VERIFIED",
            isVerified = true,
            isAccountSuspended = false,
            community = "Mosquée de Paris",
            dateOfBirth = "1990-05-12",
            residency = "Lyon, France",
            disclosure = OfflineQrDisclosure(), // defaults: community=true, dob=false, residency=false
            validity = OfflineQrValidity.OFFLINE_24H,
            nowSeconds = now
        ).getOrThrow()

        assertTrue(issued.qrContent.startsWith("https://verify.idmuslim.org/portal?t="))
        assertEquals("", issued.dateOfBirth)
        assertEquals("", issued.residency)
        assertEquals("Mosquée de Paris", issued.community)

        val verified = OfflineIdentityQrCodec.verify(
            rawInput = issued.qrContent,
            nowSeconds = now + 300L
        )
        assertEquals(OfflineVerificationVerdict.VALID_DEVICE_KEY, verified.verdict)
        assertTrue(verified.isCryptographicallyValid)
        assertEquals("IDM-998877", verified.memberId)
        assertEquals("Youssef Benali", verified.fullName)
        assertEquals("", verified.dateOfBirth)
        assertEquals("", verified.residency)
        assertEquals(issued.publicKeyFingerprint, verified.publicKeyFingerprint)

        // Verify interoperability with existing VerificationPortalHelper parser
        val portalParsed = VerificationPortalHelper.parseVerificationUrl(issued.qrContent)
        assertNotNull(portalParsed)
        assertEquals("IDM-998877", portalParsed!!.memberId)
    }

    @Test
    fun `tampered payload fails signature verification offline`() {
        val now = 1_766_000_000L
        val issued = OfflineIdentityQrCodec.issueSignedQr(
            memberId = "IDM-123456",
            fullName = "Amina Haddad",
            verificationStatus = "VERIFIED",
            isVerified = true,
            isAccountSuspended = false,
            nowSeconds = now
        ).getOrThrow()

        val tamperedJson = JSONObject().apply {
            put("v", OfflineIdentityQrCodec.PROTOCOL_VERSION)
            put("id", issued.memberId)
            put("fn", "Tampered Name")
            put("st", issued.verificationStatus)
            put("cm", issued.community)
            put("iat", issued.issuedAtSeconds)
            put("exp", issued.expiresAtSeconds)
            put("nonce", issued.nonce)
            put("sig", issued.signatureBase64)
            put("pk", issued.publicKeyBase64)
        }.toString()

        val verified = OfflineIdentityQrCodec.verify(tamperedJson, nowSeconds = now + 10L)
        assertEquals(OfflineVerificationVerdict.INVALID_SIGNATURE, verified.verdict)
        assertFalse(verified.isCryptographicallyValid)
    }

    @Test
    fun `expired token and external key are classified honestly`() {
        val now = 1_766_000_000L
        val issued = OfflineIdentityQrCodec.issueSignedQr(
            memberId = "IDM-EXP01",
            fullName = "Tariq Zayd",
            verificationStatus = "VERIFIED",
            isVerified = true,
            isAccountSuspended = false,
            validity = OfflineQrValidity.LIVE_30S,
            nowSeconds = now
        ).getOrThrow()

        val expired = OfflineIdentityQrCodec.verify(issued.qrContent, nowSeconds = now + 31L)
        assertEquals(OfflineVerificationVerdict.EXPIRED, expired.verdict)
        assertFalse(expired.isCryptographicallyValid)

        val otherDeviceKey = EccCryptoEngine.encodePublicKeyBase64(EccCryptoEngine.generateP256KeyPair().public)
        val external = OfflineIdentityQrCodec.verify(
            rawInput = issued.qrContent,
            nowSeconds = now + 5L,
            trustedDevicePublicKeyBase64 = otherDeviceKey
        )
        assertEquals(OfflineVerificationVerdict.VALID_EXTERNAL_KEY, external.verdict)
        assertTrue(external.isCryptographicallyValid)
    }

    @Test
    fun `unverified and suspended members cannot issue verified qr and revoked payloads are rejected`() {
        val unverifiedRes = OfflineIdentityQrCodec.issueSignedQr(
            memberId = "IDM-UNV01",
            fullName = "Guest User",
            verificationStatus = "UNVERIFIED",
            isVerified = false,
            isAccountSuspended = false
        )
        assertTrue(unverifiedRes.isFailure)

        val suspendedRes = OfflineIdentityQrCodec.issueSignedQr(
            memberId = "IDM-SUS01",
            fullName = "Suspended User",
            verificationStatus = "SUSPENDED",
            isVerified = true,
            isAccountSuspended = true
        )
        assertTrue(suspendedRes.isFailure)

        // Legitimately signed payload carrying a REVOKED status must still be rejected by the verifier
        val now = System.currentTimeMillis() / 1000L
        val canonical = OfflineIdentityQrCodec.buildCanonicalString(
            id = "IDM-REV01",
            fullName = "Revoked Member",
            status = "REVOKED",
            community = "",
            dob = "",
            residency = "",
            iat = now,
            exp = now + 600L,
            nonce = "revokednonce1234"
        )
        val sig = KeystoreManager.signData(canonical)!!
        val pk = KeystoreManager.getPublicKeyBase64()!!
        val revokedJson = JSONObject().apply {
            put("v", OfflineIdentityQrCodec.PROTOCOL_VERSION)
            put("id", "IDM-REV01")
            put("fn", "Revoked Member")
            put("st", "REVOKED")
            put("iat", now)
            put("exp", now + 600L)
            put("nonce", "revokednonce1234")
            put("sig", sig)
            put("pk", pk)
        }.toString()

        assertEquals(
            OfflineVerificationVerdict.REVOKED_OR_SUSPENDED,
            OfflineIdentityQrCodec.verify(revokedJson, nowSeconds = now + 10L).verdict
        )
    }

    @Test
    fun `verifier rejects insecure http foreign host and unsigned id links`() {
        assertEquals(
            OfflineVerificationVerdict.UNTRUSTED_SOURCE,
            OfflineIdentityQrCodec.verify("http://verify.idmuslim.org/portal?t=abc").verdict
        )
        assertEquals(
            OfflineVerificationVerdict.UNTRUSTED_SOURCE,
            OfflineIdentityQrCodec.verify("https://evil.example.com/portal?t=abc").verdict
        )
        assertEquals(
            OfflineVerificationVerdict.MISSING_SIGNATURE,
            OfflineIdentityQrCodec.verify("https://verify.idmuslim.org/portal?id=IDM-123").verdict
        )
    }

    @Test
    fun `verified member sees biometric lock gate by default and cannot bypass when unavailable`() {
        composeTestRule.setContent {
            IDMuslimTheme {
                DigitalIdQrContent(
                    memberId = "IDM-VER42",
                    fullName = "Karim Mansouri",
                    verificationStatus = "VERIFIED",
                    tier = "EMERALD",
                    isVerified = true,
                    isAccountSuspended = false,
                    community = "IDMuslim Global",
                    dateOfBirth = "1992-01-15",
                    residency = "Paris, France",
                    language = "en",
                    isOnline = false,
                    defaultSecureWindow = false,
                    onNavigateBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("digital_id_qr_biometric_lock_card").assertExists()
        composeTestRule.onNodeWithTag("digital_id_qr_image").assertDoesNotExist()
        composeTestRule.onNodeWithText("Karim Mansouri").assertDoesNotExist()

        // Attempting unlock without enrolled biometric/device credential must fail closed.
        composeTestRule.onNodeWithTag("digital_id_qr_unlock_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("digital_id_qr_biometric_lock_card").assertExists()
        composeTestRule.onNodeWithTag("biometric_lock_error_banner").assertExists()
        composeTestRule.onNodeWithTag("digital_id_qr_image").assertDoesNotExist()
    }

    @Test
    fun `verified member sees qr card and can self verify offline`() {
        composeTestRule.setContent {
            IDMuslimTheme {
                DigitalIdQrContent(
                    memberId = "IDM-VER42",
                    fullName = "Karim Mansouri",
                    verificationStatus = "VERIFIED",
                    tier = "EMERALD",
                    isVerified = true,
                    isAccountSuspended = false,
                    community = "IDMuslim Global",
                    dateOfBirth = "1992-01-15",
                    residency = "Paris, France",
                    language = "en",
                    isOnline = false,
                    defaultSecureWindow = false,
                    requireBiometricUnlock = false,
                    onNavigateBack = {}
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            try {
                composeTestRule.onNodeWithTag("digital_id_qr_image").assertExists()
                true
            } catch (_: AssertionError) {
                false
            }
        }

        composeTestRule.onNodeWithTag("digital_id_qr_card").assertExists()
        composeTestRule.onNodeWithTag("offline_ready_badge").assertExists()
        composeTestRule.onNodeWithText("Karim Mansouri").assertExists()

        // Switch to Offline Verifier tab and verify the active signed QR token
        composeTestRule.onNodeWithTag("tab_verify_offline").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("verify_current_token_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("offline_verification_result_card").assertExists()
        composeTestRule.onNodeWithText("VALID • DEVICE KEY").assertExists()
    }

    @Test
    fun `unverified member sees locked state instead of verified qr`() {
        composeTestRule.setContent {
            IDMuslimTheme {
                DigitalIdQrContent(
                    memberId = "IDM-GUEST",
                    fullName = "Salma Guest",
                    verificationStatus = "UNVERIFIED",
                    tier = "STANDARD",
                    isVerified = false,
                    isAccountSuspended = false,
                    language = "en",
                    defaultSecureWindow = false,
                    requireBiometricUnlock = false,
                    onNavigateBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("qr_locked_status_card").assertExists()
        composeTestRule.onNodeWithText("Verification required").assertExists()
    }

    @Test
    fun `verification token dialog fails closed and does not populate nfc payload without auth`() {
        com.example.nfc.ProfileApduService.clearActivePayload()
        composeTestRule.setContent {
            IDMuslimTheme {
                com.example.ui.components.VerificationTokenDialog(
                    memberId = "IDM-VER42",
                    fullName = "Karim Mansouri",
                    verificationStatus = "VERIFIED",
                    isFrench = false,
                    onDismiss = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("verification_token_lock_card").assertExists()
        composeTestRule.onNodeWithTag("verification_token_qr_image").assertDoesNotExist()
        assertEquals("{}", com.example.nfc.ProfileApduService.activePayload)

        composeTestRule.onNodeWithTag("verification_token_unlock_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("verification_token_lock_card").assertExists()
        composeTestRule.onNodeWithTag("biometric_lock_error_banner").assertExists()
        composeTestRule.onNodeWithTag("verification_token_qr_image").assertDoesNotExist()
        assertEquals("{}", com.example.nfc.ProfileApduService.activePayload)
    }
}
