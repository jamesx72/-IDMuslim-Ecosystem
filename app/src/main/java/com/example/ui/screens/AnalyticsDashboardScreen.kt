package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.analytics.AnalyticsScope
import com.example.data.analytics.AnalyticsTimeWindow
import com.example.data.analytics.CategoryBreakdownItem
import com.example.data.analytics.IdentityUsageCategory
import com.example.data.analytics.LiveAnalyticsEventItem
import com.example.data.analytics.RealtimeAnalyticsRepository
import com.example.ui.components.IdentityUsageVicoChartCard
import com.example.ui.components.SubscriptionPlanVicoChartCard
import com.example.ui.components.WaqfSubscriptionsVicoChartCard
import com.example.ui.viewmodels.AnalyticsDashboardViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsDashboardScreen(
    userId: String,
    isAdminEligible: Boolean,
    language: String,
    onNavigateBack: () -> Unit,
    onNavigateToWaqfSubscription: () -> Unit
) {
    val context = LocalContext.current
    val isFr = !language.equals("en", ignoreCase = true)

    BackHandler(onBack = onNavigateBack)

    val analyticsViewModel: AnalyticsDashboardViewModel = viewModel(
        key = "analytics_${userId}_${isAdminEligible}",
        factory = viewModelFactory {
            initializer {
                AnalyticsDashboardViewModel(
                    repository = RealtimeAnalyticsRepository(context.applicationContext),
                    userId = userId,
                    isAdminEligible = isAdminEligible,
                    initialLanguage = language
                )
            }
        }
    )

    LaunchedEffect(language) {
        analyticsViewModel.updateLanguage(language)
    }

    val state by analyticsViewModel.uiState.collectAsStateWithLifecycle()
    val currencySymbol = when (state.waqfSummary.currency) {
        "USD" -> "$"
        "GBP" -> "£"
        else -> "€"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("analytics_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isFr) "Retour" else "Back"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = if (isFr) "Tableau Analytique" else "Analytics Dashboard",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isFr) {
                                "Identité IDMuslim & Waqf en temps réel"
                            } else {
                                "Real-time IDMuslim Identity & Waqf"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    LiveStatusPill(
                        isLive = state.isLiveConnected,
                        isFr = isFr
                    )
                    IconButton(
                        onClick = { analyticsViewModel.refresh() },
                        modifier = Modifier.testTag("analytics_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = if (isFr) "Actualiser" else "Refresh",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isWideScreen = maxWidth >= 600.dp

            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 840.dp)
                    .align(Alignment.TopCenter)
                    .fillMaxSize()
                    .testTag("analytics_dashboard_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Scope & Time Window Filters
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.isAdminEligible) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                AnalyticsScope.entries.forEach { scopeOption ->
                                    val selected = state.selectedScope == scopeOption
                                    FilterChip(
                                        selected = selected,
                                        onClick = { analyticsViewModel.selectScope(scopeOption) },
                                        label = {
                                            Text(
                                                text = if (isFr) scopeOption.labelFr else scopeOption.labelEn,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.secondary
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = selected,
                                            selectedBorderColor = MaterialTheme.colorScheme.secondary
                                        ),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("analytics_scope_${scopeOption.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AnalyticsTimeWindow.entries.forEach { windowOption ->
                                val selected = state.selectedWindow == windowOption
                                FilterChip(
                                    selected = selected,
                                    onClick = { analyticsViewModel.selectWindow(windowOption) },
                                    label = {
                                        Text(
                                            text = if (isFr) windowOption.labelFr else windowOption.labelEn,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.primary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        selectedBorderColor = MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("analytics_window_${windowOption.name.lowercase()}")
                                )
                            }

                            Spacer(modifier = Modifier.weight(1f))

                            if (state.waqfSummary.availableCurrencies.size > 1) {
                                state.waqfSummary.availableCurrencies.forEach { cur ->
                                    val selected = state.waqfSummary.currency == cur
                                    FilterChip(
                                        selected = selected,
                                        onClick = { analyticsViewModel.selectCurrency(cur) },
                                        label = { Text(cur) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("analytics_currency_${cur.lowercase()}")
                                    )
                                }
                            }
                        }

                        if (state.lastSyncedAtMillis > 0L) {
                            val timeText = remember(state.lastSyncedAtMillis) {
                                SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                                    .format(Date(state.lastSyncedAtMillis))
                            }
                            Text(
                                text = if (isFr) "Synchronisé à $timeText" else "Synced at $timeText",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Error Banner (if Firestore permission denied or offline issue)
                state.errorMessage?.let { errorMsg ->
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("analytics_error_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Text(
                                    text = errorMsg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                // Loading state
                if (state.isLoading) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = if (isFr) {
                                        "Connexion au flux Firestore en direct..."
                                    } else {
                                        "Connecting to live Firestore stream..."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // KPI Grid (2x2 on phones, 4x1 on tablets/foldables)
                item {
                    val kpis = listOf(
                        KpiMetricSpec(
                            title = if (isFr) "Usages ID" else "ID Usage",
                            value = state.identitySummary.totalUsageInWindow.toString(),
                            subtitle = if (isFr) {
                                "${state.identitySummary.totalHalalChecksInWindow} scans halal"
                            } else {
                                "${state.identitySummary.totalHalalChecksInWindow} halal scans"
                            },
                            icon = Icons.Default.Analytics,
                            accent = MaterialTheme.colorScheme.primary
                        ),
                        KpiMetricSpec(
                            title = if (isFr) "Vérifications QR" else "QR Checks",
                            value = state.identitySummary.totalQrVerificationsInWindow.toString(),
                            subtitle = when {
                                state.identitySummary.isCardRestricted -> if (isFr) "Carte restreinte" else "Restricted"
                                state.identitySummary.isCardVerified -> if (isFr) "Identité vérifiée" else "Verified ID"
                                else -> if (isFr) "Statut standard" else "Standard status"
                            },
                            icon = Icons.Default.QrCode2,
                            accent = MaterialTheme.colorScheme.tertiary
                        ),
                        KpiMetricSpec(
                            title = if (isFr) "Abonnements Waqf" else "Waqf Plans",
                            value = state.waqfSummary.activeWaqfSubscriptionsCount.toString(),
                            subtitle = state.waqfSummary.activePlanLabel,
                            icon = Icons.Default.WorkspacePremium,
                            accent = MaterialTheme.colorScheme.secondary
                        ),
                        KpiMetricSpec(
                            title = if (isFr) "Total Waqf" else "Waqf Total",
                            value = String.format(Locale.US, "%.2f %s", state.waqfSummary.totalWaqfAllTime, currencySymbol),
                            subtitle = if (state.waqfSummary.autoRenewEnabled) {
                                if (isFr) "Renouvellement auto" else "Auto-renew on"
                            } else {
                                if (isFr) "Période : ${String.format(Locale.US, "%.2f %s", state.waqfSummary.totalWaqfInWindow, currencySymbol)}"
                                else "Window: ${String.format(Locale.US, "%.2f %s", state.waqfSummary.totalWaqfInWindow, currencySymbol)}"
                            },
                            icon = Icons.Default.VolunteerActivism,
                            accent = MaterialTheme.colorScheme.secondary
                        )
                    )

                    if (isWideScreen) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            kpis.forEach { kpi ->
                                AnalyticsKpiCard(
                                    spec = kpi,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                AnalyticsKpiCard(spec = kpis[0], modifier = Modifier.weight(1f))
                                AnalyticsKpiCard(spec = kpis[1], modifier = Modifier.weight(1f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                AnalyticsKpiCard(spec = kpis[2], modifier = Modifier.weight(1f))
                                AnalyticsKpiCard(spec = kpis[3], modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Chart 1: Digital Identity Usage (Vico ColumnChart)
                item {
                    IdentityUsageVicoChartCard(
                        buckets = state.buckets,
                        totalUsage = state.identitySummary.totalUsageInWindow,
                        peakLabel = state.identitySummary.peakBucketLabel,
                        peakValue = state.identitySummary.peakBucketValue,
                        averagePerBucket = state.identitySummary.averagePerBucket,
                        isFr = isFr
                    )
                }

                // Chart 2: Waqf Subscriptions & Contributions (Vico LineChart)
                item {
                    WaqfSubscriptionsVicoChartCard(
                        buckets = state.buckets,
                        currency = state.waqfSummary.currency,
                        totalInWindow = state.waqfSummary.totalWaqfInWindow,
                        donationsCount = state.waqfSummary.totalDonationsCountInWindow,
                        isFr = isFr,
                        showSubscribeCta = state.selectedScope == AnalyticsScope.PERSONAL,
                        onOpenWaqfSubscription = onNavigateToWaqfSubscription
                    )
                }

                // Chart 3: Plan Breakdown (Vico ColumnChart) when subscriptions exist
                if (state.planBreakdown.isNotEmpty()) {
                    item {
                        SubscriptionPlanVicoChartCard(
                            plans = state.planBreakdown,
                            isFr = isFr
                        )
                    }
                }

                // Usage Category Breakdown
                if (state.categoryBreakdown.isNotEmpty()) {
                    item {
                        CategoryBreakdownCard(
                            items = state.categoryBreakdown,
                            isFr = isFr
                        )
                    }
                }

                // Live Recent Events Feed
                item {
                    Text(
                        text = if (isFr) "Activité récente en direct" else "Recent Live Activity",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                if (state.recentEvents.isEmpty() && !state.isLoading) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (isFr) {
                                    "Aucun événement enregistré pour l'instant. Les vérifications QR, lectures NFC, scans halal et abonnements Waqf apparaîtront ici automatiquement."
                                } else {
                                    "No events recorded yet. QR checks, NFC taps, halal scans, and Waqf subscriptions will appear here automatically."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp)
                            )
                        }
                    }
                } else {
                    items(state.recentEvents, key = { it.id }) { event ->
                        LiveAnalyticsEventRow(event = event)
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

private data class KpiMetricSpec(
    val title: String,
    val value: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color
)

@Composable
private fun AnalyticsKpiCard(
    spec: KpiMetricSpec,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, spec.accent.copy(alpha = 0.30f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(spec.accent, spec.accent.copy(alpha = 0.15f))
                        )
                    )
            )
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = spec.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = spec.icon,
                        contentDescription = null,
                        tint = spec.accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = spec.value,
                    style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = spec.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = spec.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CategoryBreakdownCard(
    items: List<CategoryBreakdownItem>,
    isFr: Boolean
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analytics_category_breakdown_card"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (isFr) "Répartition par type d'usage" else "Usage Category Breakdown",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            items.forEach { item ->
                val accent = when (item.category) {
                    IdentityUsageCategory.QR_VERIFICATION -> MaterialTheme.colorScheme.primary
                    IdentityUsageCategory.NFC_TAP -> MaterialTheme.colorScheme.tertiary
                    IdentityUsageCategory.HALAL_CHECK -> MaterialTheme.colorScheme.primary
                    IdentityUsageCategory.MEMBERSHIP_SYNC -> MaterialTheme.colorScheme.secondary
                    IdentityUsageCategory.SECURITY_ALERT -> MaterialTheme.colorScheme.error
                    IdentityUsageCategory.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val icon = when (item.category) {
                    IdentityUsageCategory.QR_VERIFICATION -> Icons.Default.QrCode2
                    IdentityUsageCategory.NFC_TAP -> Icons.Default.Nfc
                    IdentityUsageCategory.HALAL_CHECK -> Icons.Default.Verified
                    IdentityUsageCategory.MEMBERSHIP_SYNC -> Icons.Default.VolunteerActivism
                    IdentityUsageCategory.SECURITY_ALERT -> Icons.Default.Security
                    IdentityUsageCategory.OTHER -> Icons.Default.CheckCircle
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isFr) item.category.labelFr else item.category.labelEn,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "${item.count} (${(item.shareFraction * 100f).toInt()}%)",
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { item.shareFraction.coerceIn(0f, 1f) },
                        color = accent,
                        trackColor = accent.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveAnalyticsEventRow(event: LiveAnalyticsEventItem) {
    val accent = when {
        event.isAlert -> MaterialTheme.colorScheme.error
        event.isGoldAccent -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.primary
    }
    val formattedDate = remember(event.timestampMillis) {
        SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(event.timestampMillis))
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = event.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${event.subtitle} • $formattedDate",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.14f)
            ) {
                Text(
                    text = event.badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun LiveStatusPill(isLive: Boolean, isFr: Boolean) {
    val dotColor by animateColorAsState(
        targetValue = if (isLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "live_dot_color"
    )
    val pulseTransition = rememberInfiniteTransition(label = "live_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isLive) 0.35f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "live_pulse_alpha"
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = dotColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = if (isLive) (if (isFr) "DIRECT" else "LIVE") else (if (isFr) "SYNC" else "SYNC"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = dotColor
            )
        }
    }
}
