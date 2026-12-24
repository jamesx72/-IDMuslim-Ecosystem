package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity

object TasbihNotificationHelper {

    const val CHANNEL_ID = "tasbih_goal_reminders"
    private const val NOTIFICATION_ID_REMINDER = 4101
    private const val NOTIFICATION_ID_GOAL_ACHIEVED = 4102

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun ensureChannel(context: Context, isFr: Boolean): NotificationManager? {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                if (isFr) "Rappels & Objectifs Tasbih" else "Tasbih Goals & Reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = if (isFr) {
                    "Rappels quotidiens d'adhkar, protection des séries et objectifs atteints."
                } else {
                    "Daily adhkar reminders, streak protection, and goal achievement alerts."
                }
            }
            manager.createNotificationChannel(channel)
        }
        return manager
    }

    private fun openAppPendingIntent(context: Context): PendingIntent {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            4100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun showDailyReminderNotification(
        context: Context,
        todayCount: Long,
        dailyGoal: Int,
        streakDays: Int,
        isEveningGuard: Boolean,
        isFr: Boolean
    ) {
        if (!hasNotificationPermission(context)) return
        val manager = ensureChannel(context, isFr) ?: return
        val remaining = (dailyGoal.toLong() - todayCount).coerceAtLeast(0L)

        val title = when {
            isEveningGuard && streakDays > 0 && isFr -> "Protégez votre série de $streakDays jours !"
            isEveningGuard && streakDays > 0 -> "Protect your $streakDays-day streak!"
            isEveningGuard && isFr -> "Rappel Adhkar du soir"
            isEveningGuard -> "Evening Adhkar Reminder"
            isFr -> "Rappel Adhkar du matin"
            else -> "Morning Adhkar Reminder"
        }

        val body = when {
            remaining > 0L && isFr -> "Plus que $remaining dhikr pour atteindre votre objectif quotidien ($todayCount / $dailyGoal)."
            remaining > 0L -> "$remaining adhkar left to reach your daily goal ($todayCount / $dailyGoal)."
            isFr -> "Prenez un moment pour vos adhkar quotidiens."
            else -> "Take a quiet moment for your daily adhkar."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent(context))
            .build()

        manager.notify(NOTIFICATION_ID_REMINDER, notification)
    }

    fun showGoalAchievedNotification(
        context: Context,
        dailyGoal: Int,
        streakDays: Int,
        isFr: Boolean
    ) {
        if (!hasNotificationPermission(context)) return
        val manager = ensureChannel(context, isFr) ?: return

        val title = if (isFr) {
            "Masha'Allah ! Objectif quotidien atteint"
        } else {
            "Masha'Allah! Daily goal achieved"
        }

        val body = if (isFr) {
            "Vous avez complété vos $dailyGoal adhkar aujourd'hui • Série active : $streakDays j."
        } else {
            "You completed your $dailyGoal adhkar today • Active streak: $streakDays d."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent(context))
            .build()

        manager.notify(NOTIFICATION_ID_GOAL_ACHIEVED, notification)
    }
}
