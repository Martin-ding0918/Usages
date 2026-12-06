package com.usages.app

import android.app.Application
import com.usages.app.core.backup.BackupManager
import com.usages.app.core.database.UsagesDatabase
import com.usages.app.core.database.UsagesRepository
import com.usages.app.core.model.ProviderType
import com.usages.app.core.network.HttpClientFactory
import com.usages.app.core.security.SecureCredentialStore
import com.usages.app.feature.widget.WidgetPrefsStore
import com.usages.app.provider.deepseek.DeepSeekProvider
import com.usages.app.provider.kimicode.KimiCodeProvider
import com.usages.app.provider.opencode.OpenCodeProvider
import com.usages.app.worker.QuotaAlertManager
import com.usages.app.worker.QuotaSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class UsagesApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var repository: UsagesRepository
        private set

    lateinit var backupManager: BackupManager
        private set

    override fun onCreate() {
        super.onCreate()
        QuotaAlertManager.ensureChannels(this)

        val removedAccounts = UsagesDatabase.readLegacyAntigravityAccounts(this)
        val database = UsagesDatabase.create(this)
        val credentialStore = SecureCredentialStore(this)
        val httpClientFactory = HttpClientFactory()

        val providers = mapOf(
            ProviderType.KIMI_CODE to KimiCodeProvider(),
            ProviderType.OPENCODE_GO to OpenCodeProvider(ProviderType.OPENCODE_GO),
            ProviderType.OPENCODE_ZEN to OpenCodeProvider(ProviderType.OPENCODE_ZEN),
            ProviderType.DEEPSEEK to DeepSeekProvider()
        )

        repository = UsagesRepository(
            context = this,
            database = database,
            credentialStore = credentialStore,
            httpClientFactory = httpClientFactory,
            providers = providers,
            onSnapshotUpdated = { account, snapshot, notifiedWindows ->
                val settings = repository.settingsFlow.first()
                QuotaAlertManager.evaluateAndNotify(
                    context = this,
                    account = account,
                    snapshot = snapshot,
                    settings = settings,
                    notifiedWindows = notifiedWindows,
                    onNotifiedWindowsUpdated = { updatedMap ->
                        repository.markNotifiedWindows(account.accountId, updatedMap)
                    }
                )
            },
            onAccountDeleted = { accountId ->
                QuotaAlertManager.cancelAccountAlarms(this, accountId)
                WidgetPrefsStore.removeAccount(this, accountId)
            }
        )

        backupManager = BackupManager(
            database = database,
            credentialStore = credentialStore,
            repository = repository,
            onAccountCleared = { accountId ->
                QuotaAlertManager.cancelAccountAlarms(this, accountId)
                WidgetPrefsStore.removeAccount(this, accountId)
            }
        )

        appScope.launch {
            removedAccounts.forEach { account ->
                credentialStore.deleteSecret(account.credentialKey)
                QuotaAlertManager.cancelAccountAlarms(this@UsagesApplication, account.accountId)
                WidgetPrefsStore.removeAccount(this@UsagesApplication, account.accountId)
            }
            val settings = repository.settingsFlow.first()
            QuotaSyncWorker.schedulePeriodic(this@UsagesApplication, settings.refreshIntervalMinutes)
            if (settings.enablePersistentStatusNotification) {
                val accounts = repository.getAccountsWithQuotaOnce()
                QuotaAlertManager.updatePersistentStatusBrief(this@UsagesApplication, accounts, true)
            }
        }
    }
}
