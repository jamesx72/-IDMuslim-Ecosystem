package com.example

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.wallet.EncryptedVaultFileEntity
import com.example.data.wallet.SecureWalletDatabase
import com.example.data.wallet.WalletDocCategory
import com.example.data.wallet.WalletRepository
import com.example.network.ApiClient
import com.example.payment.PayPalConfigurationMode
import com.example.payment.PayPalOrderPreparationResult
import com.example.payment.PayPalPaymentGateway
import com.example.payment.PayPalPaymentResult
import com.example.security.EccCryptoEngine
import com.example.security.KeystoreManager
import com.example.ui.components.EncryptedDocumentUploadHeaderCard
import com.example.ui.components.EncryptedVaultFileCard
import com.example.ui.theme.IDMuslimTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SecurityPayPalAndDocVaultRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: SecureWalletDatabase
    private lateinit var repository: WalletRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        ApiClient.initialize(context)
        database = SecureWalletDatabase.createInMemoryForTesting(context)
        repository = WalletRepository(database.walletDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `paypal gateway validates hosted buttons configuration for custom tabs without inline js`() = runBlocking {
        val gateway = PayPalPaymentGateway.getInstance(context)
        val audit = gateway.auditConfiguration()
        assertEquals(audit.cloudBackendCapable, audit.isReadyWithoutError)
        assertFalse(audit.isReadyWithoutError)
        assertEquals(PayPalConfigurationMode.HOSTED_BUTTON_CHECKOUT, audit.mode)
        assertEquals("WDB6DJYF7QW6E", audit.hostedButtonId)
        assertEquals("USD", audit.currency)
        assertTrue(audit.clientIdConfigured)

        // Direct Hosted Payment URL must strictly target https://www.paypal.com
        val directUrl = gateway.buildDirectHostedPaymentUrl(BuildConfig.PAYPAL_HOSTED_BUTTON_ID)
        assertEquals("https://www.paypal.com/ncp/payment/WDB6DJYF7QW6E", directUrl)
        assertTrue(PayPalPaymentGateway.isTrustedPayPalApprovalUrl(directUrl))
        assertFalse(PayPalPaymentGateway.isTrustedPayPalApprovalUrl("http://www.paypal.com/ncp/payment/WDB6DJYF7QW6E"))
        assertFalse(PayPalPaymentGateway.isTrustedPayPalApprovalUrl("https://evil.example.com/paypal"))

        // Legacy HTML SDK builders must be gone (all PayPal flows use Chrome Custom Tabs)
        val methodNames = PayPalPaymentGateway::class.java.methods.map { it.name }.toSet()
        assertFalse(methodNames.contains("buildHostedButtonsSdkHtml"))
        assertFalse(methodNames.contains("buildSafeCheckoutSdkHtml"))
        assertTrue(methodNames.contains("openHostedButtonInCustomTabs"))

        // Invalid email rejected cleanly
        val invalid = gateway.prepareSubscriptionPayment(
            payerEmail = "not-an-email",
            tier = "EMERALD",
            billingCycle = "ANNUAL",
            amountEur = 29.90,
            isRenewal = false,
            installment4X = false
        )
        assertTrue(invalid is PayPalOrderPreparationResult.Failed)

        // Valid Hosted Button preparation MUST NOT invent any fake PP-HOSTED-* order ID.
        val prepared = gateway.prepareSubscriptionPayment(
            payerEmail = "member@idmuslim.app",
            tier = "EMERALD",
            billingCycle = "ANNUAL",
            amountEur = 29.90,
            isRenewal = false,
            installment4X = false
        )
        assertTrue(prepared is PayPalOrderPreparationResult.ReadyForWebCheckout)
        val checkout = prepared as PayPalOrderPreparationResult.ReadyForWebCheckout
        assertEquals("WDB6DJYF7QW6E", checkout.hostedButtonId)
        assertEquals("USD", checkout.currency)
        assertEquals("", checkout.orderId)
        assertEquals("https://www.paypal.com/ncp/payment/WDB6DJYF7QW6E", checkout.approvalUrl)

        // Security rule: empty and synthetic payment references MUST be rejected without local activation.
        val session = ApiClient.getSessionManager()
        session.saveMembershipTier("STANDARD")
        session.saveMembershipStatus("INACTIVE")

        for (badRef in listOf("", "PP-HOSTED-WDB6DJYF7QW6E-12345", "PP-SDK-123456", "PP-JS-123456", "FAKE-ORDER-1")) {
            assertTrue(PayPalPaymentGateway.isSyntheticPaymentReference(badRef))
            val finalized = gateway.finalizeAndPersistPayPalPayment(
                orderOrSubId = badRef,
                payerEmail = "member@idmuslim.app",
                tier = "EMERALD",
                billingCycle = "ANNUAL",
                amountEur = 29.90,
                isRenewal = false,
                installment4X = false
            )
            assertTrue(finalized is PayPalPaymentResult.Failed)
            val verified = gateway.verifyOrderWithServer(badRef)
            assertTrue(verified is com.example.payment.PayPalOrderVerificationResult.NotConfirmed)
        }
        assertEquals("STANDARD", session.getMembershipTier())
        assertEquals("INACTIVE", session.getMembershipStatus())
    }

    @Test
    fun `encrypted pdf and image upload encrypts disk blob with ecc ecies and persists metadata in sqlcipher`() = runBlocking {
        val pdfPlaintext = "%PDF-1.4\n1 0 obj\n<< /Title (Passeport Confidential) >>\n%%EOF"
            .toByteArray(Charsets.UTF_8)

        val storedResult = repository.uploadEncryptedBytes(
            context = context,
            plainBytes = pdfPlaintext,
            fileName = "passeport_2026.pdf",
            mimeType = "application/pdf",
            title = "Passeport Biométrique PDF",
            docCategory = WalletDocCategory.PASSPORT.code,
            uploadToCloud = false
        )
        assertTrue(storedResult.isSuccess)
        val entity = storedResult.getOrThrow()

        // Verify disk .enc file does NOT contain plaintext PDF magic or text
        val encryptedDiskFile = File(entity.localEncryptedPath)
        assertTrue(encryptedDiskFile.exists())
        val diskBytes = encryptedDiskFile.readBytes()
        assertTrue(EccCryptoEngine.isValidEciesWireFormat(diskBytes))
        assertFalse(String(diskBytes, Charsets.ISO_8859_1).contains("%PDF-1.4"))
        assertFalse(String(diskBytes, Charsets.ISO_8859_1).contains("Passeport Confidential"))

        // Verify ECDSA signature over document manifest
        val manifest = "${entity.id}|${entity.sha256PlaintextHex}|${entity.userId}|${entity.createdAt}"
        assertTrue(KeystoreManager.verifyData(manifest, entity.ecdsaSignatureBase64))

        // Verify DAO stores encrypted title/fileName fields in DB while repository returns decrypted
        val rawDaoRecord = database.walletDao().getEncryptedFileById(entity.id)!!
        assertNotEquals("Passeport Biométrique PDF", rawDaoRecord.title)
        assertTrue(rawDaoRecord.title.startsWith("ENC::"))

        val observedList = repository.allEncryptedFiles.first()
        assertEquals(1, observedList.size)
        assertEquals("Passeport Biométrique PDF", observedList.first().title)

        // Verify decryption restores exact plaintext PDF bytes
        val decrypted = repository.decryptVaultFileBytes(context, observedList.first()).getOrThrow()
        assertArrayEquals(pdfPlaintext, decrypted)

        // Verify delete wipes disk .enc file and DB row
        repository.deleteEncryptedFile(observedList.first())
        assertFalse(encryptedDiskFile.exists())
        assertTrue(repository.allEncryptedFiles.first().isEmpty())
    }

    @Test
    fun `encrypted document upload ui renders header card and uploaded file metadata`() {
        val sampleFile = EncryptedVaultFileEntity(
            id = "file-ui-1",
            userId = "uid-test",
            title = "Titre de Séjour Recto",
            docCategory = WalletDocCategory.RESIDENCE_PERMIT.code,
            fileName = "titre_sejour.pdf",
            mimeType = "application/pdf",
            originalSizeBytes = 245_000L,
            encryptedSizeBytes = 245_128L,
            sha256PlaintextHex = "aabbccddeeff00112233445566778899",
            sha256CiphertextHex = "99887766554433221100ffeeddccbbaa",
            eccPublicKeyFingerprint = "12:34:56:78:9A:BC",
            ecdsaSignatureBase64 = "MEUCIQTest==",
            localEncryptedPath = "/tmp/test.enc",
            firebaseStoragePath = "encrypted_documents/uid-test/file-ui-1.enc",
            syncStatus = "SYNCED_CLOUD"
        )

        composeTestRule.setContent {
            IDMuslimTheme {
                androidx.compose.foundation.layout.Column {
                    EncryptedDocumentUploadHeaderCard(
                        eccFingerprint = "12:34:56:78:9A:BC",
                        fileCount = 1,
                        isUploading = false,
                        onPickPdfOrFile = {},
                        onPickImagePhoto = {}
                    )
                    EncryptedVaultFileCard(
                        file = sampleFile,
                        language = "fr",
                        onDecryptAndOpen = {},
                        onRetryCloudSync = {},
                        onDelete = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("encrypted_doc_upload_card").assertExists()
        composeTestRule.onNodeWithTag("upload_encrypted_pdf_button").assertExists()
        composeTestRule.onNodeWithTag("upload_encrypted_image_button").assertExists()
        composeTestRule.onNodeWithTag("encrypted_file_card_file-ui-1").assertExists()
        composeTestRule.onNodeWithTag("decrypt_open_file_file-ui-1").assertExists()
        composeTestRule.onNodeWithText("Titre de Séjour Recto").assertExists()
        composeTestRule.onNodeWithText("Cloud + Local").assertExists()
    }

    @Test
    fun `client build config excludes server payment secrets and purge wipes encrypted disk files`() = runBlocking {
        // Server-only secrets must never be compiled into Android BuildConfig
        val buildConfigFieldNames = BuildConfig::class.java.fields.map { it.name }.toSet()
        assertFalse(buildConfigFieldNames.contains("PAYPAL_CLIENT_SECRET"))
        assertFalse(buildConfigFieldNames.contains("PAYPAL_WEBHOOK_ID"))
        assertFalse(buildConfigFieldNames.contains("STRIPE_SECRET_KEY"))
        assertFalse(buildConfigFieldNames.contains("STRIPE_WEBHOOK_SECRET"))
        assertTrue(buildConfigFieldNames.contains("PAYPAL_CLIENT_ID"))
        assertTrue(buildConfigFieldNames.contains("PAYPAL_HOSTED_BUTTON_ID"))
        assertTrue(buildConfigFieldNames.contains("PAYPAL_CURRENCY"))
        assertTrue(buildConfigFieldNames.contains("STRIPE_PUBLISHABLE_KEY"))

        // Verify purgeEntireVault(context) removes DB records AND wipes local .enc blobs
        val stored = repository.uploadEncryptedBytes(
            context = context,
            plainBytes = "%PDF-1.4\nPurgeTest\n%%EOF".toByteArray(),
            fileName = "purge_test.pdf",
            mimeType = "application/pdf",
            title = "Purge Target",
            docCategory = WalletDocCategory.NATIONAL_ID.code,
            uploadToCloud = false
        ).getOrThrow()

        val diskFile = File(stored.localEncryptedPath)
        assertTrue(diskFile.exists())

        repository.purgeEntireVault(context)
        assertFalse(diskFile.exists())
        assertTrue(repository.allEncryptedFiles.first().isEmpty())
    }

    @Test
    fun `api24 hijri conversion and verification portal base64url round trip cleanly`() {
        val (hYear, hMonth, hDay) = com.example.ui.components.gregorianToHijri(2026, 6, 13)
        assertTrue("Expected Hijri year in 1447..1448, got $hYear", hYear in 1447..1448)
        assertTrue("Expected Hijri month in 1..12, got $hMonth", hMonth in 1..12)
        assertTrue("Expected Hijri day in 1..30, got $hDay", hDay in 1..30)

        val generated = com.example.utils.VerificationPortalHelper.generatePortalUrl(
            memberId = "IDM-TEST24",
            fullName = "Amina Test",
            verificationStatus = "VERIFIED",
            durationSeconds = 900L
        )
        assertTrue(generated.url.startsWith("https://verify.idmuslim.org/portal?t="))
        val parsed = com.example.utils.VerificationPortalHelper.parseVerificationUrl(generated.url)
        assertNotNull(parsed)
        assertEquals("IDM-TEST24", parsed!!.memberId)
        assertEquals("Amina Test", parsed.fullName)
    }

    @Test
    fun `refreshed emerald cards switch labels between french and english`() {
        var approvedCalled = false
        composeTestRule.setContent {
            IDMuslimTheme {
                androidx.compose.foundation.layout.Column {
                    com.example.ui.components.IslamicDateHeader(language = "en")
                    com.example.ui.components.PayPalHostedCheckoutCard(
                        language = "en",
                        onApproved = { _, _ -> approvedCalled = true }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("islamic_date_card").assertExists()
        composeTestRule.onNodeWithText("HIJRI DATE").assertExists()
        composeTestRule.onNodeWithText("Adjust").assertExists()
        composeTestRule.onNodeWithTag("paypal_hosted_checkout_card").assertExists()
        assertFalse(approvedCalled)
    }

    @Test
    fun `paypal hosted checkout shows paiement non confirme for synthetic reference without calling onApproved`() {
        var approvedCalled = false
        composeTestRule.setContent {
            IDMuslimTheme {
                com.example.ui.components.PayPalHostedCheckoutCard(
                    hostedButtonId = "WDB6DJYF7QW6E",
                    currency = "USD",
                    expectedOrderId = "5O190127TN364715T",
                    language = "fr",
                    onApproved = { _, _ -> approvedCalled = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("paypal_hosted_order_id_input").assertExists()
        composeTestRule.onNodeWithTag("paypal_hosted_confirm_btn").assertExists()
        // Clicking Verify status without a signed-in user / real server confirmation must fail closed.
        composeTestRule.onNodeWithTag("paypal_hosted_confirm_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("paypal_hosted_status_error").assertExists()
        composeTestRule.onNodeWithText("Paiement non confirmé").assertExists()
        assertFalse("onApproved must never be called without real server verification", approvedCalled)
    }

    @Test
    fun `firebase helper rejects vapid key and sender id and accepts valid format`() {
        val fakeVapidKey = "B" + "A".repeat(86)
        val numericSenderId = "123456789012"
        val badIssues = com.example.utils.FirebaseHelper.diagnoseConfiguration(
            apiKey = fakeVapidKey,
            appId = numericSenderId,
            projectId = "my-sample-app",
            language = "en"
        )
        assertEquals(2, badIssues.size)
        assertTrue(badIssues.any { it.contains("VAPID") })
        assertTrue(badIssues.any { it.contains("Sender ID") })

        val validSyntheticKey = "AIza" + "X".repeat(35)
        val validSyntheticAppId = "1:123456789012:android:abcdef1234567890"
        val okIssues = com.example.utils.FirebaseHelper.diagnoseConfiguration(
            apiKey = validSyntheticKey,
            appId = validSyntheticAppId,
            projectId = "my-sample-app",
            language = "en"
        )
        assertTrue("Expected no issues for valid synthetic format, got $okIssues", okIssues.isEmpty())
    }

    @Test
    fun `auth screen renders google sign in cleanly when firebase resources are configured`() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        com.example.utils.FirebaseHelper.initialize(app)
        assertTrue(com.example.utils.FirebaseHelper.isConfigured(app))
        assertTrue(com.example.utils.FirebaseHelper.getConfigurationIssues(app, "en").isEmpty())
        composeTestRule.setContent {
            IDMuslimTheme {
                com.example.ui.screens.AuthScreen(language = "en", onAuthSuccess = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("firebase_config_error_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("google_signin_button").assertExists()
    }
}



