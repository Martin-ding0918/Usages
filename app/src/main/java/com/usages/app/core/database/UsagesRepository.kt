package com.usages.app.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.usages.app.BuildConfig
import com.usages.app.core.model.*
import com.usages.app.core.network.HttpClientFactory
import com.usages.app.core.security.CredentialStore
import com.usages.app.core.update.AppUpdateCheckResult
import com.usages.app.core.update.AppUpdateChecker
import com.usages.app.core.util.QuotaTrendAnalyzer
import com.usages.app.provider.api.QuotaProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "usages_settings"
)

data class AccountWithQuota(
    val account: AccountConfig,
    val snapshot: ProviderQuotaSnapshot?,
    val lastError: String?,
    val updatedAtEpochMs: Long?,
    val trendMetrics: Map<String, WindowTrendMetrics> = emptyMap()
)

class UsagesRepository(
    private val context: Context,
    database: UsagesDatabase,
    private val credentialStore: CredentialStore,
    private val httpClientFactory: HttpClientFactory,
    private val providers: Map<ProviderType, QuotaProvider>,
    private val onSnapshotUpdated: suspend (AccountConfig, ProviderQuotaSnapshot, Map<String, Long>) -> Unit = { _, _, _ -> },
    private val onAccountDeleted: (String) -> Unit = {}
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val accountDao = database.accountDao()
    private val snapshotDao = database.quotaSnapshotDao()
    private val historyDao = database.quotaHistoryDao()

    private val keyRefreshInterval = longPreferencesKey("refresh_interval_min")
    private val keyAlertThreshold = intPreferencesKey("alert_threshold_pct")
    private val keyEnableLowAlert = booleanPreferencesKey("enable_low_alert")
    private val keyEnableResetReminder = booleanPreferencesKey("enable_reset_reminder")
    private val keyThemeMode = stringPreferencesKey("theme_mode")
    private val keyWidgetBgOpacity = intPreferencesKey("widget_bg_opacity")
    private val keyAutoRefreshResumeMin = intPreferencesKey("auto_refresh_resume_min")
    private val keyEnableStatusBrief = booleanPreferencesKey("enable_status_brief")

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val theme = prefs[keyThemeMode]?.let { raw ->
            runCatching { ThemeMode.valueOf(raw) }.getOrNull()
        } ?: ThemeMode.SYSTEM
        AppSettings(
            refreshIntervalMinutes = prefs[keyRefreshInterval] ?: 30L,
            lowQuotaAlertThresholdPercent = prefs[keyAlertThreshold] ?: 85,
            enableLowQuotaAlert = prefs[keyEnableLowAlert] ?: true,
            enableResetReminder = prefs[keyEnableResetReminder] ?: true,
            themeMode = theme,
            widgetBackgroundOpacity = (prefs[keyWidgetBgOpacity] ?: 92).coerceIn(0, 100),
            autoRefreshOnResumeMinutes = (prefs[keyAutoRefreshResumeMin] ?: 5).coerceAtLeast(0),
            enablePersistentStatusNotification = prefs[keyEnableStatusBrief] ?: false
        )
    }

    suspend fun updateSettings(settings: AppSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[keyRefreshInterval] = settings.refreshIntervalMinutes
            prefs[keyAlertThreshold] = settings.lowQuotaAlertThresholdPercent
            prefs[keyEnableLowAlert] = settings.enableLowQuotaAlert
            prefs[keyEnableResetReminder] = settings.enableResetReminder
            prefs[keyThemeMode] = settings.themeMode.name
            prefs[keyWidgetBgOpacity] = settings.widgetBackgroundOpacity.coerceIn(0, 100)
            prefs[keyAutoRefreshResumeMin] = settings.autoRefreshOnResumeMinutes.coerceAtLeast(0)
            prefs[keyEnableStatusBrief] = settings.enablePersistentStatusNotification
            prefs.remove(booleanPreferencesKey("enable_proxy_auto_failover"))
        }
    }

    private val allHistoryFlow: Flow<List<QuotaHistoryPoint>> =
        historyDao.observeAll().map { rows ->
            rows.map { it.toDomain() }
        }

    val accountsWithQuotaFlow: Flow<List<AccountWithQuota>> = combine(
        accountDao.observeEnabled(),
        snapshotDao.observeAll(),
        allHistoryFlow
    ) { accounts, snapshots, history ->
        val snapMap = snapshots.associateBy { it.accountId }
        val nowMs = System.currentTimeMillis()
        val retentionCutoffMs = nowMs - HISTORY_RETENTION_MS
        val historyByAccount = history
            .filter { it.recordedAtEpochMs >= retentionCutoffMs }
            .groupBy { it.accountId }

        accounts.map { accEntity ->
            val account = accEntity.toDomain()
            val snapEntity = snapMap[account.accountId]
            val parsedSnap = snapEntity?.snapshotJson?.let {
                runCatching { json.decodeFromString<ProviderQuotaSnapshot>(it) }.getOrNull()
            }
            val accHistory = historyByAccount[account.accountId].orEmpty()
            val trends = parsedSnap?.windows?.associate { window ->
                window.label to QuotaTrendAnalyzer.analyzeWindow(window, accHistory, nowMs = nowMs)
            }.orEmpty()

            AccountWithQuota(
                account = account,
                snapshot = parsedSnap,
                lastError = snapEntity?.lastError,
                updatedAtEpochMs = snapEntity?.updatedAtEpochMs,
                trendMetrics = trends
            )
        }
    }

    suspend fun getAccountsWithQuotaOnce(): List<AccountWithQuota> = accountsWithQuotaFlow.first()

    fun observeAccountHistory(accountId: String, days: Int = 7): Flow<List<QuotaHistoryPoint>> {
        val sinceMs = System.currentTimeMillis() - days * 86_400_000L
        return historyDao.observeForAccountSince(accountId, sinceMs).map { list ->
            list.map { it.toDomain() }
        }
    }

    suspend fun checkForAppUpdate(currentVersion: String = BuildConfig.VERSION_NAME): Result<AppUpdateCheckResult> =
        withContext(Dispatchers.IO) {
            runCatchingNonCancellable {
                AppUpdateChecker.fetchLatestRelease(httpClientFactory.create(), currentVersion)
            }
        }

    suspend fun downloadUpdateApk(
        url: String,
        targetFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val result = runCatchingNonCancellable {
            val downloadClient = httpClientFactory.create().newBuilder()
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Usages-Android/${BuildConfig.VERSION_NAME}")
                .build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("下载失败 (HTTP ${resp.code})")
                val body = resp.body ?: error("服务器返回空文件")
                val total = body.contentLength()
                var downloaded = 0L
                val buffer = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    targetFile.outputStream().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, total)
                        }
                        output.flush()
                    }
                }
            }
            if (!targetFile.exists() || targetFile.length() == 0L) {
                error("下载的 APK 文件为空")
            }
            targetFile
        }
        result.onFailure {
            runCatching { targetFile.delete() }
        }
        result
    }

    suspend fun addAccount(
        providerType: ProviderType,
        label: String,
        credential: String,
        customEndpoint: String? = null
    ): AccountConfig {
        val accountId = UUID.randomUUID().toString()
        val credKey = "cred_$accountId"
        credentialStore.saveSecret(credKey, credential)
        val nextSortOrder = accountDao.getMaxSortOrder() + 1
        val config = AccountConfig(
            accountId = accountId,
            providerType = providerType,
            label = label.ifBlank { providerType.displayName },
            credentialKey = credKey,
            customEndpoint = customEndpoint?.takeIf { it.isNotBlank() },
            sortOrder = nextSortOrder
        )
        accountDao.upsert(config.toEntity())
        return config
    }

    suspend fun updateAccount(
        accountId: String,
        label: String,
        customEndpoint: String?,
        newCredential: String? = null
    ): AccountConfig? {
        val existing = accountDao.getById(accountId) ?: return null
        if (!newCredential.isNullOrBlank()) {
            credentialStore.saveSecret(existing.credentialKey, newCredential.trim())
        }
        val providerType = ProviderType.valueOf(existing.providerType)
        val updated = existing.copy(
            label = label.trim().ifBlank { providerType.displayName },
            customEndpoint = customEndpoint?.trim()?.takeIf { it.isNotBlank() }
        )
        accountDao.upsert(updated)
        return updated.toDomain()
    }

    suspend fun reorderAccounts(orderedAccountIds: List<String>) {
        orderedAccountIds.forEachIndexed { index, accountId ->
            accountDao.updateSortOrder(accountId, index)
        }
    }

    suspend fun deleteAccount(accountId: String) {
        val existing = accountDao.getById(accountId)
        if (existing != null) {
            credentialStore.deleteSecret(existing.credentialKey)
        }
        accountDao.deleteById(accountId)
        snapshotDao.deleteByAccountId(accountId)
        historyDao.deleteByAccountId(accountId)
        onAccountDeleted(accountId)
    }

    suspend fun refreshAll(force: Boolean = false): Map<String, Result<ProviderQuotaSnapshot>> = coroutineScope {
        val accounts = accountDao.getEnabled().map { it.toDomain() }
        accounts.map { account ->
            async { account.accountId to refreshAccount(account, force = force) }
        }.awaitAll().toMap()
    }

    suspend fun refreshAccountById(accountId: String, force: Boolean = true): Result<ProviderQuotaSnapshot> {
        val entity = accountDao.getById(accountId)
            ?: return Result.failure(IllegalArgumentException("Account not found"))
        return refreshAccount(entity.toDomain(), force = force)
    }

    suspend fun refreshAccount(account: AccountConfig, force: Boolean = false): Result<ProviderQuotaSnapshot> {
        val cached = snapshotDao.getByAccountId(account.accountId)
        if (!force && cached != null && cached.snapshotJson != null) {
            val ageMs = System.currentTimeMillis() - cached.updatedAtEpochMs
            if (ageMs < DEBOUNCE_MS) {
                val parsed = runCatching { json.decodeFromString<ProviderQuotaSnapshot>(cached.snapshotJson) }.getOrNull()
                if (parsed != null) return Result.success(parsed)
            }
        }

        val provider = providers[account.providerType]
            ?: return Result.failure(IllegalStateException("Unsupported provider: ${account.providerType}"))

        val credential = credentialStore.readSecret(account.credentialKey)
            ?: return Result.failure(QuotaException.AuthExpired("本地凭证缺失，请点击编辑重新导入凭证"))

        val result = runCatchingNonCancellable {
            provider.fetchQuota(account, credential, httpClientFactory.create()).getOrThrow()
        }

        val now = System.currentTimeMillis()
        result.onSuccess { snapshot ->
            val notifiedMap = decodeNotifiedWindows(cached?.notifiedWindowsJson)
            snapshotDao.upsert(
                QuotaSnapshotEntity(
                    accountId = account.accountId,
                    snapshotJson = json.encodeToString(snapshot),
                    lastError = null,
                    updatedAtEpochMs = now,
                    lastNotifiedResetEpochMs = cached?.lastNotifiedResetEpochMs,
                    notifiedWindowsJson = cached?.notifiedWindowsJson
                )
            )
            recordHistorySamples(account.accountId, snapshot, now)
            onSnapshotUpdated(account, snapshot, notifiedMap)
        }.onFailure { err ->
            snapshotDao.upsert(
                QuotaSnapshotEntity(
                    accountId = account.accountId,
                    snapshotJson = cached?.snapshotJson,
                    lastError = err.message ?: "刷新失败",
                    updatedAtEpochMs = cached?.updatedAtEpochMs ?: now,
                    lastNotifiedResetEpochMs = cached?.lastNotifiedResetEpochMs,
                    notifiedWindowsJson = cached?.notifiedWindowsJson
                )
            )
        }

        return result
    }

    private suspend fun recordHistorySamples(
        accountId: String,
        snapshot: ProviderQuotaSnapshot,
        nowMs: Long
    ) {
        snapshot.windows.forEach { window ->
            val latest = historyDao.getLatest(accountId, window.label)
            val shouldRecord = when {
                latest == null -> true
                (nowMs - latest.recordedAtEpochMs) >= HISTORY_SAMPLE_MIN_INTERVAL_MS -> true
                abs(latest.usedPercent - window.usedPercent) >= 1.0f -> true
                latest.resetAtEpochMs != null && window.resetAtEpochMs != null &&
                    abs(latest.resetAtEpochMs - window.resetAtEpochMs) > 5 * 60_000L -> true
                else -> false
            }
            if (shouldRecord) {
                historyDao.insert(
                    QuotaHistoryEntity(
                        accountId = accountId,
                        windowLabel = window.label,
                        usedPercent = window.usedPercent,
                        resetAtEpochMs = window.resetAtEpochMs,
                        recordedAtEpochMs = nowMs
                    )
                )
            }
        }
        historyDao.pruneOlderThan(nowMs - HISTORY_RETENTION_MS)
    }

    suspend fun markNotifiedWindows(accountId: String, notifiedWindows: Map<String, Long>) {
        snapshotDao.updateNotifiedWindows(accountId, json.encodeToString(notifiedWindows))
    }

    private suspend fun <T> runCatchingNonCancellable(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    private fun decodeNotifiedWindows(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
    }

    private fun AccountEntity.toDomain() = AccountConfig(
        accountId = accountId,
        providerType = ProviderType.valueOf(providerType),
        label = label,
        credentialKey = credentialKey,
        customEndpoint = customEndpoint,
        isEnabled = isEnabled,
        sortOrder = sortOrder
    )

    private fun AccountConfig.toEntity() = AccountEntity(
        accountId = accountId,
        providerType = providerType.name,
        label = label,
        credentialKey = credentialKey,
        customEndpoint = customEndpoint,
        isEnabled = isEnabled,
        sortOrder = sortOrder
    )

    private fun QuotaHistoryEntity.toDomain() = QuotaHistoryPoint(
        accountId = accountId,
        windowLabel = windowLabel,
        usedPercent = usedPercent,
        resetAtEpochMs = resetAtEpochMs,
        recordedAtEpochMs = recordedAtEpochMs
    )

    companion object {
        private const val DEBOUNCE_MS = 30_000L
        private const val HISTORY_RETENTION_MS = 7 * 86_400_000L
        private const val HISTORY_SAMPLE_MIN_INTERVAL_MS = 10 * 60_000L
    }
}
