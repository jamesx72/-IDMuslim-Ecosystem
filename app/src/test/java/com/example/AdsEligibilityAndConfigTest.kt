package com.example

import com.example.ads.AdProviderType
import com.example.ads.AdsConfiguration
import com.example.ads.AdsEligibilityManager
import com.example.ads.RemoteAdsSettings
import com.example.ads.SubscriptionSnapshot
import com.example.ads.SubscriptionVerificationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdsEligibilityAndConfigTest {

    private val now = 1_700_000_000_000L
    private val future = now + 86_400_000L * 30
    private val past = now - 86_400_000L

    private val enabledRemote = RemoteAdsSettings(
        adsGlobalEnabled = true,
        admobEnabled = true,
        unityAdsEnabled = true,
        adsEnabledForGuests = true,
        primaryProvider = AdProviderType.ADMOB
    )

    @Test
    fun activeEmeraldSubscriberIsCompletelyAdFree() {
        val snapshot = SubscriptionSnapshot(
            verificationState = SubscriptionVerificationState.VERIFIED,
            tier = "EMERALD",
            status = "ACTIVE",
            expiryTimestampMs = future,
            isAuthenticated = true
        )
        val result = AdsEligibilityManager.evaluate(snapshot, enabledRemote, true, true, true, now)
        assertTrue(result.isEmeraldActive)
        assertFalse(result.isWaqfActive)
        assertTrue(result.isPremiumUser)
        assertFalse(result.canShowAds)
        assertEquals("emerald_subscriber_exempt", result.reason)
    }

    @Test
    fun activeWaqfPatronAndAliasAreCompletelyAdFree() {
        listOf("WAQF_PATRON", "WAQF", "waqf").forEach { rawTier ->
            val snapshot = SubscriptionSnapshot(
                verificationState = SubscriptionVerificationState.VERIFIED,
                tier = rawTier,
                status = "ACTIVE",
                expiryTimestampMs = future,
                isAuthenticated = true
            )
            val result = AdsEligibilityManager.evaluate(snapshot, enabledRemote, true, true, true, now)
            assertTrue("Expected Waqf active for tier=$rawTier", result.isWaqfActive)
            assertTrue(result.isPremiumUser)
            assertFalse(result.canShowAds)
            assertEquals("waqf_subscriber_exempt", result.reason)
        }
    }

    @Test
    fun frenchEmeraldAliasNormalizesProperly() {
        assertEquals("EMERALD", AdsEligibilityManager.normalizeTier("Émeraude"))
        assertEquals("WAQF_PATRON", AdsEligibilityManager.normalizeTier("WAQF"))
        assertEquals("STANDARD", AdsEligibilityManager.normalizeTier("unknown"))
    }

    @Test
    fun canceledButUnexpiredSubscriptionRemainsAdFree() {
        val snapshot = SubscriptionSnapshot(
            verificationState = SubscriptionVerificationState.VERIFIED,
            tier = "EMERALD",
            status = "CANCELED",
            expiryTimestampMs = future,
            isAuthenticated = true
        )
        val result = AdsEligibilityManager.evaluate(snapshot, enabledRemote, true, true, true, now)
        assertTrue(result.isEmeraldActive)
        assertFalse(result.canShowAds)
    }

    @Test
    fun expiredSubscriptionFallsBackToStandardRules() {
        val snapshot = SubscriptionSnapshot(
            verificationState = SubscriptionVerificationState.VERIFIED,
            tier = "EMERALD",
            status = "EXPIRED",
            expiryTimestampMs = past,
            isAuthenticated = true
        )
        val result = AdsEligibilityManager.evaluate(snapshot, enabledRemote, true, true, true, now)
        assertFalse(result.isPremiumUser)
        assertTrue(result.canShowAds)
    }

    @Test
    fun pendingSubscriptionIsNotTreatedAsSubscriber() {
        val snapshot = SubscriptionSnapshot(
            verificationState = SubscriptionVerificationState.VERIFIED,
            tier = "EMERALD",
            status = "PENDING",
            expiryTimestampMs = future,
            isAuthenticated = true
        )
        val result = AdsEligibilityManager.evaluate(snapshot, enabledRemote, true, true, true, now)
        assertFalse(result.isPremiumUser)
        assertTrue(result.canShowAds)
    }

    @Test
    fun verifyingAndErrorStatesNeverShowAds() {
        val verifying = SubscriptionSnapshot(
            verificationState = SubscriptionVerificationState.VERIFYING,
            isAuthenticated = true
        )
        val error = SubscriptionSnapshot(
            verificationState = SubscriptionVerificationState.ERROR,
            isAuthenticated = true
        )
        assertFalse(AdsEligibilityManager.evaluate(verifying, enabledRemote, true, true, true, now).canShowAds)
        assertFalse(AdsEligibilityManager.evaluate(error, enabledRemote, true, true, true, now).canShowAds)
    }

    @Test
    fun standardUserRespectsConsentOfflineAndKillSwitch() {
        val standard = SubscriptionSnapshot(
            verificationState = SubscriptionVerificationState.VERIFIED,
            tier = "STANDARD",
            status = "STANDARD",
            isAuthenticated = true
        )
        assertFalse(AdsEligibilityManager.evaluate(standard, enabledRemote.copy(adsGlobalEnabled = false), true, true, true, now).canShowAds)
        assertFalse(AdsEligibilityManager.evaluate(standard, enabledRemote, false, true, true, now).canShowAds)
        assertFalse(AdsEligibilityManager.evaluate(standard, enabledRemote, true, false, true, now).canShowAds)
        assertFalse(AdsEligibilityManager.evaluate(standard, enabledRemote, true, true, false, now).canShowAds)
        assertTrue(AdsEligibilityManager.evaluate(standard, enabledRemote, true, true, true, now).canShowAds)
    }

    @Test
    fun guestUserRespectsGuestFlag() {
        val guest = SubscriptionSnapshot(
            verificationState = SubscriptionVerificationState.GUEST,
            isAuthenticated = false
        )
        assertTrue(AdsEligibilityManager.evaluate(guest, enabledRemote, true, true, true, now).canShowAds)
        assertFalse(
            AdsEligibilityManager.evaluate(
                guest,
                enabledRemote.copy(adsEnabledForGuests = false),
                true,
                true,
                true,
                now
            ).canShowAds
        )
    }

    @Test
    fun adsConfigurationNeverUsesTestIdsInRelease() {
        val releaseCfg = AdsConfiguration(
            admobAppId = "ca-app-pub-3940256099942544~3347511713",
            admobRewardedAdUnitId = "",
            admobTestModeRequested = true,
            admobEnabledByBuild = true,
            unityGameId = "1234567",
            unityRewardedPlacementId = "Rewarded_Android",
            unityTestModeRequested = true,
            unityEnabledByBuild = true,
            isDebugBuild = false
        )
        assertFalse(releaseCfg.isAdMobTestModeEffective)
        assertFalse(releaseCfg.isUnityTestModeEffective)
        assertEquals("", releaseCfg.effectiveAdMobRewardedUnitId)
        assertFalse(releaseCfg.canInitializeAdMob)
    }

    @Test
    fun adsConfigurationAllowsMissingIdsWithoutCrashing() {
        val emptyCfg = AdsConfiguration(
            admobAppId = "",
            admobRewardedAdUnitId = "",
            admobTestModeRequested = false,
            admobEnabledByBuild = false,
            unityGameId = "",
            unityRewardedPlacementId = "",
            unityTestModeRequested = false,
            unityEnabledByBuild = false,
            isDebugBuild = true
        )
        assertFalse(emptyCfg.canInitializeAdMob)
        assertFalse(emptyCfg.canInitializeUnity)
        assertEquals(4, emptyCfg.getMissingConfigKeys().size)
    }
}
