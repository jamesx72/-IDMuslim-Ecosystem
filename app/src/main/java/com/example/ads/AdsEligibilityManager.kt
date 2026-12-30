package com.example.ads

import java.util.Locale

/**
 * Centralized, fail-closed ad eligibility evaluator protecting Emerald and Waqf subscribers.
 *
 * Rules:
 * - Active Emerald or Waqf (including canceled-but-unexpired subscriptions): NEVER show ads.
 * - While subscription verification is [SubscriptionVerificationState.VERIFYING] or
 *   [SubscriptionVerificationState.ERROR]: NEVER show ads (prevents flash during refresh).
 * - Expired or past-due subscriptions: normal free-tier rules apply.
 * - Pending subscription confirmation: not treated as active subscriber.
 * - Unauthenticated guests: governed by [RemoteAdsSettings.adsEnabledForGuests].
 * - Requires global kill-switch enabled, consent granted, and network connectivity.
 */
object AdsEligibilityManager {

    fun normalizeTier(rawTier: String?): String {
        val cleaned = rawTier?.trim()?.uppercase(Locale.ROOT).orEmpty()
        return when (cleaned) {
            "EMERALD", "ÉMERAUDE", "EMERAUDE", "EMERALD_PRIVILEGE" -> "EMERALD"
            "WAQF_PATRON", "WAQF", "PATRON", "WAQF_MECENAT" -> "WAQF_PATRON"
            else -> "STANDARD"
        }
    }

    fun normalizeStatus(rawStatus: String?): String {
        val cleaned = rawStatus?.trim()?.uppercase(Locale.ROOT).orEmpty()
        return when (cleaned) {
            "ACTIVE", "ACTIF", "VERIFIED_PREMIUM" -> "ACTIVE"
            "CANCELED", "CANCELLED", "ANNULÉ", "ANNULE" -> "CANCELED"
            "EXPIRED", "EXPIRÉ", "EXPIRE" -> "EXPIRED"
            "PAST_DUE" -> "PAST_DUE"
            "PENDING", "EN_ATTENTE", "INCOMPLETE" -> "PENDING"
            "SUSPENDED", "REVOKED", "SUSPENDU", "RÉVOQUÉ", "REVOQUE" -> "SUSPENDED"
            else -> "STANDARD"
        }
    }

    /**
     * Checks whether a tier + status + expiry timestamp represents an active paid entitlement.
     * Note: a CANCELED subscription remains ad-free until its expiry timestamp passes.
     */
    private fun isEntitlementActive(
        snapshot: SubscriptionSnapshot,
        targetTier: String,
        nowMs: Long
    ): Boolean {
        if (snapshot.verificationState != SubscriptionVerificationState.VERIFIED) return false
        if (snapshot.isAccountSuspended) return false

        val tier = normalizeTier(snapshot.tier)
        if (tier != targetTier) return false

        val status = normalizeStatus(snapshot.status)
        if (status == "SUSPENDED" || status == "EXPIRED" || status == "PAST_DUE" || status == "PENDING") {
            return false
        }

        // If an expiry timestamp is known, enforce it strictly.
        if (snapshot.expiryTimestampMs > 0L && snapshot.expiryTimestampMs <= nowMs) {
            return false
        }

        return when (status) {
            "ACTIVE" -> true
            // Canceled subscription remains active until expiryTimestampMs.
            "CANCELED" -> snapshot.expiryTimestampMs > nowMs
            else -> false
        }
    }

    fun isEmeraldActive(
        snapshot: SubscriptionSnapshot,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = isEntitlementActive(snapshot, "EMERALD", nowMs)

    fun isWaqfActive(
        snapshot: SubscriptionSnapshot,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = isEntitlementActive(snapshot, "WAQF_PATRON", nowMs)

    fun isPremiumUser(
        snapshot: SubscriptionSnapshot,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = isEmeraldActive(snapshot, nowMs) || isWaqfActive(snapshot, nowMs)

    fun evaluate(
        snapshot: SubscriptionSnapshot,
        remoteSettings: RemoteAdsSettings,
        consentCanRequestAds: Boolean,
        isOnline: Boolean,
        hasAnyConfiguredProvider: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): AdEligibilityResult {
        val emerald = isEmeraldActive(snapshot, nowMs)
        val waqf = isWaqfActive(snapshot, nowMs)
        val premium = emerald || waqf

        val (canShow, reason) = when {
            snapshot.verificationState == SubscriptionVerificationState.VERIFYING ->
                false to "subscription_verifying"
            snapshot.verificationState == SubscriptionVerificationState.ERROR ->
                false to "subscription_verification_error"
            emerald ->
                false to "emerald_subscriber_exempt"
            waqf ->
                false to "waqf_subscriber_exempt"
            !remoteSettings.adsGlobalEnabled ->
                false to "ads_globally_disabled"
            !hasAnyConfiguredProvider ->
                false to "no_provider_configured"
            !snapshot.isAuthenticated && !remoteSettings.adsEnabledForGuests ->
                false to "guest_ads_disabled"
            !consentCanRequestAds ->
                false to "consent_not_granted"
            !isOnline ->
                false to "offline"
            else ->
                true to "eligible"
        }

        return AdEligibilityResult(
            canShowAds = canShow,
            reason = reason,
            isEmeraldActive = emerald,
            isWaqfActive = waqf,
            isPremiumUser = premium
        )
    }
}
