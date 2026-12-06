package com.usages.app.core.backup

import androidx.room.withTransaction
import com.usages.app.BuildConfig
import com.usages.app.core.database.*
import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.ProviderType
import com.usages.app.core.security.CredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

enum class RestoreMode {
    MERGE,
    REPLACE
}

data class BackupPreview(
    val exportedAtEpochMs: Long,
    val appVersion: String,
    val accountCount: Int,
    val ignoredAccountCount: Int,
    val payload: UsagesBackupPayload
)

data class RestoreSummary(
    val accountsRestored: Int,
    val ignoredAccounts: Int
)

class BackupManager(
    private val database: UsagesDatabase,
    private val credentialStore: CredentialStore,
    private val repository: UsagesRepository,
    private val onAccountCleared: (String) -> Unit = {}
) {

    suspend fun exportEncryptedBackup(passphrase: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val settings = repository.settingsFlow.first()
            val accountEntities = database.accountDao().getAll()
            val accounts = accountEntities.mapNotNull { entity ->
                val secret = credentialStore.readSecret(entity.credentialKey) ?: return@mapNotNull null
                val config = AccountConfig(
                    accountId = entity.accountId,
                    providerType = ProviderType.valueOf(entity.providerType),
                    label = entity.label,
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
                    ignoredAccountCount = payload.ignoredAccountCount,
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

                val previousAccounts = if (mode == RestoreMode.REPLACE) accountDao.getAll() else emptyList()
                val existingById = if (mode == RestoreMode.MERGE) {
                    accountDao.getAll().associateBy { it.accountId }
                } else {
                    emptyMap()
                }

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
                    }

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
                                credentialKey = credKey,
                                customEndpoint = item.config.customEndpoint,
                                isEnabled = item.config.isEnabled,
                                sortOrder = sortOrder
                            )
                        )
                    }
                }

                if (mode == RestoreMode.REPLACE) {
                    val activeCredKeys = resolvedCredKeys.toSet()
                    previousAccounts.forEach { acc ->
                        if (acc.credentialKey !in activeCredKeys) {
                            credentialStore.deleteSecret(acc.credentialKey)
                        }
                        onAccountCleared(acc.accountId)
                    }
                }

                repository.updateSettings(payload.settings)

                RestoreSummary(
                    accountsRestored = payload.accounts.size,
                    ignoredAccounts = payload.ignoredAccountCount
                )
            }
        }
}
