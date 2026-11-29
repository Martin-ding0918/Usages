package com.usages.app.core.database

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "proxy_nodes")
data class ProxyNodeEntity(
    @PrimaryKey val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val rawUri: String,
    val singBoxOutboundJson: String,
    val subscriptionUrl: String?,
    val isDefault: Boolean,
    val lastLatencyMs: Int?
)

@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey val url: String,
    val name: String,
    val viaDefaultNode: Boolean,
    val lastUpdatedEpochMs: Long?,
    val nodeCount: Int,
    val lastError: String?
)

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val accountId: String,
    val providerType: String,
    val label: String,
    val routePolicyJson: String,
    val credentialKey: String,
    val customEndpoint: String?,
    val isEnabled: Boolean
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

@Dao
interface ProxyNodeDao {
    @Query("SELECT * FROM proxy_nodes ORDER BY isDefault DESC, COALESCE(lastLatencyMs, 999999) ASC")
    fun observeAll(): Flow<List<ProxyNodeEntity>>

    @Query("SELECT * FROM proxy_nodes ORDER BY isDefault DESC, COALESCE(lastLatencyMs, 999999) ASC")
    suspend fun getAll(): List<ProxyNodeEntity>

    @Query("SELECT * FROM proxy_nodes WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProxyNodeEntity?

    @Query("SELECT * FROM proxy_nodes WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefault(): ProxyNodeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(nodes: List<ProxyNodeEntity>)

    @Query("UPDATE proxy_nodes SET isDefault = CASE WHEN id = :nodeId THEN 1 ELSE 0 END")
    suspend fun setDefaultNode(nodeId: String)

    @Query("UPDATE proxy_nodes SET lastLatencyMs = :latencyMs WHERE id = :nodeId")
    suspend fun updateLatency(nodeId: String, latencyMs: Int?)

    @Query("DELETE FROM proxy_nodes WHERE id = :nodeId")
    suspend fun deleteById(nodeId: String)

    @Query("DELETE FROM proxy_nodes WHERE subscriptionUrl = :url")
    suspend fun deleteBySubscription(url: String)
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY COALESCE(lastUpdatedEpochMs, 0) DESC, name ASC")
    fun observeAll(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions")
    suspend fun getAll(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(subscription: SubscriptionEntity)

    @Query("DELETE FROM subscriptions WHERE url = :url")
    suspend fun deleteByUrl(url: String)
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE isEnabled = 1 ORDER BY label ASC")
    fun observeEnabled(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE isEnabled = 1")
    suspend fun getEnabled(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE accountId = :id LIMIT 1")
    suspend fun getById(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE accountId = :id")
    suspend fun deleteById(id: String)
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
}

@Database(
    entities = [
        ProxyNodeEntity::class,
        SubscriptionEntity::class,
        AccountEntity::class,
        QuotaSnapshotEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class UsagesDatabase : RoomDatabase() {
    abstract fun proxyNodeDao(): ProxyNodeDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun accountDao(): AccountDao
    abstract fun quotaSnapshotDao(): QuotaSnapshotDao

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

        fun create(context: Context): UsagesDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                UsagesDatabase::class.java,
                "usages.db"
            )
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
