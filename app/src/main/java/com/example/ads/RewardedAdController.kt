package com.example.ads

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates rewarded ad loading, fallback waterfall (AdMob <-> Unity Ads),
 * timeout handling, daily reward caps, cooldowns, and single-reward transaction guarantees.
 */
class RewardedAdController(
    context: Context,
    private val providers: Map<AdProviderType, RewardedAdProvider>,
    private val eventLogger: AdsEventLogger
) {
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(RewardedAdState.IDLE)
    val state: StateFlow<RewardedAdState> = _state.asStateFlow()

    private val _activeProvider = MutableStateFlow(AdProviderType.NONE)
    val activeProvider: StateFlow<AdProviderType> = _activeProvider.asStateFlow()

    private val isShowingFlag = AtomicBoolean(false)
    private var timeoutJob: Job? = null

    fun isAnyAdLoaded(settings: RemoteAdsSettings): Boolean =
        orderedProviders(settings).any { it.isAdLoaded }

    fun preload(
        settings: RemoteAdsSettings,
        onComplete: ((loaded: Boolean) -> Unit)? = null
    ) {
        val candidates = orderedProviders(settings)
        if (candidates.isEmpty()) {
            _state.value = RewardedAdState.FAILED
            onComplete?.invoke(false)
            return
        }

        val alreadyLoaded = candidates.firstOrNull { it.isAdLoaded }
        if (alreadyLoaded != null) {
            _activeProvider.value = alreadyLoaded.providerType
            _state.value = RewardedAdState.LOADED
            onComplete?.invoke(true)
            return
        }

        if (_state.value == RewardedAdState.LOADING || isShowingFlag.get()) {
            onComplete?.invoke(false)
            return
        }

        _state.value = RewardedAdState.LOADING
        loadWithFallback(candidates, index = 0, timeoutMs = settings.loadTimeoutMs, onComplete = onComplete)
    }

    private fun loadWithFallback(
        candidates: List<RewardedAdProvider>,
        index: Int,
        timeoutMs: Long,
        onComplete: ((Boolean) -> Unit)?
    ) {
        if (index >= candidates.size) {
            cancelTimeout()
            _activeProvider.value = AdProviderType.NONE
            _state.value = RewardedAdState.FAILED
            onComplete?.invoke(false)
            return
        }

        val provider = candidates[index]
        val settled = AtomicBoolean(false)

        cancelTimeout()
        timeoutJob = scope.launch {
            delay(timeoutMs.coerceIn(3_000L, 30_000L))
            if (settled.compareAndSet(false, true)) {
                eventLogger.logEvent(
                    eventType = AdsEventLogger.EVENT_LOAD_FAILED,
                    provider = provider.providerType,
                    placementTag = "preload",
                    errorCode = ERROR_TIMEOUT
                )
                loadWithFallback(candidates, index + 1, timeoutMs, onComplete)
            }
        }

        provider.loadRewardedAd(
            onLoaded = {
                if (settled.compareAndSet(false, true)) {
                    cancelTimeout()
                    _activeProvider.value = provider.providerType
                    _state.value = RewardedAdState.LOADED
                    eventLogger.logEvent(
                        eventType = AdsEventLogger.EVENT_LOAD_OK,
                        provider = provider.providerType,
                        placementTag = "preload"
                    )
                    onComplete?.invoke(true)
                }
            },
            onFailed = { code, _ ->
                if (settled.compareAndSet(false, true)) {
                    cancelTimeout()
                    eventLogger.logEvent(
                        eventType = AdsEventLogger.EVENT_LOAD_FAILED,
                        provider = provider.providerType,
                        placementTag = "preload",
                        errorCode = code
                    )
                    loadWithFallback(candidates, index + 1, timeoutMs, onComplete)
                }
            }
        )
    }

    fun show(
        activity: Activity,
        placementTag: String,
        settings: RemoteAdsSettings,
        onResult: (AdShowResult) -> Unit
    ) {
        if (isShowingFlag.get()) {
            onResult(AdShowResult.Skipped("ad_already_showing"))
            return
        }
        val capReason = checkFrequencyCaps(settings)
        if (capReason != null) {
            eventLogger.logEvent(
                eventType = AdsEventLogger.EVENT_ELIGIBILITY_SKIPPED,
                provider = AdProviderType.NONE,
                placementTag = placementTag
            )
            onResult(AdShowResult.Skipped(capReason))
            return
        }

        val readyProvider = orderedProviders(settings).firstOrNull { it.isAdLoaded }
        if (readyProvider == null) {
            _state.value = RewardedAdState.FAILED
            preload(settings)
            onResult(AdShowResult.Failed(AdProviderType.NONE, ERROR_NOT_LOADED, "no_rewarded_ad_ready"))
            return
        }

        if (!isShowingFlag.compareAndSet(false, true)) {
            onResult(AdShowResult.Skipped("ad_already_showing"))
            return
        }

        val transactionId = "rwd_${UUID.randomUUID()}"
        val rewardResultHolder = arrayOfNulls<AdShowResult.Rewarded>(1)
        _activeProvider.value = readyProvider.providerType

        readyProvider.showRewardedAd(
            activity = activity,
            transactionId = transactionId,
            placementTag = placementTag,
            onShown = {
                _state.value = RewardedAdState.SHOWING
                eventLogger.logEvent(
                    eventType = AdsEventLogger.EVENT_SHOW_STARTED,
                    provider = readyProvider.providerType,
                    placementTag = placementTag,
                    transactionId = transactionId
                )
            },
            onRewardEarned = { rewardType, amount ->
                if (eventLogger.tryMarkTransactionConsumed(transactionId)) {
                    recordRewardGranted()
                    _state.value = RewardedAdState.REWARDED
                    val reward = AdShowResult.Rewarded(
                        transactionId = transactionId,
                        provider = readyProvider.providerType,
                        rewardType = rewardType,
                        rewardAmount = amount,
                        placementTag = placementTag
                    )
                    rewardResultHolder[0] = reward
                    eventLogger.logEvent(
                        eventType = AdsEventLogger.EVENT_REWARD_CONFIRMED,
                        provider = readyProvider.providerType,
                        placementTag = placementTag,
                        transactionId = transactionId,
                        rewardType = rewardType,
                        rewardAmount = amount
                    )
                } else {
                    eventLogger.logEvent(
                        eventType = AdsEventLogger.EVENT_REWARD_DUPLICATE_BLOCKED,
                        provider = readyProvider.providerType,
                        placementTag = placementTag,
                        transactionId = transactionId
                    )
                }
            },
            onDismissed = { rewardWasEarned ->
                isShowingFlag.set(false)
                _state.value = RewardedAdState.CLOSED
                val earned = rewardResultHolder[0]
                if (rewardWasEarned && earned != null) {
                    onResult(earned)
                } else {
                    eventLogger.logEvent(
                        eventType = AdsEventLogger.EVENT_CLOSED_NO_REWARD,
                        provider = readyProvider.providerType,
                        placementTag = placementTag,
                        transactionId = transactionId
                    )
                    onResult(AdShowResult.ClosedWithoutReward(readyProvider.providerType, placementTag))
                }
                // Automatically preload the next rewarded ad for future eligible requests.
                preload(settings)
            },
            onFailedToShow = { code, message ->
                isShowingFlag.set(false)
                _state.value = RewardedAdState.FAILED
                eventLogger.logEvent(
                    eventType = AdsEventLogger.EVENT_SHOW_FAILED,
                    provider = readyProvider.providerType,
                    placementTag = placementTag,
                    transactionId = transactionId,
                    errorCode = code
                )
                onResult(AdShowResult.Failed(readyProvider.providerType, code, message))
                preload(settings)
            }
        )
    }

    fun releaseAll() {
        cancelTimeout()
        isShowingFlag.set(false)
        providers.values.forEach { it.release() }
        _activeProvider.value = AdProviderType.NONE
        _state.value = RewardedAdState.IDLE
    }

    private fun orderedProviders(settings: RemoteAdsSettings): List<RewardedAdProvider> {
        val list = mutableListOf<RewardedAdProvider>()
        val order = if (settings.primaryProvider == AdProviderType.UNITY) {
            listOf(AdProviderType.UNITY, AdProviderType.ADMOB)
        } else {
            listOf(AdProviderType.ADMOB, AdProviderType.UNITY)
        }
        order.forEach { type ->
            val enabledRemotely = when (type) {
                AdProviderType.ADMOB -> settings.admobEnabled
                AdProviderType.UNITY -> settings.unityAdsEnabled
                AdProviderType.NONE -> false
            }
            val provider = providers[type]
            if (enabledRemotely && provider != null && provider.isInitialized) {
                list.add(provider)
            }
        }
        return list
    }

    private fun checkFrequencyCaps(settings: RemoteAdsSettings): String? {
        if (settings.maxRewardsPerDay <= 0) return "daily_cap_zero"
        val todayKey = currentDayKey()
        val storedDay = prefs.getString(KEY_REWARD_DAY, null)
        val countToday = if (storedDay == todayKey) prefs.getInt(KEY_REWARD_COUNT, 0) else 0
        if (countToday >= settings.maxRewardsPerDay) return "daily_reward_cap_reached"

        val lastRewardAt = prefs.getLong(KEY_LAST_REWARD_MS, 0L)
        val cooldownMs = settings.cooldownSeconds * 1000L
        if (cooldownMs > 0L && (System.currentTimeMillis() - lastRewardAt) < cooldownMs) {
            return "cooldown_active"
        }
        return null
    }

    private fun recordRewardGranted() {
        val todayKey = currentDayKey()
        val storedDay = prefs.getString(KEY_REWARD_DAY, null)
        val nextCount = if (storedDay == todayKey) prefs.getInt(KEY_REWARD_COUNT, 0) + 1 else 1
        prefs.edit()
            .putString(KEY_REWARD_DAY, todayKey)
            .putInt(KEY_REWARD_COUNT, nextCount)
            .putLong(KEY_LAST_REWARD_MS, System.currentTimeMillis())
            .apply()
    }

    private fun currentDayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun cancelTimeout() {
        timeoutJob?.cancel()
        timeoutJob = null
    }

    companion object {
        private const val PREFS_NAME = "idmuslim_ads_caps"
        private const val KEY_REWARD_DAY = "reward_day"
        private const val KEY_REWARD_COUNT = "reward_count"
        private const val KEY_LAST_REWARD_MS = "last_reward_ms"
        private const val ERROR_TIMEOUT = -100
        private const val ERROR_NOT_LOADED = -101
    }
}
