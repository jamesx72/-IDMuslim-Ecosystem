package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.network.ApiClient
import com.example.utils.FirebaseHelper
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Coordinates Firebase Cloud Messaging (FCM) channels, privacy-first opt-in initialization,
 * token synchronization with Firestore, topic subscriptions for prayer reminders,
 * and safe deep-link routing for incoming push notifications.
 */
object PushNotificationManager {
    private const val TAG = "PushNotificationMgr"

    // Dedicated Android notification channels (reusing existing prayer channel IDs for compatibility)
    const val CHANNEL_PRAYER_TIME = "prayer_times_channel"
    const val CHANNEL_PRAYER_PRE_REMINDER = "prayer_pre_reminder_channel"
    const val CHANNEL_SECURITY_ALERTS = "idmuslim_security_alerts"
    const val CHANNEL_GENERAL = "idmuslim_general_notifications"

    // Intent extra for notification click deep-linking
    const val EXTRA_TARGET_ROUTE = "extra_fcm_target_route"
    const val EXTRA_NOTIFICATION_TYPE = "extra_fcm_notification_type"

    // Canonical FCM data payload types
    const val TYPE_PRAYER_TIME = "PRAYER_TIME"
    const val TYPE_PRAYER_REMINDER = "PRAYER_REMINDER"
    const val TYPE_SECURITY_ALERT = "SECURITY_ALERT"
    const val TYPE_CARD_REVOKED = "CARD_REVOKED"
    const val TYPE_ACCOUNT_SUSPENDED = "ACCOUNT_SUSPENDED"
    const val TYPE_IDENTITY_VERIFIED = "IDENTITY_VERIFIED"
    const val TYPE_QR_VERIFIED = "QR_VERIFIED"
    const val TYPE_SOS_ALERT = "SOS_ALERT"
    const val TYPE_MEMBERSHIP_UPDATE = "MEMBERSHIP_UPDATE"
    const val TYPE_GENERAL = "GENERAL"

    // Allowed safe in-app routes for deep-linking from remote push payloads
    val ALLOWED_DEEP_LINK_ROUTES = setOf(
        "profile",
        "verification_history",
        "qibla",
        "settings",
        "digital_id_qr",
        "events",
        "halal_verifier"
    )

    private val TOPIC_INVALID_CHARS = Regex("[^a-zA-Z0-9\\-_.~%]")
    private const val MAX_PRE_PRAYER_MINUTES = 120
    private const val MAX_FCM_TOKEN_LENGTH = 512
    private const val REGISTRATION_LIMIT_BACKOFF_MS = 6L * 60 * 60 * 1000 // 6h cooldown after TOO_MANY_REGISTRATIONS
    private const val TOKEN_SYNC_FRESHNESS_MS = 24L * 60 * 60 * 1000 // Skip redundant token/topic syncs within 24h
    private val syncInFlight = AtomicBoolean(false)

    internal fun isTooManyRegistrationsError(error: Throwable?): Boolean {
        var current = error
        var depth = 0
        while (current != null && depth < 5) {
            if (current.message?.contains("TOO_MANY_REGISTRATIONS", ignoreCase = true) == true) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    private fun handleRegistrationLimitReached(
        messaging: FirebaseMessaging,
        session: com.example.network.SessionManager,
        onState: ((FcmSyncState) -> Unit)?
    ) {
        val backoffUntil = System.currentTimeMillis() + REGISTRATION_LIMIT_BACKOFF_MS
        runCatching { messaging.isAutoInitEnabled = false }
        session.saveFcmRegistrationBackoffUntil(backoffUntil)
        Log.w(TAG, "FCM hard limit TOO_MANY_REGISTRATIONS reached; disabling auto-init for 6h.")
        onState?.invoke(
            FcmSyncState.Error(
                "Limite d'enregistrements push atteinte sur cet appareil (TOO_MANY_REGISTRATIONS). " +
                    "Les notifications push sont temporairement suspendues ; les rappels locaux restent actifs."
            )
        )
    }

    sealed class FcmSyncState {
        data object Idle : FcmSyncState()
        data object Disabled : FcmSyncState()
        data object PermissionRequired : FcmSyncState()
        data object Syncing : FcmSyncState()
        data class Active(val tokenPreview: String, val lastSyncedAt: Long) : FcmSyncState()
        data class Error(val message: String) : FcmSyncState()
    }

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

    /**
     * Creates all 4 notification channels idempotently (safe to call on app start or push receipt).
     */
    fun ensureNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val defaultSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()

        val prayerTimeChannel = NotificationChannel(
            CHANNEL_PRAYER_TIME,
            "Heures de prière & Adhan",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alertes push pour les 5 prières quotidiennes"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 200, 400)
            setSound(defaultSound, audioAttributes)
        }

        val prayerPreChannel = NotificationChannel(
            CHANNEL_PRAYER_PRE_REMINDER,
            "Rappels pré-prière",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Rappels anticipés avant l'heure de la prière"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
            setSound(defaultSound, audioAttributes)
        }

        val securityChannel = NotificationChannel(
            CHANNEL_SECURITY_ALERTS,
            "Alertes de sécurité d'identité",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alertes critiques : révocation, suspension, vérifications QR et accès à la carte numérique"
            enableVibration(true)
            enableLights(true)
            vibrationPattern = longArrayOf(0, 350, 150, 350, 150, 350)
            setSound(defaultSound, audioAttributes)
        }

        val generalChannel = NotificationChannel(
            CHANNEL_GENERAL,
            "Informations IDMuslim",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Mises à jour d'adhésion et notifications communautaires"
        }

        manager.createNotificationChannels(
            listOf(prayerTimeChannel, prayerPreChannel, securityChannel, generalChannel)
        )
    }

    fun resolveChannelForType(rawType: String?): String {
        return when (rawType?.trim()?.uppercase()) {
            TYPE_PRAYER_TIME -> CHANNEL_PRAYER_TIME
            TYPE_PRAYER_REMINDER -> CHANNEL_PRAYER_PRE_REMINDER
            TYPE_SECURITY_ALERT,
            TYPE_CARD_REVOKED,
            TYPE_ACCOUNT_SUSPENDED,
            TYPE_IDENTITY_VERIFIED,
            TYPE_QR_VERIFIED,
            TYPE_SOS_ALERT -> CHANNEL_SECURITY_ALERTS
            else -> CHANNEL_GENERAL
        }
    }

    fun isSecurityType(rawType: String?): Boolean {
        return when (rawType?.trim()?.uppercase()) {
            TYPE_SECURITY_ALERT,
            TYPE_CARD_REVOKED,
            TYPE_ACCOUNT_SUSPENDED,
            TYPE_IDENTITY_VERIFIED,
            TYPE_QR_VERIFIED,
            TYPE_SOS_ALERT -> true
            else -> false
        }
    }

    fun isCriticalType(rawType: String?): Boolean {
        return when (rawType?.trim()?.uppercase()) {
            TYPE_CARD_REVOKED,
            TYPE_ACCOUNT_SUSPENDED,
            TYPE_SOS_ALERT -> true
            else -> false
        }
    }

    fun isPrayerType(rawType: String?): Boolean {
        return when (rawType?.trim()?.uppercase()) {
            TYPE_PRAYER_TIME,
            TYPE_PRAYER_REMINDER -> true
            else -> false
        }
    }

    fun resolveTargetRouteForType(rawType: String?, explicitRoute: String? = null): String {
        val cleanedExplicit = explicitRoute?.trim()?.lowercase().orEmpty()
        if (cleanedExplicit in ALLOWED_DEEP_LINK_ROUTES) {
            return cleanedExplicit
        }
        return when (rawType?.trim()?.uppercase()) {
            TYPE_PRAYER_TIME,
            TYPE_PRAYER_REMINDER -> "qibla"
            TYPE_SECURITY_ALERT,
            TYPE_QR_VERIFIED,
            TYPE_CARD_REVOKED,
            TYPE_ACCOUNT_SUSPENDED -> "verification_history"
            TYPE_IDENTITY_VERIFIED,
            TYPE_MEMBERSHIP_UPDATE -> "profile"
            TYPE_SOS_ALERT -> "profile"
            else -> "profile"
        }
    }

    fun shouldDisplayNotification(
        rawType: String?,
        allowNotifications: Boolean,
        prayerPushEnabled: Boolean,
        securityAlertsPushEnabled: Boolean
    ): Boolean {
        if (!allowNotifications) return false
        if (isCriticalType(rawType)) return true
        return when {
            isPrayerType(rawType) -> prayerPushEnabled
            isSecurityType(rawType) -> securityAlertsPushEnabled
            else -> true
        }
    }

    fun sanitizeTopicSegment(raw: String): String {
        val cleaned = raw.trim().replace(TOPIC_INVALID_CHARS, "_")
        return cleaned.take(64).ifBlank { "default" }
    }

    fun resolvePrayerMethodTopic(methodId: Int): String {
        val safeMethod = methodId.coerceIn(0, 99)
        return "prayer_method_$safeMethod"
    }

    fun resolvePrayerTimezoneOffsetTopic(offsetMinutes: Int): String {
        val clamped = offsetMinutes.coerceIn(-720, 840)
        val sign = if (clamped >= 0) "p" else "m"
        val absMinutes = kotlin.math.abs(clamped)
        return sanitizeTopicSegment("prayer_tz_${sign}${absMinutes}")
    }

    fun maskTokenPreview(token: String?): String {
        val clean = token?.trim().orEmpty()
        if (clean.length < 16) return "Non enregistré"
        return "${clean.take(6)}••••${clean.takeLast(6)}"
    }

    fun isValidFcmToken(token: String?): Boolean {
        val clean = token?.trim().orEmpty()
        return clean.length in 20..MAX_FCM_TOKEN_LENGTH
    }

    /**
     * Rounds coordinates to ~11 km precision (0.1°) to protect exact GPS location
     * while keeping astronomical prayer reminder times accurate to ~1 minute.
     */
    fun roundCityCoordinate(value: Double): Double {
        return (value * 10.0).roundToInt() / 10.0
    }

    fun buildNotificationPrefsPayload(
        allowNotifications: Boolean,
        prayerPushEnabled: Boolean,
        securityAlertsPushEnabled: Boolean,
        prePrayerReminderMinutes: Int,
        prayerCalculationMethod: Int,
        prayerTimezone: String = TimeZone.getDefault().id,
        latitude: Double? = null,
        longitude: Double? = null,
        updatedAt: Long = System.currentTimeMillis()
    ): Map<String, Any> {
        val fcmEnabled = allowNotifications && (prayerPushEnabled || securityAlertsPushEnabled)
        val safeTz = prayerTimezone.trim().ifBlank { "UTC" }.take(64)
        val map = mutableMapOf<String, Any>(
            "fcmEnabled" to fcmEnabled,
            "prayerPushEnabled" to (allowNotifications && prayerPushEnabled),
            "securityAlertsPushEnabled" to (allowNotifications && securityAlertsPushEnabled),
            "prePrayerReminderMinutes" to prePrayerReminderMinutes.coerceIn(0, MAX_PRE_PRAYER_MINUTES),
            "prayerCalculationMethod" to prayerCalculationMethod.coerceIn(0, 99),
            "prayerTimezone" to safeTz,
            "updatedAt" to updatedAt.coerceAtLeast(0L)
        )
        if (latitude != null && longitude != null &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            !(latitude == 0.0 && longitude == 0.0)
        ) {
            map["prayerLat"] = roundCityCoordinate(latitude)
            map["prayerLng"] = roundCityCoordinate(longitude)
        }
        return map
    }

    fun extractTargetRouteFromIntent(intent: Intent?): String? {
        if (intent == null) return null
        val explicit = intent.getStringExtra(EXTRA_TARGET_ROUTE)?.trim()?.lowercase()
        if (!explicit.isNullOrBlank() && explicit in ALLOWED_DEEP_LINK_ROUTES) {
            return explicit
        }
        val type = intent.getStringExtra(EXTRA_NOTIFICATION_TYPE)
        if (!type.isNullOrBlank()) {
            return resolveTargetRouteForType(type, null)
        }
        return null
    }

    fun syncPreferencesToFirestore(
        context: Context,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        if (FirebaseApp.getApps(context).isEmpty()) {
            onComplete?.invoke(false)
            return
        }
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid.isNullOrBlank()) {
            onComplete?.invoke(false)
            return
        }
        val session = ApiClient.getSessionManager()
        val (lat, lng, _) = session.getLastSolarLocation()
        val allowLatLng = session.getShareLocation()
        val payload = buildNotificationPrefsPayload(
            allowNotifications = session.getAllowNotifications(),
            prayerPushEnabled = session.isPrayerPushEnabled(),
            securityAlertsPushEnabled = session.isSecurityAlertsPushEnabled(),
            prePrayerReminderMinutes = session.getPrePrayerReminderMinutes(),
            prayerCalculationMethod = session.getPrayerCalculationMethod(),
            latitude = if (allowLatLng) lat else null,
            longitude = if (allowLatLng) lng else null
        )
        FirebaseHelper.getFirestore(context)
            .collection("users")
            .document(uid)
            .collection("settings")
            .document("notifications")
            .set(payload, SetOptions.merge())
            .addOnSuccessListener { onComplete?.invoke(true) }
            .addOnFailureListener { e ->
                Log.w(TAG, "Unable to sync notification preferences: ${e.javaClass.simpleName}")
                onComplete?.invoke(false)
            }
    }

    /**
     * Synchronizes FCM auto-init, token registration in Firestore, prayer reminder topic,
     * and notification preferences strictly when the user is signed in and opted in.
     */
    fun syncFcmConfiguration(
        context: Context,
        forceRefreshToken: Boolean = false,
        onState: ((FcmSyncState) -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        ensureNotificationChannels(appContext)

        if (FirebaseApp.getApps(appContext).isEmpty()) {
            onState?.invoke(FcmSyncState.Error("Firebase n'est pas configuré sur cet appareil."))
            return
        }
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid.isNullOrBlank()) {
            onState?.invoke(FcmSyncState.Disabled)
            return
        }

        val session = ApiClient.getSessionManager()
        val allowAll = session.getAllowNotifications()
        val prayerPush = session.isPrayerPushEnabled()
        val securityPush = session.isSecurityAlertsPushEnabled()
        val shouldEnableFcm = allowAll && (prayerPush || securityPush)

        val messaging = FirebaseMessaging.getInstance()
        if (!shouldEnableFcm) {
            messaging.isAutoInitEnabled = false
            unsubscribePrayerTopicIfNeeded(session)
            syncPreferencesToFirestore(appContext)
            onState?.invoke(FcmSyncState.Disabled)
            return
        }

        if (!hasNotificationPermission(appContext)) {
            onState?.invoke(FcmSyncState.PermissionRequired)
            return
        }

        val nowMs = System.currentTimeMillis()
        if (!forceRefreshToken) {
            if (session.getFcmRegistrationBackoffUntil() > nowMs) {
                runCatching { messaging.isAutoInitEnabled = false }
                onState?.invoke(
                    FcmSyncState.Error(
                        "Limite d'enregistrements push atteinte sur cet appareil (TOO_MANY_REGISTRATIONS). " +
                            "Les notifications push sont temporairement suspendues ; les rappels locaux restent actifs."
                    )
                )
                return
            }
            val lastSynced = session.getFcmTokenLastSyncedAt()
            val preview = session.getFcmTokenPreview()
            val targetTopic = if (prayerPush) {
                resolvePrayerTimezoneOffsetTopic(TimeZone.getDefault().rawOffset / 60000)
            } else {
                null
            }
            val topicMatches = session.getLastPrayerTopic() == targetTopic
            if (!preview.isNullOrBlank() && lastSynced > 0L && (nowMs - lastSynced) < TOKEN_SYNC_FRESHNESS_MS) {
                if (!topicMatches) {
                    updatePrayerTopicSubscription(messaging, session, prayerPush)
                }
                onState?.invoke(FcmSyncState.Active(preview, lastSynced))
                return
            }
        } else {
            session.saveFcmRegistrationBackoffUntil(0L)
        }

        if (!syncInFlight.compareAndSet(false, true)) {
            return
        }

        onState?.invoke(FcmSyncState.Syncing)
        // Enable FCM only after explicit sign-in + opt-in + runtime permission + backoff check
        messaging.isAutoInitEnabled = true

        val fetchTask = if (forceRefreshToken) {
            messaging.deleteToken().continueWithTask { messaging.token }
        } else {
            messaging.token
        }

        fetchTask
            .addOnSuccessListener { token ->
                if (!isValidFcmToken(token)) {
                    syncInFlight.set(false)
                    onState?.invoke(FcmSyncState.Error("Jeton FCM invalide reçu."))
                    return@addOnSuccessListener
                }
                session.saveFcmRegistrationBackoffUntil(0L)
                val now = System.currentTimeMillis()
                val preview = maskTokenPreview(token)
                val (lat, lng, _) = session.getLastSolarLocation()
                val allowLatLng = session.getShareLocation()
                val prefsPayload = buildNotificationPrefsPayload(
                    allowNotifications = allowAll,
                    prayerPushEnabled = prayerPush,
                    securityAlertsPushEnabled = securityPush,
                    prePrayerReminderMinutes = session.getPrePrayerReminderMinutes(),
                    prayerCalculationMethod = session.getPrayerCalculationMethod(),
                    latitude = if (allowLatLng) lat else null,
                    longitude = if (allowLatLng) lng else null,
                    updatedAt = now
                )

                val db = FirebaseHelper.getFirestore(appContext)
                val batch = db.batch()
                batch.set(
                    db.collection("users").document(uid),
                    mapOf("fcmToken" to token, "updatedAt" to now),
                    SetOptions.merge()
                )
                batch.set(
                    db.collection("users").document(uid).collection("settings").document("notifications"),
                    prefsPayload,
                    SetOptions.merge()
                )
                batch.commit()
                    .addOnSuccessListener {
                        syncInFlight.set(false)
                        session.saveFcmTokenSynced(preview, now)
                        updatePrayerTopicSubscription(messaging, session, prayerPush)
                        onState?.invoke(FcmSyncState.Active(preview, now))
                    }
                    .addOnFailureListener { e ->
                        syncInFlight.set(false)
                        Log.w(TAG, "FCM batch write failed: ${e.javaClass.simpleName}")
                        onState?.invoke(FcmSyncState.Error("Échec d'enregistrement Firestore : ${e.localizedMessage ?: e.javaClass.simpleName}"))
                    }
            }
            .addOnFailureListener { e ->
                syncInFlight.set(false)
                if (isTooManyRegistrationsError(e)) {
                    handleRegistrationLimitReached(messaging, session, onState)
                } else {
                    Log.w(TAG, "FCM token retrieval failed: ${e.javaClass.simpleName}")
                    onState?.invoke(
                        FcmSyncState.Error(
                            "Impossible d'obtenir le jeton Firebase Cloud Messaging (${e.localizedMessage ?: e.javaClass.simpleName})."
                        )
                    )
                }
            }
    }

    private fun updatePrayerTopicSubscription(
        messaging: FirebaseMessaging,
        session: com.example.network.SessionManager,
        prayerPushEnabled: Boolean
    ) {
        val prevTopic = session.getLastPrayerTopic()
        if (!prayerPushEnabled) {
            unsubscribePrayerTopicIfNeeded(session)
            return
        }
        val tzOffsetMinutes = TimeZone.getDefault().rawOffset / 60000
        val targetTopic = resolvePrayerTimezoneOffsetTopic(tzOffsetMinutes)
        if (prevTopic == targetTopic) {
            return
        }
        if (!prevTopic.isNullOrBlank()) {
            messaging.unsubscribeFromTopic(prevTopic)
        }
        messaging.subscribeToTopic(targetTopic)
            .addOnSuccessListener { session.saveLastPrayerTopic(targetTopic) }
            .addOnFailureListener { e ->
                if (isTooManyRegistrationsError(e)) {
                    handleRegistrationLimitReached(messaging, session, null)
                } else {
                    Log.w(TAG, "Prayer topic subscribe failed: ${e.javaClass.simpleName}")
                }
            }
    }

    private fun unsubscribePrayerTopicIfNeeded(session: com.example.network.SessionManager) {
        val prevTopic = session.getLastPrayerTopic()
        if (!prevTopic.isNullOrBlank()) {
            runCatching {
                FirebaseMessaging.getInstance().unsubscribeFromTopic(prevTopic)
            }
            session.saveLastPrayerTopic(null)
        }
    }

    /**
     * Disables auto-init and removes prayer topic subscription when user signs out.
     */
    fun unregisterOnSignOut(context: Context) {
        val session = ApiClient.getSessionManager()
        if (FirebaseApp.getApps(context).isNotEmpty()) {
            runCatching {
                FirebaseMessaging.getInstance().isAutoInitEnabled = false
                unsubscribePrayerTopicIfNeeded(session)
            }
        }
        session.clearFcmState()
    }
}
