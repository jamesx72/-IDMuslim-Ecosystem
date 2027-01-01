package com.example.ads

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Centralized advertising manager for IDMuslim.
 *
 * Key guarantees:
 * - Active Emerald and Waqf subscribers (including canceled-but-unexpired) never trigger ad SDK
 *   initialization and immediately release any cached ad instances.
 * - Fails safely when offline, unconfigured, or while subscription verification is in progress.
 * - Uses [WeakReference] for Activity references to prevent memory leaks.
 */
object AdsManager {

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var configuration: AdsConfiguration? = null

    @Volatile
    private var remoteConfig: AdsRemoteConfig? = null

    @Volatile
    private var consentManager: AdsConsentManager? = null

    @Volatile
    private var eventLogger: AdsEventLogger? = null

    @Volatile
    private var controller: RewardedAdController? = null

    @Volatile
    private var providers: Map<AdProviderType, RewardedAdProvider> = emptyMap()

    private val setupDone = AtomicBoolean(false)
    private var activityRef: WeakReference<Activity>? = null

    private val _subscriptionSnapshot = MutableStateFlow(SubscriptionSnapshot())
    val subscriptionSnapshot: StateFlow<SubscriptionSnapshot> = _subscriptionSnapshot.asStateFlow()

    private val _eligibility = MutableStateFlow(
        AdEligibilityResult(
            canShowAds = false,
            reason = "not_initialized",
            isEmeraldActive = false,
            isWaqfActive = false,
            isPremiumUser = false
        )
    )
    val eligibility: StateFlow<AdEligibilityResult> = _eligibility.asStateFlow()

    private val defaultRewardedState = MutableStateFlow(RewardedAdState.IDLE)
    private val defaultPrivacyOptionsRequired = MutableStateFlow(false)
    private val defaultCanRequestAds = MutableStateFlow(false)

    val rewardedState: StateFlow<RewardedAdState>
        get() = controller?.state ?: defaultRewardedState

    val isPrivacyOptionsRequired: StateFlow<Boolean>
        get() = consentManager?.isPrivacyOptionsRequired ?: defaultPrivacyOptionsRequired

    val canRequestAds: StateFlow<Boolean>
        get() = consentManager?.canRequestAds ?: defaultCanRequestAds

    fun setup(context: Context) {
        if (!setupDone.compareAndSet(false, true)) return
        val app = context.applicationContext
        appContext = app

        val cfg = AdsConfiguration.fromBuildConfig()
        configuration = cfg

        val rc = AdsRemoteConfig(app, cfg.isDebugBuild)
        remoteConfig = rc

        val cm = AdsConsentManager(app)
        consentManager = cm

        val logger = AdsEventLogger(app)
        eventLogger = logger

        val admobProvider = AdMobAdsProvider(app, cfg)
        val unityProvider = UnityAdsProvider(app, cfg)
        val providerMap = mapOf(
            AdProviderType.ADMOB to admobProvider,
            AdProviderType.UNITY to unityProvider
        )
        providers = providerMap
        controller = RewardedAdController(app, providerMap, logger)

        rc.fetchAndActivate {
            recomputeEligibility()
            maybeInitializeProvidersAndPreload()
        }
        recomputeEligibility()
    }

    fun onActivityResumed(activity: Activity) {
        activityRef = WeakReference(activity)
        consentManager?.refreshCachedState()
        recomputeEligibility()
    }

    fun onActivityDestroyed(activity: Activity) {
        if (activityRef?.get() === activity) {
            activityRef = null
        }
    }

    /**
     * Updates the authoritative subscription snapshot from Firestore listeners in [EventViewModel].
     * Immediately purges any loaded ads if the user becomes an active Emerald or Waqf subscriber.
     */
    fun updateSubscriptionSnapshot(snapshot: SubscriptionSnapshot) {
        _subscriptionSnapshot.value = snapshot
        val result = recomputeEligibility()
        if (result.isPremiumUser) {
            controller?.releaseAll()
        } else if (result.canShowAds) {
            maybeInitializeProvidersAndPreload()
        }
    }

    fun isEmeraldActive(): Boolean =
        AdsEligibilityManager.isEmeraldActive(_subscriptionSnapshot.value)

    fun isWaqfActive(): Boolean =
        AdsEligibilityManager.isWaqfActive(_subscriptionSnapshot.value)

    fun isPremiumUser(): Boolean =
        AdsEligibilityManager.isPremiumUser(_subscriptionSnapshot.value)

    fun canShowAds(): Boolean = recomputeEligibility().canShowAds

    fun gatherConsentIfEligible(activity: Activity, onComplete: ((Boolean) -> Unit)? = null) {
        val snapshot = _subscriptionSnapshot.value
        if (isPremiumUser() || snapshot.verificationState != SubscriptionVerificationState.VERIFIED &&
            snapshot.verificationState != SubscriptionVerificationState.GUEST
        ) {
            onComplete?.invoke(false)
            return
        }
        val rcSettings = remoteConfig?.settings?.value ?: RemoteAdsSettings()
        if (!rcSettings.adsGlobalEnabled) {
            onComplete?.invoke(false)
            return
        }
        val cm = consentManager ?: run {
            onComplete?.invoke(false)
            return
        }
        cm.gatherConsent(activity) { granted ->
            providers.values.forEach { it.updateConsent(granted) }
            recomputeEligibility()
            if (granted) {
                maybeInitializeProvidersAndPreload()
            }
            onComplete?.invoke(granted)
        }
    }

    fun showPrivacyOptions(activity: Activity, onComplete: (String?) -> Unit) {
        val cm = consentManager
        if (cm == null) {
            onComplete("consent_manager_unavailable")
            return
        }
        cm.showPrivacyOptionsForm(activity) { err ->
            val granted = cm.canRequestAds.value
            providers.values.forEach { it.updateConsent(granted) }
            val result = recomputeEligibility()
            if (!result.canShowAds) {
                controller?.releaseAll()
            } else {
                maybeInitializeProvidersAndPreload()
            }
            onComplete(err)
        }
    }

    fun showRewardedAd(
        activity: Activity,
        placementTag: String,
        onResult: (AdShowResult) -> Unit
    ) {
        val eligibilityResult = recomputeEligibility()
        if (!eligibilityResult.canShowAds) {
            eventLogger?.logEvent(
                eventType = AdsEventLogger.EVENT_ELIGIBILITY_SKIPPED,
                provider = AdProviderType.NONE,
                placementTag = placementTag
            )
            onResult(AdShowResult.Skipped(eligibilityResult.reason))
            return
        }
        val settings = remoteConfig?.settings?.value ?: RemoteAdsSettings()
        val ctrl = controller ?: run {
            onResult(AdShowResult.Skipped("ads_controller_unavailable"))
            return
        }
        ctrl.show(activity, placementTag, settings, onResult)
    }

    fun getConfigurationStatus(): AdsConfiguration? = configuration

    fun release() {
        controller?.releaseAll()
    }

    private fun recomputeEligibility(): AdEligibilityResult {
        val cfg = configuration
        val settings = remoteConfig?.settings?.value ?: RemoteAdsSettings()
        val hasAnyConfigured = cfg != null && (cfg.canInitializeAdMob || cfg.canInitializeUnity)
        val consentOk = consentManager?.canRequestAds?.value == true
        val online = isNetworkAvailable()

        val result = AdsEligibilityManager.evaluate(
            snapshot = _subscriptionSnapshot.value,
            remoteSettings = settings,
            consentCanRequestAds = consentOk,
            isOnline = online,
            hasAnyConfiguredProvider = hasAnyConfigured
        )
        _eligibility.value = result
        return result
    }

    private fun maybeInitializeProvidersAndPreload() {
        val result = recomputeEligibility()
        if (!result.canShowAds) return

        val cfg = configuration ?: return
        val settings = remoteConfig?.settings?.value ?: RemoteAdsSettings()
        val consentGranted = consentManager?.canRequestAds?.value == true
        val logger = eventLogger
        val ctrl = controller

        providers.forEach { (type, provider) ->
            val allowedByBuildAndRemote = when (type) {
                AdProviderType.ADMOB -> cfg.canInitializeAdMob && settings.admobEnabled
                AdProviderType.UNITY -> cfg.canInitializeUnity && settings.unityAdsEnabled
                AdProviderType.NONE -> false
            }
            if (!allowedByBuildAndRemote) return@forEach

            if (!provider.isInitialized) {
                provider.initialize(consentGranted) { success, _ ->
                    logger?.logEvent(
                        eventType = if (success) AdsEventLogger.EVENT_INIT_OK else AdsEventLogger.EVENT_INIT_FAILED,
                        provider = type,
                        placementTag = "init"
                    )
                    if (success && canShowAds()) {
                        ctrl?.preload(settings)
                    }
                }
            } else {
                ctrl?.preload(settings)
            }
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val ctx = appContext ?: return false
        return runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }
}
