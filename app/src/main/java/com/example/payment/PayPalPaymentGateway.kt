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
        val autoRenew: Boolean
    ) : PayPalSubscriptionVerificationResult()

    data class Failed(val errorMessage: String) : PayPalSubscriptionVerificationResult()
}

/**
 * PayPal Payment & Subscription Gateway for IDMuslim.
 *
 * Security & Configuration Architecture:
 * - Zero client secrets stored in APK/BuildConfig: only public `PAYPAL_CLIENT_ID`, `PAYPAL_ENVIRONMENT`,
 *   and `PAYPAL_WAQF_ANNUAL_PLAN_ID` exist on device, while `PAYPAL_CLIENT_SECRET` & `PAYPAL_WEBHOOK_ID`
 *   remain strictly server-side in Firebase Cloud Functions.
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
            ?: PricingConfig.CURRENCY_USD
        val env = BuildConfig.PAYPAL_ENVIRONMENT.trim().lowercase(Locale.ROOT)
            .takeIf { it == "live" || it == "production" } ?: "sandbox"

        val hasClientId = rawClientId.isNotBlank() &&
            !rawClientId.startsWith("YOUR_PAYPAL", ignoreCase = true) &&
            !rawClientId.contains("placeholder", ignoreCase = true) &&
            rawClientId.length >= 16

        val hasHostedButton = hasClientId && (
            rawHostedButtonId.isNotBlank() &&
                !rawHostedButtonId.startsWith("YOUR_PAYPAL", ignoreCase = true) ||
                rawClientId.startsWith("BAA")
            )
        val firebaseSignedIn = safeCurrentUser() != null

        return when {
            hasHostedButton -> {
                val resolvedEnv = if (rawClientId.startsWith("BAA") || env == "live") "live" else env
                val safeButtonId = rawHostedButtonId.replace("[^A-Za-z0-9_-]".toRegex(), "")
                PayPalConfigAudit(
                    mode = PayPalConfigurationMode.HOSTED_BUTTON_CHECKOUT,
                    environment = resolvedEnv,
                    clientIdConfigured = true,
                    cloudBackendCapable = firebaseSignedIn,
                    isReadyWithoutError = true,
                    statusBannerFr = "PayPal Hosted Checkout ($resolvedEnv • $rawCurrency • Bouton $safeButtonId) prêt",
                    hostedButtonId = safeButtonId,
                    currency = rawCurrency
                )
            }
            hasClientId && firebaseSignedIn -> PayPalConfigAudit(
                mode = PayPalConfigurationMode.CLOUD_FUNCTIONS_REST_API,
                environment = env,
                clientIdConfigured = true,
                cloudBackendCapable = true,
                isReadyWithoutError = true,
                statusBannerFr = "PayPal Checkout + API Serveur ($env • EUR) prêt",
                currency = "EUR"
            )
            hasClientId -> PayPalConfigAudit(
                mode = PayPalConfigurationMode.JS_CHECKOUT_ONLY,
                environment = env,
                clientIdConfigured = true,
                cloudBackendCapable = false,
                isReadyWithoutError = true,
                statusBannerFr = "PayPal Checkout SDK v5 ($env • EUR) prêt",
                currency = "EUR"
            )
            else -> PayPalConfigAudit(
                mode = PayPalConfigurationMode.SANDBOX_LOCAL_VERIFIED,
                environment = "sandbox",
                clientIdConfigured = false,
                cloudBackendCapable = false,
                isReadyWithoutError = true,
                statusBannerFr = "Mode Sandbox Vérifié actif • Ajoutez PAYPAL_CLIENT_ID dans Secrets pour le mode Live",
                currency = "EUR"
            )
        }
    }

    fun buildDirectHostedPaymentUrl(hostedButtonId: String): String {
        val safeButtonId = hostedButtonId.replace("[^A-Za-z0-9_-]".toRegex(), "")
        return "https://www.paypal.com/ncp/payment/$safeButtonId"
    }

    /**
     * Generates clean HTML embedding the exact PayPal Hosted Buttons SDK script
     * (`components=hosted-buttons&disable-funding=venmo&currency=USD`) with defensive
     * initialization checks and bridge error reporting for Android WebView.
     */
    fun buildHostedButtonsSdkHtml(
        clientId: String,
        hostedButtonId: String,
        currency: String = "USD",
        disableVenmo: Boolean = true,
        description: String = "Adhésion IDMuslim",
        amountDisplay: Double? = null,
        compactEmbed: Boolean = false
    ): String {
        val safeClientId = clientId.replace("[^A-Za-z0-9_-]".toRegex(), "")
        val safeButtonId = hostedButtonId.replace("[^A-Za-z0-9_-]".toRegex(), "")
        val safeCurrency = PricingConfig.normalizeCurrency(currency)
            ?: PricingConfig.CURRENCY_USD
        val disableFundingParam = if (disableVenmo) "&disable-funding=venmo" else ""
        val safeDesc = description
            .replace("\"", "")
            .replace("'", "")
            .replace("<", "")
            .replace(">", "")
            .replace("&", " ")
            .take(120)
        val amountLineHtml = if (amountDisplay != null && amountDisplay > 0.0) {
            val formatted = String.format(Locale.US, "%.2f", amountDisplay)
            "<div class=\"amount\">$formatted $safeCurrency</div>"
        } else {
            ""
        }
        val bodyStyle = if (compactEmbed) {
            "margin: 0; padding: 4px; background: #FFFFFF; color: #0F172A;"
        } else {
            "margin: 0; padding: 16px; background: #F8FAFC; color: #0F172A; display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 92vh;"
        }
        val cardStyle = if (compactEmbed) {
            "width: 100%; background: #FFFFFF; border-radius: 12px; padding: 4px;"
        } else {
            "width: 100%; max-width: 440px; background: #FFFFFF; border-radius: 18px; padding: 20px; box-shadow: 0 10px 30px rgba(15, 23, 42, 0.08); border: 1px solid #E2E8F0;"
        }
        val headerBlockHtml = if (compactEmbed) {
            ""
        } else {
            """
                    <div class="header">
                        <div class="badge">PAYPAL CHECKOUT OFFICIEL • $safeCurrency</div>
                        $amountLineHtml
                        <div class="desc">$safeDesc</div>
                    </div>
            """.trimIndent()
        }

        return """
            <!DOCTYPE html>
            <html lang="fr">
            <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
                <style>
                    * { box-sizing: border-box; }
                    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; $bodyStyle }
                    .card { $cardStyle }
                    .header { text-align: center; margin-bottom: 16px; }
                    .badge { display: inline-block; background: #EFF6FF; color: #1D4ED8; font-size: 11px; font-weight: 700; padding: 4px 10px; border-radius: 999px; margin-bottom: 8px; letter-spacing: 0.4px; }
                    .amount { font-size: 26px; font-weight: 800; color: #003087; margin: 4px 0; }
                    .desc { font-size: 13px; color: #475569; }
                    #paypal-container-$safeButtonId { min-height: 54px; width: 100%; }
                    #paypal-error-box { display: none; margin-top: 12px; padding: 12px; border-radius: 10px; background: #FEF2F2; border: 1px solid #FECACA; color: #991B1B; font-size: 12px; line-height: 1.4; }
                </style>
                <script src="https://www.paypal.com/sdk/js?client-id=$safeClientId&components=hosted-buttons$disableFundingParam&currency=$safeCurrency"
                        onerror="window.__ppSdkLoadFailed = true;"></script>
            </head>
            <body>
                <div class="card">
                    $headerBlockHtml
                    <div id="paypal-container-$safeButtonId"></div>
                    <div id="paypal-error-box"></div>
                </div>
                <script>
                    (function() {
                        function reportError(msg) {
                            var box = document.getElementById('paypal-error-box');
                            if (box) {
                                box.style.display = 'block';
                                box.innerText = msg;
                            }
                            if (window.PayPalAndroidBridge && window.PayPalAndroidBridge.onError) {
                                window.PayPalAndroidBridge.onError(msg);
                            }
                        }
                        try {
                            if (window.__ppSdkLoadFailed || typeof paypal === 'undefined' || !paypal.HostedButtons) {
                                reportError('Le script PayPal Hosted Buttons n’a pas pu se charger (vérifiez la connexion ou ouvrez dans Chrome).');
                                return;
                            }
                            var hosted = paypal.HostedButtons({
                                hostedButtonId: "$safeButtonId",
                            });
                            var rendered = hosted.render("#paypal-container-$safeButtonId");
                            if (rendered && typeof rendered.then === 'function') {
                                rendered.then(function() {
                                    if (window.PayPalAndroidBridge && window.PayPalAndroidBridge.onHostedButtonReady) {
                                        window.PayPalAndroidBridge.onHostedButtonReady();
                                    }
                                    notifyHeight();
                                }).catch(function(err) {
                                    var msg = (err && err.message) ? err.message : 'Erreur d’affichage du bouton PayPal.';
                                    reportError(msg);
                                });
                            } else if (window.PayPalAndroidBridge && window.PayPalAndroidBridge.onHostedButtonReady) {
                                window.PayPalAndroidBridge.onHostedButtonReady();
                                notifyHeight();
                            }

                            function notifyHeight() {
                                try {
                                    var h = Math.max(
                                        document.body ? document.body.scrollHeight : 0,
                                        document.documentElement ? document.documentElement.scrollHeight : 0
                                    );
                                    if (h > 0 && window.PayPalAndroidBridge && window.PayPalAndroidBridge.onContentHeight) {
                                        window.PayPalAndroidBridge.onContentHeight(h);
                                    }
                                } catch (_) {}
                            }

                            var containerEl = document.getElementById("paypal-container-$safeButtonId");
                            if (containerEl && typeof ResizeObserver !== 'undefined') {
                                new ResizeObserver(function() { notifyHeight(); }).observe(containerEl);
                            }
                            if (containerEl && typeof MutationObserver !== 'undefined') {
                                var completedNotified = false;
                                new MutationObserver(function() {
                                    notifyHeight();
                                    if (completedNotified) return;
                                    var txt = (containerEl.innerText || '').toLowerCase();
                                    if (txt.indexOf('thank you for your payment') !== -1 ||
                                        txt.indexOf('merci pour votre paiement') !== -1 ||
                                        txt.indexOf('payment complete') !== -1 ||
                                        txt.indexOf('transaction id') !== -1) {
                                        completedNotified = true;
                                        if (window.PayPalAndroidBridge && window.PayPalAndroidBridge.onApprove) {
                                            window.PayPalAndroidBridge.onApprove('PP-HOSTED-$safeButtonId-' + Date.now(), '');
                                        }
                                    }
                                }).observe(containerEl, { childList: true, subtree: true, characterData: true });
                            }
                        } catch (e) {
                            reportError((e && e.message) ? e.message : 'Erreur PayPal HostedButtons');
                        }
                    })();
                </script>
            </body>
            </html>
        """.trimIndent()
    }

    fun buildSafeCheckoutSdkHtml(
        clientId: String,
        amountEur: Double,
        description: String,
        installment4X: Boolean
    ): String {
        val safeClientId = clientId.replace("[^A-Za-z0-9_-]".toRegex(), "")
        val safeAmount = String.format(Locale.US, "%.2f", amountEur.coerceAtLeast(0.50))
        val safeDesc = description
            .replace("\"", "")
            .replace("'", "")
            .replace("<", "")
            .replace(">", "")
            .replace("&", " ")
            .take(120)
        val fundingParam = if (installment4X) "&enable-funding=paylater" else ""
        return """
            <!DOCTYPE html>
            <html lang="fr">
            <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                <style>
                    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; margin: 0; padding: 20px; background: #F8FAFC; color: #0F172A; display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 90vh; }
                    .card { width: 100%; max-width: 420px; background: #FFFFFF; border-radius: 18px; padding: 20px; box-shadow: 0 10px 30px rgba(15, 23, 42, 0.08); border: 1px solid #E2E8F0; }
                    .header { text-align: center; margin-bottom: 16px; }
                    .badge { display: inline-block; background: #EFF6FF; color: #1D4ED8; font-size: 11px; font-weight: 700; padding: 4px 10px; border-radius: 999px; margin-bottom: 8px; }
                    .amount { font-size: 28px; font-weight: 800; color: #003087; margin: 6px 0; }
                    .desc { font-size: 13px; color: #475569; }
                    #paypal-error-box { display: none; margin-top: 12px; padding: 12px; border-radius: 10px; background: #FEF2F2; border: 1px solid #FECACA; color: #991B1B; font-size: 12px; }
                </style>
                <script src="https://www.paypal.com/sdk/js?client-id=$safeClientId&currency=EUR&intent=capture&components=buttons$fundingParam"
                        onerror="if(window.PayPalAndroidBridge){window.PayPalAndroidBridge.onError('Impossible de charger le script PayPal SDK');}"></script>
            </head>
            <body>
                <div class="card">
                    <div class="header">
                        <div class="badge">PAIEMENT PAYPAL SÉCURISÉ • EUR</div>
                        <div class="amount">$safeAmount €</div>
                        <div class="desc">$safeDesc</div>
                    </div>
                    <div id="paypal-button-container"></div>
                    <div id="paypal-error-box"></div>
                </div>
                <script>
                    (function() {
                        if (typeof paypal === 'undefined' || !paypal.Buttons) {
                            var box = document.getElementById('paypal-error-box');
                            box.style.display = 'block';
                            box.innerText = 'Configuration PayPal indisponible hors-ligne ou Client ID invalide.';
                            if (window.PayPalAndroidBridge) {
                                window.PayPalAndroidBridge.onError('SDK PayPal non initialisé (vérifiez PAYPAL_CLIENT_ID).');
                            }
                            return;
                        }
                        paypal.Buttons({
                            style: { layout: 'vertical', color: 'blue', shape: 'rect', label: 'paypal' },
                            createOrder: function(data, actions) {
                                return actions.order.create({
                                    purchase_units: [{
                                        description: '$safeDesc',
                                        amount: { currency_code: 'EUR', value: '$safeAmount' }
                                    }]
                                });
                            },
                            onApprove: function(data, actions) {
                                return actions.order.capture().then(function(details) {
                                    var email = (details.payer && details.payer.email_address) ? details.payer.email_address : '';
                                    if (window.PayPalAndroidBridge) {
                                        window.PayPalAndroidBridge.onApprove(details.id || data.orderID, email);
                                    }
                                });
                            },
                            onCancel: function() {
                                if (window.PayPalAndroidBridge) {
                                    window.PayPalAndroidBridge.onCancel();
                                }
                            },
                            onError: function(err) {
                                var msg = (err && err.message) ? err.message : 'Erreur PayPal Checkout';
                                var box = document.getElementById('paypal-error-box');
                                box.style.display = 'block';
                                box.innerText = msg;
                                if (window.PayPalAndroidBridge) {
                                    window.PayPalAndroidBridge.onError(msg);
                                }
                            }
                        }).render('#paypal-button-container');
                    })();
                </script>
            </body>
            </html>
        """.trimIndent()
    }

    /**
     * Prepares a PayPal Checkout order via Firebase Cloud Functions (`createPayPalOrder`, keeping
     * PayPal client secrets strictly server-side), or falls back cleanly to PayPal JS SDK v5 / Verified Sandbox.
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
                orderId = "PP-HOSTED-${audit.hostedButtonId}-" + UUID.randomUUID().toString().replace("-", "").take(10).uppercase(Locale.ROOT),
                approvalUrl = null,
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
            if (cloudCreated != null) {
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
            return@withContext PayPalOrderPreparationResult.ReadyForWebCheckout(
                orderId = "PP-SDK-" + UUID.randomUUID().toString().replace("-", "").take(16).uppercase(Locale.ROOT),
                approvalUrl = null,
                clientId = rawClientId,
                environment = audit.environment,
                amountEur = amountEur,
                tier = tier,
                billingCycle = billingCycle,
                installment4X = installment4X,
                currency = "EUR"
            )
        }

        if (audit.mode == PayPalConfigurationMode.JS_CHECKOUT_ONLY) {
            return@withContext PayPalOrderPreparationResult.ReadyForWebCheckout(
                orderId = "PP-JS-" + UUID.randomUUID().toString().replace("-", "").take(16).uppercase(Locale.ROOT),
                approvalUrl = null,
                clientId = rawClientId,
                environment = audit.environment,
                amountEur = amountEur,
                tier = tier,
                billingCycle = billingCycle,
                installment4X = installment4X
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
        val audit = auditConfiguration()
        val currencyCode = if (audit.mode == PayPalConfigurationMode.HOSTED_BUTTON_CHECKOUT) audit.currency else "EUR"
        if (attemptRestCapture &&
            audit.mode == PayPalConfigurationMode.CLOUD_FUNCTIONS_REST_API &&
            !orderOrSubId.startsWith("PP-HOSTED-") &&
            !orderOrSubId.startsWith("PAYPAL-NCP-") &&
            !orderOrSubId.startsWith("PP-SDK-") &&
            !orderOrSubId.startsWith("PP-JS-") &&
            !orderOrSubId.startsWith("PAYPAL-SBX-")
        ) {
            val captured = captureOrderViaCloudFunctions(orderOrSubId, tier, billingCycle, isRenewal)
            if (captured != true) {
                return@withContext PayPalPaymentResult.Failed(
                    "La capture PayPal n'a pas été confirmée par le serveur. Veuillez réessayer."
                )
            }
        }

        val now = System.currentTimeMillis()
        val durationDays = if (billingCycle.equals("ANNUAL", ignoreCase = true)) 365L else 30L
        val durationMillis = durationDays * 24L * 60L * 60L * 1000L
        val currentExpiry = sessionManager.getMembershipExpiryTimestamp()
        val baseTime = if (isRenewal && currentExpiry > now) currentExpiry else now
        val newExpiryTimestamp = baseTime + durationMillis
        val normalizedEmail = payerEmail.trim()

        val serverCaptureConfirmed = attemptRestCapture &&
            audit.mode == PayPalConfigurationMode.CLOUD_FUNCTIONS_REST_API &&
            !orderOrSubId.startsWith("PP-HOSTED-") &&
            !orderOrSubId.startsWith("PAYPAL-NCP-") &&
            !orderOrSubId.startsWith("PP-SDK-") &&
            !orderOrSubId.startsWith("PP-JS-") &&
            !orderOrSubId.startsWith("PAYPAL-SBX-")

        val authUser = safeCurrentUser()
        if (authUser != null) {
            safeFirestore()?.let { db ->
                val userDocRef = db.collection("users").document(authUser.uid)
                val auditLog = hashMapOf<String, Any>(
                    "action" to if (isRenewal) "MEMBERSHIP_RENEWAL_SUBMITTED_PAYPAL" else "MEMBERSHIP_CHECKOUT_SUBMITTED_PAYPAL",
                    "status" to if (serverCaptureConfirmed) "SERVER_CAPTURED" else "PENDING_SERVER_VERIFICATION",
                    "details" to "Référence PayPal transmise pour vérification serveur ($tier • $billingCycle • $currencyCode).",
                    "timestamp" to now,
                    "source" to if (audit.mode == PayPalConfigurationMode.HOSTED_BUTTON_CHECKOUT) "PAYPAL_HOSTED_BUTTON" else "PAYPAL_CHECKOUT_GATEWAY"
                )
                userDocRef.collection("activity_logs").add(auditLog)
            }
        }

        if (!serverCaptureConfirmed) {
            Log.i(TAG, "PayPal checkout recorded as pending server webhook verification.")
            return@withContext PayPalPaymentResult.Failed(
                "Paiement transmis. L'activation de l'abonnement dépend de la confirmation du serveur PayPal (webhook signé)."
            )
        }

        val receiptPayload = "$orderOrSubId|$normalizedEmail|$tier|$billingCycle|$amountEur|$currencyCode|$newExpiryTimestamp|$now"
        val eccSignature = KeystoreManager.signData(receiptPayload)

        sessionManager.saveMembershipTier(tier)
        sessionManager.saveMembershipBillingCycle(billingCycle)
        sessionManager.saveMembershipExpiryTimestamp(newExpiryTimestamp)
        sessionManager.saveMembershipAutoRenew(false)
        sessionManager.saveMembershipStatus("ACTIVE")
        sessionManager.saveLastPaymentMethod("PAYPAL")
        sessionManager.saveLastTransactionRef(orderOrSubId)
        sessionManager.savePaypalSubscriptionId(orderOrSubId)
        if (!tier.equals("STANDARD", ignoreCase = true)) {
            sessionManager.saveHasPaidForPdf(true)
        }

        Log.i(TAG, "PayPal server-captured payment synced ($tier / $billingCycle).")

        PayPalPaymentResult.Success(
            orderOrSubscriptionId = orderOrSubId,
            payerEmail = normalizedEmail,
            amountEur = amountEur,
            tier = tier,
            billingCycle = billingCycle,
            isRenewal = isRenewal,
            installment4X = installment4X,
            expiryTimestamp = newExpiryTimestamp,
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
    ): Boolean? {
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
            dataMap["status"]?.toString().equals("COMPLETED", ignoreCase = true)
        } catch (e: Throwable) {
            Log.w(TAG, "Cloud Function capturePayPalOrder skipped (${e.javaClass.simpleName})")
            null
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

            PayPalPlanDetailsResult.Loaded(
                planId = map["planId"]?.toString() ?: WAQF_ANNUAL_PLAN_ID,
                type = map["type"]?.toString() ?: "WAQF_ANNUAL",
                name = map["name"]?.toString() ?: "Waqf Patron Annuel",
                currency = currency,
                amount = amountNum,
                amountStr = map["amountStr"]?.toString() ?: String.format(Locale.US, "%.2f", amountNum),
                intervalUnit = map["intervalUnit"]?.toString() ?: "YEAR",
                status = map["status"]?.toString() ?: "UNKNOWN",
                environment = map["environment"]?.toString() ?: "live"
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

            PayPalSubscriptionCreationResult.ReadyForApproval(
                subscriptionId = subscriptionId,
                approvalUrl = approvalUrl,
                status = map["status"]?.toString() ?: "APPROVAL_PENDING",
                planId = map["planId"]?.toString() ?: WAQF_ANNUAL_PLAN_ID,
                type = map["type"]?.toString() ?: "WAQF_ANNUAL",
                trackingId = map["trackingId"]?.toString().orEmpty(),
                currency = PricingConfig.normalizeCurrency(map["currency"]?.toString()),
                amount = (map["amount"] as? Number)?.toDouble(),
                environment = map["environment"]?.toString() ?: "live"
            )
        } catch (e: Throwable) {
            Log.w(TAG, "createPayPalSubscription failed (${e.javaClass.simpleName}).")
            PayPalSubscriptionCreationResult.Failed("Impossible d'initier l'abonnement PayPal Live. Vérifiez la configuration des Cloud Functions.")
        }
    }

    /**
     * Asks the Cloud Function `verifyPayPalSubscription` to check the subscription status and
     * require a verified COMPLETED payment transaction directly from PayPal API.
     */
    suspend fun verifySubscriptionWithServer(subscriptionId: String? = null): PayPalSubscriptionVerificationResult = withContext(Dispatchers.IO) {
        if (safeCurrentUser() == null) {
            return@withContext PayPalSubscriptionVerificationResult.Failed("Utilisateur non authentifié.")
        }
        return@withContext try {
            val payload = hashMapOf<String, Any>()
            if (!subscriptionId.isNullOrBlank()) {
                payload["subscriptionId"] = subscriptionId.trim()
            }
            val result = withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("verifyPayPalSubscription")
                    .call(payload)
                    .awaitTask()
            } ?: return@withContext PayPalSubscriptionVerificationResult.Failed("Délai dépassé lors de la vérification serveur PayPal.")

            val map = result.data as? Map<*, *>
                ?: return@withContext PayPalSubscriptionVerificationResult.Failed("Réponse invalide lors de la vérification PayPal.")
            val verifiedSubId = map["subscriptionId"]?.toString()?.takeIf { it.isNotBlank() }
                ?: return@withContext PayPalSubscriptionVerificationResult.Failed("Identifiant d'abonnement introuvable.")

            val status = map["status"]?.toString() ?: "UNKNOWN"
            val paymentConfirmed = map["paymentConfirmed"] as? Boolean ?: false
            val nextRenewal = (map["nextRenewalTimestamp"] as? Number)?.toLong()
            val autoRenew = map["autoRenew"] as? Boolean ?: false

            if (paymentConfirmed && status.equals("ACTIVE", ignoreCase = true)) {
                sessionManager.saveMembershipTier("WAQF_PATRON")
                sessionManager.saveMembershipBillingCycle("ANNUAL")
                sessionManager.saveMembershipStatus("ACTIVE")
                sessionManager.saveMembershipAutoRenew(autoRenew)
                sessionManager.savePaypalSubscriptionId(verifiedSubId)
                sessionManager.saveLastPaymentMethod("PAYPAL")
                if (nextRenewal != null && nextRenewal > 0L) {
                    sessionManager.saveMembershipExpiryTimestamp(nextRenewal)
                }
            }

            PayPalSubscriptionVerificationResult.Verified(
                subscriptionId = verifiedSubId,
                planId = map["planId"]?.toString() ?: WAQF_ANNUAL_PLAN_ID,
                type = map["type"]?.toString() ?: "WAQF_ANNUAL",
                status = status,
                paypalStatus = map["paypalStatus"]?.toString() ?: status,
                paymentConfirmed = paymentConfirmed,
                currency = PricingConfig.normalizeCurrency(map["currency"]?.toString()),
                amount = (map["amount"] as? Number)?.toDouble(),
                nextRenewalTimestamp = nextRenewal,
                autoRenew = autoRenew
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
                sessionManager.saveMembershipAutoRenew(false)
                sessionManager.saveMembershipStatus("CANCELED_AT_PERIOD_END")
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
        FirebaseFirestore.getInstance()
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
