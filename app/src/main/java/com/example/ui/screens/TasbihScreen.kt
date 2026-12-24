package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.tasbih.DhikrEntity
import com.example.ui.components.AddEditDhikrDialog
import com.example.ui.components.CustomNumberDialog
import com.example.ui.components.TasbihAnalyticsSection
import com.example.ui.components.TasbihReminderSettingsDialog
import com.example.ui.viewmodels.TasbihEvent
import com.example.ui.viewmodels.TasbihViewModel
import com.example.utils.TasbihHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasbihScreen(
    language: String = "fr",
    onNavigateBack: () -> Unit,
    tasbihViewModel: TasbihViewModel = viewModel()
) {
    val context = LocalContext.current
    val isFr = language == "fr"
    val uiState by tasbihViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddEditDialog by remember { mutableStateOf(false) }
    var editingDhikr by remember { mutableStateOf<DhikrEntity?>(null) }
    var showCustomTargetDialog by remember { mutableStateOf(false) }
    var showDailyGoalDialog by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var isPressedBounce by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Reminders fall back gracefully if user declines notification permission
    }

    val requestNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val dialScale by animateFloatAsState(
        targetValue = if (isPressedBounce) 0.94f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "tasbihDialScale"
    )

    LaunchedEffect(tasbihViewModel) {
        tasbihViewModel.events.collect { event ->
            when (event) {
                is TasbihEvent.DailyGoalReached -> {
                    val msg = if (isFr) {
                        "Masha'Allah ! Objectif quotidien (${event.dailyGoal}) atteint • Série : ${event.goalStreakDays} j"
                    } else {
                        "Masha'Allah! Daily goal (${event.dailyGoal}) reached • Streak: ${event.goalStreakDays} d"
                    }
                    snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Long)
                }
                is TasbihEvent.LapCompleted -> {
                    val msg = if (isFr) {
                        "Masha'Allah ! ${event.dhikrName} (${event.target}) terminé • Tour ${event.lapCount}"
                    } else {
                        "Masha'Allah! ${event.dhikrName} (${event.target}) completed • Lap ${event.lapCount}"
                    }
                    snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                }
                TasbihEvent.CycleReset -> {
                    val msg = if (isFr) "Cycle réinitialisé" else "Cycle reset"
                    snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                }
            }
        }
    }

    val currentDhikr = uiState.selectedDhikr
    val targetCount = currentDhikr?.targetCount ?: 33
    val currentCount = currentDhikr?.currentCount ?: 0
    val progress = if (targetCount > 0) (currentCount.toFloat() / targetCount.toFloat()).coerceIn(0f, 1f) else 0f
    val animatedProgress by animateFloatAsState(targetValue = progress, label = "tasbihScreenProgress")
    val dailyFraction = (uiState.analytics.todayTotal.toFloat() / uiState.dailyGoal.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (isFr) "Tasbih Numérique" else "Digital Tasbih",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isFr) "Objectifs, séries & rappels" else "Goals, streaks & reminders",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("tasbih_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isFr) "Retour" else "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showReminderDialog = true },
                        modifier = Modifier.testTag("tasbih_reminder_settings_button")
                    ) {
                        Icon(
                            imageVector = if (uiState.reminderSettings.notificationsEnabled) {
                                Icons.Default.NotificationsActive
                            } else {
                                Icons.Default.NotificationsNone
                            },
                            contentDescription = if (isFr) "Rappels quotidiens" else "Daily reminders",
                            tint = if (uiState.reminderSettings.notificationsEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    IconButton(
                        onClick = { tasbihViewModel.toggleVibration() },
                        modifier = Modifier.testTag("tasbih_vibration_toggle")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Vibration,
                            contentDescription = if (isFr) "Activer/désactiver les vibrations" else "Toggle haptic vibration",
                            tint = if (uiState.isVibrationEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            }
                        )
                    }
                    IconButton(
                        onClick = {
                            editingDhikr = null
                            showAddEditDialog = true
                        },
                        modifier = Modifier.testTag("tasbih_add_dhikr_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddCircleOutline,
                            contentDescription = if (isFr) "Ajouter un dhikr" else "Add custom dhikr",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(if (isFr) "Compteur" else "Counter") },
                    icon = { Icon(Icons.Default.TouchApp, contentDescription = null) },
                    modifier = Modifier.testTag("tasbih_tab_counter")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text(if (isFr) "Objectifs & Stats" else "Goals & Stats") },
                    icon = { Icon(Icons.Default.BarChart, contentDescription = null) },
                    modifier = Modifier.testTag("tasbih_tab_analytics")
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .widthIn(max = 600.dp)
                    .align(Alignment.CenterHorizontally),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (uiState.isLoading) {
                    Box(modifier = Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (selectedTab == 0 && currentDhikr != null) {
                    // Compact Daily Goal & Streak Banner
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tasbih_goal_streak_banner"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (uiState.analytics.isTodayGoalMet) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (uiState.analytics.isTodayGoalMet) {
                                            Icons.Default.CheckCircle
                                        } else {
                                            Icons.Default.Flag
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (uiState.analytics.isTodayGoalMet) {
                                            if (isFr) "Objectif atteint (${uiState.analytics.todayTotal}/${uiState.dailyGoal})" else "Goal reached (${uiState.analytics.todayTotal}/${uiState.dailyGoal})"
                                        } else {
                                            if (isFr) "Objectif : ${uiState.analytics.todayTotal}/${uiState.dailyGoal}" else "Goal: ${uiState.analytics.todayTotal}/${uiState.dailyGoal}"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.LocalFireDepartment,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (isFr) "${uiState.analytics.currentStreakDays} j" else "${uiState.analytics.currentStreakDays} d",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            }
                            LinearProgressIndicator(
                                progress = { dailyFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                    }

                    // Customizable Adhkar Carousel
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(uiState.adhkar, key = { it.id }) { dhikr ->
                            FilterChip(
                                selected = dhikr.id == currentDhikr.id,
                                onClick = { tasbihViewModel.selectDhikr(dhikr.id) },
                                label = { Text(dhikr.transliteration) },
                                leadingIcon = if (dhikr.isCustom) {
                                    { Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(15.dp)) }
                                } else null,
                                modifier = Modifier.testTag("dhikr_chip_${dhikr.id}")
                            )
                        }
                        item {
                            AssistChip(
                                onClick = {
                                    editingDhikr = null
                                    showAddEditDialog = true
                                },
                                label = { Text(if (isFr) "Nouveau" else "Custom") },
                                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                modifier = Modifier.testTag("dhikr_add_chip")
                            )
                        }
                    }

                    // Active Dhikr Card
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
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
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = if (isFr) {
                                            "Tours : ${currentDhikr.completedLaps} • Total : ${currentDhikr.totalCount}"
                                        } else {
                                            "Laps: ${currentDhikr.completedLaps} • Total: ${currentDhikr.totalCount}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        editingDhikr = currentDhikr
                                        showAddEditDialog = true
                                    },
                                    modifier = Modifier.testTag("edit_current_dhikr_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = if (isFr) "Modifier ce dhikr" else "Edit this dhikr",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = currentDhikr.arabic,
                                fontSize = 28.sp,
                                lineHeight = 40.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = currentDhikr.transliteration,
                                style = MaterialTheme.typography.titleMedium,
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

                    // Target Selector Row
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(listOf(33, 34, 99, 100, 0)) { goal ->
                            FilterChip(
                                selected = targetCount == goal,
                                onClick = { tasbihViewModel.updateTarget(goal) },
                                label = { Text(if (goal == 0) "∞" else "$goal") },
                                modifier = Modifier.testTag("target_chip_$goal")
                            )
                        }
                        item {
                            AssistChip(
                                onClick = { showCustomTargetDialog = true },
                                label = { Text(if (isFr) "Autre" else "Custom") },
                                modifier = Modifier.testTag("target_chip_custom")
                            )
                        }
                    }

                    // Main Tactile Counter Dial
                    Box(
                        modifier = Modifier
                            .size(236.dp)
                            .scale(dialScale),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            progress = { if (targetCount > 0) animatedProgress else 1f },
                            modifier = Modifier.size(230.dp),
                            strokeWidth = 9.dp,
                            color = if (targetCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )

                        Button(
                            onClick = {
                                isPressedBounce = true
                                scope.launch {
                                    delay(90L)
                                    isPressedBounce = false
                                }
                                tasbihViewModel.onTap(
                                    onTickHaptic = { TasbihHaptics.tapTick(context) },
                                    onLapHaptic = { TasbihHaptics.lapComplete(context) }
                                )
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .size(192.dp)
                                .testTag("tasbih_main_tap_button")
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = currentCount.toString(),
                                    fontSize = 54.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Text(
                                    text = if (targetCount > 0) "/ $targetCount" else (if (isFr) "Mode libre" else "Free mode"),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }

                    // Action Row (Undo / Reset)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                tasbihViewModel.undoTap { TasbihHaptics.softAction(context) }
                            },
                            enabled = currentCount > 0,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("tasbih_undo_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("-1")
                        }
                        OutlinedButton(
                            onClick = {
                                tasbihViewModel.resetCurrentCycle { TasbihHaptics.softAction(context) }
                            },
                            enabled = currentCount > 0,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("tasbih_reset_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isFr) "Réinitialiser" else "Reset")
                        }
                    }
                } else {
                    TasbihAnalyticsSection(
                        analytics = uiState.analytics,
                        dailyGoal = uiState.dailyGoal,
                        reminderSettings = uiState.reminderSettings,
                        isFr = isFr,
                        onEditDailyGoal = { showDailyGoalDialog = true },
                        onOpenReminderSettings = { showReminderDialog = true }
                    )
                }
            }
        }
    }

    if (showAddEditDialog) {
        val editing = editingDhikr
        AddEditDhikrDialog(
            existing = editing,
            isFr = isFr,
            onSave = { arabic, transliteration, translationFr, translationEn, target ->
                if (editing == null) {
                    tasbihViewModel.addCustomDhikr(arabic, transliteration, translationFr, translationEn, target)
                } else {
                    tasbihViewModel.updateDhikr(editing, arabic, transliteration, translationFr, translationEn, target)
                }
            },
            onDelete = if (editing?.isCustom == true) {
                { tasbihViewModel.deleteCustomDhikr(editing.id) }
            } else null,
            onDismiss = {
                showAddEditDialog = false
                editingDhikr = null
            }
        )
    }

    if (showCustomTargetDialog && currentDhikr != null) {
        CustomNumberDialog(
            title = if (isFr) "Objectif personnalisé" else "Custom Target",
            label = if (isFr) "Nombre par tour (0 = infini)" else "Count per lap (0 = infinite)",
            initialValue = targetCount,
            minValue = 0,
            maxValue = 10_000,
            isFr = isFr,
            onConfirm = { tasbihViewModel.updateTarget(it) },
            onDismiss = { showCustomTargetDialog = false }
        )
    }

    if (showDailyGoalDialog) {
        CustomNumberDialog(
            title = if (isFr) "Objectif quotidien" else "Daily Goal",
            label = if (isFr) "Total de dhikr par jour" else "Total dhikr per day",
            initialValue = uiState.dailyGoal,
            minValue = 10,
            maxValue = 10_000,
            isFr = isFr,
            onConfirm = { tasbihViewModel.updateDailyGoal(it) },
            onDismiss = { showDailyGoalDialog = false }
        )
    }

    if (showReminderDialog) {
        TasbihReminderSettingsDialog(
            initialSettings = uiState.reminderSettings,
            isFr = isFr,
            onRequestNotificationPermission = requestNotificationPermission,
            onSendTestNotification = { tasbihViewModel.sendTestReminderNotification(isFr) },
            onSave = { tasbihViewModel.saveReminderSettings(it) },
            onDismiss = { showReminderDialog = false }
        )
    }
}
