package com.example.ui.viewmodels

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.tasbih.DhikrEntity
import com.example.data.tasbih.TasbihAnalyticsCalculator
import com.example.data.tasbih.TasbihAnalyticsSummary
import com.example.data.tasbih.TasbihRepository
import com.example.network.ApiClient
import com.example.notifications.TasbihNotificationHelper
import com.example.notifications.TasbihReminderScheduler
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface TasbihEvent {
    data class LapCompleted(val dhikrName: String, val target: Int, val lapCount: Int) : TasbihEvent
    data class DailyGoalReached(val dailyGoal: Int, val goalStreakDays: Int) : TasbihEvent
    data object CycleReset : TasbihEvent
}

data class TasbihReminderSettings(
    val notificationsEnabled: Boolean = false,
    val morningEnabled: Boolean = true,
    val morningHour: Int = 7,
    val morningMinute: Int = 30,
    val eveningEnabled: Boolean = true,
    val eveningHour: Int = 20,
    val eveningMinute: Int = 30
)

data class TasbihUiState(
    val isLoading: Boolean = true,
    val adhkar: List<DhikrEntity> = emptyList(),
    val selectedDhikr: DhikrEntity? = null,
    val analytics: TasbihAnalyticsSummary = TasbihAnalyticsSummary(),
    val isVibrationEnabled: Boolean = true,
    val dailyGoal: Int = 100,
    val reminderSettings: TasbihReminderSettings = TasbihReminderSettings()
)

class TasbihViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefs = application.getSharedPreferences(TasbihReminderScheduler.PREFS_NAME, Context.MODE_PRIVATE)
    private val repository = TasbihRepository(AppDatabase.getDatabase(application).tasbihDao())

    private val _isVibrationEnabled = MutableStateFlow(prefs.getBoolean(KEY_VIBRATION_ENABLED, true))
    private val _dailyGoal = MutableStateFlow(prefs.getInt(TasbihReminderScheduler.KEY_DAILY_GOAL, 100).coerceAtLeast(10))
    private val _reminderSettings = MutableStateFlow(loadReminderSettings())

    private val _events = MutableSharedFlow<TasbihEvent>()
    val events: SharedFlow<TasbihEvent> = _events.asSharedFlow()

    val uiState: StateFlow<TasbihUiState> = combine(
        repository.allAdhkar,
        repository.allLogs,
        _isVibrationEnabled,
        _dailyGoal,
        _reminderSettings
    ) { adhkar, logs, vibrationEnabled, dailyGoal, reminderSettings ->
        val selected = adhkar.firstOrNull { it.isSelected } ?: adhkar.firstOrNull()
        val analytics = TasbihAnalyticsCalculator.computeSummary(
            adhkar = adhkar,
            logs = logs,
            dailyGoal = dailyGoal
        )
        TasbihUiState(
            isLoading = adhkar.isEmpty(),
            adhkar = adhkar,
            selectedDhikr = selected,
            analytics = analytics,
            isVibrationEnabled = vibrationEnabled,
            dailyGoal = dailyGoal,
            reminderSettings = reminderSettings
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = TasbihUiState()
    )

    init {
        viewModelScope.launch {
            repository.ensureDefaultAdhkarSeeded()
            TasbihReminderScheduler.scheduleAll(appContext)
        }
    }

    private fun loadReminderSettings(): TasbihReminderSettings = TasbihReminderSettings(
        notificationsEnabled = prefs.getBoolean(TasbihReminderScheduler.KEY_NOTIFICATIONS_ENABLED, false),
        morningEnabled = prefs.getBoolean(TasbihReminderScheduler.KEY_MORNING_ENABLED, true),
        morningHour = prefs.getInt(TasbihReminderScheduler.KEY_MORNING_HOUR, 7),
        morningMinute = prefs.getInt(TasbihReminderScheduler.KEY_MORNING_MINUTE, 30),
        eveningEnabled = prefs.getBoolean(TasbihReminderScheduler.KEY_EVENING_ENABLED, true),
        eveningHour = prefs.getInt(TasbihReminderScheduler.KEY_EVENING_HOUR, 20),
        eveningMinute = prefs.getInt(TasbihReminderScheduler.KEY_EVENING_MINUTE, 30)
    )

    fun selectDhikr(dhikrId: Long) {
        viewModelScope.launch {
            repository.selectDhikr(dhikrId)
        }
    }

    fun onTap(onTickHaptic: () -> Unit, onLapHaptic: () -> Unit) {
        val currentState = uiState.value
        val current = currentState.selectedDhikr ?: return
        val vibrationOn = _isVibrationEnabled.value
        val prevTodayTotal = currentState.analytics.todayTotal
        val goal = _dailyGoal.value.toLong()
        val todayKey = TasbihAnalyticsCalculator.dateKeyFor()

        viewModelScope.launch {
            val result = repository.recordTap(current.id) ?: return@launch
            val crossedDailyGoal = prevTodayTotal < goal && (prevTodayTotal + 1L) >= goal
            val alreadyCelebratedToday = prefs.getString(KEY_LAST_CELEBRATED_DATE, null) == todayKey

            if (crossedDailyGoal && !alreadyCelebratedToday) {
                prefs.edit().putString(KEY_LAST_CELEBRATED_DATE, todayKey).apply()
                if (vibrationOn) onLapHaptic()
                val newGoalStreak = currentState.analytics.goalStreakDays + 1
                _events.emit(TasbihEvent.DailyGoalReached(goal.toInt(), newGoalStreak))
                if (_reminderSettings.value.notificationsEnabled) {
                    val isFr = try {
                        ApiClient.getSessionManager().getLanguage() == "fr"
                    } catch (_: Throwable) {
                        true
                    }
                    TasbihNotificationHelper.showGoalAchievedNotification(
                        context = appContext,
                        dailyGoal = goal.toInt(),
                        streakDays = newGoalStreak,
                        isFr = isFr
                    )
                }
            } else if (result.completedLap) {
                if (vibrationOn) onLapHaptic()
                _events.emit(
                    TasbihEvent.LapCompleted(
                        dhikrName = current.transliteration,
                        target = result.targetCount,
                        lapCount = result.totalLapsForDhikr
                    )
                )
            } else {
                if (vibrationOn) onTickHaptic()
            }
        }
    }

    fun undoTap(onSoftHaptic: () -> Unit = {}) {
        val current = uiState.value.selectedDhikr ?: return
        viewModelScope.launch {
            val undone = repository.undoTap(current.id)
            if (undone && _isVibrationEnabled.value) onSoftHaptic()
        }
    }

    fun resetCurrentCycle(onSoftHaptic: () -> Unit = {}) {
        val current = uiState.value.selectedDhikr ?: return
        viewModelScope.launch {
            repository.resetCurrentCycle(current.id)
            if (_isVibrationEnabled.value) onSoftHaptic()
            _events.emit(TasbihEvent.CycleReset)
        }
    }

    fun updateTarget(targetCount: Int) {
        val current = uiState.value.selectedDhikr ?: return
        viewModelScope.launch {
            repository.updateTarget(current.id, targetCount)
        }
    }

    fun toggleVibration() {
        val next = !_isVibrationEnabled.value
        _isVibrationEnabled.value = next
        prefs.edit().putBoolean(KEY_VIBRATION_ENABLED, next).apply()
    }

    fun updateDailyGoal(goal: Int) {
        val safeGoal = goal.coerceIn(10, 10_000)
        _dailyGoal.value = safeGoal
        prefs.edit().putInt(TasbihReminderScheduler.KEY_DAILY_GOAL, safeGoal).apply()
    }

    fun saveReminderSettings(settings: TasbihReminderSettings) {
        prefs.edit()
            .putBoolean(TasbihReminderScheduler.KEY_NOTIFICATIONS_ENABLED, settings.notificationsEnabled)
            .putBoolean(TasbihReminderScheduler.KEY_MORNING_ENABLED, settings.morningEnabled)
            .putInt(TasbihReminderScheduler.KEY_MORNING_HOUR, settings.morningHour.coerceIn(0, 23))
            .putInt(TasbihReminderScheduler.KEY_MORNING_MINUTE, settings.morningMinute.coerceIn(0, 59))
            .putBoolean(TasbihReminderScheduler.KEY_EVENING_ENABLED, settings.eveningEnabled)
            .putInt(TasbihReminderScheduler.KEY_EVENING_HOUR, settings.eveningHour.coerceIn(0, 23))
            .putInt(TasbihReminderScheduler.KEY_EVENING_MINUTE, settings.eveningMinute.coerceIn(0, 59))
            .apply()
        _reminderSettings.value = settings
        TasbihReminderScheduler.scheduleAll(appContext)
    }

    fun sendTestReminderNotification(isFr: Boolean) {
        val state = uiState.value
        TasbihNotificationHelper.showDailyReminderNotification(
            context = appContext,
            todayCount = state.analytics.todayTotal,
            dailyGoal = state.dailyGoal,
            streakDays = state.analytics.currentStreakDays,
            isEveningGuard = true,
            isFr = isFr
        )
    }

    fun addCustomDhikr(
        arabic: String,
        transliteration: String,
        translationFr: String,
        translationEn: String,
        targetCount: Int
    ) {
        if (transliteration.isBlank()) return
        viewModelScope.launch {
            repository.addCustomDhikr(arabic, transliteration, translationFr, translationEn, targetCount)
        }
    }

    fun updateDhikr(
        dhikr: DhikrEntity,
        arabic: String,
        transliteration: String,
        translationFr: String,
        translationEn: String,
        targetCount: Int
    ) {
        if (transliteration.isBlank()) return
        viewModelScope.launch {
            repository.updateDhikr(dhikr, arabic, transliteration, translationFr, translationEn, targetCount)
        }
    }

    fun deleteCustomDhikr(dhikrId: Long) {
        viewModelScope.launch {
            val wasSelected = uiState.value.selectedDhikr?.id == dhikrId
            repository.deleteCustomDhikr(dhikrId)
            if (wasSelected) {
                val fallback = uiState.value.adhkar.firstOrNull { it.id != dhikrId }
                if (fallback != null) {
                    repository.selectDhikr(fallback.id)
                }
            }
        }
    }

    companion object {
        private const val KEY_VIBRATION_ENABLED = "tasbih_vibration_enabled"
        private const val KEY_LAST_CELEBRATED_DATE = "tasbih_last_goal_celebrated_date"
    }
}
