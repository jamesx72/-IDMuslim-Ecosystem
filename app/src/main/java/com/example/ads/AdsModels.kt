package com.example.ads

/**
 * Supported rewarded advertising networks.
 */
enum class AdProviderType(val wireName: String) {
    ADMOB("ADMOB"),
    UNITY("UNITY"),
    NONE("NONE");

    companion object {
        fun fromWireName(raw: String?): AdProviderType = when (raw?.trim()?.uppercase()) {
            "ADMOB" -> ADMOB
            "UNITY", "UNITY_ADS" -> UNITY
            else -> ADMOB
        }
    }
}

/**
 * Lifecycle state of a rewarded ad flow.
 */
enum class RewardedAdState {
    IDLE,
    LOADING,
    LOADED,
    SHOWING,
    REWARDED,
    FAILED,
    CLOSED
}

/**
 * Explicit state of subscription verification so ads never flash while
 * authoritative Firestore membership data is loading or unavailable.
 */
enum class SubscriptionVerificationState {
    /** Waiting for first authoritative server snapshot or refresh. */
    VERIFYING,
    /** Authoritative subscription status has been verified from Firestore. */
    VERIFIED,
    /** User is not authenticated (guest rules apply). */
    GUEST,
    /** Verification failed (fail closed: do not show ads to avoid impacting subscribers). */
    ERROR
}

/**
 * Normalized snapshot derived strictly from server-verified membership data.
 * Never populate tier/expiry with optimistic local defaults.
 */
data class SubscriptionSnapshot(
    val verificationState: SubscriptionVerificationState = SubscriptionVerificationState.VERIFYING,
    val tier: String = "STANDARD",
    val status: String = "UNKNOWN",
    val expiryTimestampMs: Long = 0L,
    val autoRenew: Boolean = false,
    val isAuthenticated: Boolean = false,
    val isAccountSuspended: Boolean = false,
    val serverSyncedAtMs: Long = 0L
)

/**
 * Decision returned by [AdsEligibilityManager].
 */
data class AdEligibilityResult(
    val canShowAds: Boolean,
    val reason: String,
    val isEmeraldActive: Boolean,
    val isWaqfActive: Boolean,
    val isPremiumUser: Boolean
)

/**
 * Runtime ad configuration fetched from Firebase Remote Config with safe fail-closed defaults.
 */
data class RemoteAdsSettings(
    val adsGlobalEnabled: Boolean = false,
    val admobEnabled: Boolean = false,
    val unityAdsEnabled: Boolean = false,
    val adsEnabledForGuests: Boolean = false,
    val primaryProvider: AdProviderType = AdProviderType.ADMOB,
    val loadTimeoutMs: Long = 12_000L,
    val maxRewardsPerDay: Int = 5,
    val cooldownSeconds: Long = 60L,
    val privacyNoticeVersion: Int = 1
)

/**
 * Result of attempting to show a rewarded ad.
 * Note: rewards are strictly non-monetary in-app perks confirmed by the SDK callback.
 */
sealed class AdShowResult {
    data class Rewarded(
        val transactionId: String,
        val provider: AdProviderType,
        val rewardType: String,
        val rewardAmount: Int,
        val placementTag: String
    ) : AdShowResult()

    data class ClosedWithoutReward(
        val provider: AdProviderType,
        val placementTag: String
    ) : AdShowResult()

    data class Skipped(
        val reason: String
    ) : AdShowResult()

    data class Failed(
        val provider: AdProviderType,
        val errorCode: Int,
        val message: String
    ) : AdShowResult()
}

/**
 * Non-PII diagnostic/audit event logged for ad operations.
 */
data class AdsTelemetryEvent(
    val eventId: String,
    val eventType: String,
    val provider: String,
    val placementTag: String,
    val transactionId: String? = null,
    val rewardType: String? = null,
    val rewardAmount: Int = 0,
    val errorCode: Int? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Common interface for rewarded ad network providers.
 */
interface RewardedAdProvider {
    val providerType: AdProviderType
    val isInitialized: Boolean
    val isAdLoaded: Boolean

    fun initialize(
        gdprConsentGranted: Boolean,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    )

    fun loadRewardedAd(
        onLoaded: () -> Unit,
        onFailed: (errorCode: Int, message: String) -> Unit
    )

    fun showRewardedAd(
        activity: android.app.Activity,
        transactionId: String,
        placementTag: String,
        onShown: () -> Unit,
        onRewardEarned: (rewardType: String, amount: Int) -> Unit,
        onDismissed: (rewardWasEarned: Boolean) -> Unit,
        onFailedToShow: (errorCode: Int, message: String) -> Unit
    )

    fun updateConsent(gdprConsentGranted: Boolean)

    fun release()
}
