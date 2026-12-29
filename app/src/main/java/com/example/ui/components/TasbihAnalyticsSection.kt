package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.tasbih.TasbihAnalyticsSummary
import com.example.ui.viewmodels.TasbihReminderSettings
import com.patrykandpatrick.vico.compose.axis.horizontal.rememberBottomAxis
import com.patrykandpatrick.vico.compose.axis.vertical.rememberStartAxis
import com.patrykandpatrick.vico.compose.chart.Chart
import com.patrykandpatrick.vico.compose.chart.column.columnChart
import com.patrykandpatrick.vico.core.axis.AxisPosition
import com.patrykandpatrick.vico.core.axis.formatter.AxisValueFormatter
import com.patrykandpatrick.vico.core.entry.entryModelOf
import java.util.Locale

@Composable
fun TasbihAnalyticsSection(
    analytics: TasbihAnalyticsSummary,
    dailyGoal: Int,
    reminderSettings: TasbihReminderSettings = TasbihReminderSettings(),
    isFr: Boolean,
    onEditDailyGoal: () -> Unit,
    onOpenReminderSettings: () -> Unit = {}
) {
    val safeGoal = dailyGoal.coerceAtLeast(1)
    val dailyFraction = (analytics.todayTotal.toFloat() / safeGoal.toFloat()).coerceIn(0f, 1f)
    val dayLabels = remember(analytics.last7Days, isFr) {
        analytics.last7Days.map { if (isFr) it.dayLabelFr else it.dayLabelEn }
    }
    val bottomAxisFormatter = remember(dayLabels) {
        AxisValueFormatter<AxisPosition.Horizontal.Bottom> { value, _ ->
            dayLabels.getOrElse(value.toInt()) { "" }
        }
    }
    val chartEntryModel = remember(analytics.last7Days) {
        val values = if (analytics.last7Days.isEmpty()) {
            listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f)
        } else {
            analytics.last7Days.map { it.count.toFloat() }
        }
        entryModelOf(*values.toTypedArray())
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tasbih_analytics_section"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Daily Goal & 7-Day Check-off Dots Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (analytics.isTodayGoalMet) {
                                if (isFr) "Objectif quotidien atteint !" else "Daily Goal Complete!"
                            } else {
                                if (isFr) "Objectif quotidien" else "Daily Goal"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = if (analytics.isTodayGoalMet) {
                                "${analytics.todayTotal} / $safeGoal (100%)"
                            } else {
                                if (isFr) {
                                    "${analytics.todayTotal} / $safeGoal • Encore ${analytics.remainingToGoal}"
                                } else {
                                    "${analytics.todayTotal} / $safeGoal • ${analytics.remainingToGoal} left"
                                }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    IconButton(
                        onClick = onEditDailyGoal,
                        modifier = Modifier.testTag("edit_daily_goal_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = if (isFr) "Modifier l'objectif quotidien" else "Edit daily goal",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                LinearProgressIndicator(
                    progress = { dailyFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f)
                )

                if (analytics.last7Days.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        analytics.last7Days.forEach { day ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (day.goalMet) {
                                                MaterialTheme.colorScheme.primary
                                            } else if (day.count > 0L) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                                            } else {
                                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f)
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (day.goalMet) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = (if (isFr) day.dayLabelFr else day.dayLabelEn).take(1),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Streak & Performance KPI Grid
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TasbihKpiCard(
                icon = Icons.Default.EmojiEvents,
                label = if (isFr) "Série d'objectifs" else "Goal Streak",
                value = if (isFr) "${analytics.goalStreakDays} j" else "${analytics.goalStreakDays} d",
                subtitle = if (isFr) "Record : ${analytics.bestGoalStreakDays} j" else "Best: ${analytics.bestGoalStreakDays} d",
                modifier = Modifier.weight(1f)
            )
            TasbihKpiCard(
                icon = Icons.Default.LocalFireDepartment,
                label = if (isFr) "Série d'activité" else "Active Streak",
                value = if (isFr) "${analytics.currentStreakDays} j" else "${analytics.currentStreakDays} d",
                subtitle = if (isFr) "Record : ${analytics.longestStreakDays} j" else "Best: ${analytics.longestStreakDays} d",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TasbihKpiCard(
                icon = Icons.AutoMirrored.Filled.TrendingUp,
                label = if (isFr) "7 derniers jours" else "Last 7 Days",
                value = "%,d".format(analytics.weekTotal),
                subtitle = String.format(
                    Locale.US,
                    if (isFr) "${analytics.daysGoalMetLast7}/7 objectifs (%.0f/j)" else "${analytics.daysGoalMetLast7}/7 goals (%.0f/d)",
                    analytics.dailyAverage7Days
                ),
                modifier = Modifier.weight(1f)
            )
            TasbihKpiCard(
                icon = Icons.Default.Repeat,
                label = if (isFr) "Total cumulé" else "Lifetime Total",
                value = "%,d".format(analytics.lifetimeTotal),
                subtitle = if (isFr) "${analytics.totalLaps} tours" else "${analytics.totalLaps} laps",
                modifier = Modifier.weight(1f)
            )
        }

        // Reminder Schedule Summary Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (reminderSettings.notificationsEnabled) {
                            Icons.Default.NotificationsActive
                        } else {
                            Icons.Default.NotificationsOff
                        },
                        contentDescription = null,
                        tint = if (reminderSettings.notificationsEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = if (isFr) "Rappels quotidiens" else "Daily Reminders",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (!reminderSettings.notificationsEnabled) {
                                if (isFr) "Désactivés" else "Disabled"
                            } else {
                                buildList {
                                    if (reminderSettings.morningEnabled) {
                                        add("%02d:%02d".format(reminderSettings.morningHour, reminderSettings.morningMinute))
                                    }
                                    if (reminderSettings.eveningEnabled) {
                                        add("%02d:%02d".format(reminderSettings.eveningHour, reminderSettings.eveningMinute))
                                    }
                                }.joinToString(" • ").ifBlank { if (isFr) "Aucun horaire" else "No schedule" }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = onOpenReminderSettings,
                    modifier = Modifier.testTag("analytics_configure_reminders_button")
                ) {
                    Text(if (isFr) "Régler" else "Configure")
                }
            }
        }

        // 7-Day Real Room Bar Chart
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = if (isFr) "Activité des 7 derniers jours" else "7-Day Activity",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(12.dp))
                Chart(
                    chart = columnChart(),
                    model = chartEntryModel,
                    startAxis = rememberStartAxis(),
                    bottomAxis = rememberBottomAxis(valueFormatter = bottomAxisFormatter),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                )
            }
        }

        // Per-Dhikr Breakdown
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (isFr) "Répartition par dhikr" else "Breakdown by Dhikr",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                if (analytics.dhikrBreakdown.isEmpty()) {
                    Text(
                        text = if (isFr) {
                            "Commencez à compter pour voir vos statistiques locales enregistrées."
                        } else {
                            "Start counting to see your saved local progress analytics."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    analytics.dhikrBreakdown.forEach { stat ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stat.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "%,d (${(stat.fraction * 100).toInt()}%)".format(stat.count),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LinearProgressIndicator(
                                progress = { stat.fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TasbihKpiCard(
    icon: ImageVector,
    label: String,
    value: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
