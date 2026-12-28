package com.example

import com.example.data.analytics.AnalyticsActivityRecord
import com.example.data.analytics.AnalyticsAggregator
import com.example.data.analytics.AnalyticsDonationRecord
import com.example.data.analytics.AnalyticsRawSnapshot
import com.example.data.analytics.AnalyticsScope
import com.example.data.analytics.AnalyticsSubscriptionRecord
import com.example.data.analytics.AnalyticsTimeWindow
import com.example.data.analytics.AnalyticsUserProfileSnapshot
import com.example.data.analytics.AnalyticsVerificationRecord
import com.example.data.analytics.IdentityUsageCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class AnalyticsAggregatorTest {

    private val utc = TimeZone.getTimeZone("UTC")
    // Fixed timestamp: 2026-12-28T12:00:00Z
    private val fixedNowMillis = 1_798_459_200_000L
    private val oneDayMs = 86_400_000L

    @Test
    fun emptySnapshotProducesZeroedBucketsWithoutCrash() {
        val state7 = AnalyticsAggregator.computeDashboardState(
            raw = AnalyticsRawSnapshot(),
            scope = AnalyticsScope.PERSONAL,
            window = AnalyticsTimeWindow.DAYS_7,
            requestedCurrency = "EUR",
            isAdminEligible = false,
            isLoading = false,
            isLiveConnected = true,
            errorMessage = null,
            isFr = true,
            nowMillis = fixedNowMillis,
            timeZone = utc
        )

        assertEquals(7, state7.buckets.size)
        assertEquals(0, state7.identitySummary.totalUsageInWindow)
        assertEquals(0.0, state7.waqfSummary.totalWaqfInWindow, 0.001)
        assertEquals("—", state7.identitySummary.peakBucketLabel)
        assertTrue(state7.categoryBreakdown.isEmpty())
        assertTrue(state7.planBreakdown.isEmpty())
    }

    @Test
    fun classifiesCategoriesAndAggregatesSevenDayBuckets() {
        val raw = AnalyticsRawSnapshot(
            profile = AnalyticsUserProfileSnapshot(
                isVerified = true,
                membershipTier = "WAQF",
                membershipStatus = "ACTIVE"
            ),
            verifications = listOf(
                AnalyticsVerificationRecord(
                    id = "v1",
                    subjectUid = "u1",
                    memberRef = "IDM-001",
                    idmuslimVerificationState = "IDMUSLIM_VERIFIED",
                    verifiedAtMillis = fixedNowMillis - 10_000L
                )
            ),
            activities = listOf(
                AnalyticsActivityRecord(
                    id = "a1",
                    actionType = "NFC_CARD_READ",
                    description = "Lecture NFC HCE",
                    timestampMillis = fixedNowMillis - oneDayMs
                ),
                AnalyticsActivityRecord(
                    id = "a2",
                    actionType = "HALAL_CERT_SCAN",
                    description = "Certificat halal vérifié",
                    timestampMillis = fixedNowMillis - 2 * oneDayMs
                ),
                AnalyticsActivityRecord(
                    id = "a3",
                    actionType = "SECURITY_ALERT",
                    description = "Alerte sécurité",
                    timestampMillis = fixedNowMillis - 2 * oneDayMs
                ),
                // Outside 7-day window -> must NOT be counted
                AnalyticsActivityRecord(
                    id = "a_old",
                    actionType = "NFC_CARD_READ",
                    description = "Old tap",
                    timestampMillis = fixedNowMillis - 20 * oneDayMs
                )
            )
        )

        val state = AnalyticsAggregator.computeDashboardState(
            raw = raw,
            scope = AnalyticsScope.PERSONAL,
            window = AnalyticsTimeWindow.DAYS_7,
            requestedCurrency = "EUR",
            isAdminEligible = false,
            isLoading = false,
            isLiveConnected = true,
            errorMessage = null,
            isFr = true,
            nowMillis = fixedNowMillis,
            timeZone = utc
        )

        assertEquals(4, state.identitySummary.totalUsageInWindow)
        assertEquals(1, state.identitySummary.totalQrVerificationsInWindow)
        assertEquals(1, state.identitySummary.totalNfcTapsInWindow)
        assertEquals(1, state.identitySummary.totalHalalChecksInWindow)
        assertEquals(1, state.identitySummary.totalSecurityAlertsInWindow)
        assertTrue(state.identitySummary.isCardVerified)
        assertFalse(state.identitySummary.isCardRestricted)
        assertEquals(2, state.identitySummary.peakBucketValue)
    }

    @Test
    fun isolatesCurrenciesStrictlyAndCountsWaqfSubscriptions() {
        val raw = AnalyticsRawSnapshot(
            donations = listOf(
                AnalyticsDonationRecord(
                    id = "d_eur",
                    amount = 25.0,
                    currency = "EUR",
                    status = "COMPLETED",
                    timestampMillis = fixedNowMillis - oneDayMs
                ),
                AnalyticsDonationRecord(
                    id = "d_usd",
                    amount = 40.0,
                    currency = "USD",
                    status = "COMPLETED",
                    timestampMillis = fixedNowMillis - oneDayMs
                ),
                AnalyticsDonationRecord(
                    id = "d_pending",
                    amount = 100.0,
                    currency = "EUR",
                    status = "PENDING",
                    timestampMillis = fixedNowMillis - oneDayMs
                )
            ),
            subscriptions = listOf(
                AnalyticsSubscriptionRecord(
                    id = "sub_1",
                    planKey = "WAQF_ANNUAL",
                    tier = "WAQF",
                    billingCycle = "ANNUAL",
                    status = "ACTIVE",
                    amount = 60.0,
                    currency = "EUR",
                    autoRenew = true,
                    updatedAtMillis = fixedNowMillis - 2 * oneDayMs
                ),
                AnalyticsSubscriptionRecord(
                    id = "sub_2",
                    planKey = "EMERALD_MONTHLY",
                    tier = "EMERALD",
                    billingCycle = "MONTHLY",
                    status = "EXPIRED",
                    amount = 4.99,
                    currency = "EUR",
                    updatedAtMillis = fixedNowMillis - 2 * oneDayMs
                )
            )
        )

        val eurState = AnalyticsAggregator.computeDashboardState(
            raw = raw,
            scope = AnalyticsScope.GLOBAL_ADMIN,
            window = AnalyticsTimeWindow.DAYS_30,
            requestedCurrency = "EUR",
            isAdminEligible = true,
            isLoading = false,
            isLiveConnected = true,
            errorMessage = null,
            isFr = true,
            nowMillis = fixedNowMillis,
            timeZone = utc
        )

        assertEquals("EUR", eurState.waqfSummary.currency)
        assertEquals(listOf("EUR", "USD"), eurState.waqfSummary.availableCurrencies)
        assertEquals(85.0, eurState.waqfSummary.totalWaqfInWindow, 0.001)
        assertEquals(1, eurState.waqfSummary.activeWaqfSubscriptionsCount)
        assertEquals(1, eurState.waqfSummary.activeSubscriptionsCount)
        assertEquals(2, eurState.planBreakdown.size)
        assertEquals("Waqf Annuel", eurState.planBreakdown.first().planLabel)

        val usdState = AnalyticsAggregator.computeDashboardState(
            raw = raw,
            scope = AnalyticsScope.GLOBAL_ADMIN,
            window = AnalyticsTimeWindow.DAYS_30,
            requestedCurrency = "USD",
            isAdminEligible = true,
            isLoading = false,
            isLiveConnected = true,
            errorMessage = null,
            isFr = true,
            nowMillis = fixedNowMillis,
            timeZone = utc
        )

        assertEquals("USD", usdState.waqfSummary.currency)
        assertEquals(40.0, usdState.waqfSummary.totalWaqfInWindow, 0.001)
    }

    @Test
    fun coerceMillisHandlesSecondsMillisStringsAndInvalidValues() {
        assertEquals(1_700_000_000_000L, AnalyticsAggregator.coerceMillis(1_700_000_000L))
        assertEquals(1_700_000_000_123L, AnalyticsAggregator.coerceMillis(1_700_000_000_123L))
        assertEquals(1_700_000_000_000L, AnalyticsAggregator.coerceMillis("1700000000"))
        assertEquals(0L, AnalyticsAggregator.coerceMillis(-5L))
        assertEquals(0L, AnalyticsAggregator.coerceMillis("invalid"))
        assertEquals(0L, AnalyticsAggregator.coerceMillis(null))
        assertEquals(
            IdentityUsageCategory.HALAL_CHECK,
            AnalyticsAggregator.classifyActivity("SCAN", "Certificat halal validé")
        )
    }

    @Test
    fun computeWindowBoundsMatchesComputedChartBuckets() {
        AnalyticsTimeWindow.entries.forEach { window ->
            val (start, end) = AnalyticsAggregator.computeWindowBounds(
                window = window,
                nowMillis = fixedNowMillis,
                timeZone = utc
            )
            val state = AnalyticsAggregator.computeDashboardState(
                raw = AnalyticsRawSnapshot(),
                scope = AnalyticsScope.PERSONAL,
                window = window,
                requestedCurrency = "EUR",
                isAdminEligible = false,
                isLoading = false,
                isLiveConnected = true,
                errorMessage = null,
                isFr = true,
                nowMillis = fixedNowMillis,
                timeZone = utc
            )
            assertEquals(state.buckets.first().startMillis, start)
            assertEquals(state.buckets.last().endMillis, end)
            assertTrue(start < end)
        }
    }
}
