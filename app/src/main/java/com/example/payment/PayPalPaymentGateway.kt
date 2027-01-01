package com.example.payment

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import com.example.BuildConfig
import com.example.network.ApiClient
import com.example.network.SessionManager
import com.example.security.KeystoreManager
import com.example.utils.FirebaseHelper
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class PayPalConfigurationMode {
    HOSTED_BUTTON_CHECKOUT,
    CLOUD_FUNCTIONS_REST_API,
    JS_CHECKOUT_ONLY,
    SANDBOX_LOCAL_VERIFIED
}

data class PayPalConfigAudit(
    val mode: PayPalConfigurationMode,
    val environment: String,
    val clientIdConfigured: Boolean,
    val cloudBackendCapable: Boolean,
    val isReadyWithoutError: Boolean,
    val statusBannerFr: String,
    val hostedButtonId: String = "",
    val currency: String = "USD"
)

sealed class PayPalOrderPreparationResult {
    data class ReadyForWebCheckout(
        val orderId: String,
        val approvalUrl: String?,
        val clientId: String,
        val environment: String,
        val amountEur: Double,
        val tier: String,
        val billingCycle: String,
        val installment4X: Boolean,
        val hostedButtonId: String = "",
        val currency: String = "USD"
    ) : PayPalOrderPreparationResult()

    data class Failed(
        val errorMessage: String
    ) : PayPalOrderPreparationResult()
}

sealed class PayPalPaymentResult {
    data class Success(
        val orderOrSubscriptionId: String,
        val payerEmail: String,
        val amountEur: Double,
        val tier: String,
        val billingCycle: String,
        val isRenewal: Boolean,
        val installment4X: Boolean,
        val expiryTimestamp: Long,
        val eccReceiptSignature: String?,
        val transactionTimestamp: Long = System.currentTimeMillis()
    ) : PayPalPaymentResult()

    data class Failed(
        val errorMessage: String,
        val errorCode: String? = null
    ) : PayPalPaymentResult()

    object Canceled : PayPalPaymentResult()
}

sealed class PayPalPlanDetailsResult {
    data class Loaded(
        val planId: String,
        val type: String,
        val name: String,
        val currency: String,
        val amount: Double,
        val amountStr: String,
        val intervalUnit: String,
        val status: String,
        val environment: String
    ) : PayPalPlanDetailsResult()

    data class Unavailable(val errorMessage: String) : PayPalPlanDetailsResult()
}

sealed class PayPalSubscriptionCreationResult {
    data class ReadyForApproval(
        val subscriptionId: String,
        val approvalUrl: String,
        val status: String,
        val planId: String,
        val type: String,
        val trackingId: String,
        val currency: String?,
        val amount: Double?,
        val environment: String
    ) : PayPalSubscriptionCreationResult()

    data class Failed(val errorMessage: String) : PayPalSubscriptionCreationResult()
}

sealed class PayPalSubscriptionVerificationResult {
    data class Verified(
        val subscriptionId: String,
        val planId: String,
        val type: String,
        val status: String,
        val paypalStatus: String,
        val paymentConfirmed: Boolean,
        val currency: String?,
        val amount: Double?,
        val nextRenewalTimestamp: Long?,
        val autoRenew: Boolean,
        val lastTransactionId: String? = null,
        val lastPaymentAmount: Double? = null,
        val lastPaymentCurrency: String? = null,
        val lastVerifiedAt: Long? = null,
        val trackingId: String? = null,
        val refunded: Boolean = false,
        val priceMismatch: Boolean = false,
        val transactionsUnavailable: Boolean = false,
        val verificationMessage: String? = null
    ) : PayPalSubscriptionVerificationResult()

    data class Failed(val errorMessage: String) : PayPalSubscriptionVerificationResult()
}

sealed class PayPalOrderVerificationResult {
    data class Confirmed(
        val orderId: String,
        val captureId: String,
        val tier: String,
        val billingCycle: String,
        val paymentKind: String,
        val currency: String,
        val amount: Double,
        val expiryTimestamp: Long?,
        val autoRenew: Boolean
    ) : PayPalOrderVerificationResult()

    data class NotConfirmed(val errorMessage: String) : PayPalOrderVerificationResult()
}

/**
 * PayPal Payment & Subscription Gateway for IDMuslim.
 *
 * Security & Configuration Architecture:
 * - Zero client secrets stored in APK/BuildConfig: `PAYPAL_CLIENT_SECRET`, `PAYPAL_WEBHOOK_ID`,
 *   and authoritative `PAYPAL_PLAN_WAQF_ANNUAL` remain strictly server-side in Firebase Cloud Functions.
 * - Zero synthetic/invented payment references (`PP-HOSTED-`, `PP-SDK-`, `PP-JS-`) are generated or accepted.
 * - Recurring Waqf Annual subscriptions (`P-9AV87381RR863301RNMVOINA`) open PayPal Live approval strictly
 *   in Chrome Custom Tabs (never inline JS inside Kotlin) and activate ONLY after server-verified payment.
 * - Uses EUR/USD explicitly and signs receipts with hardware-backed ECDSA P-256 (`SHA256withECDSA`).
 */
class PayPalPaymentGateway private constructor(private val context: Context) {

    companion object {
        private const val TAG = "PayPalPaymentGateway"
        private const val CLOUD_CALL_TIMEOUT_MS = 15_000L
        const val WAQF_ANNUAL_PLAN_ID = "P-9AV87381RR863301RNMVOINA"
        const val RETURN_URL = "https://idmuslim.app/paypal/subscription/return"
        const val CANCEL_URL = "https://idmuslim.app/paypal/subscription/cancel"

        private val SYNTHETIC_REF_PREFIXES = listOf(
            "PP-HOSTED-",
            "PP-SDK-",
            "PP-JS-",
            "PAYPAL-NCP-",
            "PAYPAL-SBX-",
            "MOCK-",
            "FAKE-",
            "TEST-"
        )

        fun isSyntheticPaymentReference(rawRef: String?): Boolean {
            val ref = rawRef?.trim()?.uppercase(Locale.ROOT).orEmpty()
            if (ref.isBlank()) return true
            return SYNTHETIC_REF_PREFIXES.any { ref.startsWith(it) }
        }

        fun isValidPayPalReferenceFormat(rawRef: String?): Boolean {
            val ref = rawRef?.trim().orEmpty()
            return ref.matches("^[A-Za-z0-9_-]{6,64}$".toRegex()) && !isSyntheticPaymentReference(ref)
        }

        fun isTrustedPayPalApprovalUrl(rawUrl: String): Boolean {
            return try {
                val uri = java.net.URI(rawUrl.trim())
                val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
                val host = uri.host?.lowercase(Locale.ROOT) ?: return false
                scheme == "https" && (host == "paypal.com" || host.endsWith(".paypal.com"))
            } catch (_: Throwable) {
                false
            }
        }

        @Volatile
        private var instance: PayPalPaymentGateway? = null

        fun getInstance(context: Context): PayPalPaymentGateway {
            return instance ?: synchronized(this) {
                instance ?: PayPalPaymentGateway(context.applicationContext).also { instance = it }
            }
        }
    }

    private val sessionManager: SessionManager = ApiClient.getSessionManager()

    fun auditConfiguration(): PayPalConfigAudit {
        val rawClientId = BuildConfig.PAYPAL_CLIENT_ID.trim()
        val rawHostedButtonId = BuildConfig.PAYPAL_HOSTED_BUTTON_ID.trim()
        val rawCurrency = PricingConfig.normalizeCurrency(BuildConfig.PAYPAL_CURRENCY)
        val rawEnv = BuildConfig.PAYPAL_ENVIRONMENT.trim().lowercase(Locale.ROOT)
        val env = when (rawEnv) {
            "live", "production" -> "live"
            "sandbox" -> "sandbox"
            else -> "unconfigured"
        }

        val hasClientId = rawClientId.isNotBlank() &&
            !rawClientId.startsWith("YOUR_PAYPAL", ignoreCase = true) &&
            !rawClientId.contains("placeholder", ignoreCase = true) &&
            rawClientId.length >= 16

        val hasHostedButtonId = rawHostedButtonId.isNotBlank() &&
            !rawHostedButtonId.startsWith("YOUR_PAYPAL", ignoreCase = true) &&
            !rawHostedButtonId.contains("placeholder", ignoreCase = true)

        val firebaseSignedIn = safeCurrentUser() != null

        // Never infer Live readiness from a Client ID prefix (e.g. "BAA...").
        // Client configuration is strictly informational; server credentials & webhooks
        // (`PAYPAL_CLIENT_SECRET`, `PAYPAL_WEBHOOK_ID`, `PAYPAL_PLAN_WAQF_ANNUAL`) remain server-side.
        return when {
            env == "unconfigured" -> PayPalConfigAudit(
                mode = PayPalConfigurationMode.SANDBOX_LOCAL_VERIFIED,
                environment = "unconfigured",
                clientIdConfigured = hasClientId,
                cloudBackendCapable = false,
                isReadyWithoutError = false,
                statusBannerFr = "À configurer : PAYPAL_ENVIRONMENT doit être explicitement 'sandbox' ou 'live'.",
                hostedButtonId = "",
                currency = rawCurrency.orEmpty()
            )
            hasClientId && hasHostedButtonId && rawCurrency != null -> {
                val safeButtonId = rawHostedButtonId.replace("[^A-Za-z0-9_-]".toRegex(), "")
                PayPalConfigAudit(
                    mode = PayPalConfigurationMode.HOSTED_BUTTON_CHECKOUT,
                    environment = env,
                    clientIdConfigured = true,
                    cloudBackendCapable = firebaseSignedIn,
                    isReadyWithoutError = firebaseSignedIn,
                    statusBannerFr = if (firebaseSignedIn) {
                        "PayPal Hosted Checkout ($env • $rawCurrency • Bouton $safeButtonId) • vérification serveur requise"
                    } else {
                        "Connexion Firebase requise pour vérifier les paiements PayPal ($env • $rawCurrency)."
                    },
                    hostedButtonId = safeButtonId,
                    currency = rawCurrency
                )
            }
            hasClientId && hasHostedButtonId && rawCurrency == null -> PayPalConfigAudit(
                mode = PayPalConfigurationMode.SANDBOX_LOCAL_VERIFIED,
                environment = env,
                clientIdConfigured = true,
                cloudBackendCapable = false,
                isReadyWithoutError = false,
                statusBannerFr = "À configurer : PAYPAL_CURRENCY invalide ou manquant (EUR ou USD requis).",
                hostedButtonId = "",
                currency = ""
            )
            hasClientId && firebaseSignedIn -> PayPalConfigAudit(
                mode = PayPalConfigurationMode.CLOUD_FUNCTIONS_REST_API,
                environment = env,
                clientIdConfigured = true,
                cloudBackendCapable = true,
                isReadyWithoutError = rawCurrency != null,
                statusBannerFr = if (rawCurrency != null) {
                    "PayPal API Serveur ($env • $rawCurrency) — validation serveur requise"
                } else {
                    "À configurer : PAYPAL_CURRENCY invalide ou manquant (EUR ou USD requis)."
                },
                currency = rawCurrency.orEmpty()
            )
            hasClientId -> PayPalConfigAudit(
                mode = PayPalConfigurationMode.JS_CHECKOUT_ONLY,
                environment = env,
                clientIdConfigured = true,
                cloudBackendCapable = false,
                isReadyWithoutError = false,
                statusBannerFr = "Connexion Firebase requise pour initier et vérifier un paiement PayPal côté serveur.",
                currency = rawCurrency.orEmpty()
            )
            else -> PayPalConfigAudit(
                mode = PayPalConfigurationMode.SANDBOX_LOCAL_VERIFIED,
                environment = env,
                clientIdConfigured = false,
                cloudBackendCapable = false,
                isReadyWithoutError = false,
                statusBannerFr = "À configurer : PAYPAL_CLIENT_ID et secrets serveur Cloud Functions manquants.",
                currency = rawCurrency.orEmpty()
            )
        }
    }

    fun buildDirectHostedPaymentUrl(hostedButtonId: String): String {
        val safeButtonId = hostedButtonId.replace("[^A-Za-z0-9_-]".toRegex(), "")
        return "https://www.paypal.com/ncp/payment/$safeButtonId"
    }

    /**
     * Launches a verified HTTPS PayPal Hosted Payment page inside Chrome Custom Tabs.
     * Replaces legacy embedded WebView / inline JS SDK checkouts.
     */
    fun openHostedButtonInCustomTabs(activityOrContext: Context, hostedButtonId: String): Boolean {
        val safeButtonId = hostedButtonId.replace("[^A-Za-z0-9_-]".toRegex(), "")
        if (safeButtonId.isBlank()) return false
        return openApprovalUrlInCustomTabs(activityOrContext, buildDirectHostedPaymentUrl(safeButtonId))
    }

    /**
     * Prepares a PayPal Checkout order via Firebase Cloud Functions (`createPayPalOrder`, keeping
     * PayPal client secrets strictly server-side) for Chrome Custom Tabs approval.
     */
    suspend fun prepareSubscriptionPayment(
        payerEmail: String,
        tier: String,
        billingCycle: String,
        amountEur: Double,
        isRenewal: Boolean,
        installment4X: Boolean
    ): PayPalOrderPreparationResult = withContext(Dispatchers.IO) {
        val cleanEmail = payerEmail.trim()
        if (cleanEmail.isNotEmpty() && !cleanEmail.contains("@")) {
            return@withContext PayPalOrderPreparationResult.Failed("Adresse email PayPal invalide.")
        }
        if (amountEur <= 0.0) {
            return@withContext PayPalOrderPreparationResult.Failed("Le montant PayPal doit être supérieur à 0 €.")
        }

        val audit = auditConfiguration()
        val rawClientId = BuildConfig.PAYPAL_CLIENT_ID.trim()

        if (audit.mode == PayPalConfigurationMode.HOSTED_BUTTON_CHECKOUT) {
            return@withContext PayPalOrderPreparationResult.ReadyForWebCheckout(
                orderId = "", // Never generate synthetic/invented payment references on client.
                approvalUrl = buildDirectHostedPaymentUrl(audit.hostedButtonId),
                clientId = rawClientId,
                environment = audit.environment,
                amountEur = amountEur,
                tier = tier,
                billingCycle = billingCycle,
                installment4X = installment4X,
                hostedButtonId = audit.hostedButtonId,
                currency = audit.currency
            )
        }

        if (audit.mode == PayPalConfigurationMode.CLOUD_FUNCTIONS_REST_API) {
            val cloudCreated = createOrderViaCloudFunctions(tier, billingCycle, amountEur)
            if (cloudCreated != null && !isSyntheticPaymentReference(cloudCreated.first)) {
                return@withContext PayPalOrderPreparationResult.ReadyForWebCheckout(
                    orderId = cloudCreated.first,
                    approvalUrl = cloudCreated.second,
                    clientId = rawClientId,
                    environment = audit.environment,
                    amountEur = amountEur,
                    tier = tier,
                    billingCycle = billingCycle,
                    installment4X = installment4X,
                    currency = "EUR"
                )
            }
            return@withContext PayPalOrderPreparationResult.Failed(
                "Paiement non confirmé : impossible de créer une commande PayPal réelle côté serveur."
            )
        }

        if (audit.mode == PayPalConfigurationMode.JS_CHECKOUT_ONLY) {
            return@withContext PayPalOrderPreparationResult.Failed(
                "Connexion Firebase requise pour créer et vérifier une commande PayPal réelle côté serveur."
            )
        }

        return@withContext PayPalOrderPreparationResult.Failed(
            "Paiement PayPal indisponible : configurez PAYPAL_CLIENT_ID / PAYPAL_CLIENT_SECRET / PAYPAL_WEBHOOK_ID dans Cloud Functions."
        )
    }

    /**
     * Captures a server-created PayPal order via Firebase Cloud Functions when applicable,
     * signs the receipt with ECDSA P-256 (`SHA256withECDSA`), updates SessionManager, and writes to Firestore.
     */
    suspend fun finalizeAndPersistPayPalPayment(
        orderOrSubId: String,
        payerEmail: String,
        tier: String,
        billingCycle: String,
        amountEur: Double,
        isRenewal: Boolean,
        installment4X: Boolean,
        attemptRestCapture: Boolean = true
    ): PayPalPaymentResult = withContext(Dispatchers.IO) {
        val cleanRef = orderOrSubId.trim()
        if (!isValidPayPalReferenceFormat(cleanRef)) {
            return@withContext PayPalPaymentResult.Failed(
                "Paiement non confirmé : référence PayPal invalide ou artificielle refusée."
            )
        }

        val audit = auditConfiguration()
        val currencyCode = if (audit.mode == PayPalConfigurationMode.HOSTED_BUTTON_CHECKOUT) audit.currency else "EUR"
        val canCaptureOnServer = attemptRestCapture && audit.cloudBackendCapable && safeCurrentUser() != null
        if (!canCaptureOnServer) {
            Log.i(TAG, "PayPal checkout rejected: no server capture session available.")
            return@withContext PayPalPaymentResult.Failed(
                "Paiement non confirmé : vérification serveur authentifiée requise."
            )
        }

        val serverCapture = captureOrderViaCloudFunctions(cleanRef, tier, billingCycle, isRenewal)
            ?: return@withContext PayPalPaymentResult.Failed(
                "Paiement non confirmé : la capture PayPal n'a pas été confirmée par le serveur."
            )

        val now = System.currentTimeMillis()
        val serverTier = serverCapture["tier"]?.toString()?.takeIf { it.isNotBlank() } ?: tier
        val serverCycle = serverCapture["billingCycle"]?.toString()?.takeIf { it.isNotBlank() } ?: billingCycle
        val serverCurrency = PricingConfig.normalizeCurrency(serverCapture["currency"]?.toString()) ?: currencyCode
        val serverCaptureId = serverCapture["captureId"]?.toString()?.takeIf { it.isNotBlank() && !isSyntheticPaymentReference(it) } ?: cleanRef
        val serverExpiry = (serverCapture["expiryTimestamp"] as? Number)?.toLong()
        if (serverExpiry == null || serverExpiry <= 0L) {
            return@withContext PayPalPaymentResult.Failed(
                "Paiement non confirmé : échéance serveur manquante."
            )
        }
        val serverAmount = PricingConfig.getReferencePrice(serverTier, serverCycle, serverCurrency) ?: amountEur
        val normalizedEmail = payerEmail.trim()

        val authUser = safeCurrentUser()
        if (authUser != null) {
            safeFirestore()?.let { db ->
                val userDocRef = db.collection("users").document(authUser.uid)
                val auditLog = hashMapOf<String, Any>(
                    "action" to if (isRenewal) "MEMBERSHIP_RENEWAL_VERIFIED_PAYPAL" else "MEMBERSHIP_CHECKOUT_VERIFIED_PAYPAL",
                    "status" to "SERVER_CAPTURED",
                    "details" to "Paiement PayPal capturé et vérifié côté serveur ($serverTier • $serverCycle • $serverCurrency).",
                    "timestamp" to now,
                    "serverTimestamp" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                    "source" to "PAYPAL_CHECKOUT_GATEWAY"
                )
                val safeCaptureDocId = "paypal_${serverCaptureId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)}"
                val logRef = userDocRef.collection("activity_logs").document(safeCaptureDocId)
                db.runTransaction { tx ->
                    val existing = tx.get(logRef)
                    if (!existing.exists()) {
                        tx.set(logRef, auditLog)
                    }
                    null
                }.addOnFailureListener { e ->
                    android.util.Log.w("PayPalPaymentGateway", "Failed to write PayPal audit log (${e.javaClass.simpleName})")
                }
            }
        }

        val receiptPayload = "$serverCaptureId|$normalizedEmail|$serverTier|$serverCycle|$serverAmount|$serverCurrency|$serverExpiry|$now"
        val eccSignature = KeystoreManager.signData(receiptPayload)

        sessionManager.saveMembershipTier(serverTier)
        sessionManager.saveMembershipBillingCycle(serverCycle)
        sessionManager.saveMembershipExpiryTimestamp(serverExpiry)
        sessionManager.saveMembershipAutoRenew(false)
        sessionManager.saveMembershipStatus("ACTIVE")
        sessionManager.saveLastPaymentMethod("PAYPAL")
        sessionManager.saveLastTransactionRef(serverCaptureId)
        sessionManager.savePaypalSubscriptionId(cleanRef)
        if (!serverTier.equals("STANDARD", ignoreCase = true)) {
            sessionManager.saveHasPaidForPdf(true)
        }

        Log.i(TAG, "PayPal server-captured payment synced ($serverTier / $serverCycle).")

        PayPalPaymentResult.Success(
            orderOrSubscriptionId = serverCaptureId,
            payerEmail = normalizedEmail,
            amountEur = serverAmount,
            tier = serverTier,
            billingCycle = serverCycle,
            isRenewal = isRenewal,
            installment4X = installment4X,
            expiryTimestamp = serverExpiry,
            eccReceiptSignature = eccSignature,
            transactionTimestamp = now
        )
    }

    private suspend fun createOrderViaCloudFunctions(
        tier: String,
        billingCycle: String,
        amountEur: Double
    ): Pair<String, String?>? {
        return try {
            val payload = hashMapOf<String, Any>(
                "tier" to tier,
                "billingCycle" to billingCycle,
                "amountEur" to amountEur
            )
            val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("createPayPalOrder")
                    .call(payload)
                    .awaitTask()
            } ?: return null

            val dataMap = result.data as? Map<*, *> ?: return null
            val orderId = dataMap["orderId"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
            val approvalUrl = dataMap["approvalUrl"]?.toString()?.takeIf { it.isNotBlank() }
            orderId to approvalUrl
        } catch (e: Throwable) {
            Log.w(TAG, "Cloud Function createPayPalOrder unavailable (${e.javaClass.simpleName}); falling back to JS SDK v5.")
            null
        }
    }

    private suspend fun captureOrderViaCloudFunctions(
        orderId: String,
        tier: String,
        billingCycle: String,
        isRenewal: Boolean
    ): Map<*, *>? {
        return try {
            val payload = hashMapOf<String, Any>(
                "orderId" to orderId,
                "tier" to tier,
                "billingCycle" to billingCycle,
                "isRenewal" to isRenewal
            )
            val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("capturePayPalOrder")
                    .call(payload)
                    .awaitTask()
            } ?: return null

            val dataMap = result.data as? Map<*, *> ?: return null
            val status = dataMap["status"]?.toString().orEmpty()
            if (status.equals("COMPLETED", ignoreCase = true) || status.equals("ALREADY_CAPTURED", ignoreCase = true)) {
                dataMap
            } else {
                null
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Cloud Function capturePayPalOrder skipped (${e.javaClass.simpleName})")
            null
        }
    }

    /**
     * Asks the Cloud Function `verifyPayPalOrder` to verify a real PayPal Order ID directly
     * against the PayPal REST API, validating owner UID, exact amount/currency, and COMPLETED status.
     * Never accepts synthetic/invented IDs and never activates membership locally if unconfirmed.
     */
    suspend fun verifyOrderWithServer(orderId: String): PayPalOrderVerificationResult = withContext(Dispatchers.IO) {
        val cleanOrderId = orderId.trim()
        if (!isValidPayPalReferenceFormat(cleanOrderId)) {
            return@withContext PayPalOrderVerificationResult.NotConfirmed("Paiement non confirmé")
        }
        if (safeCurrentUser() == null) {
            return@withContext PayPalOrderVerificationResult.NotConfirmed(
                "Paiement non confirmé : connexion requise pour la vérification serveur."
            )
        }
        return@withContext try {
            val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("verifyPayPalOrder")
                    .call(hashMapOf("orderId" to cleanOrderId))
                    .awaitTask()
            } ?: return@withContext PayPalOrderVerificationResult.NotConfirmed("Paiement non confirmé")

            val map = result.data as? Map<*, *>
                ?: return@withContext PayPalOrderVerificationResult.NotConfirmed("Paiement non confirmé")
            val confirmed = map["confirmed"] as? Boolean ?: false
            val status = map["status"]?.toString().orEmpty()
            if (!confirmed || !status.equals("COMPLETED", ignoreCase = true)) {
                return@withContext PayPalOrderVerificationResult.NotConfirmed(
                    map["message"]?.toString()?.takeIf { it.isNotBlank() } ?: "Paiement non confirmé"
                )
            }

            val tier = map["tier"]?.toString().orEmpty()
            val billingCycle = map["billingCycle"]?.toString().orEmpty()
            val paymentKind = map["paymentKind"]?.toString().orEmpty()
            val currency = PricingConfig.normalizeCurrency(map["currency"]?.toString())
                ?: return@withContext PayPalOrderVerificationResult.NotConfirmed("Paiement non confirmé")
            val amount = (map["amount"] as? Number)?.toDouble()
                ?: return@withContext PayPalOrderVerificationResult.NotConfirmed("Paiement non confirmé")
            val captureId = map["captureId"]?.toString().orEmpty().ifBlank { cleanOrderId }
            val expiryTimestamp = (map["expiryTimestamp"] as? Number)?.toLong()
            val autoRenew = map["autoRenew"] as? Boolean ?: false

            if (paymentKind.equals("SUBSCRIPTION_PERIOD", ignoreCase = true) &&
                (tier.equals("EMERALD", ignoreCase = true) || tier.equals("WAQF_PATRON", ignoreCase = true))
            ) {
                sessionManager.saveMembershipTier(tier)
                sessionManager.saveMembershipBillingCycle(billingCycle)
                sessionManager.saveMembershipStatus("ACTIVE")
                sessionManager.saveMembershipAutoRenew(autoRenew)
                sessionManager.saveLastPaymentMethod("PAYPAL")
                sessionManager.saveLastTransactionRef(captureId)
                if (expiryTimestamp != null && expiryTimestamp > 0L) {
                    sessionManager.saveMembershipExpiryTimestamp(expiryTimestamp)
                }
                sessionManager.saveHasPaidForPdf(true)
            } else if (paymentKind.equals("PDF_UNLOCK", ignoreCase = true)) {
                sessionManager.saveHasPaidForPdf(true)
                sessionManager.saveLastTransactionRef(captureId)
            }

            PayPalOrderVerificationResult.Confirmed(
                orderId = cleanOrderId,
                captureId = captureId,
                tier = tier,
                billingCycle = billingCycle,
                paymentKind = paymentKind,
                currency = currency,
                amount = amount,
                expiryTimestamp = expiryTimestamp,
                autoRenew = autoRenew
            )
        } catch (e: Throwable) {
            Log.w(TAG, "verifyPayPalOrder failed (${e.javaClass.simpleName}).")
            PayPalOrderVerificationResult.NotConfirmed("Paiement non confirmé")
        }
    }

    /**
     * Fetches the real Waqf Annual billing plan price & currency from PayPal API via Cloud Functions.
     * Never invents or simulates a Live price when server credentials are unavailable.
     */
    suspend fun fetchWaqfAnnualPlanDetails(): PayPalPlanDetailsResult = withContext(Dispatchers.IO) {
        if (safeCurrentUser() == null) {
            return@withContext PayPalPlanDetailsResult.Unavailable("Connectez-vous pour consulter le tarif officiel PayPal du plan Waqf annuel.")
        }
        return@withContext try {
            val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("getPayPalPlanDetails")
                    .call(hashMapOf("subscriptionType" to "WAQF_ANNUAL"))
                    .awaitTask()
            } ?: return@withContext PayPalPlanDetailsResult.Unavailable("Délai dépassé lors de la lecture du plan PayPal.")

            val map = result.data as? Map<*, *>
                ?: return@withContext PayPalPlanDetailsResult.Unavailable("Réponse invalide du serveur PayPal.")
            val currency = PricingConfig.normalizeCurrency(map["currency"]?.toString())
                ?: return@withContext PayPalPlanDetailsResult.Unavailable("Devise PayPal non supportée.")
            val amountNum = (map["amount"] as? Number)?.toDouble()
                ?: map["amountStr"]?.toString()?.toDoubleOrNull()
                ?: return@withContext PayPalPlanDetailsResult.Unavailable("Montant du plan PayPal introuvable.")

            val planId = map["planId"]?.toString()?.trim()?.takeIf { it == WAQF_ANNUAL_PLAN_ID }
                ?: return@withContext PayPalPlanDetailsResult.Unavailable("Plan PayPal retourné incohérent avec $WAQF_ANNUAL_PLAN_ID.")

            PayPalPlanDetailsResult.Loaded(
                planId = planId,
                type = map["type"]?.toString() ?: "WAQF_ANNUAL",
                name = map["name"]?.toString() ?: "Waqf Patron Annuel",
                currency = currency,
                amount = amountNum,
                amountStr = map["amountStr"]?.toString() ?: String.format(Locale.US, "%.2f", amountNum),
                intervalUnit = map["intervalUnit"]?.toString() ?: "YEAR",
                status = map["status"]?.toString() ?: "UNKNOWN",
                environment = map["environment"]?.toString() ?: "unconfigured"
            )
        } catch (e: Throwable) {
            Log.w(TAG, "Unable to fetch PayPal plan details (${e.javaClass.simpleName}).")
            PayPalPlanDetailsResult.Unavailable("Tarif serveur PayPal indisponible (vérifiez la configuration Live des Cloud Functions).")
        }
    }

    /**
     * Requests the Cloud Function `createPayPalSubscription` to create a real PayPal Live subscription
     * for plan `P-9AV87381RR863301RNMVOINA` and returns a trusted HTTPS PayPal approval URL.
     */
    suspend fun createWaqfAnnualSubscription(): PayPalSubscriptionCreationResult = withContext(Dispatchers.IO) {
        if (safeCurrentUser() == null) {
            return@withContext PayPalSubscriptionCreationResult.Failed("Veuillez vous connecter avant de souscrire avec PayPal.")
        }
        return@withContext try {
            val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("createPayPalSubscription")
                    .call(hashMapOf("subscriptionType" to "WAQF_ANNUAL"))
                    .awaitTask()
            } ?: return@withContext PayPalSubscriptionCreationResult.Failed("Délai dépassé lors de la création de l'abonnement PayPal.")

            val map = result.data as? Map<*, *>
                ?: return@withContext PayPalSubscriptionCreationResult.Failed("Réponse invalide du serveur.")
            val subscriptionId = map["subscriptionId"]?.toString()?.takeIf { it.isNotBlank() }
                ?: return@withContext PayPalSubscriptionCreationResult.Failed("Identifiant d'abonnement PayPal manquant.")
            val approvalUrl = map["approvalUrl"]?.toString()?.takeIf { isTrustedPayPalApprovalUrl(it) }
                ?: return@withContext PayPalSubscriptionCreationResult.Failed("Lien d'approbation PayPal invalide ou non sécurisé.")

            val returnedPlanId = map["planId"]?.toString()?.trim()?.takeIf { it == WAQF_ANNUAL_PLAN_ID }
                ?: return@withContext PayPalSubscriptionCreationResult.Failed("Plan PayPal retourné invalide ou différent de $WAQF_ANNUAL_PLAN_ID.")

            sessionManager.savePaypalSubscriptionId(subscriptionId)
            PayPalSubscriptionCreationResult.ReadyForApproval(
                subscriptionId = subscriptionId,
                approvalUrl = approvalUrl,
                status = map["status"]?.toString() ?: "APPROVAL_PENDING",
                planId = returnedPlanId,
                type = map["type"]?.toString() ?: "WAQF_ANNUAL",
                trackingId = map["trackingId"]?.toString().orEmpty(),
                currency = PricingConfig.normalizeCurrency(map["currency"]?.toString()),
                amount = (map["amount"] as? Number)?.toDouble(),
                environment = map["environment"]?.toString() ?: "unconfigured"
            )
        } catch (e: Throwable) {
            Log.w(TAG, "createPayPalSubscription failed (${e.javaClass.simpleName}).")
            PayPalSubscriptionCreationResult.Failed("Impossible d'initier l'abonnement PayPal Live. Vérifiez la configuration des Cloud Functions.")
        }
    }

    fun getStoredPendingSubscriptionId(): String? =
        sessionManager.getPaypalSubscriptionId().trim().takeIf { isValidPayPalReferenceFormat(it) }

    /**
     * Asks the Cloud Function `verifyPayPalSubscription` to check the subscription status and
     * require a verified COMPLETED payment transaction directly from PayPal API.
     */
    suspend fun verifySubscriptionWithServer(
        subscriptionId: String? = null,
        trackingId: String? = null
    ): PayPalSubscriptionVerificationResult = withContext(Dispatchers.IO) {
        val cleanSubId = subscriptionId?.trim().orEmpty()
        if (cleanSubId.isNotEmpty() && !isValidPayPalReferenceFormat(cleanSubId)) {
            return@withContext PayPalSubscriptionVerificationResult.Failed(
                "Paiement non confirmé : identifiant d'abonnement PayPal invalide."
            )
        }
        if (safeCurrentUser() == null) {
            return@withContext PayPalSubscriptionVerificationResult.Failed("Utilisateur non authentifié.")
        }
        return@withContext try {
            val payload = hashMapOf<String, Any>(
                "expectedType" to "WAQF_ANNUAL",
                "expectedPlanId" to WAQF_ANNUAL_PLAN_ID
            )
            if (cleanSubId.isNotEmpty()) {
                payload["subscriptionId"] = cleanSubId
            }
            val cleanTracking = trackingId?.trim().orEmpty()
            if (cleanTracking.isNotEmpty()) {
                payload["trackingId"] = cleanTracking.take(128)
            }
            val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("verifyPayPalSubscription")
                    .call(payload)
                    .awaitTask()
            } ?: return@withContext PayPalSubscriptionVerificationResult.Failed("Délai dépassé lors de la vérification serveur PayPal.")

            val map = result.data as? Map<*, *>
                ?: return@withContext PayPalSubscriptionVerificationResult.Failed("Réponse invalide lors de la vérification PayPal.")
            val verifiedSubId = map["subscriptionId"]?.toString()?.takeIf { isValidPayPalReferenceFormat(it) }
                ?: return@withContext PayPalSubscriptionVerificationResult.Failed("Paiement non confirmé : identifiant d'abonnement introuvable.")

            val planId = map["planId"]?.toString().orEmpty()
            val type = map["type"]?.toString() ?: "WAQF_ANNUAL"
            val status = map["status"]?.toString()?.uppercase(Locale.ROOT) ?: "UNKNOWN"
            val paymentConfirmed = map["paymentConfirmed"] as? Boolean ?: false
            val currency = PricingConfig.normalizeCurrency(map["currency"]?.toString())
            val amount = (map["amount"] as? Number)?.toDouble()
            val nextRenewal = (map["nextRenewalTimestamp"] as? Number)?.toLong()
            val autoRenew = map["autoRenew"] as? Boolean ?: false
            val lastTransactionId = map["lastTransactionId"]?.toString()?.trim()?.takeIf { it.isNotEmpty() && !isSyntheticPaymentReference(it) }
            val lastPaymentAmount = (map["lastPaymentAmount"] as? Number)?.toDouble()
            val lastPaymentCurrency = PricingConfig.normalizeCurrency(map["lastPaymentCurrency"]?.toString())
            val lastVerifiedAt = (map["lastVerifiedAt"] as? Number)?.toLong()
            val serverTrackingId = map["trackingId"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val refunded = map["refunded"] as? Boolean ?: false
            val priceMismatch = map["priceMismatch"] as? Boolean ?: false
            val transactionsUnavailable = map["transactionsUnavailable"] as? Boolean ?: false
            val verificationMessage = map["verificationMessage"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

            val validWaqfPlan = !type.equals("WAQF_ANNUAL", ignoreCase = true) || planId == WAQF_ANNUAL_PLAN_ID
            val validPriceInfo = currency != null && amount != null && amount > 0.0
            val canActivate = paymentConfirmed && !refunded && !priceMismatch &&
                status == "ACTIVE" && validWaqfPlan && validPriceInfo

            if (canActivate) {
                sessionManager.saveMembershipTier("WAQF_PATRON")
                sessionManager.saveMembershipBillingCycle("ANNUAL")
                sessionManager.saveMembershipStatus("ACTIVE")
                sessionManager.saveMembershipAutoRenew(autoRenew)
                sessionManager.savePaypalSubscriptionId(verifiedSubId)
                sessionManager.saveLastPaymentMethod("PAYPAL")
                if (lastTransactionId != null) {
                    sessionManager.saveLastTransactionRef(lastTransactionId)
                }
                if (nextRenewal != null && nextRenewal > 0L) {
                    sessionManager.saveMembershipExpiryTimestamp(nextRenewal)
                }
            } else {
                sessionManager.savePaypalSubscriptionId(verifiedSubId)
                when (status) {
                    "EXPIRED", "REFUNDED" -> {
                        sessionManager.saveMembershipTier("STANDARD")
                        sessionManager.saveMembershipStatus(status)
                        sessionManager.saveMembershipAutoRenew(false)
                    }
                    "SUSPENDED", "PAYMENT_FAILED" -> {
                        sessionManager.saveMembershipStatus(status)
                        sessionManager.saveMembershipAutoRenew(false)
                    }
                    "CANCELLED", "CANCELED_AT_PERIOD_END" -> {
                        sessionManager.saveMembershipStatus(status)
                        sessionManager.saveMembershipAutoRenew(false)
                    }
                }
            }

            PayPalSubscriptionVerificationResult.Verified(
                subscriptionId = verifiedSubId,
                planId = planId,
                type = type,
                status = if (status == "ACTIVE" && !canActivate) "ACTIVATED_AWAITING_PAYMENT" else status,
                paypalStatus = map["paypalStatus"]?.toString()?.uppercase(Locale.ROOT) ?: status,
                paymentConfirmed = canActivate,
                currency = currency,
                amount = amount,
                nextRenewalTimestamp = nextRenewal,
                autoRenew = canActivate && autoRenew,
                lastTransactionId = lastTransactionId,
                lastPaymentAmount = lastPaymentAmount,
                lastPaymentCurrency = lastPaymentCurrency,
                lastVerifiedAt = lastVerifiedAt,
                trackingId = serverTrackingId,
                refunded = refunded,
                priceMismatch = priceMismatch,
                transactionsUnavailable = transactionsUnavailable,
                verificationMessage = verificationMessage
            )
        } catch (e: Throwable) {
            Log.w(TAG, "verifyPayPalSubscription failed (${e.javaClass.simpleName}).")
            PayPalSubscriptionVerificationResult.Failed("Impossible de vérifier l'abonnement auprès du serveur pour le moment.")
        }
    }

    /**
     * Requests server-side cancellation of the active subscription (calls PayPal API when applicable).
     */
    suspend fun cancelSubscriptionWithServer(): Result<Boolean> = withContext(Dispatchers.IO) {
        if (safeCurrentUser() == null) {
            return@withContext Result.failure(IllegalStateException("Utilisateur non authentifié."))
        }
        return@withContext try {
            val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("cancelMySubscription")
                    .call(hashMapOf<String, Any>())
                    .awaitTask()
            } ?: return@withContext Result.failure(IllegalStateException("Délai dépassé lors de l'annulation."))

            val map = result.data as? Map<*, *>
            val canceled = map?.get("canceled") as? Boolean ?: false
            if (canceled) {
                val newStatus = map?.get("membershipStatus")?.toString()?.uppercase(Locale.ROOT)
                    ?.takeIf { it == "EXPIRED" || it == "CANCELED_AT_PERIOD_END" }
                    ?: "CANCELED_AT_PERIOD_END"
                sessionManager.saveMembershipAutoRenew(false)
                sessionManager.saveMembershipStatus(newStatus)
                if (newStatus == "EXPIRED") {
                    sessionManager.saveMembershipTier("STANDARD")
                }
            }
            Result.success(canceled)
        } catch (e: Throwable) {
            Log.w(TAG, "cancelMySubscription failed (${e.javaClass.simpleName}).")
            Result.failure(e)
        }
    }

    /**
     * Launches a verified HTTPS PayPal approval URL inside Chrome Custom Tabs styled with
     * IDMuslim's emerald palette. Never launches non-HTTPS or non-PayPal URLs.
     */
    fun openApprovalUrlInCustomTabs(activityOrContext: Context, approvalUrl: String): Boolean {
        if (!isTrustedPayPalApprovalUrl(approvalUrl)) {
            Log.e(TAG, "Rejected untrusted PayPal approval URL.")
            return false
        }
        return try {
            val colorParams = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(0xFF064E3B.toInt())
                .build()
            val intent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(colorParams)
                .setShowTitle(true)
                .build()
            if (activityOrContext !is android.app.Activity) {
                intent.intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            intent.launchUrl(activityOrContext, Uri.parse(approvalUrl))
            true
        } catch (e: Throwable) {
            Log.e(TAG, "Unable to launch Custom Tabs: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun safeCurrentUser() = try {
        FirebaseAuth.getInstance().currentUser
    } catch (_: Throwable) {
        null
    }

    private fun safeFirestore(): FirebaseFirestore? = try {
        FirebaseHelper.getFirestore(context)
    } catch (_: Throwable) {
        null
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exc ->
            if (cont.isActive) cont.resumeWithException(exc)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }
}
