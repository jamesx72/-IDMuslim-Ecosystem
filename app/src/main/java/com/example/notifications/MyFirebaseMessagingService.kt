package com.example.notifications

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.network.ApiClient
import com.example.utils.FirebaseHelper
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class MyFirebaseMessagingService : FirebaseMessagingService() {

    companion object {
        private const val TAG = "MyFirebaseMessaging"
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(TAG, "FCM token refreshed.")
        if (!PushNotificationManager.isValidFcmToken(token)) return
        if (FirebaseApp.getApps(this).isEmpty()) {
            Log.w(TAG, "FirebaseApp not initialized; skipping FCM token sync.")
            return
        }
        try {
            ApiClient.initialize(applicationContext)
            val session = ApiClient.getSessionManager()
            val shouldSync = session.getAllowNotifications() &&
                (session.isPrayerPushEnabled() || session.isSecurityAlertsPushEnabled())
            if (!shouldSync) {
                Log.d(TAG, "Push notifications disabled by user; skipping token registration.")
                return
            }
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
            val now = System.currentTimeMillis()
            FirebaseHelper.getFirestore(this)
                .collection("users")
                .document(uid)
                .set(mapOf("fcmToken" to token, "updatedAt" to now), SetOptions.merge())
                .addOnSuccessListener {
                    session.saveFcmTokenSynced(PushNotificationManager.maskTokenPreview(token), now)
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Unable to sync refreshed FCM token: ${e.javaClass.simpleName}")
                }
        } catch (e: Exception) {
            Log.w(TAG, "FCM token sync error: ${e.javaClass.simpleName}")
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        ApiClient.initialize(applicationContext)

        val data = message.data
        val type = data["type"]?.trim()?.uppercase().orEmpty().ifBlank { PushNotificationManager.TYPE_GENERAL }
        val title = message.notification?.title ?: data["title"] ?: defaultTitleForType(type)
        val body = message.notification?.body ?: data["body"] ?: return

        val session = ApiClient.getSessionManager()
        val shouldShow = PushNotificationManager.shouldDisplayNotification(
            rawType = type,
            allowNotifications = session.getAllowNotifications(),
            prayerPushEnabled = session.isPrayerPushEnabled(),
            securityAlertsPushEnabled = session.isSecurityAlertsPushEnabled()
        )
        if (!shouldShow) {
            Log.d(TAG, "Suppressing notification type=$type due to user preferences.")
            return
        }

        val targetRoute = PushNotificationManager.resolveTargetRouteForType(type, data["targetRoute"])
        showNotification(
            title = title,
            body = body,
            type = type,
            targetRoute = targetRoute,
            explicitChannelId = data["channelId"]
        )
    }

    private fun showNotification(
        title: String,
        body: String,
        type: String,
        targetRoute: String,
        explicitChannelId: String?
    ) {
        PushNotificationManager.ensureNotificationChannels(this)
        if (!PushNotificationManager.hasNotificationPermission(this)) {
            Log.w(TAG, "POST_NOTIFICATIONS permission not granted; skipping display.")
            return
        }

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val allowedChannels = setOf(
            PushNotificationManager.CHANNEL_PRAYER_TIME,
            PushNotificationManager.CHANNEL_PRAYER_PRE_REMINDER,
            PushNotificationManager.CHANNEL_SECURITY_ALERTS,
            PushNotificationManager.CHANNEL_GENERAL
        )
        val channelId = explicitChannelId?.takeIf { it in allowedChannels }
            ?: PushNotificationManager.resolveChannelForType(type)

        val isPrayer = PushNotificationManager.isPrayerType(type)
        val isCritical = PushNotificationManager.isCriticalType(type)
        val isSecurity = PushNotificationManager.isSecurityType(type)

        val smallIconRes = if (isPrayer) R.drawable.ic_notif_prayer else R.drawable.ic_notif_security
        val accentColor = when {
            isCritical -> 0xFFB91C1C.toInt() // Deep crimson for revocation/suspension/SOS
            isSecurity -> 0xFFD97706.toInt() // Amber for security alerts / QR verification
            else -> ContextCompat.getColor(this, android.R.color.holo_green_dark)
        }

        val notificationId = (type.hashCode() * 31 + (System.currentTimeMillis() and 0xFFFF).toInt()) and 0x7FFFFFFF
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(PushNotificationManager.EXTRA_TARGET_ROUTE, targetRoute)
            putExtra(PushNotificationManager.EXTRA_NOTIFICATION_TYPE, type)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val category = when {
            isCritical -> NotificationCompat.CATEGORY_ALARM
            isPrayer -> NotificationCompat.CATEGORY_REMINDER
            isSecurity -> NotificationCompat.CATEGORY_STATUS
            else -> NotificationCompat.CATEGORY_MESSAGE
        }
        val priority = if (isPrayer || isSecurity || isCritical) {
            NotificationCompat.PRIORITY_HIGH
        } else {
            NotificationCompat.PRIORITY_DEFAULT
        }

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(smallIconRes)
            .setColor(accentColor)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body).setBigContentTitle(title))
            .setPriority(priority)
            .setCategory(category)
            .setVisibility(
                if (isSecurity) NotificationCompat.VISIBILITY_PRIVATE
                else NotificationCompat.VISIBILITY_PUBLIC
            )
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (isCritical) {
            builder.setVibrate(longArrayOf(0, 350, 150, 350, 150, 350))
        } else if (isPrayer) {
            builder.setVibrate(longArrayOf(0, 300, 150, 300))
        }

        try {
            manager.notify(notificationId, builder.build())
        } catch (se: SecurityException) {
            Log.w(TAG, "Unable to post notification due to SecurityException: ${se.javaClass.simpleName}")
        }
    }

    private fun defaultTitleForType(type: String): String {
        return when (type) {
            PushNotificationManager.TYPE_PRAYER_TIME -> "Heure de prière"
            PushNotificationManager.TYPE_PRAYER_REMINDER -> "Rappel de prière"
            PushNotificationManager.TYPE_CARD_REVOKED -> "Alerte sécurité : Carte révoquée"
            PushNotificationManager.TYPE_ACCOUNT_SUSPENDED -> "Alerte sécurité : Compte suspendu"
            PushNotificationManager.TYPE_QR_VERIFIED -> "Vérification de votre carte QR"
            PushNotificationManager.TYPE_IDENTITY_VERIFIED -> "Identité numérique vérifiée"
            PushNotificationManager.TYPE_SOS_ALERT -> "Alerte SOS IDMuslim"
            PushNotificationManager.TYPE_SECURITY_ALERT -> "Alerte de sécurité IDMuslim"
            else -> "IDMuslim"
        }
    }
}
