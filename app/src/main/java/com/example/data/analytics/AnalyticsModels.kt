package com.example.data.analytics

import androidx.annotation.Keep
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

enum class AnalyticsTimeWindow(val days: Int, val bucketCount: Int, val labelFr: String, val labelEn: String) {
    DAYS_7(7, 7, "7 j", "7d"),
    DAYS_30(30, 6, "30 j", "30d"),
    MONTHS_6(180, 6, "6 mois", "6mo")
}

enum class AnalyticsScope(val labelFr: String, val labelEn: String) {
    PERSONAL("Mon Espace", "My Space"),
    GLOBAL_ADMIN("Vue Globale", "Global View")
}

enum class IdentityUsageCategory(val labelFr: String, val labelEn: String) {
    QR_VERIFICATION("Vérifications QR", "QR Verifications"),
    NFC_TAP("Lectures NFC", "NFC Taps"),
    HALAL_CHECK("Certificats Halal", "Halal Certificates"),
    SECURITY_ALERT("Alertes Sécurité", "Security Alerts"),
    MEMBERSHIP_SYNC("Adhésion & Waqf", "Membership & Waqf"),
    OTHER("Autres usages", "Other Usage")
}

@Keep
data class AnalyticsActivityRecord(
    val id: String = "",
    val actionType: String = "",
    val description: String = "",
    val status: String = "",
    val source: String = "",
    val timestampMillis: Long = 0L
)

@Keep
data class AnalyticsVerificationRecord(
    val id: String = "",
    val subjectUid: String = "",
    val memberRef: String = "",
    val idmuslimVerificationState: String = "",
    val membershipState: String = "",
    val verifiedAtMillis: Long = 0L
)

@Keep
data class AnalyticsSubscriptionRecord(
    val id: String = "",
    val uid: String = "",
    val planKey: String = "",
    val tier: String = "",
    val billingCycle: String = "",
    val status: String = "",
    val amount: Double = 0.0,
    val currency: String = "EUR",
    val autoRenew: Boolean = false,
    val updatedAtMillis: Long = 0L
) {
    val isWaqf: Boolean
        get() = planKey.contains("WAQF", ignoreCase = true) ||
            tier.contains("WAQF", ignoreCase = true)

    val isActiveStatus: Boolean
        get() = status.uppercase(Locale.ROOT) in setOf("ACTIVE", "CANCELED_AT_PERIOD_END")

    val normalizedPlanLabel: String
        get() {
            val key = planKey.uppercase(Locale.ROOT)
            val tierUpper = tier.uppercase(Locale.ROOT)
            val cycleUpper = billingCycle.uppercase(Locale.ROOT)
            return when {
                key == "WAQF_ANNUAL" || (tierUpper.contains("WAQF") && cycleUpper.startsWith("ANN")) -> "Waqf Annuel"
                key == "WAQF_MONTHLY" || (tierUpper.contains("WAQF") && cycleUpper.startsWith("MON")) -> "Waqf Mensuel"
                key == "EMERALD_ANNUAL" || (tierUpper.contains("EMERALD") && cycleUpper.startsWith("ANN")) -> "Émeraude Annuel"
                key == "EMERALD_MONTHLY" || (tierUpper.contains("EMERALD") && cycleUpper.startsWith("MON")) -> "Émeraude Mensuel"
                key.contains("WAQF") || tierUpper.contains("WAQF") -> "Waqf"
                key.contains("EMERALD") || tierUpper.contains("EMERALD") -> "Émeraude"
                tierUpper.isNotBlank() && tierUpper != "STANDARD" -> tierUpper.lowercase(Locale.ROOT)
                    .replaceFirstChar { it.uppercase() }
                else -> "Standard"
            }
        }
}

@Keep
data class AnalyticsDonationRecord(
    val id: String = "",
    val provider: String = "",
    val tier: String = "",
    val amount: Double = 0.0,
    val currency: String = "EUR",
    val status: String = "",
    val timestampMillis: Long = 0L
) {
    val isConfirmed: Boolean
        get() = status.uppercase(Locale.ROOT) in setOf("COMPLETED", "SUCCEEDED", "PAID", "ACTIVE")
}

@Keep
data class AnalyticsUserProfileSnapshot(
    val isVerified: Boolean = false,
    val isRevoked: Boolean = false,
    val isSuspended: Boolean = false,
    val membershipTier: String = "STANDARD",
    val membershipStatus: String = "",
    val membershipCycle: String = "",
    val membershipExpiryMillis: Long = 0L,
    val membershipAutoRenew: Boolean = false,
    val waqfContributionTotal: Double = 0.0
)

data class AnalyticsTimeBucket(
    val index: Int,
    val label: String,
    val startMillis: Long,
    val endMillis: Long,
    val identityUsageCount: Int = 0,
    val qrVerificationCount: Int = 0,
    val waqfAmount: Double = 0.0,
    val subscriptionEventCount: Int = 0
)

data class CategoryBreakdownItem(
    val category: IdentityUsageCategory,
    val count: Int,
    val shareFraction: Float
)

data class PlanBreakdownItem(
    val planLabel: String,
    val count: Int,
    val activeCount: Int,
    val shareFraction: Float,
    val isWaqf: Boolean
)

data class LiveAnalyticsEventItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val badge: String,
    val timestampMillis: Long,
    val isGoldAccent: Boolean = false,
    val isAlert: Boolean = false
)

data class IdentityAnalyticsSummary(
    val totalUsageInWindow: Int = 0,
    val totalQrVerificationsInWindow: Int = 0,
    val totalNfcTapsInWindow: Int = 0,
    val totalHalalChecksInWindow: Int = 0,
    val totalSecurityAlertsInWindow: Int = 0,
    val averagePerBucket: Double = 0.0,
    val peakBucketLabel: String = "—",
    val peakBucketValue: Int = 0,
    val isCardVerified: Boolean = false,
    val isCardRestricted: Boolean = false
)

data class WaqfAnalyticsSummary(
    val currency: String = "EUR",
    val availableCurrencies: List<String> = listOf("EUR"),
    val activeSubscriptionsCount: Int = 0,
    val activeWaqfSubscriptionsCount: Int = 0,
    val totalWaqfInWindow: Double = 0.0,
    val totalWaqfAllTime: Double = 0.0,
    val totalDonationsCountInWindow: Int = 0,
    val activePlanLabel: String = "Standard",
    val membershipStatus: String = "INACTIVE",
    val autoRenewEnabled: Boolean = false,
    val nextRenewalMillis: Long = 0L
)

data class AnalyticsRawSnapshot(
    val profile: AnalyticsUserProfileSnapshot = AnalyticsUserProfileSnapshot(),
    val activities: List<AnalyticsActivityRecord> = emptyList(),
    val verifications: List<AnalyticsVerificationRecord> = emptyList(),
    val subscriptions: List<AnalyticsSubscriptionRecord> = emptyList(),
    val donations: List<AnalyticsDonationRecord> = emptyList(),
    val lastSyncedAtMillis: Long = 0L
)

data class AnalyticsDashboardUiState(
    val isLoading: Boolean = true,
    val isLiveConnected: Boolean = false,
    val isAdminEligible: Boolean = false,
    val selectedScope: AnalyticsScope = AnalyticsScope.PERSONAL,
    val selectedWindow: AnalyticsTimeWindow = AnalyticsTimeWindow.DAYS_7,
    val selectedCurrency: String = "EUR",
    val lastSyncedAtMillis: Long = 0L,
    val errorMessage: String? = null,
    val identitySummary: IdentityAnalyticsSummary = IdentityAnalyticsSummary(),
    val waqfSummary: WaqfAnalyticsSummary = WaqfAnalyticsSummary(),
    val buckets: List<AnalyticsTimeBucket> = emptyList(),
    val categoryBreakdown: List<CategoryBreakdownItem> = emptyList(),
    val planBreakdown: List<PlanBreakdownItem> = emptyList(),
    val recentEvents: List<LiveAnalyticsEventItem> = emptyList()
)

object AnalyticsAggregator {

    fun computeWindowBounds(
        window: AnalyticsTimeWindow,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Pair<Long, Long> {
        val buckets = buildEmptyBuckets(window, nowMillis, isFr = true, timeZone = timeZone)
        val start = buckets.firstOrNull()?.startMillis ?: 0L
        val end = buckets.lastOrNull()?.endMillis ?: nowMillis
        return start to end
    }

    fun coerceMillis(raw: Any?): Long {
        return when (raw) {
            is Number -> {
                val value = raw.toLong()
                if (value < 0L) 0L
                else if (value in 1L..9_999_999_999L) value * 1000L
                else value
            }
            is Date -> raw.time.coerceAtLeast(0L)
            is String -> raw.trim().toLongOrNull()?.let { coerceMillis(it) } ?: 0L
            else -> {
                // Reflection-free check for com.google.firebase.Timestamp (keeps unit tests JVM-clean)
                val className = raw?.javaClass?.name.orEmpty()
                if (className == "com.google.firebase.Timestamp") {
                    runCatching {
                        val method = raw!!.javaClass.getMethod("toDate")
                        (method.invoke(raw) as? Date)?.time?.coerceAtLeast(0L) ?: 0L
                    }.getOrDefault(0L)
                } else {
                    0L
                }
            }
        }
    }

    fun normalizeCurrency(raw: String?): String {
        val code = raw?.trim()?.uppercase(Locale.ROOT).orEmpty()
        return if (code in setOf("EUR", "USD", "GBP", "CAD", "CHF")) code else "EUR"
    }

    fun classifyActivity(actionType: String, description: String): IdentityUsageCategory {
        val haystack = "$actionType $description".uppercase(Locale.ROOT)
        return when {
            "HALAL" in haystack || "CERTIF" in haystack -> IdentityUsageCategory.HALAL_CHECK
            "NFC" in haystack || "APDU" in haystack || "HCE" in haystack -> IdentityUsageCategory.NFC_TAP
            "SOS" in haystack || "SUSPEND" in haystack || "REVOK" in haystack ||
                "SECURITY_ALERT" in haystack || "ALERTE" in haystack || "COMPROMIS" in haystack ->
                IdentityUsageCategory.SECURITY_ALERT
            "QR" in haystack || "VERIF" in haystack || "SCAN" in haystack ->
                IdentityUsageCategory.QR_VERIFICATION
            "WAQF" in haystack || "SUBSCRIB" in haystack || "MEMBERSHIP" in haystack ||
                "PAYMENT" in haystack || "ABONNEMENT" in haystack ->
                IdentityUsageCategory.MEMBERSHIP_SYNC
            else -> IdentityUsageCategory.OTHER
        }
    }

    fun computeDashboardState(
        raw: AnalyticsRawSnapshot,
        scope: AnalyticsScope,
        window: AnalyticsTimeWindow,
        requestedCurrency: String,
        isAdminEligible: Boolean,
        isLoading: Boolean,
        isLiveConnected: Boolean,
        errorMessage: String?,
        isFr: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): AnalyticsDashboardUiState {
        val buckets = buildEmptyBuckets(window, nowMillis, isFr, timeZone)
        val windowStart = buckets.firstOrNull()?.startMillis ?: 0L
        val windowEnd = buckets.lastOrNull()?.endMillis ?: nowMillis

        // Detect all real currencies present without mixing currencies blindly
        val detectedCurrencies = buildList {
            raw.donations.forEach { if (it.isConfirmed && it.amount > 0.0) add(normalizeCurrency(it.currency)) }
            raw.subscriptions.forEach { if (it.amount > 0.0) add(normalizeCurrency(it.currency)) }
        }.distinct().sorted()
        val availableCurrencies = detectedCurrencies.ifEmpty { listOf("EUR") }
        val activeCurrency = if (normalizeCurrency(requestedCurrency) in availableCurrencies) {
            normalizeCurrency(requestedCurrency)
        } else {
            availableCurrencies.first()
        }

        val mutableBuckets = buckets.toMutableList()
        val categoryCounts = mutableMapOf<IdentityUsageCategory, Int>()

        var qrCount = 0
        var nfcCount = 0
        var halalCount = 0
        var securityCount = 0
        var totalUsage = 0

        // 1. Server-recorded QR verifications in window
        raw.verifications.forEach { verif ->
            val ts = verif.verifiedAtMillis
            if (ts in windowStart..windowEnd) {
                val idx = findBucketIndex(mutableBuckets, ts)
                if (idx >= 0) {
                    val b = mutableBuckets[idx]
                    mutableBuckets[idx] = b.copy(
                        identityUsageCount = b.identityUsageCount + 1,
                        qrVerificationCount = b.qrVerificationCount + 1
                    )
                }
                qrCount += 1
                totalUsage += 1
                categoryCounts[IdentityUsageCategory.QR_VERIFICATION] =
                    (categoryCounts[IdentityUsageCategory.QR_VERIFICATION] ?: 0) + 1
            }
        }

        // 2. User activity logs in window (personal scope or scoped admin activity)
        raw.activities.forEach { act ->
            val ts = act.timestampMillis
            if (ts in windowStart..windowEnd) {
                val cat = classifyActivity(act.actionType, act.description)
                val idx = findBucketIndex(mutableBuckets, ts)
                if (idx >= 0) {
                    val b = mutableBuckets[idx]
                    mutableBuckets[idx] = b.copy(
                        identityUsageCount = b.identityUsageCount + 1,
                        qrVerificationCount = b.qrVerificationCount + if (cat == IdentityUsageCategory.QR_VERIFICATION) 1 else 0
                    )
                }
                when (cat) {
                    IdentityUsageCategory.QR_VERIFICATION -> qrCount += 1
                    IdentityUsageCategory.NFC_TAP -> nfcCount += 1
                    IdentityUsageCategory.HALAL_CHECK -> halalCount += 1
                    IdentityUsageCategory.SECURITY_ALERT -> securityCount += 1
                    else -> Unit
                }
                totalUsage += 1
                categoryCounts[cat] = (categoryCounts[cat] ?: 0) + 1
            }
        }

        // 3. Confirmed Waqf donations in window & all-time (strictly isolated by currency)
        var waqfWindowTotal = 0.0
        var waqfDonationsAllTime = 0.0
        var waqfDonationsCountInWindow = 0

        raw.donations.forEach { donation ->
            if (!donation.isConfirmed || donation.amount <= 0.0) return@forEach
            if (normalizeCurrency(donation.currency) != activeCurrency) return@forEach
            waqfDonationsAllTime += donation.amount
            val ts = donation.timestampMillis
            if (ts in windowStart..windowEnd) {
                waqfWindowTotal += donation.amount
                waqfDonationsCountInWindow += 1
                val idx = findBucketIndex(mutableBuckets, ts)
                if (idx >= 0) {
                    val b = mutableBuckets[idx]
                    mutableBuckets[idx] = b.copy(waqfAmount = b.waqfAmount + donation.amount)
                }
            }
        }

        // 4. Subscriptions (Waqf & Emerald)
        val activeSubs = raw.subscriptions.filter { it.isActiveStatus }
        val activeWaqfSubs = activeSubs.filter { it.isWaqf }
        var subWaqfWindowAmount = 0.0
        var subWaqfAllTimeAmount = 0.0

        raw.subscriptions.forEach { sub ->
            val ts = sub.updatedAtMillis
            if (ts in windowStart..windowEnd) {
                val idx = findBucketIndex(mutableBuckets, ts)
                if (idx >= 0) {
                    val b = mutableBuckets[idx]
                    mutableBuckets[idx] = b.copy(subscriptionEventCount = b.subscriptionEventCount + 1)
                    if (sub.isWaqf && sub.isActiveStatus && sub.amount > 0.0 &&
                        normalizeCurrency(sub.currency) == activeCurrency
                    ) {
                        mutableBuckets[idx] = mutableBuckets[idx].copy(
                            waqfAmount = mutableBuckets[idx].waqfAmount + sub.amount
                        )
                    }
                }
            }
            if (sub.isWaqf && sub.isActiveStatus && sub.amount > 0.0 &&
                normalizeCurrency(sub.currency) == activeCurrency
            ) {
                subWaqfAllTimeAmount += sub.amount
                if (ts in windowStart..windowEnd) {
                    subWaqfWindowAmount += sub.amount
                }
            }
        }

        val combinedWaqfWindow = (waqfWindowTotal + subWaqfWindowAmount)
        val combinedWaqfAllTime = if (scope == AnalyticsScope.PERSONAL &&
            raw.profile.waqfContributionTotal > waqfDonationsAllTime + subWaqfAllTimeAmount &&
            activeCurrency == "EUR"
        ) {
            raw.profile.waqfContributionTotal
        } else {
            waqfDonationsAllTime + subWaqfAllTimeAmount
        }

        val peakBucket = mutableBuckets.maxByOrNull { it.identityUsageCount }
        val avgPerBucket = if (mutableBuckets.isEmpty()) 0.0 else totalUsage.toDouble() / mutableBuckets.size.toDouble()

        val categoryBreakdown = IdentityUsageCategory.entries
            .mapNotNull { category ->
                val count = categoryCounts[category] ?: 0
                if (count <= 0) null
                else CategoryBreakdownItem(
                    category = category,
                    count = count,
                    shareFraction = if (totalUsage > 0) count.toFloat() / totalUsage.toFloat() else 0f
                )
            }
            .sortedByDescending { it.count }

        val totalSubs = raw.subscriptions.size
        val planBreakdown = raw.subscriptions
            .groupBy { it.normalizedPlanLabel }
            .map { (planLabel, subs) ->
                PlanBreakdownItem(
                    planLabel = planLabel,
                    count = subs.size,
                    activeCount = subs.count { it.isActiveStatus },
                    shareFraction = if (totalSubs > 0) subs.size.toFloat() / totalSubs.toFloat() else 0f,
                    isWaqf = subs.any { it.isWaqf }
                )
            }
            .sortedWith(compareByDescending<PlanBreakdownItem> { it.isWaqf }.thenByDescending { it.count })

        val recentEvents = buildRecentEvents(raw, isFr)

        val activePlanLabel = when {
            activeWaqfSubs.isNotEmpty() -> activeWaqfSubs.first().normalizedPlanLabel
            activeSubs.isNotEmpty() -> activeSubs.first().normalizedPlanLabel
            raw.profile.membershipTier.isNotBlank() && !raw.profile.membershipTier.equals("STANDARD", ignoreCase = true) ->
                raw.profile.membershipTier.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }
            else -> "Standard"
        }

        val effectiveMembershipStatus = when {
            scope == AnalyticsScope.GLOBAL_ADMIN && activeSubs.isNotEmpty() -> "ACTIVE"
            raw.profile.membershipStatus.isNotBlank() -> raw.profile.membershipStatus.uppercase(Locale.ROOT)
            activeSubs.isNotEmpty() -> activeSubs.first().status.uppercase(Locale.ROOT)
            else -> "INACTIVE"
        }

        return AnalyticsDashboardUiState(
            isLoading = isLoading,
            isLiveConnected = isLiveConnected,
            isAdminEligible = isAdminEligible,
            selectedScope = scope,
            selectedWindow = window,
            selectedCurrency = activeCurrency,
            lastSyncedAtMillis = raw.lastSyncedAtMillis,
            errorMessage = errorMessage,
            identitySummary = IdentityAnalyticsSummary(
                totalUsageInWindow = totalUsage,
                totalQrVerificationsInWindow = qrCount,
                totalNfcTapsInWindow = nfcCount,
                totalHalalChecksInWindow = halalCount,
                totalSecurityAlertsInWindow = securityCount,
                averagePerBucket = avgPerBucket,
                peakBucketLabel = if ((peakBucket?.identityUsageCount ?: 0) > 0) peakBucket!!.label else "—",
                peakBucketValue = peakBucket?.identityUsageCount ?: 0,
                isCardVerified = raw.profile.isVerified && !raw.profile.isRevoked && !raw.profile.isSuspended,
                isCardRestricted = raw.profile.isRevoked || raw.profile.isSuspended
            ),
            waqfSummary = WaqfAnalyticsSummary(
                currency = activeCurrency,
                availableCurrencies = availableCurrencies,
                activeSubscriptionsCount = activeSubs.size,
                activeWaqfSubscriptionsCount = activeWaqfSubs.size,
                totalWaqfInWindow = combinedWaqfWindow,
                totalWaqfAllTime = combinedWaqfAllTime,
                totalDonationsCountInWindow = waqfDonationsCountInWindow,
                activePlanLabel = activePlanLabel,
                membershipStatus = effectiveMembershipStatus,
                autoRenewEnabled = raw.profile.membershipAutoRenew || activeSubs.any { it.autoRenew },
                nextRenewalMillis = raw.profile.membershipExpiryMillis
            ),
            buckets = mutableBuckets,
            categoryBreakdown = categoryBreakdown,
            planBreakdown = planBreakdown,
            recentEvents = recentEvents
        )
    }

    private fun buildEmptyBuckets(
        window: AnalyticsTimeWindow,
        nowMillis: Long,
        isFr: Boolean,
        timeZone: TimeZone
    ): List<AnalyticsTimeBucket> {
        val locale = if (isFr) Locale.FRENCH else Locale.ENGLISH
        val cal = Calendar.getInstance(timeZone, locale).apply {
            timeInMillis = nowMillis
        }

        return when (window) {
            AnalyticsTimeWindow.DAYS_7 -> {
                val dayFmt = SimpleDateFormat("EEE", locale).apply { this.timeZone = timeZone }
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                val todayStart = cal.timeInMillis
                val dayMs = 86_400_000L
                (0 until 7).map { i ->
                    val offset = 6 - i
                    val start = todayStart - offset * dayMs
                    val end = start + dayMs - 1L
                    val rawLabel = dayFmt.format(Date(start)).replace(".", "")
                    AnalyticsTimeBucket(
                        index = i,
                        label = rawLabel.take(3).replaceFirstChar { it.uppercase(locale) },
                        startMillis = start,
                        endMillis = end
                    )
                }
            }
            AnalyticsTimeWindow.DAYS_30 -> {
                val shortFmt = SimpleDateFormat("dd/MM", locale).apply { this.timeZone = timeZone }
                val stepMs = 5L * 86_400_000L
                val endOfToday = cal.apply {
                    set(Calendar.HOUR_OF_DAY, 23)
                    set(Calendar.MINUTE, 59)
                    set(Calendar.SECOND, 59)
                    set(Calendar.MILLISECOND, 999)
                }.timeInMillis
                val startAll = endOfToday - (30L * 86_400_000L) + 1L
                (0 until 6).map { i ->
                    val start = startAll + i * stepMs
                    val end = (start + stepMs - 1L).coerceAtMost(endOfToday)
                    AnalyticsTimeBucket(
                        index = i,
                        label = shortFmt.format(Date(start)),
                        startMillis = start,
                        endMillis = end
                    )
                }
            }
            AnalyticsTimeWindow.MONTHS_6 -> {
                val monthFmt = SimpleDateFormat("MMM", locale).apply { this.timeZone = timeZone }
                (0 until 6).map { i ->
                    val monthsAgo = 5 - i
                    val mCal = Calendar.getInstance(timeZone, locale).apply {
                        timeInMillis = nowMillis
                        set(Calendar.DAY_OF_MONTH, 1)
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                        add(Calendar.MONTH, -monthsAgo)
                    }
                    val start = mCal.timeInMillis
                    val endCal = (mCal.clone() as Calendar).apply {
                        add(Calendar.MONTH, 1)
                        add(Calendar.MILLISECOND, -1)
                    }
                    val end = endCal.timeInMillis
                    val rawLabel = monthFmt.format(Date(start)).replace(".", "")
                    AnalyticsTimeBucket(
                        index = i,
                        label = rawLabel.take(3).replaceFirstChar { it.uppercase(locale) },
                        startMillis = start,
                        endMillis = end
                    )
                }
            }
        }
    }

    private fun findBucketIndex(buckets: List<AnalyticsTimeBucket>, timestampMillis: Long): Int {
        for (i in buckets.indices) {
            if (timestampMillis in buckets[i].startMillis..buckets[i].endMillis) {
                return i
            }
        }
        return -1
    }

    private fun buildRecentEvents(raw: AnalyticsRawSnapshot, isFr: Boolean): List<LiveAnalyticsEventItem> {
        val merged = mutableListOf<LiveAnalyticsEventItem>()

        raw.verifications.take(8).forEach { v ->
            val verifiedOk = v.idmuslimVerificationState.equals("IDMUSLIM_VERIFIED", ignoreCase = true)
            merged.add(
                LiveAnalyticsEventItem(
                    id = "verif_${v.id}",
                    title = if (isFr) "Vérification QR d'identité" else "QR Identity Verification",
                    subtitle = v.memberRef.ifBlank { if (isFr) "Contrôle cryptographique" else "Cryptographic check" },
                    badge = if (verifiedOk) (if (isFr) "Vérifié" else "Verified") else (if (isFr) "Standard" else "Standard"),
                    timestampMillis = v.verifiedAtMillis,
                    isGoldAccent = false,
                    isAlert = !verifiedOk && v.idmuslimVerificationState.isNotBlank()
                )
            )
        }

        raw.subscriptions.take(8).forEach { s ->
            val active = s.isActiveStatus
            merged.add(
                LiveAnalyticsEventItem(
                    id = "sub_${s.id}",
                    title = s.normalizedPlanLabel,
                    subtitle = if (s.amount > 0.0) {
                        String.format(Locale.US, "%.2f %s", s.amount, normalizeCurrency(s.currency))
                    } else {
                        if (isFr) "Abonnement synchronisé" else "Synced subscription"
                    },
                    badge = when (s.status.uppercase(Locale.ROOT)) {
                        "ACTIVE" -> if (isFr) "Actif" else "Active"
                        "CANCELED_AT_PERIOD_END" -> if (isFr) "Fin période" else "Ending"
                        "SUSPENDED" -> if (isFr) "Suspendu" else "Suspended"
                        else -> if (isFr) "Inactif" else "Inactive"
                    },
                    timestampMillis = s.updatedAtMillis,
                    isGoldAccent = s.isWaqf,
                    isAlert = s.status.equals("SUSPENDED", ignoreCase = true)
                )
            )
        }

        raw.donations.take(8).forEach { d ->
            merged.add(
                LiveAnalyticsEventItem(
                    id = "don_${d.id}",
                    title = if (isFr) "Contribution Waqf" else "Waqf Contribution",
                    subtitle = String.format(Locale.US, "%.2f %s • %s", abs(d.amount), normalizeCurrency(d.currency), d.provider.ifBlank { "Waqf" }),
                    badge = if (d.isConfirmed) (if (isFr) "Confirmé" else "Confirmed") else d.status.ifBlank { "—" },
                    timestampMillis = d.timestampMillis,
                    isGoldAccent = true,
                    isAlert = false
                )
            )
        }

        raw.activities.take(10).forEach { a ->
            val cat = classifyActivity(a.actionType, a.description)
            merged.add(
                LiveAnalyticsEventItem(
                    id = "act_${a.id}",
                    title = if (isFr) cat.labelFr else cat.labelEn,
                    subtitle = a.description.ifBlank { a.actionType }.take(80),
                    badge = a.status.ifBlank { if (isFr) "Journal" else "Log" }.take(14),
                    timestampMillis = a.timestampMillis,
                    isGoldAccent = cat == IdentityUsageCategory.MEMBERSHIP_SYNC,
                    isAlert = cat == IdentityUsageCategory.SECURITY_ALERT
                )
            )
        }

        return merged
            .filter { it.timestampMillis > 0L }
            .sortedByDescending { it.timestampMillis }
            .take(12)
    }
}
