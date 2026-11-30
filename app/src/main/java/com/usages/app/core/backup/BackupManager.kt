package com.usages.app.core.backup

import androidx.room.withTransaction
import com.usages.app.BuildConfig
import com.usages.app.core.database.*
import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.ProviderType
import com.usages.app.core.model.ProxyNode
import com.usages.app.core.model.RoutePolicy
import com.usages.app.core.model.SubscriptionSource
import com.usages.app.core.security.CredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class RestoreMode {
    MERGE,
    REPLACE
}

data class BackupPreview(
    val exportedAtEpochMs: Long,
    val appVersion: String,
    val accountCount: Int,
    val nodeCount: Int,
    val subscriptionCount: Int,
    val payload: UsagesBackupPayload
)

data class RestoreSummary(
    val accountsRestored: Int,
    val nodesRestored: Int,
    val subscriptionsRestored: Int
)

class BackupManager(
    private val database: UsagesDatabase,
    private val credentialStore: CredentialStore,
    private val repository: UsagesRepository,
    private val onAccountCleared: (String) -> Unit = {}
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun exportEncryptedBackup(passphrase: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val settings = repository.settingsFlow.first()
            val subscriptions = database.subscriptionDao().getAll().map {
                SubscriptionSource(
                    url = it.url,
                    name = it.name,
                    viaDefaultNode = it.viaDefaultNode,
                    lastUpdatedEpochMs = it.lastUpdatedEpochMs,
                    nodeCount = it.nodeCount,
                    lastError = it.lastError
                )
            }
            val nodes = database.proxyNodeDao().getAll().map {
                ProxyNode(
                    id = it.id,
                    name = it.name,
                    protocol = it.protocol,
                    host = it.host,
                    port = it.port,
                    rawUri = it.rawUri,
                    singBoxOutboundJson = it.singBoxOutboundJson,
                    subscriptionUrl = it.subscriptionUrl,
                    isDefault = it.isDefault,
                    lastLatencyMs = it.lastLatencyMs
                )
            }
            val accountEntities = database.accountDao().getAll()
            val accounts = accountEntities.mapNotNull { entity ->
                val secret = credentialStore.readSecret(entity.credentialKey) ?: return@mapNotNull null
                val config = AccountConfig(
                    accountId = entity.accountId,
                    providerType = ProviderType.valueOf(entity.providerType),
                    label = entity.label,
                    routePolicy = runCatching { json.decodeFromString<RoutePolicy>(entity.routePolicyJson) }
                        .getOrDefault(RoutePolicy.DefaultNode),
                    credentialKey = entity.credentialKey,
                    customEndpoint = entity.customEndpoint,
                    isEnabled = entity.isEnabled,
                    sortOrder = entity.sortOrder
                )
                BackupAccountItem(config = config, credential = secret)
            }

            val payload = UsagesBackupPayload(
                exportedAtEpochMs = System.currentTimeMillis(),
                appVersion = BuildConfig.VERSION_NAME,
                settings = settings,
                subscriptions = subscriptions,
                nodes = nodes,
                accounts = accounts
            )
            BackupCrypto.encrypt(payload, passphrase)
        }
    }

    suspend fun inspectBackup(rawBytes: ByteArray, passphrase: String): Result<BackupPreview> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = BackupCrypto.decrypt(rawBytes, passphrase)
                BackupPreview(
                    exportedAtEpochMs = payload.exportedAtEpochMs,
                    appVersion = payload.appVersion,
                    accountCount = payload.accounts.size,
                    nodeCount = payload.nodes.size,
                    subscriptionCount = payload.subscriptions.size,
                    payload = payload
                )
            }
        }

    suspend fun restoreBackup(payload: UsagesBackupPayload, mode: RestoreMode): Result<RestoreSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                val accountDao = database.accountDao()
                val snapshotDao = database.quotaSnapshotDao()
                val historyDao = database.quotaHistoryDao()
                val nodeDao = database.proxyNodeDao()
                val subscriptionDao = database.subscriptionDao()

                val previousAccounts = if (mode == RestoreMode.REPLACE) accountDao.getAll() else emptyList()
                val existingById = if (mode == RestoreMode.MERGE) {
                    accountDao.getAll().associateBy { it.accountId }
                } else {
                    emptyMap()
                }

                // Resolve credential keys and persist new/updated secrets first so a Keystore
                // failure never leaves the database partially wiped.
                val resolvedCredKeys = payload.accounts.map { item ->
                    val existing = existingById[item.config.accountId]
                    existing?.credentialKey ?: item.config.credentialKey.ifBlank {
                        "cred_${item.config.accountId}"
                    }
                }
                payload.accounts.forEachIndexed { idx, item ->
                    credentialStore.saveSecret(resolvedCredKeys[idx], item.credential)
                }

                database.withTransaction {
                    if (mode == RestoreMode.REPLACE) {
                        accountDao.deleteAll()
                        snapshotDao.deleteAll()
                        historyDao.deleteAll()
                        nodeDao.deleteAll()
                        subscriptionDao.deleteAll()
                    }

                    // Restore subscriptions
                    if (payload.subscriptions.isNotEmpty()) {
                        subscriptionDao.upsertAll(
                            payload.subscriptions.map { sub ->
                                SubscriptionEntity(
                                    url = sub.url,
                                    name = sub.name,
                                    viaDefaultNode = sub.viaDefaultNode,
                                    lastUpdatedEpochMs = sub.lastUpdatedEpochMs,
                                    nodeCount = sub.nodeCount,
                                    lastError = sub.lastError
                                )
                            }
                        )
                    }

                    // Restore proxy nodes (preserve existing default in MERGE mode if already set)
                    if (payload.nodes.isNotEmpty()) {
                        val existingDefault = if (mode == RestoreMode.MERGE) nodeDao.getDefault() else null
                        val nodeEntities = payload.nodes.map { n ->
                            ProxyNodeEntity(
                                id = n.id,
                                name = n.name,
                                protocol = n.protocol,
                                host = n.host,
                                port = n.port,
                                rawUri = n.rawUri,
                                singBoxOutboundJson = n.singBoxOutboundJson,
                                subscriptionUrl = n.subscriptionUrl,
                                isDefault = if (existingDefault != null) false else n.isDefault,
                                lastLatencyMs = n.lastLatencyMs
                            )
                        }
                        nodeDao.upsertAll(nodeEntities)
                    }

                    // Restore accounts
                    var nextSortOrder = if (mode == RestoreMode.MERGE) accountDao.getMaxSortOrder() + 1 else 0
                    payload.accounts.forEachIndexed { idx, item ->
                        val existing = existingById[item.config.accountId]
                        val credKey = resolvedCredKeys[idx]
                        val sortOrder = when {
                            mode == RestoreMode.REPLACE -> item.config.sortOrder
                            existing != null -> existing.sortOrder
                            else -> nextSortOrder++
                        }
                        accountDao.upsert(
                            AccountEntity(
                                accountId = item.config.accountId,
                                providerType = item.config.providerType.name,
                                label = item.config.label,
                                routePolicyJson = json.encodeToString(item.config.routePolicy),
                                credentialKey = credKey,
                                customEndpoint = item.config.customEndpoint,
                                isEnabled = item.config.isEnabled,
                                sortOrder = sortOrder
                            )
                        )
                    }
                }

                // Clean up obsolete credentials and alarms only after the transaction commits
                if (mode == RestoreMode.REPLACE) {
                    val activeCredKeys = resolvedCredKeys.toSet()
                    previousAccounts.forEach { acc ->
                        if (acc.credentialKey !in activeCredKeys) {
                            credentialStore.deleteSecret(acc.credentialKey)
                        }
                        onAccountCleared(acc.accountId)
                    }
                }

                // Restore settings
                repository.updateSettings(payload.settings)

                RestoreSummary(
                    accountsRestored = payload.accounts.size,
                    nodesRestored = payload.nodes.size,
                    subscriptionsRestored = payload.subscriptions.size
                )
            }
        }
}
