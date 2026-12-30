package com.example.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Official Google Mobile Ads (AdMob) rewarded ad provider.
 *
 * Guarantees:
 * - Single guarded initialization only when [AdsConfiguration.canInitializeAdMob] is true.
 * - Reward granted strictly inside [RewardedAd.show] earn callback (never on dismiss).
 * - Automatic duplicate-reward guard per shown ad instance.
 * - Safe automatic reload after close.
 */
class AdMobAdsProvider(
    context: Context,
    private val configuration: AdsConfiguration
) : RewardedAdProvider {

    override val providerType: AdProviderType = AdProviderType.ADMOB

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initializing = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)
    private val loading = AtomicBoolean(false)

    @Volatile
    private var rewardedAd: RewardedAd? = null

    override val isInitialized: Boolean
        get() = initialized.get()

    override val isAdLoaded: Boolean
        get() = rewardedAd != null

    override fun initialize(
        gdprConsentGranted: Boolean,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        if (!configuration.canInitializeAdMob) {
            onComplete(false, "admob_not_configured_or_disabled")
            return
        }
        if (initialized.get()) {
            onComplete(true, null)
            return
        }
        if (!initializing.compareAndSet(false, true)) {
            onComplete(false, "admob_init_in_progress")
            return
        }

        mainHandler.post {
            runCatching {
                val requestConfig = RequestConfiguration.Builder()
                    .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_PG)
                    .setTagForChildDirectedTreatment(RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_FALSE)
                    .setTagForUnderAgeOfConsent(RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_FALSE)
                    .build()
                MobileAds.setRequestConfiguration(requestConfig)

                MobileAds.initialize(appContext) {
                    initialized.set(true)
                    initializing.set(false)
                    onComplete(true, null)
                }
            }.onFailure { e ->
                initializing.set(false)
                Log.w(TAG, "AdMob initialization failed: ${e.message}")
                onComplete(false, e.message)
            }
        }
    }

    override fun loadRewardedAd(
        onLoaded: () -> Unit,
        onFailed: (errorCode: Int, message: String) -> Unit
    ) {
        if (!initialized.get() || !configuration.canInitializeAdMob) {
            onFailed(-1, "admob_not_initialized")
            return
        }
        if (rewardedAd != null) {
            onLoaded()
            return
        }
        if (!loading.compareAndSet(false, true)) {
            return
        }

        val unitId = configuration.effectiveAdMobRewardedUnitId
        if (unitId.isBlank()) {
            loading.set(false)
            onFailed(-2, "admob_unit_id_missing")
            return
        }

        mainHandler.post {
            runCatching {
                val adRequest = AdRequest.Builder().build()
                RewardedAd.load(
                    appContext,
                    unitId,
                    adRequest,
                    object : RewardedAdLoadCallback() {
                        override fun onAdLoaded(ad: RewardedAd) {
                            rewardedAd = ad
                            loading.set(false)
                            onLoaded()
                        }

                        override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                            rewardedAd = null
                            loading.set(false)
                            onFailed(loadAdError.code, loadAdError.message)
                        }
                    }
                )
            }.onFailure { e ->
                rewardedAd = null
                loading.set(false)
                Log.w(TAG, "AdMob load threw exception: ${e.message}")
                onFailed(-3, e.message ?: "admob_load_exception")
            }
        }
    }

    override fun showRewardedAd(
        activity: Activity,
        transactionId: String,
        placementTag: String,
        onShown: () -> Unit,
        onRewardEarned: (rewardType: String, amount: Int) -> Unit,
        onDismissed: (rewardWasEarned: Boolean) -> Unit,
        onFailedToShow: (errorCode: Int, message: String) -> Unit
    ) {
        val ad = rewardedAd
        if (ad == null) {
            onFailedToShow(-4, "admob_ad_not_loaded")
            return
        }

        // Prevent re-using the same ad object.
        rewardedAd = null
        val rewardDelivered = AtomicBoolean(false)

        mainHandler.post {
            if (activity.isFinishing || activity.isDestroyed) {
                onFailedToShow(-5, "activity_unavailable")
                return@post
            }

            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdShowedFullScreenContent() {
                    onShown()
                }

                override fun onAdDismissedFullScreenContent() {
                    ad.fullScreenContentCallback = null
                    onDismissed(rewardDelivered.get())
                }

                override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                    ad.fullScreenContentCallback = null
                    onFailedToShow(adError.code, adError.message)
                }
            }

            runCatching {
                ad.show(activity) { rewardItem ->
                    if (rewardDelivered.compareAndSet(false, true)) {
                        val safeType = rewardItem.type.ifBlank { "community_perk" }
                        val safeAmount = rewardItem.amount.coerceAtLeast(1)
                        onRewardEarned(safeType, safeAmount)
                    }
                }
            }.onFailure { e ->
                ad.fullScreenContentCallback = null
                onFailedToShow(-6, e.message ?: "admob_show_exception")
            }
        }
    }

    override fun updateConsent(gdprConsentGranted: Boolean) {
        // AdMob reads UMP IAB TCF strings directly from SharedPreferences.
    }

    override fun release() {
        mainHandler.post {
            rewardedAd?.fullScreenContentCallback = null
            rewardedAd = null
        }
        loading.set(false)
    }

    companion object {
        private const val TAG = "AdMobAdsProvider"
    }
}
