package com.example.payment

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.network.ApiClient
import com.example.network.SessionManager
import com.stripe.android.PaymentConfiguration
import com.stripe.android.Stripe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed class StripePaymentResult {
    data class Success(
        val paymentIntentId: String,
        val clientSecret: String,
        val last4: String,
        val cardBrand: String,
        val amountEur: Double,
        val tier: String,
        val billingCycle: String,
        val isRenewal: Boolean,
        val expiryTimestamp: Long,
        val transactionTimestamp: Long = System.currentTimeMillis()
    ) : StripePaymentResult()

    data class Failed(
        val errorMessage: String,
        val errorCode: String? = null
    ) : StripePaymentResult()

    object Canceled : StripePaymentResult()
}

/**
 * Stripe Android SDK Gateway for IDMuslim.
 *
 * Security policy:
 * - Zero hardcoded private or fallback Stripe keys in source code.
 * - Client code never mints fake PaymentIntents or writes unverified `SUCCEEDED`
 *   membership entitlements/receipts directly to Firestore. Payment creation, capture,
 *   and webhook verification must execute exclusively inside Cloud Functions (`functions/index.js`).
 */
class StripePaymentGateway private constructor(private val context: Context) {

    companion object {
        private const val TAG = "StripePaymentGateway"

        @Volatile
        private var instance: StripePaymentGateway? = null

        fun getInstance(context: Context): StripePaymentGateway {
            return instance ?: synchronized(this) {
                instance ?: StripePaymentGateway(context.applicationContext).also { instance = it }
            }
        }
    }

    private val sessionManager: SessionManager = ApiClient.getSessionManager()
    private var stripeClient: Stripe? = null
    private var isInitialized = false

    init {
        initializeSdk()
    }

    fun initializeSdk(customPublishableKey: String? = null) {
        try {
            val configuredBuildKey = BuildConfig.STRIPE_PUBLISHABLE_KEY.trim()
                .takeIf { it.isNotBlank() && !it.contains("placeholder", ignoreCase = true) }
            val key = customPublishableKey?.trim()?.takeIf { it.isNotBlank() }
                ?: sessionManager.getStripePublishableKey().trim().takeIf { it.isNotBlank() && !it.contains("placeholder", ignoreCase = true) }
                ?: configuredBuildKey
                ?: run {
                    Log.w(TAG, "Stripe publishable key not configured; SDK remains inactive.")
                    isInitialized = false
                    return
                }

            val isValidPublishableKey = (key.startsWith("pk_test_") || key.startsWith("pk_live_")) &&
                !key.startsWith("sk_") &&
                !key.startsWith("rk_") &&
                !key.startsWith("whsec_")
            if (!isValidPublishableKey) {
                Log.e(TAG, "Rejected invalid Stripe client key prefix; only pk_test_/pk_live_ publishable keys are allowed on device.")
                isInitialized = false
                stripeClient = null
                return
            }

            PaymentConfiguration.init(context, key)
            stripeClient = Stripe(context, key)
            isInitialized = true
            Log.i(TAG, "Stripe Android SDK initialized.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Stripe Android SDK: ${e.javaClass.simpleName}")
            isInitialized = false
        }
    }

    suspend fun processSubscriptionPayment(
        cardHolderName: String,
        cardNumber: String,
        expMonth: Int,
        expYear: Int,
        cvc: String,
        tier: String,
        billingCycle: String,
        amountEur: Double,
        isRenewal: Boolean = false
    ): StripePaymentResult = withContext(Dispatchers.IO) {
        val cleanCard = cardNumber.replace("\\s".toRegex(), "").replace("-", "")
        val cleanCvc = cvc.trim()
        val normalizedYear = if (expYear < 100) 2000 + expYear else expYear

        if (cleanCard.length < 13 || cleanCard.length > 19) {
            return@withContext StripePaymentResult.Failed("Numéro de carte bancaire invalide.")
        }
        if (expMonth !in 1..12) {
            return@withContext StripePaymentResult.Failed("Mois d'expiration invalide (1-12).")
        }
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val currentMonth = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH) + 1
        if (normalizedYear < currentYear || (normalizedYear == currentYear && expMonth < currentMonth)) {
            return@withContext StripePaymentResult.Failed("La carte bancaire est expirée.")
        }
        if (cleanCvc.length !in 3..4) {
            return@withContext StripePaymentResult.Failed("Cryptogramme visuel (CVV) invalide.")
        }

        // Fail closed: never simulate PaymentIntent success or mutate Firestore billing entitlements client-side.
        if (!isInitialized) {
            return@withContext StripePaymentResult.Failed(
                errorMessage = "Paiement Stripe indisponible : configurez STRIPE_PUBLISHABLE_KEY côté client et STRIPE_SECRET_KEY / STRIPE_WEBHOOK_SECRET dans Cloud Functions.",
                errorCode = "STRIPE_NOT_CONFIGURED"
            )
        }

        return@withContext StripePaymentResult.Failed(
            errorMessage = "La création et la confirmation du PaymentIntent Stripe doivent passer par le backend sécurisé (Cloud Functions + webhook signé).",
            errorCode = "SERVER_CONFIRMATION_REQUIRED"
        )
    }

    fun detectCardBrand(cardNumber: String): String {
        val clean = cardNumber.replace("\\s".toRegex(), "")
        return when {
            clean.startsWith("4") -> "Visa"
            clean.startsWith("51") || clean.startsWith("52") || clean.startsWith("53") ||
                clean.startsWith("54") || clean.startsWith("55") || clean.startsWith("22") ||
                clean.startsWith("23") || clean.startsWith("24") || clean.startsWith("25") ||
                clean.startsWith("26") || clean.startsWith("27") -> "MasterCard"
            clean.startsWith("34") || clean.startsWith("37") -> "American Express"
            clean.startsWith("60") || clean.startsWith("64") || clean.startsWith("65") -> "Discover"
            clean.startsWith("35") -> "JCB"
            clean.startsWith("30") || clean.startsWith("36") || clean.startsWith("38") -> "Diners Club"
            else -> "Carte Bancaire"
        }
    }
}
