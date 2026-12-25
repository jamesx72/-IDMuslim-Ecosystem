package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.network.ApiClient
import com.example.nfc.ProfileApduService
import com.example.payment.StripePaymentGateway
import com.example.payment.StripePaymentResult
import com.example.security.CryptoManager
import com.example.utils.GoogleWalletManager
import com.example.utils.VerificationPortalHelper
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductionSecurityAuditRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        ApiClient.initialize(context)
    }

    @Test
    fun `session manager rejects simulated and demo auth tokens`() {
        val session = ApiClient.getSessionManager()
        val forbiddenTokens = listOf(
            "demo_token_abc123",
            "google_demo_token_xyz",
            "admin_test_token"
        )

        for (bad in forbiddenTokens) {
            session.saveAuthToken(bad)
            assertNull("Expected simulated token '$bad' to be rejected", session.getAuthToken())
        }
    }

    @Test
    fun `verification portal rejects unsigned urls, forged signatures, tampered payloads, and expired tokens`() {
        val unsignedUrl = "https://verify.idmuslim.org/portal?id=IDM-99999&exp=${(System.currentTimeMillis() / 1000) + 600}"
        val unsignedRes = VerificationPortalHelper.parseVerificationUrl(unsignedUrl)
        assertNotNull(unsignedRes)
        assertFalse(unsignedRes!!.isValid)
        assertEquals("SIGNATURE_MISSING", unsignedRes.status)

        val generated = VerificationPortalHelper.generatePortalUrl(
            memberId = "IDM-TEST-101",
            fullName = "Amina Test",
            verificationStatus = "IDMUSLIM_VERIFIED",
            community = "Communauté Test",
            dateOfBirth = "1990-01-01",
            residency = "Casablanca"
        )
        assertEquals("", generated.payload.dateOfBirth)
        assertEquals("", generated.payload.residency)
        assertTrue(generated.signature.isNotBlank())

        val validParsed = VerificationPortalHelper.parseVerificationUrl(generated.url)
        assertNotNull(validParsed)
        assertTrue(validParsed!!.isValid)
        assertEquals("IDM-TEST-101", validParsed.memberId)

        val decodedJson = JSONObject(String(Base64.getUrlDecoder().decode(generated.token), StandardCharsets.UTF_8))
        decodedJson.put("st", "SUPER_ADMIN")
        val tamperedToken = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(decodedJson.toString().toByteArray(StandardCharsets.UTF_8))
        val tamperedParsed = VerificationPortalHelper.parseVerificationUrl(tamperedToken)
        assertNotNull(tamperedParsed)
        assertFalse(tamperedParsed!!.isValid)
        assertEquals("INVALID_SIGNATURE", tamperedParsed.status)

        decodedJson.put("sig", "forged-not-ecdsa-signature")
        val forgedToken = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(decodedJson.toString().toByteArray(StandardCharsets.UTF_8))
        val forgedParsed = VerificationPortalHelper.parseVerificationUrl(forgedToken)
        assertNotNull(forgedParsed)
        assertFalse(forgedParsed!!.isValid)

        val now = System.currentTimeMillis() / 1000
        val expiredJson = JSONObject(String(Base64.getUrlDecoder().decode(generated.token), StandardCharsets.UTF_8))
        expiredJson.put("iat", now - 3600)
        expiredJson.put("exp", now - 60)
        val expiredToken = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(expiredJson.toString().toByteArray(StandardCharsets.UTF_8))
        val expiredParsed = VerificationPortalHelper.parseVerificationUrl(expiredToken)
        assertNotNull(expiredParsed)
        assertFalse(expiredParsed!!.isValid)
        assertTrue(expiredParsed.isExpired)
    }

    @Test
    fun `stripe payment gateway rejects private server keys and fails closed without backend`() = runBlocking {
        val gateway = StripePaymentGateway.getInstance(context)
        val forbiddenKeys = listOf("sk_live_12345", "sk_test_12345", "rk_live_12345", "whsec_12345")

        for (badKey in forbiddenKeys) {
            gateway.initializeSdk(badKey)
            val result = gateway.processSubscriptionPayment(
                cardHolderName = "Test User",
                cardNumber = "4242424242424242",
                expMonth = 12,
                expYear = 2030,
                cvc = "123",
                tier = "EMERALD",
                billingCycle = "ANNUAL",
                amountEur = 29.90
            )
            assertTrue(result is StripePaymentResult.Failed)
            assertEquals("STRIPE_NOT_CONFIGURED", (result as StripePaymentResult.Failed).errorCode)
        }
    }

    @Test
    fun `google wallet barcode omits full member name and status`() {
        val fullName = "Youssef El-Secret"
        val passJson = GoogleWalletManager.buildGoogleWalletGenericPassJson(
            memberId = "IDM-4242",
            fullName = fullName,
            dateOfBirth = "1995-05-05",
            verificationStatus = "IDMUSLIM_VERIFIED"
        )
        val root = JSONObject(passJson)
        val genericObj = root.getJSONArray("genericObjects").getJSONObject(0)
        val barcodeValue = genericObj.getJSONObject("barcode").getString("value")

        assertEquals("IDMUSLIM:IDM-4242", barcodeValue)
        assertFalse(barcodeValue.contains(fullName))
        assertFalse(barcodeValue.contains("IDMUSLIM_VERIFIED"))
    }

    @Test
    fun `profile apdu service rejects reads without AID select and after wipe`() {
        val service = Robolectric.buildService(ProfileApduService::class.java).create().get()
        ProfileApduService.clearActivePayload()

        val readBinary = byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x00)
        val respNoSelect = service.processCommandApdu(readBinary, null)
        assertEquals(0x69.toByte(), respNoSelect[0])
        assertEquals(0x85.toByte(), respNoSelect[1])

        val selectAid = byteArrayOf(
            0x00, 0xA4.toByte(), 0x04, 0x00,
            0x07, 0xF0.toByte(), 0x01, 0x02, 0x03, 0x04, 0x05, 0x06
        )
        val selectResp = service.processCommandApdu(selectAid, null)
        assertEquals(0x90.toByte(), selectResp[0])
        assertEquals(0x00.toByte(), selectResp[1])

        ProfileApduService.activePayload = "{\"id\":\"IDM-1\"}"
        ProfileApduService.clearActivePayload()
        val respAfterWipe = service.processCommandApdu(readBinary, null)
        assertEquals(0x69.toByte(), respAfterWipe[0])
        assertEquals(0x85.toByte(), respAfterWipe[1])
    }

    @Test
    fun `crypto manager returns null on tampered aes gcm ciphertext`() {
        val crypto = CryptoManager()
        val plaintext = "Sensitive Identity Record"
        val encrypted = crypto.encryptOrThrow(plaintext)
        assertEquals(plaintext, crypto.decrypt(encrypted))

        val chars = encrypted.toCharArray()
        val flipIdx = chars.size - 4
        chars[flipIdx] = if (chars[flipIdx] == 'A') 'B' else 'A'
        val tampered = String(chars)

        assertNull("Tampered AES-GCM ciphertext must fail closed and return null", crypto.decrypt(tampered))
    }

    @Test
    fun `verification portal rejects cleartext http and untrusted hosts`() {
        val httpRes = VerificationPortalHelper.parseVerificationUrl("http://verify.idmuslim.org/portal?t=abc")
        assertNotNull(httpRes)
        assertFalse(httpRes!!.isValid)
        assertEquals("INSECURE_HTTP_REJECTED", httpRes.status)

        val evilHostRes = VerificationPortalHelper.parseVerificationUrl("https://evil.example/portal?t=abc")
        assertNotNull(evilHostRes)
        assertFalse(evilHostRes!!.isValid)
        assertEquals("UNTRUSTED_HOST", evilHostRes.status)
    }

    @Test
    fun `paypal unverified checkout fails closed without activating local membership`() = kotlinx.coroutines.test.runTest {
        ApiClient.initialize(context)
        val session = ApiClient.getSessionManager()
        session.saveMembershipTier("STANDARD")
        session.saveMembershipStatus("INACTIVE")
        session.saveHasPaidForPdf(false)

        val gateway = com.example.payment.PayPalPaymentGateway.getInstance(context)
        val result = gateway.finalizeAndPersistPayPalPayment(
            orderOrSubId = "PP-HOSTED-WDB6DJYF7QW6E-123456",
            payerEmail = "",
            tier = "WAQF_PATRON",
            billingCycle = "ANNUAL",
            amountEur = 99.0,
            isRenewal = false,
            installment4X = false,
            attemptRestCapture = true
        )
        assertTrue(result is com.example.payment.PayPalPaymentResult.Failed)
        assertTrue((result as com.example.payment.PayPalPaymentResult.Failed).errorMessage.contains("Paiement non confirmé"))

        val orderCheck = gateway.verifyOrderWithServer("PP-HOSTED-WDB6DJYF7QW6E-123456")
        assertTrue(orderCheck is com.example.payment.PayPalOrderVerificationResult.NotConfirmed)
        assertEquals("STANDARD", session.getMembershipTier())
        assertEquals("INACTIVE", session.getMembershipStatus())
        assertFalse(session.hasPaidForPdf())
    }

    @Test
    fun `pricing config separates EUR and USD and rejects unsupported currencies`() {
        val cfg = com.example.payment.PricingConfig
        assertEquals(2.99, cfg.getReferencePrice("EMERALD", "MONTHLY", "EUR")!!, 0.001)
        assertEquals(29.90, cfg.getReferencePrice("EMERALD", "ANNUAL", "EUR")!!, 0.001)
        assertEquals(9.99, cfg.getReferencePrice("WAQF_PATRON", "MONTHLY", "EUR")!!, 0.001)
        assertEquals(99.00, cfg.getReferencePrice("WAQF_PATRON", "ANNUAL", "EUR")!!, 0.001)
        assertEquals(4.99, cfg.getReferencePrice("PDF_UNLOCK", "ANNUAL", "EUR")!!, 0.001)

        assertEquals(3.29, cfg.getReferencePrice("EMERALD", "MONTHLY", "USD")!!, 0.001)
        assertEquals(32.90, cfg.getReferencePrice("EMERALD", "ANNUAL", "USD")!!, 0.001)
        assertEquals(10.99, cfg.getReferencePrice("WAQF_PATRON", "MONTHLY", "USD")!!, 0.001)
        assertEquals(109.00, cfg.getReferencePrice("WAQF_PATRON", "ANNUAL", "USD")!!, 0.001)
        assertEquals(5.49, cfg.getReferencePrice("PDF_UNLOCK", "ANNUAL", "USD")!!, 0.001)

        assertNull(cfg.getReferencePrice("EMERALD", "MONTHLY", "GBP"))
        assertNull(cfg.getReferencePrice("EMERALD", "MONTHLY", "CAD"))
        assertNull(cfg.normalizeCurrency("CHF"))
    }

    @Test
    fun `paypal waqf annual validates trusted approval urls and plan id`() {
        val gw = com.example.payment.PayPalPaymentGateway
        assertEquals("P-9AV87381RR863301RNMVOINA", gw.WAQF_ANNUAL_PLAN_ID)

        assertTrue(gw.isTrustedPayPalApprovalUrl("https://www.paypal.com/webapps/billing/subscriptions?ba_token=BA-123"))
        assertTrue(gw.isTrustedPayPalApprovalUrl("https://paypal.com/checkoutnow?token=abc"))
        assertFalse(gw.isTrustedPayPalApprovalUrl("http://www.paypal.com/webapps/billing/subscriptions?ba_token=BA-123"))
        assertFalse(gw.isTrustedPayPalApprovalUrl("https://paypal.com.evil.example/approve"))
        assertFalse(gw.isTrustedPayPalApprovalUrl("javascript:alert(1)"))

        com.example.payment.PayPalSubscriptionReturnBus.clearAwaiting()
        com.example.payment.PayPalSubscriptionReturnBus.consume()
        com.example.payment.PayPalSubscriptionReturnBus.awaitingSubscriptionId = "I-WAQF-TEST-1"
        com.example.payment.PayPalSubscriptionReturnBus.awaitingTrackingId = "WAQF-TRK-OK"
        assertFalse(
            com.example.payment.PayPalSubscriptionReturnBus.notifyReturn(
                subscriptionId = "I-WAQF-SPOOF",
                canceled = false,
                trackingId = "WAQF-TRK-WRONG"
            )
        )
        assertFalse(com.example.payment.PayPalSubscriptionReturnBus.hasPendingReturn())
        assertTrue(com.example.payment.PayPalSubscriptionReturnBus.notifyReturn(null, canceled = false))
        assertTrue(com.example.payment.PayPalSubscriptionReturnBus.hasPendingReturn())
        assertEquals("I-WAQF-TEST-1", com.example.payment.PayPalSubscriptionReturnBus.pendingReturn.value?.subscriptionId)
        assertEquals("WAQF-TRK-OK", com.example.payment.PayPalSubscriptionReturnBus.pendingReturn.value?.trackingId)
        com.example.payment.PayPalSubscriptionReturnBus.consume()
        assertNull(com.example.payment.PayPalSubscriptionReturnBus.pendingReturn.value)
        assertTrue(
            com.example.payment.PayPalSubscriptionReturnBus.notifyReturn(
                subscriptionId = "I-WAQF-TEST-1",
                canceled = true,
                trackingId = "WAQF-TRK-OK"
            )
        )
        assertNull(com.example.payment.PayPalSubscriptionReturnBus.awaitingSubscriptionId)
        assertNull(com.example.payment.PayPalSubscriptionReturnBus.awaitingTrackingId)
        com.example.payment.PayPalSubscriptionReturnBus.consume()
    }

    @Test
    fun `session manager encrypts pii, auth tokens, and payout fields at rest and migrates legacy plaintext`() {
        val prefs = context.getSharedPreferences("app_session", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val session = com.example.network.SessionManager(context)
        session.saveAuthToken("eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.real.sig")
        session.saveUserEmail("amina@idmuslim.org")
        session.saveProfileFullName("Amina Benali")
        session.saveProfileDob("1992-04-15")
        session.savePassportNumber("22AB98765")
        session.saveDocNumber("DOC-998877")
        session.savePayoutConfig(
            accountHolderName = "Mosquée Test",
            iban = "FR7630006000011234567890189",
            bicSwift = "AGRIFRPP",
            bankName = "Banque Test",
            stripeAccountId = "acct_12345",
            stripePaymentLink = "https://buy.stripe.com/test",
            paypalEmail = "treasury@idmuslim.org",
            paypalMeUsername = "mosqueetest",
            cryptoUsdtAddress = "TTest123456",
            cryptoUsdtNetwork = "TRC-20",
            cryptoBtcAddress = "bc1qtest",
            cryptoEthAddress = "0xtest",
            defaultCurrency = "EUR",
            organizationType = "ASSOCIATION_MOSQUEE",
            instantQrEnabled = true,
            autoIssueReceipt = true
        )

        // Raw SharedPreferences values must be AES-256-GCM ENC:: ciphertext, never plaintext
        val rawToken = prefs.getString("auth_token", null)
        val rawEmail = prefs.getString("user_email", null)
        val rawPassport = prefs.getString("passport_number", null)
        val rawIban = prefs.getString("KEY_PAYOUT_IBAN", null)
        assertTrue(rawToken != null && rawToken.startsWith(CryptoManager.ENCRYPTED_PREFIX))
        assertTrue(rawEmail != null && rawEmail.startsWith(CryptoManager.ENCRYPTED_PREFIX))
        assertTrue(rawPassport != null && rawPassport.startsWith(CryptoManager.ENCRYPTED_PREFIX))
        assertTrue(rawIban != null && rawIban.startsWith(CryptoManager.ENCRYPTED_PREFIX))
        assertFalse(rawEmail!!.contains("amina@idmuslim.org"))
        assertFalse(rawPassport!!.contains("22AB98765"))
        assertFalse(rawIban!!.contains("FR7630006000011234567890189"))

        // Round-trip decryption returns exact values
        assertEquals("eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.real.sig", session.getAuthToken())
        assertEquals("amina@idmuslim.org", session.getUserEmail())
        assertEquals("Amina Benali", session.getProfileFullName())
        assertEquals("1992-04-15", session.getProfileDob())
        assertEquals("22AB98765", session.getPassportNumber())
        assertEquals("DOC-998877", session.getDocNumber())
        assertEquals("FR7630006000011234567890189", session.getPayoutIban())

        // Legacy plaintext entry is transparently migrated to ENC:: on first read
        prefs.edit().putString("license_number", "LIC-LEGACY-42").commit()
        assertEquals("LIC-LEGACY-42", session.getLicenseNumber())
        val migratedLicense = prefs.getString("license_number", null)
        assertTrue(migratedLicense != null && migratedLicense.startsWith(CryptoManager.ENCRYPTED_PREFIX))
        assertFalse(migratedLicense!!.contains("LIC-LEGACY-42"))
    }
}
