package com.example.data.tasbih

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "tasbih_adhkar")
data class DhikrEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val arabic: String,
    val transliteration: String,
    val translationFr: String,
    val translationEn: String,
    val targetCount: Int = 33,
    val currentCount: Int = 0,
    val completedLaps: Int = 0,
    val totalCount: Long = 0L,
    val isCustom: Boolean = false,
    val isSelected: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "tasbih_daily_logs",
    primaryKeys = ["dateKey", "dhikrId"],
    indices = [
        Index(value = ["dateKey"]),
        Index(value = ["dhikrId"])
    ]
)
data class TasbihDailyLogEntity(
    val dateKey: String, // ISO local date: YYYY-MM-DD
    val dhikrId: Long,
    val count: Long,
    val completedLaps: Int,
    val updatedAt: Long = System.currentTimeMillis()
)

data class DailyTotalRow(
    val dateKey: String,
    val totalCount: Long,
    val totalLaps: Int
)

data class DhikrBreakdownRow(
    val dhikrId: Long,
    val totalCount: Long
)
