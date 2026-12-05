package com.promoney.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [AccountEntity::class, CategoryEntity::class, TxnEntity::class, OutboxEntity::class, KvEntity::class, LocalNotificationEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao
    abstract fun outbox(): OutboxDao
    abstract fun kv(): KvDao
    abstract fun notifications(): NotificationDao
}

/**
 * v2: transactions.createdAt orders rows entered on the same day. The sync cursor is reset so the
 * next sync re-reads every row once and fills createdAt for rows cached before this version
 * (pending local edits are never overwritten by a pull).
 */
val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN createdAt TEXT")
        db.execSQL("DELETE FROM kv WHERE `key` LIKE 'cursor:%'")
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    /**
     * Local cache + outbox. It lives in app-private storage (excluded from backups);
     * it is wiped on sign-out and on the 10th failed PIN.
     */
    @Provides @Singleton
    fun db(@ApplicationContext c: Context): AppDatabase =
        Room.databaseBuilder(c, AppDatabase::class.java, "promoney.db").addMigrations(MIGRATION_1_2).build()

    @Provides fun ledger(db: AppDatabase) = db.ledger()
    @Provides fun outbox(db: AppDatabase) = db.outbox()
    @Provides fun kv(db: AppDatabase) = db.kv()
    @Provides fun notifications(db: AppDatabase) = db.notifications()
}
