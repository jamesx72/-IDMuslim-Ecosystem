package com.example.data.tasbih

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class TapResult(
    val updatedCount: Int,
    val completedLap: Boolean,
    val totalLapsForDhikr: Int,
    val targetCount: Int
)

@Dao
interface TasbihDao {

    @Query("SELECT * FROM tasbih_adhkar ORDER BY isCustom ASC, createdAt ASC, id ASC")
    fun observeAllAdhkar(): Flow<List<DhikrEntity>>

    @Query("SELECT * FROM tasbih_adhkar WHERE id = :id LIMIT 1")
    suspend fun getDhikrById(id: Long): DhikrEntity?

    @Query("SELECT COUNT(*) FROM tasbih_adhkar")
    suspend fun countAdhkar(): Int

    @Query("SELECT * FROM tasbih_daily_logs ORDER BY dateKey DESC")
    fun observeAllLogs(): Flow<List<TasbihDailyLogEntity>>

    @Query(
        """
        SELECT dateKey, SUM(count) AS totalCount, SUM(completedLaps) AS totalLaps
        FROM tasbih_daily_logs
        WHERE dateKey >= :sinceDateKey
        GROUP BY dateKey
        ORDER BY dateKey ASC
        """
    )
    fun observeDailyTotalsSince(sinceDateKey: String): Flow<List<DailyTotalRow>>

    @Query("SELECT * FROM tasbih_daily_logs WHERE dateKey = :dateKey AND dhikrId = :dhikrId LIMIT 1")
    suspend fun getDailyLog(dateKey: String, dhikrId: Long): TasbihDailyLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDhikr(dhikr: DhikrEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllAdhkar(adhkar: List<DhikrEntity>)

    @Update
    suspend fun updateDhikr(dhikr: DhikrEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailyLog(log: TasbihDailyLogEntity)

    @Query("UPDATE tasbih_adhkar SET isSelected = (id = :dhikrId)")
    suspend fun selectOnlyDhikr(dhikrId: Long)

    @Query("UPDATE tasbih_adhkar SET targetCount = :targetCount WHERE id = :dhikrId")
    suspend fun updateTargetCount(dhikrId: Long, targetCount: Int)

    @Query("UPDATE tasbih_adhkar SET currentCount = 0 WHERE id = :dhikrId")
    suspend fun resetCurrentCycle(dhikrId: Long)

    @Query("DELETE FROM tasbih_adhkar WHERE id = :dhikrId AND isCustom = 1")
    suspend fun deleteCustomDhikrById(dhikrId: Long)

    @Query("DELETE FROM tasbih_daily_logs WHERE dhikrId = :dhikrId")
    suspend fun deleteLogsForDhikr(dhikrId: Long)

    @Transaction
    suspend fun recordTap(dhikrId: Long, dateKey: String, nowMillis: Long): TapResult? {
        val current = getDhikrById(dhikrId) ?: return null
        val incremented = current.currentCount + 1
        val completedLap = current.targetCount > 0 && incremented >= current.targetCount
        val nextCurrentCount = if (completedLap) 0 else incremented
        val nextLaps = if (completedLap) current.completedLaps + 1 else current.completedLaps
        val nextTotal = current.totalCount + 1L

        updateDhikr(
            current.copy(
                currentCount = nextCurrentCount,
                completedLaps = nextLaps,
                totalCount = nextTotal
            )
        )

        val existingLog = getDailyLog(dateKey, dhikrId)
        val newLog = if (existingLog == null) {
            TasbihDailyLogEntity(
                dateKey = dateKey,
                dhikrId = dhikrId,
                count = 1L,
                completedLaps = if (completedLap) 1 else 0,
                updatedAt = nowMillis
            )
        } else {
            existingLog.copy(
                count = existingLog.count + 1L,
                completedLaps = existingLog.completedLaps + if (completedLap) 1 else 0,
                updatedAt = nowMillis
            )
        }
        upsertDailyLog(newLog)

        return TapResult(
            updatedCount = nextCurrentCount,
            completedLap = completedLap,
            totalLapsForDhikr = nextLaps,
            targetCount = current.targetCount
        )
    }

    @Transaction
    suspend fun undoTap(dhikrId: Long, dateKey: String, nowMillis: Long): Boolean {
        val current = getDhikrById(dhikrId) ?: return false
        if (current.currentCount <= 0) return false

        updateDhikr(
            current.copy(
                currentCount = current.currentCount - 1,
                totalCount = (current.totalCount - 1L).coerceAtLeast(0L)
            )
        )

        val existingLog = getDailyLog(dateKey, dhikrId)
        if (existingLog != null && existingLog.count > 0L) {
            upsertDailyLog(
                existingLog.copy(
                    count = (existingLog.count - 1L).coerceAtLeast(0L),
                    updatedAt = nowMillis
                )
            )
        }
        return true
    }

    @Transaction
    suspend fun deleteCustomDhikrAndCleanup(dhikrId: Long) {
        val target = getDhikrById(dhikrId) ?: return
        if (!target.isCustom) return
        deleteLogsForDhikr(dhikrId)
        deleteCustomDhikrById(dhikrId)
    }
}
