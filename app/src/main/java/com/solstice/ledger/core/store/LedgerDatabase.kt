package com.solstice.ledger.core.store

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ExpenseEntity::class,
        TransactionEvidenceEntity::class,
        NotificationDedupEntity::class,
        FailedNotificationEntity::class,
        UserMemoryEntity::class
    ],
    version = 6,
    exportSchema = true
)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun expenseDao(): ExpenseDao
    abstract fun evidenceDao(): TransactionEvidenceDao
    abstract fun dedupDao(): NotificationDedupDao
    abstract fun failedNotificationDao(): FailedNotificationDao
    abstract fun userMemoryDao(): UserMemoryDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE expenses ADD COLUMN transaction_type TEXT NOT NULL DEFAULT 'EXPENSE'"
                )
                db.execSQL(
                    "ALTER TABLE transaction_evidences ADD COLUMN transaction_type TEXT NOT NULL DEFAULT 'EXPENSE'"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE expenses ADD COLUMN purchase_platform TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE transaction_evidences ADD COLUMN purchase_platform TEXT NOT NULL DEFAULT ''"
                )
                // 旧版仅有 payment_channel（无 funding_account）的记录平滑迁移到 funding_account（支付方式）
                db.execSQL(
                    """
                    UPDATE expenses
                    SET funding_account = CASE
                        WHEN payment_channel = '微信支付' THEN '微信零钱'
                        WHEN payment_channel = '支付宝' THEN '支付宝余额'
                        ELSE payment_channel
                    END
                    WHERE funding_account = '' AND payment_channel != ''
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    UPDATE transaction_evidences
                    SET funding_account = CASE
                        WHEN payment_channel = '微信支付' THEN '微信零钱'
                        WHEN payment_channel = '支付宝' THEN '支付宝余额'
                        ELSE payment_channel
                    END
                    WHERE funding_account = '' AND payment_channel != ''
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE expenses ADD COLUMN is_refunded INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE expenses ADD COLUMN refunded_amount_minor INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS user_memories (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        memory_type TEXT NOT NULL,
                        match_key TEXT NOT NULL,
                        value_primary TEXT NOT NULL,
                        value_secondary TEXT NOT NULL DEFAULT '',
                        hit_count INTEGER NOT NULL DEFAULT 1,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_user_memories_memory_type_match_key ON user_memories (memory_type, match_key)"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE failed_notifications ADD COLUMN source_type TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE failed_notifications SET source_type = 'SMS' WHERE package_name = 'system.sms' AND source_type = ''")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transaction_evidences ADD COLUMN verified_original_minor INTEGER")
                db.execSQL("ALTER TABLE transaction_evidences ADD COLUMN time_reliable INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var instance: LedgerDatabase? = null

        fun getInstance(context: Context): LedgerDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LedgerDatabase::class.java,
                    "ledger_pulse.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
