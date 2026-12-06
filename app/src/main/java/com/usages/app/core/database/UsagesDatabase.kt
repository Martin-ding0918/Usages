package com.usages.app.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val accountId: String,
    val providerType: String,
    val label: String,
    val credentialKey: String,
    val customEndpoint: String?,
    val isEnabled: Boolean,
    val sortOrder: Int = 0
)

@Entity(tableName = "quota_snapshots")
data class QuotaSnapshotEntity(
    @PrimaryKey val accountId: String,
    val snapshotJson: String?,
    val lastError: String?,
    val updatedAtEpochMs: Long,
    val lastNotifiedResetEpochMs: Long?,
    val notifiedWindowsJson: String? = null
)

@Entity(
    tableName = "quota_history",
    indices = [Index(value = ["accountId", "windowLabel", "recordedAtEpochMs"])]
)
data class QuotaHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: String,
    val windowLabel: String,
    val usedPercent: Float,
    val resetAtEpochMs: Long? = null,
    val recordedAtEpochMs: Long
)

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE isEnabled = 1 ORDER BY sortOrder ASC, label ASC")
    fun observeEnabled(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE isEnabled = 1 ORDER BY sortOrder ASC, label ASC")
    suspend fun getEnabled(): List<AccountEntity>

    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, label ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM accounts")
    suspend fun getMaxSortOrder(): Int

    @Query("SELECT * FROM accounts WHERE accountId = :id LIMIT 1")
    suspend fun getById(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Query("UPDATE accounts SET sortOrder = :sortOrder WHERE accountId = :accountId")
    suspend fun updateSortOrder(accountId: String, sortOrder: Int)

    @Query("DELETE FROM accounts WHERE accountId = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM accounts")
    suspend fun deleteAll()
}

@Dao
interface QuotaSnapshotDao {
    @Query("SELECT * FROM quota_snapshots")
    fun observeAll(): Flow<List<QuotaSnapshotEntity>>

    @Query("SELECT * FROM quota_snapshots")
    suspend fun getAll(): List<QuotaSnapshotEntity>

    @Query("SELECT * FROM quota_snapshots WHERE accountId = :accountId LIMIT 1")
    suspend fun getByAccountId(accountId: String): QuotaSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: QuotaSnapshotEntity)

    @Query("UPDATE quota_snapshots SET lastNotifiedResetEpochMs = :resetMs WHERE accountId = :accountId")
    suspend fun updateLastNotifiedReset(accountId: String, resetMs: Long)

    @Query("UPDATE quota_snapshots SET notifiedWindowsJson = :notifiedJson WHERE accountId = :accountId")
    suspend fun updateNotifiedWindows(accountId: String, notifiedJson: String)

    @Query("DELETE FROM quota_snapshots WHERE accountId = :accountId")
    suspend fun deleteByAccountId(accountId: String)

    @Query("DELETE FROM quota_snapshots")
    suspend fun deleteAll()
}

@Dao
interface QuotaHistoryDao {
    @Query("SELECT * FROM quota_history ORDER BY recordedAtEpochMs ASC")
    fun observeAll(): Flow<List<QuotaHistoryEntity>>

    @Query("SELECT * FROM quota_history WHERE recordedAtEpochMs >= :sinceEpochMs ORDER BY recordedAtEpochMs ASC")
    fun observeSince(sinceEpochMs: Long): Flow<List<QuotaHistoryEntity>>

    @Query(
        "SELECT * FROM quota_history WHERE accountId = :accountId AND recordedAtEpochMs >= :sinceEpochMs ORDER BY recordedAtEpochMs ASC"
    )
    fun observeForAccountSince(accountId: String, sinceEpochMs: Long): Flow<List<QuotaHistoryEntity>>

    @Query(
        "SELECT * FROM quota_history WHERE accountId = :accountId AND windowLabel = :windowLabel ORDER BY recordedAtEpochMs DESC LIMIT 1"
    )
    suspend fun getLatest(accountId: String, windowLabel: String): QuotaHistoryEntity?

    @Insert
    suspend fun insert(entity: QuotaHistoryEntity)

    @Query("DELETE FROM quota_history WHERE recordedAtEpochMs < :cutoffEpochMs")
    suspend fun pruneOlderThan(cutoffEpochMs: Long)

    @Query("DELETE FROM quota_history WHERE accountId = :accountId")
    suspend fun deleteByAccountId(accountId: String)

    @Query("DELETE FROM quota_history")
    suspend fun deleteAll()
}

data class LegacyRemovedAccount(
    val accountId: String,
    val credentialKey: String
)

@Database(
    entities = [
        AccountEntity::class,
        QuotaSnapshotEntity::class,
        QuotaHistoryEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class UsagesDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun quotaSnapshotDao(): QuotaSnapshotDao
    abstract fun quotaHistoryDao(): QuotaHistoryDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `subscriptions` (
                        `url` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `viaDefaultNode` INTEGER NOT NULL,
                        `lastUpdatedEpochMs` INTEGER,
                        `nodeCount` INTEGER NOT NULL,
                        `lastError` TEXT,
                        PRIMARY KEY(`url`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `subscriptions` (
                        `url`, `name`, `viaDefaultNode`, `lastUpdatedEpochMs`, `nodeCount`, `lastError`
                    )
                    SELECT `subscriptionUrl`, `subscriptionUrl`, 0, NULL, COUNT(*), NULL
                    FROM `proxy_nodes`
                    WHERE `subscriptionUrl` IS NOT NULL AND `subscriptionUrl` != ''
                    GROUP BY `subscriptionUrl`
                    """.trimIndent()
                )
                db.execSQL("ALTER TABLE `quota_snapshots` ADD COLUMN `notifiedWindowsJson` TEXT")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `accounts` ADD COLUMN `sortOrder` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `quota_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `accountId` TEXT NOT NULL,
                        `windowLabel` TEXT NOT NULL,
                        `usedPercent` REAL NOT NULL,
                        `resetAtEpochMs` INTEGER,
                        `recordedAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_quota_history_accountId_windowLabel_recordedAtEpochMs`
                    ON `quota_history` (`accountId`, `windowLabel`, `recordedAtEpochMs`)
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM quota_snapshots WHERE accountId IN (SELECT accountId FROM accounts WHERE providerType = 'ANTIGRAVITY')")
                db.execSQL("DELETE FROM quota_history WHERE accountId IN (SELECT accountId FROM accounts WHERE providerType = 'ANTIGRAVITY')")
                db.execSQL(
                    """
                    CREATE TABLE `accounts_direct` (
                        `accountId` TEXT NOT NULL,
                        `providerType` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `credentialKey` TEXT NOT NULL,
                        `customEndpoint` TEXT,
                        `isEnabled` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`accountId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `accounts_direct` (
                        `accountId`, `providerType`, `label`, `credentialKey`, `customEndpoint`, `isEnabled`, `sortOrder`
                    )
                    SELECT `accountId`, `providerType`, `label`, `credentialKey`, `customEndpoint`, `isEnabled`, `sortOrder`
                    FROM `accounts`
                    WHERE `providerType` != 'ANTIGRAVITY'
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `accounts`")
                db.execSQL("ALTER TABLE `accounts_direct` RENAME TO `accounts`")
                db.execSQL("DROP TABLE IF EXISTS `proxy_nodes`")
                db.execSQL("DROP TABLE IF EXISTS `subscriptions`")
            }
        }

        fun readLegacyAntigravityAccounts(context: Context): List<LegacyRemovedAccount> {
            val file = context.getDatabasePath("usages.db")
            if (!file.exists()) return emptyList()
            return runCatching {
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery(
                        "SELECT accountId, credentialKey FROM accounts WHERE providerType = 'ANTIGRAVITY'",
                        null
                    ).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) {
                                add(LegacyRemovedAccount(cursor.getString(0), cursor.getString(1)))
                            }
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun create(context: Context): UsagesDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                UsagesDatabase::class.java,
                "usages.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
    }
}
