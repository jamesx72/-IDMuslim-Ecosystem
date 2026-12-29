package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.tasbih.DhikrEntity
import com.example.data.tasbih.TasbihDao
import com.example.data.tasbih.TasbihDailyLogEntity
import com.example.security.DatabaseKeyManager
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        EventEntity::class,
        TicketEntity::class,
        WaitlistEntity::class,
        ActivityLogEntity::class,
        CommunityPostEntity::class,
        UserProfileEntity::class,
        DocumentEntity::class,
        MosqueSearchEntity::class,
        CachedPlaceEntity::class,
        DhikrEntity::class,
        TasbihDailyLogEntity::class
    ],
    version = 11,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun eventDao(): EventDao
    abstract fun activityLogDao(): ActivityLogDao
    abstract fun communityPostDao(): CommunityPostDao
    abstract fun userProfileDao(): UserProfileDao
    abstract fun documentDao(): DocumentDao
    abstract fun mosqueSearchDao(): MosqueSearchDao
    abstract fun cachedPlaceDao(): CachedPlaceDao
    abstract fun tasbihDao(): TasbihDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tasbih_adhkar` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `arabic` TEXT NOT NULL,
                        `transliteration` TEXT NOT NULL,
                        `translationFr` TEXT NOT NULL,
                        `translationEn` TEXT NOT NULL,
                        `targetCount` INTEGER NOT NULL,
                        `currentCount` INTEGER NOT NULL,
                        `completedLaps` INTEGER NOT NULL,
                        `totalCount` INTEGER NOT NULL,
                        `isCustom` INTEGER NOT NULL,
                        `isSelected` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tasbih_daily_logs` (
                        `dateKey` TEXT NOT NULL,
                        `dhikrId` INTEGER NOT NULL,
                        `count` INTEGER NOT NULL,
                        `completedLaps` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`dateKey`, `dhikrId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasbih_daily_logs_dateKey` ON `tasbih_daily_logs` (`dateKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasbih_daily_logs_dhikrId` ON `tasbih_daily_logs` (`dhikrId`)")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: run {
                    val appContext = context.applicationContext
                    System.loadLibrary("sqlcipher")
                    val passphrase = DatabaseKeyManager.getPassphrase(appContext)
                    val hook = object : SQLiteDatabaseHook {
                        override fun preKey(connection: SQLiteConnection) {}
                        override fun postKey(connection: SQLiteConnection) {
                            try {
                                connection.execute("PRAGMA cipher_memory_security = ON;", null, null)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    // Let SupportOpenHelperFactory clear the passphrase after the first open; zeroing it
                    // immediately here wipes the array before Room calls getWritableDatabase().
                    val factory = SupportOpenHelperFactory(passphrase, hook, true)

                    Room.databaseBuilder(
                        appContext,
                        AppDatabase::class.java,
                        "idmuslim_database_secure"
                    )
                        .addMigrations(MIGRATION_10_11)
                        .openHelperFactory(factory)
                        .build()
                        .also { INSTANCE = it }
                }
            }
        }
    }
}
