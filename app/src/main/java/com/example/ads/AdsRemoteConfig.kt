package com.example.ads

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.FirebaseRemoteConfigSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Firebase Remote Config wrapper with safe fail-closed defaults for advertising controls.
 *
 * Works gracefully even when offline or when Firebase is not initialized.
 */
class AdsRemoteConfig(
    private val context: Context,
    private val isDebugBuild: Boolean
) {
    private val _settings = MutableStateFlow(RemoteAdsSettings())
    val settings: StateFlow<RemoteAdsSettings> = _settings.asStateFlow()

    private val fetchInFlight = AtomicBoolean(false)

    @Volatile
    private var remoteConfig: FirebaseRemoteConfig? = null

    fun fetchAndActivate(onComplete: ((RemoteAdsSettings) -> Unit)? = null) {
        if (FirebaseApp.getApps(context).isEmpty()) {
            onComplete?.invoke(_settings.value)
            return
        }
        if (!fetchInFlight.compareAndSet(false, true)) {
            onComplete?.invoke(_settings.value)
            return
        }

        runCatching {
            val instance = remoteConfig ?: FirebaseRemoteConfig.getInstance().also { rc ->
                val minFetchSeconds = if (isDebugBuild) 60L else 3600L
                val cfg = FirebaseRemoteConfigSettings.Builder()
                    .setMinimumFetchIntervalInSeconds(minFetchSeconds)
                    .setFetchTimeoutInSeconds(10L)
                    .build()
                rc.setConfigSettingsAsync(cfg)
                rc.setDefaultsAsync(DEFAULTS)
                remoteConfig = rc
            }

            // Publish currently cached/default values immediately before network fetch.
            _settings.value = readSettings(instance)

            instance.fetchAndActivate()
                .addOnCompleteListener { task ->
                    fetchInFlight.set(false)
                    if (task.isSuccessful) {
                        _settings.value = readSettings(instance)
                    }
                    onComplete?.invoke(_settings.value)
                }
        }.onFailure { e ->
            fetchInFlight.set(false)
            Log.w(TAG, "Remote Config unavailable, keeping safe defaults: ${e.message}")
            onComplete?.invoke(_settings.value)
        }
    }

    private fun readSettings(rc: FirebaseRemoteConfig): RemoteAdsSettings = RemoteAdsSettings(
        adsGlobalEnabled = rc.getBoolean(KEY_ADS_GLOBAL_ENABLED),
        admobEnabled = rc.getBoolean(KEY_ADMOB_ENABLED),
        unityAdsEnabled = rc.getBoolean(KEY_UNITY_ADS_ENABLED),
        adsEnabledForGuests = rc.getBoolean(KEY_ADS_ENABLED_FOR_GUESTS),
        primaryProvider = AdProviderType.fromWireName(rc.getString(KEY_ADS_PRIMARY_PROVIDER)),
        loadTimeoutMs = rc.getLong(KEY_ADS_LOAD_TIMEOUT_MS).coerceIn(3_000L, 30_000L),
        maxRewardsPerDay = rc.getLong(KEY_ADS_MAX_REWARDS_PER_DAY).toInt().coerceIn(0, 50),
        cooldownSeconds = rc.getLong(KEY_ADS_COOLDOWN_SECONDS).coerceIn(0L, 3600L),
        privacyNoticeVersion = rc.getLong(KEY_ADS_PRIVACY_NOTICE_VERSION).toInt().coerceAtLeast(1)
    )

    companion object {
        private const val TAG = "AdsRemoteConfig"

        const val KEY_ADS_GLOBAL_ENABLED = "ads_global_enabled"
        const val KEY_ADMOB_ENABLED = "admob_enabled"
        const val KEY_UNITY_ADS_ENABLED = "unity_ads_enabled"
        const val KEY_ADS_ENABLED_FOR_GUESTS = "ads_enabled_for_guests"
        const val KEY_ADS_PRIMARY_PROVIDER = "ads_primary_provider"
        const val KEY_ADS_LOAD_TIMEOUT_MS = "ads_load_timeout_ms"
        const val KEY_ADS_MAX_REWARDS_PER_DAY = "ads_max_rewards_per_day"
        const val KEY_ADS_COOLDOWN_SECONDS = "ads_cooldown_seconds"
        const val KEY_ADS_PRIVACY_NOTICE_VERSION = "ads_privacy_notice_version"

        // Safe fail-closed defaults: ads stay disabled until explicitly enabled remotely + configured.
        private val DEFAULTS: Map<String, Any> = mapOf(
            KEY_ADS_GLOBAL_ENABLED to false,
            KEY_ADMOB_ENABLED to false,
            KEY_UNITY_ADS_ENABLED to false,
            KEY_ADS_ENABLED_FOR_GUESTS to false,
            KEY_ADS_PRIMARY_PROVIDER to "ADMOB",
            KEY_ADS_LOAD_TIMEOUT_MS to 12_000L,
            KEY_ADS_MAX_REWARDS_PER_DAY to 5L,
            KEY_ADS_COOLDOWN_SECONDS to 60L,
            KEY_ADS_PRIVACY_NOTICE_VERSION to 1L
        )
    }
}
