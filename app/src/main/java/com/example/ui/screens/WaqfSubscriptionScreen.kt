package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.payment.PayPalOrderPreparationResult
import com.example.payment.PayPalOrderVerificationResult
import com.example.payment.PayPalPaymentGateway
import com.example.payment.PricingConfig
import com.example.ui.components.BillingCycleToggle
import com.example.ui.components.FirestoreSubscriptionHistorySection
import com.example.ui.components.PayPalOrderCheckoutCard
import com.example.ui.components.SubscriptionTierCard
import com.example.ui.components.WaqfCurrentStatusCard
import com.example.ui.components.WaqfPayPalSubscriptionCard
import com.example.ui.viewmodels.EventViewModel
import com.google.firebase.auth.FirebaseAuth
import kotlin.math.roundToInt

/**
 * Full-screen Jetpack Compose subscription experience allowing users to compare and select
 * Monthly or Annual Emerald & Waqf Patron tiers backed strictly by server-verified PayPal
 * flows and read-only Firestore subscription records (`users/{uid}/subscriptions`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WaqfSubscriptionScreen(
    viewModel: EventViewModel,
    onNavigateBack: () -> Unit
) {
    BackHandler { onNavigateBack() }

    val context = LocalContext.current
    val gateway = remember(context) { PayPalPaymentGateway.getInstance(context) }

    val language by viewModel.language.collectAsState()
    val isFrench = language.equals("fr", ignoreCase = true)

    val currentTier by viewModel.membershipTier.collectAsState()
    val currentStatus by viewModel.membershipStatus.collectAsState()
    val currentCycle by viewModel.membershipBillingCycle.collectAsState()
    val expiryTimestamp by viewModel.membershipExpiryTimestamp.collectAsState()
    val autoRenew by viewModel.membershipAutoRenew.collectAsState()

    val subscriptionHistory by viewModel.subscriptionHistory.collectAsState()
    val isLoadingHistory by viewModel.isLoadingSubscriptionHistory.collectAsState()
    val historyError by viewModel.subscriptionHistoryError.collectAsState()
    val hasMoreSubscriptions by viewModel.hasMoreSubscriptions.collectAsState()

    var selectedCycle by remember { mutableStateOf("ANNUAL") }
    var selectedTier by remember { mutableStateOf("WAQF_PATRON") }
    var selectedCurrency by remember { mutableStateOf(PricingConfig.CURRENCY_EUR) }

    var pendingOrderId by remember { mutableStateOf<String?>(null) }
    var isPreparingOrder by remember { mutableStateOf(false) }
    var isVerifyingOrder by remember { mutableStateOf(false) }
    var orderStatusMessage by remember { mutableStateOf<String?>(null) }
    var isOrderError by remember { mutableStateOf(false) }

    var showCancelDialog by remember { mutableStateOf(false) }
    var isCanceling by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadSubscriptionHistory(force = false)
    }

    // Clear stale checkout status message when user switches plan or cycle.
    LaunchedEffect(selectedTier, selectedCycle, selectedCurrency) {
        orderStatusMessage = null
        isOrderError = false
    }

    val waqfMonthlyPrice = PricingConfig.getReferencePrice("WAQF_PATRON", "MONTHLY", selectedCurrency) ?: 9.99
    val waqfAnnualPrice = PricingConfig.getReferencePrice("WAQF_PATRON", "ANNUAL", selectedCurrency) ?: 99.00
    val emeraldMonthlyPrice = PricingConfig.getReferencePrice("EMERALD", "MONTHLY", selectedCurrency) ?: 2.99
    val emeraldAnnualPrice = PricingConfig.getReferencePrice("EMERALD", "ANNUAL", selectedCurrency) ?: 29.90

    val annualSavingsPercent = remember(waqfMonthlyPrice, waqfAnnualPrice) {
        val fullYear = waqfMonthlyPrice * 12.0
        if (fullYear > 0.0) (((fullYear - waqfAnnualPrice) / fullYear) * 100.0).roundToInt().coerceAtLeast(0) else 0
    }

    val selectedAmount = when (selectedTier) {
        "EMERALD" -> if (selectedCycle == "ANNUAL") emeraldAnnualPrice else emeraldMonthlyPrice
        else -> if (selectedCycle == "ANNUAL") waqfAnnualPrice else waqfMonthlyPrice
    }
    val selectedAmountFormatted = PricingConfig.formatAmount(selectedAmount, selectedCurrency)
    val cycleSuffix = when {
        selectedCycle == "ANNUAL" && isFrench -> "/ an"
        selectedCycle == "ANNUAL" -> "/ year"
        isFrench -> "/ mois"
        else -> "/ month"
    }
    val selectedTierLabel = when {
        selectedTier == "WAQF_PATRON" && isFrench -> "Bienfaiteur Waqf"
        selectedTier == "WAQF_PATRON" -> "Waqf Patron"
        isFrench -> "Émeraude Privilège"
        else -> "Emerald Privilege"
    }
    val selectedCycleLabel = when {
        selectedCycle == "ANNUAL" && isFrench -> "Annuel"
        selectedCycle == "ANNUAL" -> "Annual"
        isFrench -> "Mensuel"
        else -> "Monthly"
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isFrench) "Abonnement Waqf" else "Waqf Subscription",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("waqf_subscription_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isFrench) "Retour" else "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(key = "current_status") {
                    WaqfCurrentStatusCard(
                        tier = currentTier,
                        status = currentStatus,
                        billingCycle = currentCycle,
                        expiryTimestamp = expiryTimestamp,
                        autoRenew = autoRenew,
                        isFrench = isFrench,
                        onCancelClick = { showCancelDialog = true }
                    )
                }

                item(key = "billing_controls") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isFrench) "Choisissez votre rythme" else "Choose your billing cycle",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PricingConfig.SUPPORTED_CURRENCIES.forEach { currency ->
                                FilterChip(
                                    selected = selectedCurrency == currency,
                                    onClick = { selectedCurrency = currency },
                                    label = {
                                        Text(
                                            text = currency,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("currency_chip_${currency.lowercase()}")
                                )
                            }
                        }
                    }
                }

                item(key = "cycle_toggle") {
                    BillingCycleToggle(
                        selectedCycle = selectedCycle,
                        savingsPercent = annualSavingsPercent,
                        isFrench = isFrench,
                        onSelectCycle = { selectedCycle = it }
                    )
                }

                item(key = "tier_waqf_patron") {
                    val price = if (selectedCycle == "ANNUAL") waqfAnnualPrice else waqfMonthlyPrice
                    val perks = if (isFrench) {
                        listOf(
                            "Soutien direct à l'infrastructure communautaire Waqf",
                            "Export PDF sécurisé, coffre chiffré & pass NFC/QR",
                            "Activation et reçu vérifiés côté serveur (Firestore)"
                        )
                    } else {
                        listOf(
                            "Direct support for Waqf community infrastructure",
                            "Secure PDF export, encrypted vault & NFC/QR pass",
                            "Server-verified activation and Firestore receipt"
                        )
                    }
                    SubscriptionTierCard(
                        tierId = "WAQF_PATRON",
                        title = if (isFrench) "Bienfaiteur Waqf" else "Waqf Patron",
                        subtitle = if (isFrench) "Mécénat officiel & impact communautaire" else "Official patronage & community impact",
                        badge = if (selectedCycle == "ANNUAL") {
                            if (isFrench) "PLAN OFFICIEL" else "OFFICIAL PLAN"
                        } else {
                            if (isFrench) "MÉCÉNAT" else "PATRON"
                        },
                        priceText = PricingConfig.formatAmount(price, selectedCurrency),
                        cycleSuffix = cycleSuffix,
                        perks = perks,
                        selected = selectedTier == "WAQF_PATRON",
                        isCurrent = currentTier.equals("WAQF_PATRON", ignoreCase = true) &&
                            currentStatus.equals("ACTIVE", ignoreCase = true),
                        isFrench = isFrench,
                        onSelect = { selectedTier = "WAQF_PATRON" }
                    )
                }

                item(key = "tier_emerald") {
                    val price = if (selectedCycle == "ANNUAL") emeraldAnnualPrice else emeraldMonthlyPrice
                    val perks = if (isFrench) {
                        listOf(
                            "Certification d'identité numérique avancée",
                            "Sauvegarde chiffrée et export PDF illimité",
                            "Vérification PayPal côté serveur"
                        )
                    } else {
                        listOf(
                            "Advanced digital identity certification",
                            "Encrypted backup and unlimited PDF export",
                            "Server-verified PayPal checkout"
                        )
                    }
                    SubscriptionTierCard(
                        tierId = "EMERALD",
                        title = if (isFrench) "Émeraude Privilège" else "Emerald Privilege",
                        subtitle = if (isFrench) "Sécurité complète au quotidien" else "Complete everyday security",
                        badge = if (isFrench) "POPULAIRE" else "POPULAR",
                        priceText = PricingConfig.formatAmount(price, selectedCurrency),
                        cycleSuffix = cycleSuffix,
                        perks = perks,
                        selected = selectedTier == "EMERALD",
                        isCurrent = currentTier.equals("EMERALD", ignoreCase = true) &&
                            currentStatus.equals("ACTIVE", ignoreCase = true),
                        isFrench = isFrench,
                        onSelect = { selectedTier = "EMERALD" }
                    )
                }

                item(key = "checkout_section") {
                    val useOfficialWaqfAnnualPlan = selectedTier == "WAQF_PATRON" && selectedCycle == "ANNUAL"
                    AnimatedContent(
                        targetState = useOfficialWaqfAnnualPlan,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "paypal_checkout_switch"
                    ) { isOfficialAnnual ->
                        if (isOfficialAnnual) {
                            WaqfPayPalSubscriptionCard(
                                viewModel = viewModel,
                                onSubscriptionConfirmed = {
                                    viewModel.loadSubscriptionHistory()
                                }
                            )
                        } else {
                            PayPalOrderCheckoutCard(
                                tierLabel = selectedTierLabel,
                                billingCycleLabel = selectedCycleLabel,
                                formattedPrice = selectedAmountFormatted,
                                pendingOrderId = pendingOrderId,
                                isPreparing = isPreparingOrder,
                                isVerifying = isVerifyingOrder,
                                statusMessage = orderStatusMessage,
                                isError = isOrderError,
                                isFrench = isFrench,
                                onStartCheckout = {
                                    val email = FirebaseAuth.getInstance().currentUser?.email.orEmpty()
                                    val amountEur = PricingConfig.getReferencePrice(
                                        tier = selectedTier,
                                        billingCycle = selectedCycle,
                                        currency = PricingConfig.CURRENCY_EUR
                                    ) ?: selectedAmount
                                    isPreparingOrder = true
                                    orderStatusMessage = null
                                    isOrderError = false
                                    viewModel.preparePayPalSubscriptionRenewal(
                                        context = context,
                                        payerEmail = email,
                                        tier = selectedTier,
                                        billingCycle = selectedCycle,
                                        amountEur = amountEur,
                                        isRenewal = currentTier.equals(selectedTier, ignoreCase = true) &&
                                            currentStatus.equals("ACTIVE", ignoreCase = true)
                                    ) { prep ->
                                        isPreparingOrder = false
                                        when (prep) {
                                            is PayPalOrderPreparationResult.ReadyForWebCheckout -> {
                                                val url = prep.approvalUrl
                                                if (url.isNullOrBlank()) {
                                                    orderStatusMessage = if (isFrench) {
                                                        "URL d'approbation PayPal absente de la réponse serveur."
                                                    } else {
                                                        "PayPal approval URL missing from server response."
                                                    }
                                                    isOrderError = true
                                                } else {
                                                    if (prep.orderId.isNotBlank()) {
                                                        pendingOrderId = prep.orderId
                                                    }
                                                    val opened = gateway.openApprovalUrlInCustomTabs(context, url)
                                                    if (opened) {
                                                        orderStatusMessage = if (isFrench) {
                                                            "Page PayPal ouverte. Après approbation, revenez ici pour vérifier le paiement auprès du serveur."
                                                        } else {
                                                            "PayPal page opened. Return here after approval to verify payment with the server."
                                                        }
                                                    } else {
                                                        orderStatusMessage = if (isFrench) {
                                                            "Impossible d'ouvrir Chrome Custom Tabs pour PayPal."
                                                        } else {
                                                            "Unable to open Chrome Custom Tabs for PayPal."
                                                        }
                                                        isOrderError = true
                                                    }
                                                }
                                            }
                                            is PayPalOrderPreparationResult.Failed -> {
                                                orderStatusMessage = prep.errorMessage
                                                isOrderError = true
                                            }
                                        }
                                    }
                                },
                                onVerifyOrder = {
                                    val orderId = pendingOrderId ?: return@PayPalOrderCheckoutCard
                                    isVerifyingOrder = true
                                    orderStatusMessage = if (isFrench) {
                                        "Vérification serveur de la commande $orderId..."
                                    } else {
                                        "Verifying order $orderId with server..."
                                    }
                                    isOrderError = false
                                    viewModel.verifyPayPalOrderAndSyncState(context, orderId) { verifyRes ->
                                        isVerifyingOrder = false
                                        when (verifyRes) {
                                            is PayPalOrderVerificationResult.Confirmed -> {
                                                pendingOrderId = null
                                                orderStatusMessage = if (isFrench) {
                                                    "Paiement confirmé par le serveur (${verifyRes.captureId})."
                                                } else {
                                                    "Payment confirmed by server (${verifyRes.captureId})."
                                                }
                                                isOrderError = false
                                                viewModel.loadSubscriptionHistory()
                                            }
                                            is PayPalOrderVerificationResult.NotConfirmed -> {
                                                orderStatusMessage = verifyRes.errorMessage
                                                isOrderError = true
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                item(key = "history_section") {
                    FirestoreSubscriptionHistorySection(
                        records = subscriptionHistory,
                        isLoading = isLoadingHistory,
                        errorMessage = historyError,
                        isFrench = isFrench,
                        hasMore = hasMoreSubscriptions,
                        onRefresh = { viewModel.loadSubscriptionHistory(force = true) },
                        onLoadMore = { viewModel.loadMoreSubscriptionHistory() }
                    )
                }

                item(key = "security_footer") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (isFrench) {
                                "Les enregistrements d'abonnement dans Firestore sont en lecture seule côté client et uniquement modifiés après vérification serveur."
                            } else {
                                "Firestore subscription records are read-only on device and updated strictly after server verification."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }

    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = { if (!isCanceling) showCancelDialog = false },
            title = {
                Text(if (isFrench) "Annuler le renouvellement ?" else "Cancel auto-renewal?")
            },
            text = {
                Text(
                    if (isFrench) {
                        "Votre renouvellement automatique sera arrêté côté serveur. Vos avantages restent actifs jusqu'à la fin de la période payée."
                    } else {
                        "Your automatic renewal will be stopped server-side. Benefits remain active until the end of your paid period."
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
                                showCancelDialog = false
                                viewModel.loadSubscriptionHistory()
                                Toast.makeText(
                                    context,
                                    if (isFrench) "Renouvellement annulé." else "Auto-renewal canceled.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            onError = { err ->
                                isCanceling = false
                                showCancelDialog = false
                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                            }
                        )
                    },
                    modifier = Modifier.testTag("confirm_cancel_subscription_button")
                ) {
                    Text(
                        when {
                            isCanceling && isFrench -> "Annulation..."
                            isCanceling -> "Canceling..."
                            isFrench -> "Confirmer"
                            else -> "Confirm"
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCanceling,
                    onClick = { showCancelDialog = false },
                    modifier = Modifier.testTag("keep_subscription_button")
                ) {
                    Text(if (isFrench) "Conserver" else "Keep")
                }
            }
        )
    }
}
