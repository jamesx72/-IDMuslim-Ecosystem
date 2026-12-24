package com.example.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object TasbihReminderScheduler {

    const val PREFS_NAME = "tasbih_prefs"
    const val KEY_NOTIFICATIONS_ENABLED = "tasbih_goal_notifications_enabled"
    const val KEY_MORNING_ENABLED = "tasbih_morning_reminder_enabled"
    const val KEY_MORNING_HOUR = "tasbih_morning_reminder_hour"
    const val KEY_MORNING_MINUTE = "tasbih_morning_reminder_minute"
    const val KEY_EVENING_ENABLED = "tasbih_evening_reminder_enabled"
    const val KEY_EVENING_HOUR = "tasbih_evening_reminder_hour"
    const val KEY_EVENING_MINUTE = "tasbih_evening_reminder_minute"
    const val KEY_DAILY_GOAL = "tasbih_daily_goal"

    const val REQUEST_MORNING = 4201
    const val REQUEST_EVENING = 4202

    fun scheduleAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_NOTIFICATIONS_ENABLED, false)) {
            cancelAll(context)
            return
        }

        if (prefs.getBoolean(KEY_MORNING_ENABLED, true)) {
            scheduleSingle(
                context = context,
                requestCode = REQUEST_MORNING,
                hour = prefs.getInt(KEY_MORNING_HOUR, 7),
                minute = prefs.getInt(KEY_MORNING_MINUTE, 30),
                isEveningGuard = false
            )
        } else {
            cancelSingle(context, REQUEST_MORNING)
        }

        if (prefs.getBoolean(KEY_EVENING_ENABLED, true)) {
            scheduleSingle(
                context = context,
                requestCode = REQUEST_EVENING,
                hour = prefs.getInt(KEY_EVENING_HOUR, 20),
                minute = prefs.getInt(KEY_EVENING_MINUTE, 30),
                isEveningGuard = true
            )
        } else {
            cancelSingle(context, REQUEST_EVENING)
        }
    }

    fun scheduleSingle(
        context: Context,
        requestCode: Int,
        hour: Int,
        minute: Int,
        isEveningGuard: Boolean
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)

        val triggerCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, safeHour)
            set(Calendar.MINUTE, safeMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 5_000L) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        val intent = Intent(context, TasbihReminderReceiver::class.java).apply {
            putExtra(TasbihReminderReceiver.EXTRA_IS_EVENING_GUARD, isEveningGuard)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerCal.timeInMillis, pendingIntent)
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerCal.timeInMillis, pendingIntent)
        }
    }

    fun cancelAll(context: Context) {
        cancelSingle(context, REQUEST_MORNING)
        cancelSingle(context, REQUEST_EVENING)
    }

    private fun cancelSingle(context: Context, requestCode: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, TasbihReminderReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }
}
