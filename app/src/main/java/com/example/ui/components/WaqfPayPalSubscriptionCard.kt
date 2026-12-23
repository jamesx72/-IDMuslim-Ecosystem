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
    val language by viewModel.language.collectAsState()
    val isFrench = language.equals("fr", ignoreCase = true)
    val returnEvent by PayPalSubscriptionReturnBus.pendingReturn.collectAsState()

    var planState by remember { mutableStateOf<PayPalPlanDetailsResult?>(null) }
    var isLoadingPlan by remember { mutableStateOf(true) }
    var isCreating by remember { mutableStateOf(false) }
    var isVerifying by remember { mutableStateOf(false) }
    var isCanceling by remember { mutableStateOf(false) }
    var showCancelConfirm by remember { mutableStateOf(false) }
    var lastVerification by remember { mutableStateOf<PayPalSubscriptionVerificationResult.Verified?>(null) }
    var pendingSubId by remember {
        mutableStateOf(
            PayPalSubscriptionReturnBus.awaitingSubscriptionId
                ?: gateway.getStoredPendingSubscriptionId()
        )
    }
    var pendingTrackingId by remember { mutableStateOf(PayPalSubscriptionReturnBus.awaitingTrackingId) }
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
            PayPalSubscriptionReturnBus.clearAwaiting()
            pendingSubId = null
            pendingTrackingId = null
            statusMessage = if (isFrench) {
                "Approbation PayPal annulée. Aucun prélèvement n'a été confirmé."
            } else {
                "PayPal approval canceled. No charge has been confirmed."
            }
            isErrorBanner = false
            return@LaunchedEffect
        }
        val subIdToVerify = evt.subscriptionId ?: pendingSubId
        val trackingToVerify = evt.trackingId ?: pendingTrackingId
        if (!subIdToVerify.isNullOrBlank()) {
            pendingSubId = subIdToVerify
            pendingTrackingId = trackingToVerify
            isVerifying = true
            statusMessage = if (isFrench) {
                "Vérification de votre paiement auprès du serveur PayPal..."
            } else {
                "Verifying your payment with the PayPal server..."
            }
            isErrorBanner = false
            viewModel.verifyPayPalWaqfSubscription(context, subIdToVerify, trackingToVerify) { res ->
                isVerifying = false
                when (res) {
                    is PayPalSubscriptionVerificationResult.Verified -> {
                        lastVerification = res
                        pendingSubId = if (res.paymentConfirmed || res.status in TERMINAL_WAQF_STATUSES) null else res.subscriptionId
                        pendingTrackingId = if (res.paymentConfirmed || res.status in TERMINAL_WAQF_STATUSES) null else (res.trackingId ?: trackingToVerify)
                        statusMessage = localizedVerificationMessage(res, isFrench)
                        isErrorBanner = isErrorVerificationStatus(res)
                        if (res.paymentConfirmed && res.status.equals("ACTIVE", ignoreCase = true)) {
                            onSubscriptionConfirmed()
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
    val renewalText = remember(effectiveRenewalMs, isFrench) {
        effectiveRenewalMs?.let {
            val locale = if (isFrench) Locale.FRENCH else Locale.ENGLISH
            SimpleDateFormat(if (isFrench) "dd MMMM yyyy" else "MMMM dd, yyyy", locale).format(Date(it))
        }
    }
    val verifiedAtText = remember(lastVerification?.lastVerifiedAt, isFrench) {
        lastVerification?.lastVerifiedAt?.takeIf { it > 0L }?.let {
            val locale = if (isFrench) Locale.FRENCH else Locale.ENGLISH
            SimpleDateFormat(if (isFrench) "dd MMM yyyy, HH:mm" else "MMM dd, yyyy, HH:mm", locale).format(Date(it))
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
                                text = if (isFrench) "Waqf Patron Annuel" else "Annual Waqf Patron",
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
                                text = if (isFrench) "Tarif officiel du plan" else "Official plan price",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldDeep,
                                fontWeight = FontWeight.Bold
                            )
                            when (val state = planState) {
                                is PayPalPlanDetailsResult.Loaded -> {
                                    val cycleLabel = when {
                                        state.intervalUnit == "YEAR" && isFrench -> "an"
                                        state.intervalUnit == "YEAR" -> "year"
                                        else -> state.intervalUnit.lowercase(Locale.ROOT)
                                    }
                                    Text(
                                        text = "${PricingConfig.formatAmount(state.amount, state.currency)} / $cycleLabel",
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
                                        text = when {
                                            isLoadingPlan && isFrench -> "Chargement depuis PayPal..."
                                            isLoadingPlan -> "Loading from PayPal..."
                                            isFrench -> "En attente de configuration serveur"
                                            else -> "Waiting for server configuration"
                                        },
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
                                    contentDescription = if (isFrench) "Actualiser le tarif PayPal" else "Refresh PayPal price",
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
                                    text = "${if (isFrench) "Statut" else "Status"}: ${humanStatusLabel(displayStatus, isFrench)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isActiveWaqf) EmeraldDeep else GoldRich
                                )
                            }
                            if (renewalText != null) {
                                Text(
                                    text = "${if (isFrench) "Prochain renouvellement" else "Next renewal"}: $renewalText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = EmeraldDeep.copy(alpha = 0.85f)
                                )
                            }
                            if (isActiveWaqf) {
                                Text(
                                    text = when {
                                        autoRenew && isFrench -> "Renouvellement automatique PayPal actif."
                                        autoRenew -> "PayPal automatic renewal active."
                                        isFrench -> "Annulation programmée à l'échéance."
                                        else -> "Scheduled to cancel at period end."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 10.sp,
                                    color = Color(0xFF475569)
                                )
                            }
                            lastVerification?.let { proof ->
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = if (isActiveWaqf) EmeraldBright.copy(alpha = 0.25f) else GoldRich.copy(alpha = 0.25f)
                                )
                                Text(
                                    text = if (isFrench) "Preuve vérifiée par le serveur" else "Server-verified proof",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldDeep,
                                    fontSize = 10.sp
                                )
                                Text(
                                    text = "${if (isFrench) "Abonnement" else "Subscription"}: ${proof.subscriptionId}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.5.sp,
                                    color = Color(0xFF334155)
                                )
                                Text(
                                    text = "Plan: ${proof.planId}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.5.sp,
                                    color = Color(0xFF334155)
                                )
                                proof.lastTransactionId?.let { txId ->
                                    Text(
                                        text = "${if (isFrench) "Transaction PayPal" else "PayPal Transaction"}: $txId",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 9.5.sp,
                                        color = EmeraldDeep
                                    )
                                }
                                if (proof.lastPaymentAmount != null && proof.lastPaymentCurrency != null) {
                                    Text(
                                        text = "${if (isFrench) "Montant vérifié" else "Verified amount"}: ${PricingConfig.formatAmount(proof.lastPaymentAmount, proof.lastPaymentCurrency)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 9.5.sp,
                                        color = Color(0xFF334155)
                                    )
                                }
                                verifiedAtText?.let { checkedAt ->
                                    Text(
                                        text = "${if (isFrench) "Dernière vérification" else "Last verified"}: $checkedAt",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 9.5.sp,
                                        color = Color(0xFF475569)
                                    )
                                }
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
                                        pendingTrackingId = res.trackingId.takeIf { it.isNotBlank() }
                                        val launched = gateway.openApprovalUrlInCustomTabs(context, res.approvalUrl)
                                        if (launched) {
                                            statusMessage = if (isFrench) {
                                                "Parcours PayPal ouvert. Revenez dans IDMuslim après approbation pour la vérification serveur."
                                            } else {
                                                "PayPal checkout opened. Return to IDMuslim after approval for server verification."
                                            }
                                        } else {
                                            statusMessage = if (isFrench) {
                                                "Impossible d'ouvrir le navigateur sécurisé (Custom Tabs)."
                                            } else {
                                                "Unable to open secure browser (Custom Tabs)."
                                            }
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
                                text = when {
                                    isVerifying && isFrench -> "Vérification serveur..."
                                    isVerifying -> "Verifying with server..."
                                    isFrench -> "Préparation PayPal..."
                                    else -> "Preparing PayPal..."
                                },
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
                                text = if (isFrench) "S'abonner avec PayPal" else "Subscribe with PayPal",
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
                            statusMessage = if (isFrench) "Vérification en cours auprès du serveur..." else "Checking status with server..."
                            isErrorBanner = false
                            viewModel.verifyPayPalWaqfSubscription(context, pendingSubId, pendingTrackingId) { res ->
                                isVerifying = false
                                when (res) {
                                    is PayPalSubscriptionVerificationResult.Verified -> {
                                        lastVerification = res
                                        pendingSubId = if (res.paymentConfirmed || res.status in TERMINAL_WAQF_STATUSES) null else res.subscriptionId
                                        pendingTrackingId = if (res.paymentConfirmed || res.status in TERMINAL_WAQF_STATUSES) null else (res.trackingId ?: pendingTrackingId)
                                        statusMessage = localizedVerificationMessage(res, isFrench)
                                        isErrorBanner = isErrorVerificationStatus(res)
                                        if (res.paymentConfirmed && res.status.equals("ACTIVE", ignoreCase = true)) {
                                            onSubscriptionConfirmed()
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
                            text = if (isFrench) "Vérifier mon statut PayPal" else "Check PayPal status",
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
                            text = if (isFrench) "Annuler l'abonnement" else "Cancel subscription",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = if (isFrench) {
                        "Ouverture sécurisée dans Chrome Custom Tabs • Aucun secret côté client • Activation uniquement après paiement confirmé et webhook signé PayPal."
                    } else {
                        "Securely opens in Chrome Custom Tabs • Zero client-side secrets • Activates only after confirmed payment and signed PayPal webhook."
                    },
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
            title = { Text(if (isFrench) "Annuler l'abonnement Waqf ?" else "Cancel Waqf subscription?") },
            text = {
                Text(
                    if (isFrench) {
                        "Votre renouvellement automatique PayPal sera arrêté côté serveur. Vos avantages restent actifs jusqu'à la fin de la période payée."
                    } else {
                        "Your automatic PayPal renewal will be stopped server-side. Your benefits remain active until the end of the paid period."
                    }
                )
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
                                statusMessage = if (isFrench) {
                                    "Annulation confirmée par le serveur. Renouvellement désactivé."
                                } else {
                                    "Cancellation confirmed by server. Renewal disabled."
                                }
                                isErrorBanner = false
                                Toast.makeText(
                                    context,
                                    if (isFrench) "Abonnement Waqf annulé." else "Waqf subscription canceled.",
                                    Toast.LENGTH_SHORT
                                ).show()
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
                    Text(
                        when {
                            isCanceling && isFrench -> "Annulation..."
                            isCanceling -> "Canceling..."
                            isFrench -> "Confirmer l'annulation"
                            else -> "Confirm cancellation"
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCanceling,
                    onClick = { showCancelConfirm = false }
                ) {
                    Text(if (isFrench) "Conserver" else "Keep")
                }
            }
        )
    }
}

private val TERMINAL_WAQF_STATUSES = setOf(
    "CANCELLED",
    "CANCELED",
    "CANCELED_AT_PERIOD_END",
    "EXPIRED",
    "SUSPENDED",
    "REFUNDED",
    "PAYMENT_FAILED"
)

private fun isErrorVerificationStatus(res: PayPalSubscriptionVerificationResult.Verified): Boolean =
    res.priceMismatch || res.refunded || res.status in setOf("PAYMENT_FAILED", "SUSPENDED", "REFUNDED", "PAYMENT_MISMATCH")

private fun localizedVerificationMessage(
    res: PayPalSubscriptionVerificationResult.Verified,
    isFrench: Boolean
): String {
    if (res.paymentConfirmed && res.status.equals("ACTIVE", ignoreCase = true)) {
        return if (isFrench) {
            "Paiement confirmé et vérifié par le serveur ! Merci pour votre soutien Waqf."
        } else {
            "Payment confirmed and verified by the server! Thank you for supporting Waqf."
        }
    }
    if (res.priceMismatch) {
        return if (isFrench) {
            "Montant ou devise incohérent avec le plan PayPal Live. Avantages non activés."
        } else {
            "Amount or currency does not match the live PayPal plan. Benefits were not activated."
        }
    }
    if (res.refunded) {
        return if (isFrench) {
            "Paiement remboursé. Les avantages Waqf ont été désactivés."
        } else {
            "Payment refunded. Waqf benefits have been disabled."
        }
    }
    if (res.transactionsUnavailable) {
        return if (isFrench) {
            "Transactions PayPal temporairement indisponibles. Les avantages ne sont pas encore activés ; réessayez."
        } else {
            "PayPal transactions are temporarily unavailable. Benefits are not activated yet; please retry."
        }
    }
    return when (res.status.uppercase(Locale.ROOT)) {
        "ACTIVATED_AWAITING_PAYMENT" -> if (isFrench) {
            "Abonnement approuvé sur PayPal, en attente du paiement confirmé. Avantages non encore activés."
        } else {
            "Subscription approved on PayPal, awaiting confirmed payment. Benefits are not activated yet."
        }
        "CANCELED_AT_PERIOD_END" -> if (isFrench) {
            "Abonnement annulé : renouvellement arrêté, accès maintenu jusqu'à la fin de la période payée."
        } else {
            "Subscription canceled: renewal stopped, access remains until the end of the paid period."
        }
        "EXPIRED" -> if (isFrench) {
            "Abonnement expiré. Les avantages Waqf ne sont plus actifs."
        } else {
            "Subscription expired. Waqf benefits are no longer active."
        }
        "SUSPENDED" -> if (isFrench) {
            "Abonnement suspendu sur PayPal. Vérifiez votre moyen de paiement."
        } else {
            "Subscription suspended on PayPal. Please check your payment method."
        }
        else -> "${if (isFrench) "Statut serveur actuel" else "Current server status"}: ${humanStatusLabel(res.status, isFrench)}"
    }
}

private fun humanStatusLabel(rawStatus: String, isFrench: Boolean): String = when (rawStatus.uppercase(Locale.ROOT)) {
    "ACTIVE" -> if (isFrench) "Actif (paiement confirmé)" else "Active (payment confirmed)"
    "APPROVAL_PENDING" -> if (isFrench) "En attente d'approbation PayPal" else "Awaiting PayPal approval"
    "ACTIVATED_AWAITING_PAYMENT" -> if (isFrench) "Approuvé • en attente du paiement confirmé" else "Approved • awaiting payment confirmation"
    "PAYMENT_MISMATCH" -> if (isFrench) "Montant / devise non conforme" else "Amount / currency mismatch"
    "CANCELED_AT_PERIOD_END" -> if (isFrench) "Annulation programmée" else "Scheduled to cancel"
    "CANCELLED", "CANCELED" -> if (isFrench) "Annulé" else "Canceled"
    "SUSPENDED" -> if (isFrench) "Suspendu" else "Suspended"
    "EXPIRED" -> if (isFrench) "Expiré" else "Expired"
    "PAYMENT_FAILED", "DENIED" -> if (isFrench) "Paiement refusé / échoué" else "Payment failed / denied"
    "REFUNDED" -> if (isFrench) "Remboursé" else "Refunded"
    else -> rawStatus
}
