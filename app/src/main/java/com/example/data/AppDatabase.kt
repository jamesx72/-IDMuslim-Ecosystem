package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.security.DatabaseKeyManager
import net.sqlcipher.database.SQLiteDatabase
import net.sqlcipher.database.SQLiteDatabaseHook
import net.sqlcipher.database.SupportFactory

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
        CachedPlaceEntity::class
    ],
    version = 10,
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

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: run {
                    val appContext = context.applicationContext
                    SQLiteDatabase.loadLibs(appContext)
                    val passphrase = DatabaseKeyManager.getPassphrase(appContext)
                    val hook = object : SQLiteDatabaseHook {
                        override fun preKey(database: SQLiteDatabase?) {}
                        override fun postKey(database: SQLiteDatabase?) {
                            try {
                                database?.rawExecSQL("PRAGMA cipher_memory_security = ON;")
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    // Let SupportFactory clear the passphrase after the first open; zeroing it
                    // immediately here wipes the array before Room calls getWritableDatabase().
                    val factory = SupportFactory(passphrase, hook, true)

                    Room.databaseBuilder(
                        appContext,
                        AppDatabase::class.java,
                        "idmuslim_database_secure"
                    )
                        .openHelperFactory(factory)
                        .build()
                        .also { INSTANCE = it }
                }
            }
        }
    }
}
