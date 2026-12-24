package com.example

import com.example.data.tasbih.DhikrEntity
import com.example.data.tasbih.TasbihAnalyticsCalculator
import com.example.data.tasbih.TasbihDailyLogEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TasbihAnalyticsTest {

    private fun millisFor(year: Int, monthZeroBased: Int, day: Int): Long {
        return Calendar.getInstance().apply {
            set(year, monthZeroBased, day, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun emptyDatabaseProducesZeroedSummaryWithSevenDayBuckets() {
        val base = millisFor(2026, Calendar.DECEMBER, 24)
        val summary = TasbihAnalyticsCalculator.computeSummary(emptyList(), emptyList(), base)

        assertEquals(0L, summary.todayTotal)
        assertEquals(0L, summary.weekTotal)
        assertEquals(0L, summary.lifetimeTotal)
        assertEquals(0, summary.currentStreakDays)
        assertEquals(0, summary.longestStreakDays)
        assertEquals(7, summary.last7Days.size)
        assertTrue(summary.dhikrBreakdown.isEmpty())
    }

    @Test
    fun computesStreaksTotalsAndBreakdownAccurately() {
        val base = millisFor(2026, Calendar.DECEMBER, 24)
        val d0 = TasbihAnalyticsCalculator.dateKeyDaysAgo(0, base)
        val d1 = TasbihAnalyticsCalculator.dateKeyDaysAgo(1, base)
        val d2 = TasbihAnalyticsCalculator.dateKeyDaysAgo(2, base)
        val d5 = TasbihAnalyticsCalculator.dateKeyDaysAgo(5, base)
        val d6 = TasbihAnalyticsCalculator.dateKeyDaysAgo(6, base)
        val d7 = TasbihAnalyticsCalculator.dateKeyDaysAgo(7, base)
        val d8 = TasbihAnalyticsCalculator.dateKeyDaysAgo(8, base)
        val d9 = TasbihAnalyticsCalculator.dateKeyDaysAgo(9, base)

        val adhkar = listOf(
            DhikrEntity(
                id = 1L,
                arabic = "سُبْحَانَ اللَّهِ",
                transliteration = "SubhanAllah",
                translationFr = "Gloire à Allah",
                translationEn = "Glory be to Allah",
                targetCount = 33,
                completedLaps = 3,
                totalCount = 300L
            ),
            DhikrEntity(
                id = 2L,
                arabic = "الْحَمْدُ لِلَّهِ",
                transliteration = "Alhamdulillah",
                translationFr = "Louange à Allah",
                translationEn = "Praise be to Allah",
                targetCount = 33,
                completedLaps = 2,
                totalCount = 100L
            )
        )

        val logs = listOf(
            TasbihDailyLogEntity(d0, 1L, 66L, 2),
            TasbihDailyLogEntity(d0, 2L, 34L, 1),
            TasbihDailyLogEntity(d1, 1L, 33L, 1),
            TasbihDailyLogEntity(d2, 2L, 66L, 2),
            // Gap at d3, d4 — older 5-day streak (d5..d9)
            TasbihDailyLogEntity(d5, 1L, 40L, 1),
            TasbihDailyLogEntity(d6, 1L, 40L, 1),
            TasbihDailyLogEntity(d7, 1L, 40L, 1),
            TasbihDailyLogEntity(d8, 1L, 40L, 1),
            TasbihDailyLogEntity(d9, 1L, 41L, 1)
        )

        val summary = TasbihAnalyticsCalculator.computeSummary(adhkar, logs, base)

        assertEquals(100L, summary.todayTotal)
        assertEquals(66L + 34L + 33L + 66L + 40L + 40L, summary.weekTotal)
        assertEquals(400L, summary.lifetimeTotal)
        assertEquals(5, summary.totalLaps)
        assertEquals(3, summary.currentStreakDays)
        assertEquals(5, summary.longestStreakDays)
        assertEquals(2, summary.dhikrBreakdown.size)
        assertEquals("SubhanAllah", summary.dhikrBreakdown.first().label)
        assertEquals(0.75f, summary.dhikrBreakdown.first().fraction, 0.001f)
    }

    @Test
    fun streakRemainsActiveWhenYesterdayWasLoggedButNotToday() {
        val base = millisFor(2026, Calendar.DECEMBER, 24)
        val logs = listOf(
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(1, base), 1L, 33L, 1),
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(2, base), 1L, 33L, 1)
        )

        val summary = TasbihAnalyticsCalculator.computeSummary(emptyList(), logs, base)
        assertEquals(0L, summary.todayTotal)
        assertEquals(2, summary.currentStreakDays)
    }

    @Test
    fun computesGoalStreaksAndCompletionRateCorrectly() {
        val base = millisFor(2026, Calendar.DECEMBER, 24)
        val logs = listOf(
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(0, base), 1L, 120L, 3), // met (goal 100)
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(1, base), 1L, 100L, 3), // met
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(2, base), 1L, 50L, 1),  // partial (breaks goal streak!)
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(3, base), 1L, 110L, 3), // met
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(4, base), 1L, 105L, 3), // met
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(5, base), 1L, 100L, 3)  // met
        )

        val summary = TasbihAnalyticsCalculator.computeSummary(
            adhkar = emptyList(),
            logs = logs,
            baseMillis = base,
            dailyGoal = 100
        )

        assertTrue(summary.isTodayGoalMet)
        assertEquals(0L, summary.remainingToGoal)
        assertEquals(6, summary.currentStreakDays) // all 6 days had activity > 0
        assertEquals(2, summary.goalStreakDays)    // only d0 and d1 hit >= 100
        assertEquals(3, summary.bestGoalStreakDays) // d3..d5 hit >= 100
        assertEquals(5, summary.daysGoalMetLast7)
        assertEquals(5f / 7f, summary.goalCompletionRate7Days, 0.001f)
    }

    @Test
    fun remainingToGoalTracksUnfinishedDailyTarget() {
        val base = millisFor(2026, Calendar.DECEMBER, 24)
        val logs = listOf(
            TasbihDailyLogEntity(TasbihAnalyticsCalculator.dateKeyDaysAgo(0, base), 1L, 33L, 1)
        )

        val summary = TasbihAnalyticsCalculator.computeSummary(emptyList(), logs, base, dailyGoal = 100)
        assertEquals(67L, summary.remainingToGoal)
        assertEquals(false, summary.isTodayGoalMet)
        assertEquals(0, summary.goalStreakDays)
        assertEquals(1, summary.currentStreakDays)
    }
}
