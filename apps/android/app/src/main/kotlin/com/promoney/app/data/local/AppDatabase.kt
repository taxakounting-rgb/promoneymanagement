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
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao
    abstract fun outbox(): OutboxDao
    abstract fun kv(): KvDao
    abstract fun notifications(): NotificationDao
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
        Room.databaseBuilder(c, AppDatabase::class.java, "promoney.db").build()

    @Provides fun ledger(db: AppDatabase) = db.ledger()
    @Provides fun outbox(db: AppDatabase) = db.outbox()
    @Provides fun kv(db: AppDatabase) = db.kv()
    @Provides fun notifications(db: AppDatabase) = db.notifications()
}
