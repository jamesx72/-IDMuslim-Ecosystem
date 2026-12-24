package com.example.data.tasbih

import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class DailyTasbihStat(
    val dateKey: String,
    val dayLabelFr: String,
    val dayLabelEn: String,
    val count: Long,
    val goalMet: Boolean = false
)

data class DhikrShareStat(
    val dhikrId: Long,
    val label: String,
    val count: Long,
    val fraction: Float
)

data class TasbihAnalyticsSummary(
    val todayTotal: Long = 0L,
    val weekTotal: Long = 0L,
    val lifetimeTotal: Long = 0L,
    val totalLaps: Int = 0,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val goalStreakDays: Int = 0,
    val bestGoalStreakDays: Int = 0,
    val isTodayGoalMet: Boolean = false,
    val remainingToGoal: Long = 0L,
    val daysGoalMetLast7: Int = 0,
    val goalCompletionRate7Days: Float = 0f,
    val dailyAverage7Days: Float = 0f,
    val last7Days: List<DailyTasbihStat> = emptyList(),
    val dhikrBreakdown: List<DhikrShareStat> = emptyList()
)

object TasbihAnalyticsCalculator {

    private val DAY_KEYS_FR = mapOf(
        Calendar.MONDAY to "Lun",
        Calendar.TUESDAY to "Mar",
        Calendar.WEDNESDAY to "Mer",
        Calendar.THURSDAY to "Jeu",
        Calendar.FRIDAY to "Ven",
        Calendar.SATURDAY to "Sam",
        Calendar.SUNDAY to "Dim"
    )

    private val DAY_KEYS_EN = mapOf(
        Calendar.MONDAY to "Mon",
        Calendar.TUESDAY to "Tue",
        Calendar.WEDNESDAY to "Wed",
        Calendar.THURSDAY to "Thu",
        Calendar.FRIDAY to "Fri",
        Calendar.SATURDAY to "Sat",
        Calendar.SUNDAY to "Sun"
    )

    fun dateKeyFor(timeMillis: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance().apply { timeInMillis = timeMillis }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun dateKeyDaysAgo(daysAgo: Int, baseMillis: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance().apply {
            timeInMillis = baseMillis
            add(Calendar.DAY_OF_YEAR, -daysAgo)
        }
        return dateKeyFor(cal.timeInMillis)
    }

    fun computeSummary(
        adhkar: List<DhikrEntity>,
        logs: List<TasbihDailyLogEntity>,
        baseMillis: Long = System.currentTimeMillis(),
        dailyGoal: Int = 100
    ): TasbihAnalyticsSummary {
        val safeGoal = dailyGoal.coerceAtLeast(1).toLong()
        val totalsByDate = mutableMapOf<String, Long>()
        for (log in logs) {
            if (log.count > 0L) {
                totalsByDate[log.dateKey] = (totalsByDate[log.dateKey] ?: 0L) + log.count
            }
        }

        val todayKey = dateKeyFor(baseMillis)
        val todayTotal = totalsByDate[todayKey] ?: 0L
        val isTodayGoalMet = todayTotal >= safeGoal
        val remainingToGoal = (safeGoal - todayTotal).coerceAtLeast(0L)

        val last7Days = (6 downTo 0).map { offset ->
            val cal = Calendar.getInstance().apply {
                timeInMillis = baseMillis
                add(Calendar.DAY_OF_YEAR, -offset)
            }
            val key = dateKeyFor(cal.timeInMillis)
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val dayCount = totalsByDate[key] ?: 0L
            DailyTasbihStat(
                dateKey = key,
                dayLabelFr = DAY_KEYS_FR[dow] ?: "",
                dayLabelEn = DAY_KEYS_EN[dow] ?: "",
                count = dayCount,
                goalMet = dayCount >= safeGoal
            )
        }

        val weekTotal = last7Days.sumOf { it.count }
        val dailyAverage7Days = weekTotal / 7f
        val daysGoalMetLast7 = last7Days.count { it.goalMet }
        val goalCompletionRate7Days = (daysGoalMetLast7 / 7f).coerceIn(0f, 1f)

        val lifetimeTotal = adhkar.sumOf { it.totalCount }.coerceAtLeast(logs.sumOf { it.count })
        val totalLaps = adhkar.sumOf { it.completedLaps }

        val activeDates = totalsByDate.filterValues { it > 0L }.keys
        val currentStreak = computeCurrentStreak(activeDates, baseMillis)
        val longestStreak = computeLongestStreak(activeDates)

        val goalMetDates = totalsByDate.filterValues { it >= safeGoal }.keys
        val goalStreakDays = computeCurrentStreak(goalMetDates, baseMillis)
        val bestGoalStreakDays = computeLongestStreak(goalMetDates)

        val breakdownBase = adhkar.filter { it.totalCount > 0L }.sortedByDescending { it.totalCount }
        val totalForShares = breakdownBase.sumOf { it.totalCount }.coerceAtLeast(1L)
        val breakdown = breakdownBase.take(5).map { dhikr ->
            DhikrShareStat(
                dhikrId = dhikr.id,
                label = dhikr.transliteration,
                count = dhikr.totalCount,
                fraction = (dhikr.totalCount.toFloat() / totalForShares.toFloat()).coerceIn(0f, 1f)
            )
        }

        return TasbihAnalyticsSummary(
            todayTotal = todayTotal,
            weekTotal = weekTotal,
            lifetimeTotal = lifetimeTotal,
            totalLaps = totalLaps,
            currentStreakDays = currentStreak,
            longestStreakDays = longestStreak,
            goalStreakDays = goalStreakDays,
            bestGoalStreakDays = bestGoalStreakDays,
            isTodayGoalMet = isTodayGoalMet,
            remainingToGoal = remainingToGoal,
            daysGoalMetLast7 = daysGoalMetLast7,
            goalCompletionRate7Days = goalCompletionRate7Days,
            dailyAverage7Days = dailyAverage7Days,
            last7Days = last7Days,
            dhikrBreakdown = breakdown
        )
    }

    private fun computeCurrentStreak(activeDates: Set<String>, baseMillis: Long): Int {
        if (activeDates.isEmpty()) return 0
        val todayKey = dateKeyFor(baseMillis)
        val yesterdayKey = dateKeyDaysAgo(1, baseMillis)
        val startOffset = when {
            activeDates.contains(todayKey) -> 0
            activeDates.contains(yesterdayKey) -> 1
            else -> return 0
        }
        var streak = 0
        var offset = startOffset
        while (activeDates.contains(dateKeyDaysAgo(offset, baseMillis))) {
            streak++
            offset++
        }
        return streak
    }

    private fun computeLongestStreak(activeDates: Set<String>): Int {
        if (activeDates.isEmpty()) return 0
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val sortedDays = activeDates.mapNotNull { key ->
            parser.parse(key)?.time?.let { it / 86_400_000L }
        }.distinct().sorted()
        if (sortedDays.isEmpty()) return 0

        var best = 1
        var run = 1
        for (i in 1 until sortedDays.size) {
            if (sortedDays[i] - sortedDays[i - 1] == 1L) {
                run++
                if (run > best) best = run
            } else {
                run = 1
            }
        }
        return best
    }
}

class TasbihRepository(private val tasbihDao: TasbihDao) {

    val allAdhkar: Flow<List<DhikrEntity>> = tasbihDao.observeAllAdhkar()

    val allLogs: Flow<List<TasbihDailyLogEntity>> = tasbihDao.observeAllLogs()

    suspend fun ensureDefaultAdhkarSeeded() {
        if (tasbihDao.countAdhkar() > 0) return
        val baseTime = System.currentTimeMillis()
        val defaults = listOf(
            DhikrEntity(
                arabic = "سُبْحَانَ اللَّهِ",
                transliteration = "SubhanAllah",
                translationFr = "Gloire à Allah",
                translationEn = "Glory be to Allah",
                targetCount = 33,
                isSelected = true,
                createdAt = baseTime
            ),
            DhikrEntity(
                arabic = "الْحَمْدُ لِلَّهِ",
                transliteration = "Alhamdulillah",
                translationFr = "Louange à Allah",
                translationEn = "All praise is due to Allah",
                targetCount = 33,
                createdAt = baseTime + 1
            ),
            DhikrEntity(
                arabic = "اللَّهُ أَكْبَرُ",
                transliteration = "Allahu Akbar",
                translationFr = "Allah est le plus Grand",
                translationEn = "Allah is the Greatest",
                targetCount = 34,
                createdAt = baseTime + 2
            ),
            DhikrEntity(
                arabic = "أَسْتَغْفِرُ اللَّهَ الْعَظِيمَ",
                transliteration = "Astaghfirullah",
                translationFr = "Je demande pardon à Allah le Très-Grand",
                translationEn = "I seek forgiveness from Allah the Almighty",
                targetCount = 100,
                createdAt = baseTime + 3
            ),
            DhikrEntity(
                arabic = "لَا إِلٰهَ إِلَّا اللَّهُ وَحْدَهُ لَا شَرِيكَ لَهُ",
                transliteration = "La ilaha illallah",
                translationFr = "Nulle divinité sauf Allah, l'Unique sans associé",
                translationEn = "There is no deity except Allah, alone without partner",
                targetCount = 100,
                createdAt = baseTime + 4
            ),
            DhikrEntity(
                arabic = "اللَّهُمَّ صَلِّ عَلَى مُحَمَّدٍ",
                transliteration = "Salawat",
                translationFr = "Prières et paix sur le Prophète ﷺ",
                translationEn = "Peace and blessings upon the Prophet ﷺ",
                targetCount = 100,
                createdAt = baseTime + 5
            )
        )
        tasbihDao.insertAllAdhkar(defaults)
    }

    suspend fun recordTap(dhikrId: Long): TapResult? {
        val now = System.currentTimeMillis()
        return tasbihDao.recordTap(dhikrId, TasbihAnalyticsCalculator.dateKeyFor(now), now)
    }

    suspend fun undoTap(dhikrId: Long): Boolean {
        val now = System.currentTimeMillis()
        return tasbihDao.undoTap(dhikrId, TasbihAnalyticsCalculator.dateKeyFor(now), now)
    }

    suspend fun resetCurrentCycle(dhikrId: Long) {
        tasbihDao.resetCurrentCycle(dhikrId)
    }

    suspend fun selectDhikr(dhikrId: Long) {
        tasbihDao.selectOnlyDhikr(dhikrId)
    }

    suspend fun updateTarget(dhikrId: Long, targetCount: Int) {
        tasbihDao.updateTargetCount(dhikrId, targetCount.coerceAtLeast(0))
    }

    suspend fun addCustomDhikr(
        arabic: String,
        transliteration: String,
        translationFr: String,
        translationEn: String,
        targetCount: Int
    ): Long {
        val cleanTranslit = transliteration.trim()
        val cleanArabic = arabic.trim().ifBlank { cleanTranslit }
        val cleanFr = translationFr.trim().ifBlank { translationEn.trim() }
        val cleanEn = translationEn.trim().ifBlank { cleanFr }
        val newId = tasbihDao.insertDhikr(
            DhikrEntity(
                arabic = cleanArabic,
                transliteration = cleanTranslit,
                translationFr = cleanFr,
                translationEn = cleanEn,
                targetCount = targetCount.coerceAtLeast(0),
                isCustom = true,
                isSelected = true,
                createdAt = System.currentTimeMillis()
            )
        )
        tasbihDao.selectOnlyDhikr(newId)
        return newId
    }

    suspend fun updateDhikr(
        dhikr: DhikrEntity,
        arabic: String,
        transliteration: String,
        translationFr: String,
        translationEn: String,
        targetCount: Int
    ) {
        val cleanTranslit = transliteration.trim()
        val cleanArabic = arabic.trim().ifBlank { cleanTranslit }
        val cleanFr = translationFr.trim().ifBlank { translationEn.trim() }
        val cleanEn = translationEn.trim().ifBlank { cleanFr }
        tasbihDao.updateDhikr(
            dhikr.copy(
                arabic = cleanArabic,
                transliteration = cleanTranslit,
                translationFr = cleanFr,
                translationEn = cleanEn,
                targetCount = targetCount.coerceAtLeast(0)
            )
        )
    }

    suspend fun deleteCustomDhikr(dhikrId: Long) {
        tasbihDao.deleteCustomDhikrAndCleanup(dhikrId)
    }
}
