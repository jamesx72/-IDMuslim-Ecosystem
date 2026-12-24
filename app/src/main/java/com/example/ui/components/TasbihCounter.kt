package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.locales.Translations
import com.example.ui.viewmodels.TasbihViewModel
import com.example.utils.TasbihHaptics
import com.patrykandpatrick.vico.compose.axis.horizontal.rememberBottomAxis
import com.patrykandpatrick.vico.compose.axis.vertical.rememberStartAxis
import com.patrykandpatrick.vico.compose.chart.Chart
import com.patrykandpatrick.vico.compose.chart.column.columnChart
import com.patrykandpatrick.vico.core.axis.AxisPosition
import com.patrykandpatrick.vico.core.axis.formatter.AxisValueFormatter
import com.patrykandpatrick.vico.core.entry.entryModelOf

@Composable
fun TasbihCounter(
    language: String = "fr",
    onOpenFullTasbih: (() -> Unit)? = null,
    tasbihViewModel: TasbihViewModel = viewModel()
) {
    val context = LocalContext.current
    val isFr = language == "fr"
    val uiState by tasbihViewModel.uiState.collectAsStateWithLifecycle()
    var showAddDhikrDialog by remember { mutableStateOf(false) }

    val currentDhikr = uiState.selectedDhikr
    val targetGoal = currentDhikr?.targetCount ?: 33
    val count = currentDhikr?.currentCount ?: 0
    val lapCount = currentDhikr?.completedLaps ?: 0

    val progress = if (targetGoal > 0) (count.toFloat() / targetGoal.toFloat()).coerceIn(0f, 1f) else 0f
    val animatedProgress by animateFloatAsState(targetValue = progress, label = "tasbih_progress")

    val dayLabels = remember(uiState.analytics.last7Days, isFr) {
        uiState.analytics.last7Days.map { if (isFr) it.dayLabelFr else it.dayLabelEn }
    }
    val bottomAxisFormatter = remember(dayLabels) {
        AxisValueFormatter<AxisPosition.Horizontal.Bottom> { value, _ ->
            dayLabels.getOrElse(value.toInt()) { "" }
        }
    }
    val chartEntryModel = remember(uiState.analytics.last7Days) {
        val values = if (uiState.analytics.last7Days.isEmpty()) {
            listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f)
        } else {
            uiState.analytics.last7Days.map { it.count.toFloat() }
        }
        entryModelOf(*values.toTypedArray())
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp, horizontal = 20.dp)
            .testTag("tasbih_counter_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = Translations.get(language, "tasbih_counter"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (lapCount > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = if (isFr) "Tours: $lapCount" else "Laps: $lapCount",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Row {
                    IconButton(onClick = { tasbihViewModel.toggleVibration() }) {
                        Icon(
                            imageVector = Icons.Default.Vibration,
                            contentDescription = if (isFr) "Vibration" else "Vibration",
                            tint = if (uiState.isVibrationEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            }
                        )
                    }
                    IconButton(
                        onClick = { tasbihViewModel.resetCurrentCycle { TasbihHaptics.softAction(context) } }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = if (isFr) "Réinitialiser" else "Reset",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (onOpenFullTasbih != null) {
                        IconButton(
                            onClick = onOpenFullTasbih,
                            modifier = Modifier.testTag("tasbih_open_full_screen_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInFull,
                                contentDescription = if (isFr) "Ouvrir le studio Tasbih" else "Open full Tasbih",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            if (currentDhikr != null) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uiState.adhkar, key = { it.id }) { dhikr ->
                        FilterChip(
                            selected = dhikr.id == currentDhikr.id,
                            onClick = { tasbihViewModel.selectDhikr(dhikr.id) },
                            label = { Text(dhikr.transliteration, fontSize = 12.sp) }
                        )
                    }
                    item {
                        AssistChip(
                            onClick = { showAddDhikrDialog = true },
                            label = { Text(if (isFr) "Ajouter" else "Add", fontSize = 12.sp) },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = currentDhikr.arabic,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = currentDhikr.transliteration,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (isFr) currentDhikr.translationFr else currentDhikr.translationEn,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    listOf(33, 99, 100, 0).forEach { goal ->
                        SuggestionChip(
                            onClick = { tasbihViewModel.updateTarget(goal) },
                            label = { Text(if (goal == 0) "∞" else "$goal", fontSize = 11.sp) },
                            colors = SuggestionChipDefaults.suggestionChipColors(
                                containerColor = if (targetGoal == goal) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                }
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Box(
                    modifier = Modifier.size(168.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (targetGoal > 0) {
                        CircularProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier.size(162.dp),
                            strokeWidth = 6.dp,
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                    }

                    Button(
                        onClick = {
                            tasbihViewModel.onTap(
                                onTickHaptic = { TasbihHaptics.tapTick(context) },
                                onLapHaptic = { TasbihHaptics.lapComplete(context) }
                            )
                        },
                        modifier = Modifier
                            .size(134.dp)
                            .testTag("tasbih_card_tap_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = count.toString(),
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            if (targetGoal > 0) {
                                Text(
                                    text = "/ $targetGoal",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = Translations.get(language, "weekly_progress"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (isFr) {
                            "${uiState.analytics.todayTotal}/${uiState.dailyGoal} • Série ${uiState.analytics.currentStreakDays}j"
                        } else {
                            "${uiState.analytics.todayTotal}/${uiState.dailyGoal} • ${uiState.analytics.currentStreakDays}d streak"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Chart(
                    chart = columnChart(),
                    model = chartEntryModel,
                    startAxis = rememberStartAxis(),
                    bottomAxis = rememberBottomAxis(valueFormatter = bottomAxisFormatter),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                )
            }
        }
    }

    if (showAddDhikrDialog) {
        AddEditDhikrDialog(
            isFr = isFr,
            onSave = { arabic, transliteration, translationFr, translationEn, target ->
                tasbihViewModel.addCustomDhikr(arabic, transliteration, translationFr, translationEn, target)
            },
            onDismiss = { showAddDhikrDialog = false }
        )
    }
}
