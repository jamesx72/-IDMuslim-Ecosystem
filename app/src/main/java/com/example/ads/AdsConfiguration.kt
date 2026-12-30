package com.example.ads

import com.example.BuildConfig

/**
 * Centralized advertising configuration reader backed by BuildConfig / Secrets Gradle Plugin.
 *
 * Guarantees:
 * - Never invents production App IDs, Game IDs, or Ad Unit IDs.
 * - Fails safely when identifiers are blank or malformed without crashing compilation or runtime.
 * - Test IDs can only ever be activated when [isDebugBuild] is true.
 */
data class AdsConfiguration(
    val admobAppId: String,
    val admobRewardedAdUnitId: String,
    val admobTestModeRequested: Boolean,
    val admobEnabledByBuild: Boolean,
    val unityGameId: String,
    val unityRewardedPlacementId: String,
    val unityTestModeRequested: Boolean,
    val unityEnabledByBuild: Boolean,
    val isDebugBuild: Boolean
) {
    /** Test mode is strictly forbidden in release builds. */
    val isAdMobTestModeEffective: Boolean
        get() = isDebugBuild && admobTestModeRequested

    /** Test mode is strictly forbidden in release builds. */
    val isUnityTestModeEffective: Boolean
        get() = isDebugBuild && unityTestModeRequested

    /**
     * Effective AdMob rewarded ad unit ID.
     * Uses Google's official rewarded test ad unit ID ONLY in debug builds with test mode active.
     */
    val effectiveAdMobRewardedUnitId: String
        get() = when {
            isAdMobTestModeEffective -> OFFICIAL_ADMOB_TEST_REWARDED_UNIT_ID
            isValidAdMobUnitId(admobRewardedAdUnitId) -> admobRewardedAdUnitId.trim()
            else -> ""
        }

    val isAdMobAppIdValid: Boolean
        get() = isValidAdMobAppId(admobAppId) ||
            (isAdMobTestModeEffective && admobAppId.trim() == OFFICIAL_ADMOB_TEST_APP_ID)

    val canInitializeAdMob: Boolean
        get() = admobEnabledByBuild &&
            isAdMobAppIdValid &&
            effectiveAdMobRewardedUnitId.isNotBlank() &&
            (!isAdMobTestUnitId(effectiveAdMobRewardedUnitId) || isDebugBuild)

    val canInitializeUnity: Boolean
        get() = unityEnabledByBuild &&
            isValidUnityGameId(unityGameId) &&
            unityRewardedPlacementId.trim().isNotBlank()

    fun getMissingConfigKeys(): List<String> = buildList {
        if (admobAppId.isBlank()) add("ADMOB_APP_ID")
        if (admobRewardedAdUnitId.isBlank()) add("ADMOB_REWARDED_AD_UNIT_ID_ANDROID")
        if (unityGameId.isBlank()) add("UNITY_GAME_ID_ANDROID")
        if (unityRewardedPlacementId.isBlank()) add("UNITY_REWARDED_AD_UNIT_ID")
    }

    companion object {
        // Official Google Mobile Ads SDK test IDs (used ONLY in debug test mode).
        private const val OFFICIAL_ADMOB_TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
        private const val OFFICIAL_ADMOB_TEST_REWARDED_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"

        private val ADMOB_APP_ID_REGEX = Regex("^ca-app-pub-\\d{16}~\\d{10}$")
        private val ADMOB_UNIT_ID_REGEX = Regex("^ca-app-pub-\\d{16}/\\d{10}$")
        private val UNITY_GAME_ID_REGEX = Regex("^\\d{5,12}$")

        fun isValidAdMobAppId(value: String): Boolean =
            ADMOB_APP_ID_REGEX.matches(value.trim())

        fun isValidAdMobUnitId(value: String): Boolean =
            ADMOB_UNIT_ID_REGEX.matches(value.trim())

        fun isValidUnityGameId(value: String): Boolean =
            UNITY_GAME_ID_REGEX.matches(value.trim())

        fun isAdMobTestUnitId(value: String): Boolean =
            value.trim() == OFFICIAL_ADMOB_TEST_REWARDED_UNIT_ID

        private fun parseBool(raw: String?): Boolean =
            raw?.trim()?.equals("true", ignoreCase = true) == true

        private fun sanitizePlaceholder(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            return if (trimmed.startsWith("YOUR_", ignoreCase = true)) "" else trimmed
        }

        fun fromBuildConfig(): AdsConfiguration = AdsConfiguration(
            admobAppId = sanitizePlaceholder(BuildConfig.ADMOB_APP_ID),
            admobRewardedAdUnitId = sanitizePlaceholder(BuildConfig.ADMOB_REWARDED_AD_UNIT_ID_ANDROID),
            admobTestModeRequested = parseBool(BuildConfig.ADMOB_TEST_MODE),
            admobEnabledByBuild = parseBool(BuildConfig.ADMOB_ENABLED),
            unityGameId = sanitizePlaceholder(BuildConfig.UNITY_GAME_ID_ANDROID),
            unityRewardedPlacementId = sanitizePlaceholder(BuildConfig.UNITY_REWARDED_AD_UNIT_ID),
            unityTestModeRequested = parseBool(BuildConfig.UNITY_TEST_MODE),
            unityEnabledByBuild = parseBool(BuildConfig.UNITY_ADS_ENABLED),
            isDebugBuild = BuildConfig.DEBUG
        )
    }
}
