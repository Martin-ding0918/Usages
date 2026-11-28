package com.usages.app.core.database

import android.content.Context
import androidx.room.*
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
    val lastNotifiedResetEpochMs: Long?
)

@Dao
interface ProxyNodeDao {
    @Query("SELECT * FROM proxy_nodes ORDER BY isDefault DESC, COALESCE(lastLatencyMs, 999999) ASC")
    fun observeAll(): Flow<List<ProxyNodeEntity>>

    @Query("SELECT * FROM proxy_nodes")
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

    @Query("DELETE FROM quota_snapshots WHERE accountId = :accountId")
    suspend fun deleteByAccountId(accountId: String)
}

@Database(
    entities = [ProxyNodeEntity::class, AccountEntity::class, QuotaSnapshotEntity::class],
    version = 1,
    exportSchema = false
)
abstract class UsagesDatabase : RoomDatabase() {
    abstract fun proxyNodeDao(): ProxyNodeDao
    abstract fun accountDao(): AccountDao
    abstract fun quotaSnapshotDao(): QuotaSnapshotDao

    companion object {
        fun create(context: Context): UsagesDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                UsagesDatabase::class.java,
                "usages.db"
            ).build()
    }
}
