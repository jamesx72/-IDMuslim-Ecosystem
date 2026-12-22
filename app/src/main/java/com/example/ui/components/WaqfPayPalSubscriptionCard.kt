package com.example.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import com.example.payment.PayPalPaymentGateway
import com.example.payment.PayPalPlanDetailsResult
import com.example.payment.PayPalSubscriptionCreationResult
import com.example.payment.PayPalSubscriptionReturnBus
import com.example.payment.PayPalSubscriptionVerificationResult
import com.example.payment.PricingConfig
import com.example.ui.viewmodels.EventViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val EmeraldDeep = Color(0xFF064E3B)
private val EmeraldBright = Color(0xFF059669)
private val GoldRich = Color(0xFFD97706)
private val GoldSoft = Color(0xFFFFD700)

/**
 * Native Jetpack Compose card for the official PayPal Live Waqf Annual subscription
 * (`P-9AV87381RR863301RNMVOINA`).
 *
 * Security design:
 * - Zero embedded JavaScript or PayPal secrets inside Kotlin/Compose.
 * - Plan price/currency is fetched exclusively from the server (`getPayPalPlanDetails`).
 * - Checkout opens exclusively in Chrome Custom Tabs on a verified HTTPS `*.paypal.com` URL.
 * - Paid activation requires server verification (`verifyPayPalSubscription`) / signed webhook.
 */
@Composable
fun WaqfPayPalSubscriptionCard(
    viewModel: EventViewModel,
    onSubscriptionConfirmed: () -> Unit = {}
) {
    val context = LocalContext.current
    val gateway = remember(context) { PayPalPaymentGateway.getInstance(context) }

    val currentTier by viewModel.membershipTier.collectAsState()
    val currentStatus by viewModel.membershipStatus.collectAsState()
    val expiryTimestamp by viewModel.membershipExpiryTimestamp.collectAsState()
    val autoRenew by viewModel.membershipAutoRenew.collectAsState()
    val returnEvent by PayPalSubscriptionReturnBus.pendingReturn.collectAsState()

    var planState by remember { mutableStateOf<PayPalPlanDetailsResult?>(null) }
    var isLoadingPlan by remember { mutableStateOf(true) }
    var isCreating by remember { mutableStateOf(false) }
    var isVerifying by remember { mutableStateOf(false) }
    var isCanceling by remember { mutableStateOf(false) }
    var showCancelConfirm by remember { mutableStateOf(false) }
    var lastVerification by remember { mutableStateOf<PayPalSubscriptionVerificationResult.Verified?>(null) }
    var pendingSubId by remember { mutableStateOf(PayPalSubscriptionReturnBus.awaitingSubscriptionId) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isErrorBanner by remember { mutableStateOf(false) }

    // Fetch authoritative live plan details from Cloud Functions on open
    LaunchedEffect(Unit) {
        isLoadingPlan = true
        viewModel.fetchWaqfAnnualPlanDetails(context) { details ->
            planState = details
            isLoadingPlan = false
        }
    }

    // Automatically verify with server when returning from Chrome Custom Tabs
    LaunchedEffect(returnEvent) {
        val evt = returnEvent ?: return@LaunchedEffect
        PayPalSubscriptionReturnBus.consume()
        if (evt.canceled) {
            PayPalSubscriptionReturnBus.awaitingSubscriptionId = null
            pendingSubId = null
            statusMessage = "Approbation PayPal annulée. Aucun prélèvement n'a été confirmé."
            isErrorBanner = false
            return@LaunchedEffect
        }
        val subIdToVerify = evt.subscriptionId ?: pendingSubId
        if (!subIdToVerify.isNullOrBlank()) {
            isVerifying = true
            statusMessage = "Vérification de votre paiement auprès du serveur PayPal..."
            isErrorBanner = false
            viewModel.verifyPayPalWaqfSubscription(context, subIdToVerify) { res ->
                isVerifying = false
                when (res) {
                    is PayPalSubscriptionVerificationResult.Verified -> {
                        lastVerification = res
                        pendingSubId = if (res.paymentConfirmed) null else res.subscriptionId
                        if (res.paymentConfirmed && res.status.equals("ACTIVE", ignoreCase = true)) {
                            statusMessage = "Paiement confirmé et vérifié par le serveur ! Merci pour votre soutien Waqf."
                            isErrorBanner = false
                            onSubscriptionConfirmed()
                        } else if (res.status == "ACTIVATED_AWAITING_PAYMENT") {
                            statusMessage = "Abonnement approuvé sur PayPal, en attente de confirmation définitive du paiement."
                            isErrorBanner = false
                        } else {
                            statusMessage = "Statut serveur actuel : ${humanStatusLabel(res.status)}"
                            isErrorBanner = res.status in setOf("PAYMENT_FAILED", "SUSPENDED", "REFUNDED")
                        }
                    }
                    is PayPalSubscriptionVerificationResult.Failed -> {
                        statusMessage = res.errorMessage
                        isErrorBanner = true
                    }
                }
            }
        }
    }

    val isActiveWaqf = currentTier.equals("WAQF_PATRON", ignoreCase = true) &&
        (currentStatus.equals("ACTIVE", ignoreCase = true) ||
            lastVerification?.let { it.paymentConfirmed && it.status.equals("ACTIVE", ignoreCase = true) } == true)

    val effectiveRenewalMs = lastVerification?.nextRenewalTimestamp
        ?: expiryTimestamp.takeIf { it > 0L && isActiveWaqf }
    val renewalText = remember(effectiveRenewalMs) {
        effectiveRenewalMs?.let {
            SimpleDateFormat("dd MMMM yyyy", Locale.FRENCH).format(Date(it))
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(
            1.5.dp,
            Brush.linearGradient(listOf(EmeraldBright, GoldSoft, GoldRich))
        ),
        shadowElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("waqf_paypal_subscription_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Premium Emerald & Gold Header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.linearGradient(listOf(EmeraldDeep, EmeraldBright)))
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = GoldSoft.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, GoldSoft),
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.VolunteerActivism,
                                    contentDescription = null,
                                    tint = GoldSoft,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "Waqf Patron Annuel",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Black,
                                color = Color.White
                            )
                            Text(
                                text = "Plan ${PayPalPaymentGateway.WAQF_ANNUAL_PLAN_ID}",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.5.sp,
                                color = GoldSoft
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = GoldRich,
                        border = BorderStroke(1.dp, GoldSoft.copy(alpha = 0.7f))
                    ) {
                        Text(
                            text = "PAYPAL LIVE",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Authoritative Plan Price fetched from PayPal Server Config
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = EmeraldBright.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, EmeraldBright.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Tarif officiel du plan",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldDeep,
                                fontWeight = FontWeight.Bold
                            )
                            when (val state = planState) {
                                is PayPalPlanDetailsResult.Loaded -> {
                                    Text(
                                        text = "${PricingConfig.formatAmount(state.amount, state.currency)} / ${if (state.intervalUnit == "YEAR") "an" else state.intervalUnit.lowercase(Locale.ROOT)}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Black,
                                        color = EmeraldDeep
                                    )
                                }
                                is PayPalPlanDetailsResult.Unavailable -> {
                                    Text(
                                        text = state.errorMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 11.sp,
                                        color = GoldRich
                                    )
                                }
                                null -> {
                                    Text(
                                        text = if (isLoadingPlan) "Chargement depuis PayPal..." else "En attente de configuration serveur",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = EmeraldDeep.copy(alpha = 0.8f)
                                    )
                                }
                            }
                        }
                        if (isLoadingPlan) {
                            CircularProgressIndicator(
                                color = EmeraldBright,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            IconButton(
                                onClick = {
                                    isLoadingPlan = true
                                    viewModel.fetchWaqfAnnualPlanDetails(context) { details ->
                                        planState = details
                                        isLoadingPlan = false
                                    }
                                },
                                modifier = Modifier.testTag("waqf_paypal_refresh_plan_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Actualiser le tarif PayPal",
                                    tint = EmeraldDeep,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                // Current Verified Status & Renewal Date
                val displayStatus = lastVerification?.status ?: if (isActiveWaqf) currentStatus else (pendingSubId?.let { "APPROVAL_PENDING" } ?: "NON_ACTIF")
                if (displayStatus != "NON_ACTIF") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isActiveWaqf) Color(0xFFECFDF5) else Color(0xFFFFFBEB),
                        border = BorderStroke(1.dp, if (isActiveWaqf) EmeraldBright else GoldRich.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isActiveWaqf) Icons.Default.Verified else Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = if (isActiveWaqf) EmeraldBright else GoldRich,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Statut : ${humanStatusLabel(displayStatus)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isActiveWaqf) EmeraldDeep else GoldRich
                                )
                            }
                            if (renewalText != null) {
                                Text(
                                    text = "Prochain renouvellement : $renewalText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = EmeraldDeep.copy(alpha = 0.85f)
                                )
                            }
                            if (isActiveWaqf) {
                                Text(
                                    text = if (autoRenew) "Renouvellement automatique PayPal actif." else "Annulation programmée à l'échéance.",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 10.sp,
                                    color = Color(0xFF475569)
                                )
                            }
                        }
                    }
                }

                // Inline Verification / Error Banner
                statusMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isErrorBanner) Color(0xFFFEF2F2) else Color(0xFFF0FDF4),
                        border = BorderStroke(1.dp, if (isErrorBanner) Color(0xFFFCA5A5) else EmeraldBright.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.5.sp,
                            color = if (isErrorBanner) Color(0xFF991B1B) else EmeraldDeep,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Primary CTA: S'abonner avec PayPal (opens Chrome Custom Tabs)
                if (!isActiveWaqf) {
                    Button(
                        onClick = {
                            isCreating = true
                            statusMessage = null
                            isErrorBanner = false
                            viewModel.startPayPalWaqfAnnualSubscription(context) { res ->
                                isCreating = false
                                when (res) {
                                    is PayPalSubscriptionCreationResult.ReadyForApproval -> {
                                        pendingSubId = res.subscriptionId
                                        val launched = gateway.openApprovalUrlInCustomTabs(context, res.approvalUrl)
                                        if (launched) {
                                            statusMessage = "Parcours PayPal ouvert. Revenez dans IDMuslim après approbation pour la vérification serveur."
                                        } else {
                                            statusMessage = "Impossible d'ouvrir le navigateur sécurisé (Custom Tabs)."
                                            isErrorBanner = true
                                        }
                                    }
                                    is PayPalSubscriptionCreationResult.Failed -> {
                                        statusMessage = res.errorMessage
                                        isErrorBanner = true
                                    }
                                }
                            }
                        },
                        enabled = !isCreating && !isVerifying,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GoldRich,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("waqf_paypal_subscribe_button")
                    ) {
                        if (isCreating || isVerifying) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isVerifying) "Vérification serveur..." else "Préparation PayPal...",
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.OpenInBrowser,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "S'abonner avec PayPal",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.5.sp
                            )
                        }
                    }
                }

                // Manual Server Check button when an approval is pending
                if (!pendingSubId.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = {
                            isVerifying = true
                            statusMessage = "Vérification en cours auprès du serveur..."
                            isErrorBanner = false
                            viewModel.verifyPayPalWaqfSubscription(context, pendingSubId) { res ->
                                isVerifying = false
                                when (res) {
                                    is PayPalSubscriptionVerificationResult.Verified -> {
                                        lastVerification = res
                                        if (res.paymentConfirmed && res.status.equals("ACTIVE", ignoreCase = true)) {
                                            pendingSubId = null
                                            statusMessage = "Paiement confirmé par le serveur !"
                                            isErrorBanner = false
                                            onSubscriptionConfirmed()
                                        } else {
                                            statusMessage = "Statut serveur : ${humanStatusLabel(res.status)}"
                                            isErrorBanner = res.status in setOf("PAYMENT_FAILED", "SUSPENDED", "REFUNDED")
                                        }
                                    }
                                    is PayPalSubscriptionVerificationResult.Failed -> {
                                        statusMessage = res.errorMessage
                                        isErrorBanner = true
                                    }
                                }
                            }
                        },
                        enabled = !isVerifying,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, EmeraldBright),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("waqf_paypal_verify_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = EmeraldDeep,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Vérifier mon statut PayPal",
                            color = EmeraldDeep,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Cancellation CTA for active Waqf subscriptions
                if (isActiveWaqf && autoRenew) {
                    OutlinedButton(
                        onClick = { showCancelConfirm = true },
                        enabled = !isCanceling,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("waqf_paypal_cancel_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Cancel,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Annuler l'abonnement",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = "Ouverture sécurisée dans Chrome Custom Tabs • Aucun secret côté client • Activation uniquement après paiement confirmé et webhook signé PayPal.",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 9.5.sp,
                    color = Color(0xFF475569),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showCancelConfirm) {
        AlertDialog(
            onDismissRequest = { if (!isCanceling) showCancelConfirm = false },
            title = { Text("Annuler l'abonnement Waqf ?") },
            text = {
                Text("Votre renouvellement automatique PayPal sera arrêté côté serveur. Vos avantages restent actifs jusqu'à la fin de la période payée.")
            },
            confirmButton = {
                Button(
                    enabled = !isCanceling,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        isCanceling = true
                        viewModel.cancelMembership(
                            context = context,
                            onSuccess = {
                                isCanceling = false
                                showCancelConfirm = false
                                statusMessage = "Annulation confirmée par le serveur. Renouvellement désactivé."
                                isErrorBanner = false
                                Toast.makeText(context, "Abonnement Waqf annulé.", Toast.LENGTH_SHORT).show()
                            },
                            onError = { err ->
                                isCanceling = false
                                showCancelConfirm = false
                                statusMessage = err
                                isErrorBanner = true
                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                            }
                        )
                    }
                ) {
                    Text(if (isCanceling) "Annulation..." else "Confirmer l'annulation")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCanceling,
                    onClick = { showCancelConfirm = false }
                ) {
                    Text("Conserver")
                }
            }
        )
    }
}

private fun humanStatusLabel(rawStatus: String): String = when (rawStatus.uppercase(Locale.ROOT)) {
    "ACTIVE" -> "Actif (paiement confirmé)"
    "APPROVAL_PENDING" -> "En attente d'approbation PayPal"
    "ACTIVATED_AWAITING_PAYMENT" -> "Approuvé • en attente du paiement confirmé"
    "CANCELED_AT_PERIOD_END" -> "Annulation programmée"
    "CANCELLED", "CANCELED" -> "Annulé"
    "SUSPENDED" -> "Suspendu"
    "EXPIRED" -> "Expiré"
    "PAYMENT_FAILED", "DENIED" -> "Paiement refusé / échoué"
    "REFUNDED" -> "Remboursé"
    else -> rawStatus
}
