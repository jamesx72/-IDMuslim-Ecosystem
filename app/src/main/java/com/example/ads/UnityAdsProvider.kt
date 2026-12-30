package com.example.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.unity3d.ads.IUnityAdsInitializationListener
import com.unity3d.ads.IUnityAdsLoadListener
import com.unity3d.ads.IUnityAdsShowListener
import com.unity3d.ads.UnityAds
import com.unity3d.ads.UnityAdsShowOptions
import com.unity3d.ads.metadata.MetaData
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Official Unity Ads Android SDK rewarded ad provider.
 *
 * Guarantees:
 * - Single guarded initialization using [UnityAds.isInitialized] check.
 * - Propagates GDPR consent via Unity [MetaData].
 * - Grants reward strictly when [UnityAds.UnityAdsShowCompletionState.COMPLETED] is received
 *   (never on SKIPPED).
 * - Cleans state cleanly on failure or close.
 */
class UnityAdsProvider(
    context: Context,
    private val configuration: AdsConfiguration
) : RewardedAdProvider {

    override val providerType: AdProviderType = AdProviderType.UNITY

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initializing = AtomicBoolean(false)
    private val loaded = AtomicBoolean(false)
    private val loading = AtomicBoolean(false)

    override val isInitialized: Boolean
        get() = runCatching { UnityAds.isInitialized }.getOrDefault(false)

    override val isAdLoaded: Boolean
        get() = loaded.get() && isInitialized

    override fun initialize(
        gdprConsentGranted: Boolean,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        if (!configuration.canInitializeUnity) {
            onComplete(false, "unity_not_configured_or_disabled")
            return
        }
        if (isInitialized) {
            updateConsent(gdprConsentGranted)
            onComplete(true, null)
            return
        }
        if (!initializing.compareAndSet(false, true)) {
            onComplete(false, "unity_init_in_progress")
            return
        }

        updateConsent(gdprConsentGranted)

        mainHandler.post {
            runCatching {
                UnityAds.initialize(
                    appContext,
                    configuration.unityGameId,
                    configuration.isUnityTestModeEffective,
                    object : IUnityAdsInitializationListener {
                        override fun onInitializationComplete() {
                            initializing.set(false)
                            onComplete(true, null)
                        }

                        override fun onInitializationFailed(
                            error: UnityAds.UnityAdsInitializationError?,
                            message: String?
                        ) {
                            initializing.set(false)
                            Log.w(TAG, "Unity Ads init failed: $error $message")
                            onComplete(false, "${error?.name ?: "INIT_ERROR"}: ${message.orEmpty()}")
                        }
                    }
                )
            }.onFailure { e ->
                initializing.set(false)
                Log.w(TAG, "Unity Ads init threw exception: ${e.message}")
                onComplete(false, e.message)
            }
        }
    }

    override fun loadRewardedAd(
        onLoaded: () -> Unit,
        onFailed: (errorCode: Int, message: String) -> Unit
    ) {
        val placementId = configuration.unityRewardedPlacementId.trim()
        if (!isInitialized || placementId.isBlank()) {
            onFailed(-1, "unity_not_initialized_or_missing_placement")
            return
        }
        if (loaded.get()) {
            onLoaded()
            return
        }
        if (!loading.compareAndSet(false, true)) {
            return
        }

        mainHandler.post {
            runCatching {
                UnityAds.load(
                    placementId,
                    object : IUnityAdsLoadListener {
                        override fun onUnityAdsAdLoaded(id: String?) {
                            loading.set(false)
                            loaded.set(true)
                            onLoaded()
                        }

                        override fun onUnityAdsFailedToLoad(
                            id: String?,
                            error: UnityAds.UnityAdsLoadError?,
                            message: String?
                        ) {
                            loading.set(false)
                            loaded.set(false)
                            onFailed(error?.ordinal ?: -2, message ?: "unity_load_failed")
                        }
                    }
                )
            }.onFailure { e ->
                loading.set(false)
                loaded.set(false)
                onFailed(-3, e.message ?: "unity_load_exception")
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
        val placementId = configuration.unityRewardedPlacementId.trim()
        if (!loaded.compareAndSet(true, false)) {
            onFailedToShow(-4, "unity_ad_not_loaded")
            return
        }

        val rewardDelivered = AtomicBoolean(false)

        mainHandler.post {
            if (activity.isFinishing || activity.isDestroyed) {
                onFailedToShow(-5, "activity_unavailable")
                return@post
            }

            runCatching {
                val options = UnityAdsShowOptions().apply {
                    setObjectId(transactionId)
                }
                UnityAds.show(
                    activity,
                    placementId,
                    options,
                    object : IUnityAdsShowListener {
                        override fun onUnityAdsShowFailure(
                            id: String?,
                            error: UnityAds.UnityAdsShowError?,
                            message: String?
                        ) {
                            onFailedToShow(error?.ordinal ?: -6, message ?: "unity_show_failed")
                        }

                        override fun onUnityAdsShowStart(id: String?) {
                            onShown()
                        }

                        override fun onUnityAdsShowClick(id: String?) = Unit

                        override fun onUnityAdsShowComplete(
                            id: String?,
                            state: UnityAds.UnityAdsShowCompletionState?
                        ) {
                            val earned = state == UnityAds.UnityAdsShowCompletionState.COMPLETED
                            if (earned && rewardDelivered.compareAndSet(false, true)) {
                                onRewardEarned("community_perk", 1)
                            }
                            onDismissed(earned)
                        }
                    }
                )
            }.onFailure { e ->
                onFailedToShow(-7, e.message ?: "unity_show_exception")
            }
        }
    }

    override fun updateConsent(gdprConsentGranted: Boolean) {
        runCatching {
            val gdprMetaData = MetaData(appContext)
            gdprMetaData["gdpr.consent"] = gdprConsentGranted
            gdprMetaData.commit()
        }.onFailure { e ->
            Log.w(TAG, "Unable to propagate GDPR metadata to Unity Ads: ${e.message}")
        }
    }

    override fun release() {
        loaded.set(false)
        loading.set(false)
    }

    companion object {
        private const val TAG = "UnityAdsProvider"
    }
}
