package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.AppDatabase
import com.example.data.tasbih.TasbihAnalyticsCalculator
import com.example.network.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TasbihReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val isEveningGuard = intent.getBooleanExtra(EXTRA_IS_EVENING_GUARD, false)
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = context.getSharedPreferences(TasbihReminderScheduler.PREFS_NAME, Context.MODE_PRIVATE)
                if (!prefs.getBoolean(TasbihReminderScheduler.KEY_NOTIFICATIONS_ENABLED, false)) {
                    return@launch
                }

                val dailyGoal = prefs.getInt(TasbihReminderScheduler.KEY_DAILY_GOAL, 100).coerceAtLeast(10)
                val isFr = try {
                    ApiClient.getSessionManager().getLanguage() == "fr"
                } catch (_: Throwable) {
                    true
                }

                val dao = AppDatabase.getDatabase(context).tasbihDao()
                val adhkar = dao.observeAllAdhkar().first()
                val logs = dao.observeAllLogs().first()
                val summary = TasbihAnalyticsCalculator.computeSummary(
                    adhkar = adhkar,
                    logs = logs,
                    dailyGoal = dailyGoal
                )

                // Remind only if the user has not completed today's daily goal yet
                if (!summary.isTodayGoalMet) {
                    TasbihNotificationHelper.showDailyReminderNotification(
                        context = context,
                        todayCount = summary.todayTotal,
                        dailyGoal = dailyGoal,
                        streakDays = summary.currentStreakDays,
                        isEveningGuard = isEveningGuard,
                        isFr = isFr
                    )
                }

                // Reschedule the next day's alarm automatically
                TasbihReminderScheduler.scheduleAll(context)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_IS_EVENING_GUARD = "extra_is_evening_guard"
    }
}
