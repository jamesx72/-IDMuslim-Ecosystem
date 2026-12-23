package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.payment.PayPalOrderVerificationResult
import com.example.payment.PayPalPaymentGateway
import com.example.payment.PayPalSubscriptionVerificationResult
import kotlinx.coroutines.launch

private val HostedEmeraldDeep = Color(0xFF064E3B)
private val HostedEmeraldMid = Color(0xFF047857)
private val HostedGoldSoft = Color(0xFFFDE68A)
private val HostedPayPalNavy = Color(0xFF003087)

/**
 * Native Jetpack Compose PayPal Hosted Checkout card powered exclusively by Chrome Custom Tabs.
 * Zero WebView, zero JavascriptInterface, zero inline JavaScript, zero synthetic payment IDs.
 *
 * Security rule: clicking "Vérifier statut" ALWAYS calls a real server verification endpoint
 * (`verifyPayPalOrder` or `verifyPayPalSubscription`) with a genuine PayPal Order/Subscription ID
 * and Firebase Auth UID. It NEVER invents a reference and displays "Paiement non confirmé"
 * whenever no real confirmed transaction exists.
 */
@Composable
fun PayPalHostedCheckoutCard(
    description: String = "Adhésion IDMuslim",
    hostedButtonId: String = BuildConfig.PAYPAL_HOSTED_BUTTON_ID.trim(),
    currency: String = BuildConfig.PAYPAL_CURRENCY.trim(),
    expectedOrderId: String? = null,
    language: String = "fr",
    onApproved: (approvedOrderId: String, payerEmail: String) -> Unit,
    onCancel: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val gateway = remember(context) { PayPalPaymentGateway.getInstance(context) }
    val audit = remember(gateway) { gateway.auditConfiguration() }
    val isFrench = language.equals("fr", ignoreCase = true)

    val effectiveButtonId = remember(hostedButtonId, audit.hostedButtonId) {
        hostedButtonId.trim().takeIf { it.isNotBlank() } ?: audit.hostedButtonId.trim()
    }
    val effectiveCurrency = remember(currency, audit.currency) {
        currency.trim().takeIf { it.isNotBlank() } ?: audit.currency.trim()
    }
    val hasValidConfig = effectiveButtonId.isNotBlank() && effectiveCurrency.isNotBlank()

    var launchError by remember { mutableStateOf<String?>(null) }
    var verificationError by remember { mutableStateOf<String?>(null) }
    var verificationSuccess by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    var hasOpenedCustomTab by remember { mutableStateOf(false) }
    var referenceInput by remember(expectedOrderId) {
        mutableStateOf(
            expectedOrderId?.trim()
                ?.takeUnless { PayPalPaymentGateway.isSyntheticPaymentReference(it) }
                .orEmpty()
        )
    }

    fun launchInCustomTabs() {
        launchError = null
        verificationError = null
        if (!hasValidConfig) {
            launchError = if (isFrench) {
                "Configuration PayPal incomplète (PAYPAL_HOSTED_BUTTON_ID ou devise manquant)."
            } else {
                "Incomplete PayPal configuration (missing PAYPAL_HOSTED_BUTTON_ID or currency)."
            }
            return
        }
        val opened = gateway.openHostedButtonInCustomTabs(context, effectiveButtonId)
        if (opened) {
            hasOpenedCustomTab = true
        } else {
            launchError = if (isFrench) {
                "Aucun navigateur sécurisé (Chrome Custom Tabs) n'est disponible sur cet appareil."
            } else {
                "No secure browser (Chrome Custom Tabs) is available on this device."
            }
        }
    }

    fun verifyRealStatusOnServer() {
        val cleanRef = referenceInput.trim()
        verificationError = null
        verificationSuccess = null
        val notConfirmedLabel = if (isFrench) "Paiement non confirmé" else "Payment not confirmed"

        if (!PayPalPaymentGateway.isValidPayPalReferenceFormat(cleanRef)) {
            verificationError = notConfirmedLabel
            return
        }

        isVerifying = true
        coroutineScope.launch {
            if (cleanRef.startsWith("I-", ignoreCase = true)) {
                when (val subRes = gateway.verifySubscriptionWithServer(cleanRef)) {
                    is PayPalSubscriptionVerificationResult.Verified -> {
                        isVerifying = false
                        if (subRes.paymentConfirmed && subRes.status.equals("ACTIVE", ignoreCase = true)) {
                            verificationSuccess = if (isFrench) {
                                "Paiement confirmé par le serveur."
                            } else {
                                "Payment confirmed by server."
                            }
                            onApproved(subRes.subscriptionId, "")
                        } else {
                            verificationError = notConfirmedLabel
                        }
                    }
                    is PayPalSubscriptionVerificationResult.Failed -> {
                        isVerifying = false
                        verificationError = notConfirmedLabel
                    }
                }
            } else {
                when (val orderRes = gateway.verifyOrderWithServer(cleanRef)) {
                    is PayPalOrderVerificationResult.Confirmed -> {
                        isVerifying = false
                        verificationSuccess = if (isFrench) {
                            "Paiement confirmé par le serveur."
                        } else {
                            "Payment confirmed by server."
                        }
                        onApproved(orderRes.orderId, "")
                    }
                    is PayPalOrderVerificationResult.NotConfirmed -> {
                        isVerifying = false
                        verificationError = notConfirmedLabel
                    }
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.White,
        border = BorderStroke(
            1.25.dp,
            Brush.linearGradient(listOf(HostedEmeraldMid, HostedGoldSoft, HostedPayPalNavy.copy(alpha = 0.5f)))
        ),
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("paypal_hosted_checkout_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Emerald & Gold Header matching Waqf card identity
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(HostedEmeraldDeep, HostedEmeraldMid)))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.White,
                            border = BorderStroke(1.dp, HostedGoldSoft),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("P", color = HostedPayPalNavy, fontWeight = FontWeight.Black, fontSize = 16.sp)
                            }
                        }
                        Column {
                            Text(
                                text = "PayPal Checkout",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                            Text(
                                text = if (hasValidConfig) {
                                    "${if (isFrench) "Bouton" else "Button"} $effectiveButtonId • $effectiveCurrency"
                                } else {
                                    if (isFrench) "Configuration manquante" else "Missing configuration"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = HostedGoldSoft
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White.copy(alpha = 0.16f),
                        border = BorderStroke(0.5.dp, HostedGoldSoft.copy(alpha = 0.6f))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = HostedGoldSoft,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "CUSTOM TABS",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = HostedEmeraldMid.copy(alpha = 0.07f),
                    border = BorderStroke(1.dp, HostedEmeraldMid.copy(alpha = 0.22f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = HostedEmeraldDeep
                        )
                        Text(
                            text = if (isFrench) {
                                "Ouverture sécurisée sur paypal.com dans Chrome Custom Tabs. Aucune référence artificielle n'est générée : la validation exige une confirmation réelle du serveur PayPal."
                            } else {
                                "Opens securely on paypal.com inside Chrome Custom Tabs. No synthetic reference is ever generated: activation requires real PayPal server confirmation."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = Color(0xFF475569)
                        )
                    }
                }

                launchError?.let { err ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = err,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                verificationError?.let { err ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("paypal_hosted_status_error")
                    ) {
                        Text(
                            text = err,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                verificationSuccess?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HostedEmeraldMid.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, HostedEmeraldMid.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            color = HostedEmeraldDeep,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Button(
                    onClick = { launchInCustomTabs() },
                    enabled = hasValidConfig && !isVerifying,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HostedPayPalNavy,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("paypal_hosted_open_browser_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenInBrowser,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isFrench) "Payer avec PayPal" else "Pay with PayPal",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp
                    )
                }

                if (hasOpenedCustomTab || referenceInput.isNotBlank()) {
                    OutlinedTextField(
                        value = referenceInput,
                        onValueChange = {
                            referenceInput = it.trim()
                            verificationError = null
                        },
                        label = {
                            Text(
                                if (isFrench) "Order ID / Subscription ID PayPal" else "PayPal Order ID / Subscription ID",
                                fontSize = 12.sp
                            )
                        },
                        placeholder = {
                            Text(
                                if (isFrench) "Ex: 5O190127TN364715T ou I-..." else "e.g. 5O190127TN364715T or I-...",
                                fontSize = 11.sp
                            )
                        },
                        singleLine = true,
                        enabled = !isVerifying,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("paypal_hosted_order_id_input"),
                        shape = RoundedCornerShape(12.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                hasOpenedCustomTab = false
                                verificationError = null
                                onCancel()
                            },
                            enabled = !isVerifying,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("paypal_hosted_cancel_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (isFrench) "Annuler" else "Cancel", fontSize = 12.sp, maxLines = 1)
                        }

                        Button(
                            onClick = { verifyRealStatusOnServer() },
                            enabled = !isVerifying,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = HostedEmeraldDeep),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("paypal_hosted_confirm_btn")
                        ) {
                            if (isVerifying) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.VerifiedUser,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isFrench) "Vérifier statut" else "Verify status",
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                Text(
                    text = if (isFrench) {
                        "Validation finale exclusivement côté serveur via API PayPal et webhook signé."
                    } else {
                        "Final activation happens strictly server-side via PayPal API and signed webhook."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 9.5.sp,
                    color = Color(0xFF64748B),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
