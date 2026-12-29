package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.analytics.AnalyticsTimeBucket
import com.example.data.analytics.PlanBreakdownItem
import com.patrykandpatrick.vico.compose.axis.horizontal.rememberBottomAxis
import com.patrykandpatrick.vico.compose.axis.vertical.rememberStartAxis
import com.patrykandpatrick.vico.compose.chart.Chart
import com.patrykandpatrick.vico.compose.chart.column.columnChart
import com.patrykandpatrick.vico.compose.chart.line.lineChart
import com.patrykandpatrick.vico.compose.chart.line.lineSpec
import com.patrykandpatrick.vico.compose.chart.scroll.rememberChartScrollSpec
import com.patrykandpatrick.vico.compose.component.lineComponent
import com.patrykandpatrick.vico.compose.component.shape.shader.fromBrush
import com.patrykandpatrick.vico.compose.component.textComponent
import com.patrykandpatrick.vico.core.axis.AxisPosition
import com.patrykandpatrick.vico.core.axis.formatter.AxisValueFormatter
import com.patrykandpatrick.vico.core.component.shape.DashedShape
import com.patrykandpatrick.vico.core.component.shape.Shapes
import com.patrykandpatrick.vico.core.component.shape.shader.DynamicShaders
import com.patrykandpatrick.vico.core.entry.FloatEntry
import com.patrykandpatrick.vico.core.entry.entryModelOf
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Vico ColumnChart displaying real-time digital identity usage & QR verifications
 * in emerald & champagne gold accents matching the IDMuslim design system.
 */
@Composable
fun IdentityUsageVicoChartCard(
    buckets: List<AnalyticsTimeBucket>,
    totalUsage: Int,
    peakLabel: String,
    peakValue: Int,
    averagePerBucket: Double,
    isFr: Boolean,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val goldColor = MaterialTheme.colorScheme.secondary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val guidelineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)

    val labels = remember(buckets) { buckets.map { it.label } }
    val hasData = totalUsage > 0 && buckets.any { it.identityUsageCount > 0 }

    val entryModel = remember(buckets) {
        val usageEntries = if (buckets.isEmpty()) {
            listOf(FloatEntry(0f, 0f))
        } else {
            buckets.mapIndexed { idx, bucket -> FloatEntry(idx.toFloat(), bucket.identityUsageCount.toFloat()) }
        }
        val qrEntries = if (buckets.isEmpty()) {
            listOf(FloatEntry(0f, 0f))
        } else {
            buckets.mapIndexed { idx, bucket -> FloatEntry(idx.toFloat(), bucket.qrVerificationCount.toFloat()) }
        }
        entryModelOf(usageEntries, qrEntries)
    }

    val bottomFormatter = remember(labels) {
        AxisValueFormatter<AxisPosition.Horizontal.Bottom> { value, _ ->
            labels.getOrElse(value.roundToInt()) { "" }
        }
    }

    val startFormatter = remember {
        AxisValueFormatter<AxisPosition.Vertical.Start> { value, _ ->
            if (value == value.roundToInt().toFloat() && value >= 0f) {
                value.roundToInt().toString()
            } else {
                ""
            }
        }
    }

    AnalyticsChartSurface(
        modifier = modifier.testTag("analytics_identity_vico_chart"),
        accentColor = primaryColor
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isFr) "Utilisation de l'identité numérique" else "Digital Identity Usage",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (isFr) {
                        "Activités globales & vérifications QR en temps réel"
                    } else {
                        "Overall activity & live QR verifications"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (hasData) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = primaryColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = if (isFr) "Pic : $peakLabel ($peakValue)" else "Peak: $peakLabel ($peakValue)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = primaryColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ChartLegendDot(
                color = primaryColor,
                label = if (isFr) "Usages totaux" else "Total usage"
            )
            ChartLegendDot(
                color = goldColor,
                label = if (isFr) "Vérifications QR" else "QR verifications"
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (!hasData) {
            AnalyticsChartEmptyState(
                icon = Icons.Default.BarChart,
                accentColor = primaryColor,
                title = if (isFr) "Aucune utilisation sur cette période" else "No usage in this period",
                subtitle = if (isFr) {
                    "Présentez votre carte QR/NFC ou vérifiez un certificat halal pour voir les courbes s'animer en direct."
                } else {
                    "Present your QR/NFC card or verify a halal certificate to watch live metrics appear."
                }
            )
        } else {
            Chart(
                chart = columnChart(
                    columns = listOf(
                        lineComponent(
                            color = primaryColor,
                            thickness = 12.dp,
                            shape = Shapes.roundedCornerShape(topLeftPercent = 40, topRightPercent = 40)
                        ),
                        lineComponent(
                            color = goldColor,
                            thickness = 8.dp,
                            shape = Shapes.roundedCornerShape(topLeftPercent = 40, topRightPercent = 40)
                        )
                    ),
                    spacing = 12.dp,
                    innerSpacing = 4.dp
                ),
                model = entryModel,
                startAxis = rememberStartAxis(
                    label = textComponent(color = labelColor, textSize = 11.sp),
                    valueFormatter = startFormatter,
                    guideline = lineComponent(
                        color = guidelineColor,
                        thickness = 1.dp,
                        shape = DashedShape(Shapes.rectShape, dashLengthDp = 4f, gapLengthDp = 4f)
                    )
                ),
                bottomAxis = rememberBottomAxis(
                    label = textComponent(color = labelColor, textSize = 11.sp),
                    valueFormatter = bottomFormatter,
                    guideline = null
                ),
                chartScrollSpec = rememberChartScrollSpec(isScrollEnabled = false),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isFr) "Total : $totalUsage" else "Total: $totalUsage",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = String.format(
                        Locale.US,
                        if (isFr) "Moyenne : %.1f / période" else "Average: %.1f / bucket",
                        averagePerBucket
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Vico LineChart displaying real-time Waqf subscription amounts & donations
 * rendered with a champagne gold curve and translucent vertical gradient area fill.
 */
@Composable
fun WaqfSubscriptionsVicoChartCard(
    buckets: List<AnalyticsTimeBucket>,
    currency: String,
    totalInWindow: Double,
    donationsCount: Int,
    isFr: Boolean,
    showSubscribeCta: Boolean,
    onOpenWaqfSubscription: () -> Unit,
    modifier: Modifier = Modifier
) {
    val goldColor = MaterialTheme.colorScheme.secondary
    val emeraldColor = MaterialTheme.colorScheme.primary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val guidelineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    val currencySymbol = if (currency == "USD") "$" else if (currency == "GBP") "£" else "€"

    val labels = remember(buckets) { buckets.map { it.label } }
    val hasData = totalInWindow > 0.0 || buckets.any { it.waqfAmount > 0.0 }

    val entryModel = remember(buckets) {
        val entries = if (buckets.isEmpty()) {
            listOf(FloatEntry(0f, 0f))
        } else {
            buckets.mapIndexed { idx, bucket -> FloatEntry(idx.toFloat(), bucket.waqfAmount.toFloat()) }
        }
        entryModelOf(entries)
    }

    val bottomFormatter = remember(labels) {
        AxisValueFormatter<AxisPosition.Horizontal.Bottom> { value, _ ->
            labels.getOrElse(value.roundToInt()) { "" }
        }
    }

    val startFormatter = remember(currencySymbol) {
        AxisValueFormatter<AxisPosition.Vertical.Start> { value, _ ->
            if (value >= 0f) "${value.roundToInt()}$currencySymbol" else ""
        }
    }

    AnalyticsChartSurface(
        modifier = modifier.testTag("analytics_waqf_vico_chart"),
        accentColor = goldColor
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isFr) "Évolution des abonnements Waqf" else "Waqf Subscription Trend",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (isFr) {
                        "Contributions confirmées et abonnements actifs ($currency)"
                    } else {
                        "Confirmed contributions & active subscriptions ($currency)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (hasData) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = goldColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, goldColor.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = String.format(Locale.US, "%.2f %s", totalInWindow, currencySymbol),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = goldColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (!hasData) {
            AnalyticsChartEmptyState(
                icon = Icons.AutoMirrored.Filled.ShowChart,
                accentColor = goldColor,
                title = if (isFr) "Aucune contribution Waqf sur la période" else "No Waqf contributions yet",
                subtitle = if (isFr) {
                    "Les paiements et renouvellements Waqf confirmés apparaissent automatiquement ici en temps réel."
                } else {
                    "Confirmed Waqf payments and renewals automatically appear here in real time."
                }
            )
            if (showSubscribeCta) {
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onOpenWaqfSubscription,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = goldColor,
                        contentColor = MaterialTheme.colorScheme.onSecondary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("analytics_open_waqf_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.VolunteerActivism,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isFr) "Découvrir l'abonnement Waqf" else "Explore Waqf Subscription",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        } else {
            Chart(
                chart = lineChart(
                    lines = listOf(
                        lineSpec(
                            lineColor = goldColor,
                            lineThickness = 3.dp,
                            lineBackgroundShader = DynamicShaders.fromBrush(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        goldColor.copy(alpha = 0.42f),
                                        emeraldColor.copy(alpha = 0.08f),
                                        Color.Transparent
                                    )
                                )
                            )
                        )
                    )
                ),
                model = entryModel,
                startAxis = rememberStartAxis(
                    label = textComponent(color = labelColor, textSize = 11.sp),
                    valueFormatter = startFormatter,
                    guideline = lineComponent(
                        color = guidelineColor,
                        thickness = 1.dp,
                        shape = DashedShape(Shapes.rectShape, dashLengthDp = 4f, gapLengthDp = 4f)
                    )
                ),
                bottomAxis = rememberBottomAxis(
                    label = textComponent(color = labelColor, textSize = 11.sp),
                    valueFormatter = bottomFormatter,
                    guideline = null
                ),
                chartScrollSpec = rememberChartScrollSpec(isScrollEnabled = false),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isFr) {
                        "$donationsCount contribution(s) confirmée(s)"
                    } else {
                        "$donationsCount confirmed contribution(s)"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = currency,
                    style = MaterialTheme.typography.labelMedium,
                    color = goldColor,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Vico ColumnChart comparing subscription plans (Waqf vs Émeraude).
 */
@Composable
fun SubscriptionPlanVicoChartCard(
    plans: List<PlanBreakdownItem>,
    isFr: Boolean,
    modifier: Modifier = Modifier
) {
    val goldColor = MaterialTheme.colorScheme.secondary
    val emeraldColor = MaterialTheme.colorScheme.primary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val guidelineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)

    if (plans.isEmpty()) return

    val shortLabels = remember(plans) {
        plans.map { item ->
            when {
                item.planLabel.contains("Waqf Annuel", true) -> "Waqf An"
                item.planLabel.contains("Waqf Mensuel", true) -> "Waqf M"
                item.planLabel.contains("Émeraude Annuel", true) -> "Émer. An"
                item.planLabel.contains("Émeraude Mensuel", true) -> "Émer. M"
                else -> item.planLabel.take(8)
            }
        }
    }

    val entryModel = remember(plans) {
        entryModelOf(
            plans.mapIndexed { idx, item -> FloatEntry(idx.toFloat(), item.count.toFloat()) },
            plans.mapIndexed { idx, item -> FloatEntry(idx.toFloat(), item.activeCount.toFloat()) }
        )
    }

    val bottomFormatter = remember(shortLabels) {
        AxisValueFormatter<AxisPosition.Horizontal.Bottom> { value, _ ->
            shortLabels.getOrElse(value.roundToInt()) { "" }
        }
    }

    val startFormatter = remember {
        AxisValueFormatter<AxisPosition.Vertical.Start> { value, _ ->
            if (value == value.roundToInt().toFloat() && value >= 0f) {
                value.roundToInt().toString()
            } else {
                ""
            }
        }
    }

    AnalyticsChartSurface(
        modifier = modifier.testTag("analytics_plans_vico_chart"),
        accentColor = emeraldColor
    ) {
        Text(
            text = if (isFr) "Répartition des formules d'abonnement" else "Subscription Plan Breakdown",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ChartLegendDot(color = goldColor, label = if (isFr) "Total enregistrés" else "Total")
            ChartLegendDot(color = emeraldColor, label = if (isFr) "Actifs" else "Active")
        }
        Spacer(modifier = Modifier.height(14.dp))
        Chart(
            chart = columnChart(
                columns = listOf(
                    lineComponent(
                        color = goldColor.copy(alpha = 0.85f),
                        thickness = 14.dp,
                        shape = Shapes.roundedCornerShape(topLeftPercent = 35, topRightPercent = 35)
                    ),
                    lineComponent(
                        color = emeraldColor,
                        thickness = 10.dp,
                        shape = Shapes.roundedCornerShape(topLeftPercent = 35, topRightPercent = 35)
                    )
                ),
                spacing = 12.dp,
                innerSpacing = 4.dp
            ),
            model = entryModel,
            startAxis = rememberStartAxis(
                label = textComponent(color = labelColor, textSize = 11.sp),
                valueFormatter = startFormatter,
                guideline = lineComponent(
                    color = guidelineColor,
                    thickness = 1.dp,
                    shape = DashedShape(Shapes.rectShape, dashLengthDp = 4f, gapLengthDp = 4f)
                )
            ),
            bottomAxis = rememberBottomAxis(
                label = textComponent(color = labelColor, textSize = 11.sp),
                valueFormatter = bottomFormatter,
                guideline = null
            ),
            chartScrollSpec = rememberChartScrollSpec(isScrollEnabled = false),
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
        )
    }
}

@Composable
private fun AnalyticsChartSurface(
    accentColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    accentColor.copy(alpha = 0.42f),
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )
            )
        )
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            content()
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AnalyticsChartEmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    title: String,
    subtitle: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 18.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
