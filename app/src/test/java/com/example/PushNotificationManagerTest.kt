package com.example

import com.example.notifications.PushNotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushNotificationManagerTest {

    @Test
    fun resolveChannelForType_routesToDedicatedChannels() {
        assertEquals(
            PushNotificationManager.CHANNEL_PRAYER_TIME,
            PushNotificationManager.resolveChannelForType("PRAYER_TIME")
        )
        assertEquals(
            PushNotificationManager.CHANNEL_PRAYER_PRE_REMINDER,
            PushNotificationManager.resolveChannelForType("prayer_reminder")
        )
        assertEquals(
            PushNotificationManager.CHANNEL_SECURITY_ALERTS,
            PushNotificationManager.resolveChannelForType("CARD_REVOKED")
        )
        assertEquals(
            PushNotificationManager.CHANNEL_SECURITY_ALERTS,
            PushNotificationManager.resolveChannelForType("QR_VERIFIED")
        )
        assertEquals(
            PushNotificationManager.CHANNEL_SECURITY_ALERTS,
            PushNotificationManager.resolveChannelForType("SOS_ALERT")
        )
        assertEquals(
            PushNotificationManager.CHANNEL_GENERAL,
            PushNotificationManager.resolveChannelForType("MEMBERSHIP_UPDATE")
        )
    }

    @Test
    fun resolveTargetRouteForType_respectsAllowlistAndDefaults() {
        assertEquals("qibla", PushNotificationManager.resolveTargetRouteForType("PRAYER_TIME"))
        assertEquals("verification_history", PushNotificationManager.resolveTargetRouteForType("QR_VERIFIED"))
        assertEquals("verification_history", PushNotificationManager.resolveTargetRouteForType("CARD_REVOKED"))
        assertEquals("profile", PushNotificationManager.resolveTargetRouteForType("IDENTITY_VERIFIED"))
        // Safe explicit override
        assertEquals("digital_id_qr", PushNotificationManager.resolveTargetRouteForType("SECURITY_ALERT", "digital_id_qr"))
        // Disallowed route falls back to safe default
        assertEquals("verification_history", PushNotificationManager.resolveTargetRouteForType("SECURITY_ALERT", "admin"))
        assertEquals("profile", PushNotificationManager.resolveTargetRouteForType("GENERAL", "../secret"))
    }

    @Test
    fun shouldDisplayNotification_respectsPreferencesAndKeepsCriticalAlerts() {
        // Master toggle off suppresses everything
        assertFalse(PushNotificationManager.shouldDisplayNotification("CARD_REVOKED", false, true, true))
        assertFalse(PushNotificationManager.shouldDisplayNotification("PRAYER_TIME", false, true, true))

        // Prayer opt-out suppresses prayer notifications
        assertFalse(PushNotificationManager.shouldDisplayNotification("PRAYER_REMINDER", true, false, true))
        assertTrue(PushNotificationManager.shouldDisplayNotification("PRAYER_REMINDER", true, true, false))

        // Security opt-out suppresses non-critical security alerts, keeps critical revocation/suspension/SOS
        assertFalse(PushNotificationManager.shouldDisplayNotification("QR_VERIFIED", true, true, false))
        assertFalse(PushNotificationManager.shouldDisplayNotification("IDENTITY_VERIFIED", true, true, false))
        assertTrue(PushNotificationManager.shouldDisplayNotification("CARD_REVOKED", true, false, false))
        assertTrue(PushNotificationManager.shouldDisplayNotification("ACCOUNT_SUSPENDED", true, false, false))
        assertTrue(PushNotificationManager.shouldDisplayNotification("SOS_ALERT", true, false, false))
    }

    @Test
    fun sanitizeAndTopicHelpers_produceValidFcmTopics() {
        assertEquals("Europe_Paris", PushNotificationManager.sanitizeTopicSegment("Europe/Paris"))
        assertEquals("prayer_tz_p60", PushNotificationManager.resolvePrayerTimezoneOffsetTopic(60))
        assertEquals("prayer_tz_m300", PushNotificationManager.resolvePrayerTimezoneOffsetTopic(-300))
        assertEquals("prayer_method_12", PushNotificationManager.resolvePrayerMethodTopic(12))
    }

    @Test
    fun buildNotificationPrefsPayload_enforcesBoundsAndCityLevelRounding() {
        val payload = PushNotificationManager.buildNotificationPrefsPayload(
            allowNotifications = true,
            prayerPushEnabled = true,
            securityAlertsPushEnabled = false,
            prePrayerReminderMinutes = 250,
            prayerCalculationMethod = 12,
            prayerTimezone = "Europe/Paris",
            latitude = 48.856614,
            longitude = 2.352222,
            updatedAt = 123456L
        )
        assertEquals(true, payload["fcmEnabled"])
        assertEquals(true, payload["prayerPushEnabled"])
        assertEquals(false, payload["securityAlertsPushEnabled"])
        assertEquals(120, payload["prePrayerReminderMinutes"])
        assertEquals(12, payload["prayerCalculationMethod"])
        assertEquals("Europe/Paris", payload["prayerTimezone"])
        // Rounded to 0.1 degree (~11 km privacy)
        assertEquals(48.9, payload["prayerLat"])
        assertEquals(2.4, payload["prayerLng"])
        assertEquals(123456L, payload["updatedAt"])
    }

    @Test
    fun maskTokenPreview_neverExposesFullToken() {
        val fakeToken = "abc123XYZ789_very_secret_fcm_token_end999"
        val preview = PushNotificationManager.maskTokenPreview(fakeToken)
        assertEquals("abc123••••end999", preview)
        assertFalse(preview.contains("very_secret"))
        assertEquals("Non enregistré", PushNotificationManager.maskTokenPreview("short"))
    }
}
