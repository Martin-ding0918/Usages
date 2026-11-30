package com.usages.app.core.database

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import com.usages.app.BuildConfig
import com.usages.app.core.model.*
import com.usages.app.core.network.HttpClientFactory
import com.usages.app.core.proxy.NodeUriParser
import com.usages.app.core.proxy.ProxyEngine
import com.usages.app.core.security.CredentialStore
import com.usages.app.core.update.AppUpdateCheckResult
import com.usages.app.core.update.AppUpdateChecker
import com.usages.app.core.util.QuotaTrendAnalyzer
import com.usages.app.provider.antigravity.AntigravityOAuthManager
import com.usages.app.provider.antigravity.AntigravityOAuthResult
import com.usages.app.provider.antigravity.AntigravityOAuthSession
import com.usages.app.provider.api.QuotaProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "usages_settings"
)

data class AccountWithQuota(
    val account: AccountConfig,
    val snapshot: ProviderQuotaSnapshot?,
    val lastError: String?,
    val updatedAtEpochMs: Long?,
    val resolvedNodeName: String?,
    val trendMetrics: Map<String, WindowTrendMetrics> = emptyMap()
)

class UsagesRepository(
    private val context: Context,
    private val database: UsagesDatabase,
    private val credentialStore: CredentialStore,
    private val proxyEngine: ProxyEngine,
    private val httpClientFactory: HttpClientFactory,
    private val providers: Map<ProviderType, QuotaProvider>,
    private val onSnapshotUpdated: suspend (AccountConfig, ProviderQuotaSnapshot, Map<String, Long>) -> Unit = { _, _, _ -> },
    private val onAccountDeleted: (String) -> Unit = {}
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val nodeDao = database.proxyNodeDao()
    private val subscriptionDao = database.subscriptionDao()
    private val accountDao = database.accountDao()
    private val snapshotDao = database.quotaSnapshotDao()
    private val historyDao = database.quotaHistoryDao()

    private val keyRefreshInterval = longPreferencesKey("refresh_interval_min")
    private val keyAlertThreshold = intPreferencesKey("alert_threshold_pct")
    private val keyEnableLowAlert = booleanPreferencesKey("enable_low_alert")
    private val keyEnableResetReminder = booleanPreferencesKey("enable_reset_reminder")
    private val keyEnableProxyAutoFailover = booleanPreferencesKey("enable_proxy_auto_failover")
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
            enableProxyAutoFailover = prefs[keyEnableProxyAutoFailover] ?: true,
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
            prefs[keyEnableProxyAutoFailover] = settings.enableProxyAutoFailover
            prefs[keyThemeMode] = settings.themeMode.name
            prefs[keyWidgetBgOpacity] = settings.widgetBackgroundOpacity.coerceIn(0, 100)
            prefs[keyAutoRefreshResumeMin] = settings.autoRefreshOnResumeMinutes.coerceAtLeast(0)
            prefs[keyEnableStatusBrief] = settings.enablePersistentStatusNotification
        }
    }

    val nodesFlow: Flow<List<ProxyNode>> = nodeDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val subscriptionsFlow: Flow<List<SubscriptionSource>> = subscriptionDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    private val allHistoryFlow: Flow<List<QuotaHistoryPoint>> =
        historyDao.observeAll().map { rows ->
            rows.map { it.toDomain() }
        }

    val accountsWithQuotaFlow: Flow<List<AccountWithQuota>> = combine(
        accountDao.observeEnabled(),
        snapshotDao.observeAll(),
        nodeDao.observeAll(),
        allHistoryFlow
    ) { accounts, snapshots, nodes, history ->
        val snapMap = snapshots.associateBy { it.accountId }
        val nodeMap = nodes.associateBy { it.id }
        val defaultNode = nodes.firstOrNull { it.isDefault }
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
            val nodeName = when (val policy = account.routePolicy) {
                is RoutePolicy.Direct -> null
                is RoutePolicy.DefaultNode -> defaultNode?.name ?: "未选默认节点"
                is RoutePolicy.SpecificNode -> nodeMap[policy.nodeId]?.name ?: "节点已删除"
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
                resolvedNodeName = nodeName,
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

    // region App Update

    suspend fun checkForAppUpdate(currentVersion: String = BuildConfig.VERSION_NAME): Result<AppUpdateCheckResult> =
        withContext(Dispatchers.IO) {
            val directAttempt = runCatching {
                val client = httpClientFactory.create(null)
                AppUpdateChecker.fetchLatestRelease(client, currentVersion)
            }
            if (directAttempt.isSuccess) {
                return@withContext directAttempt
            }

            // Fall back to user's proxy nodes if direct GitHub API access failed (e.g. China network)
            val hasNodes = nodeDao.getAll().isNotEmpty()
            if (!hasNodes) {
                return@withContext directAttempt
            }
            executeWithRoutePolicy(RoutePolicy.DefaultNode) { client ->
                AppUpdateChecker.fetchLatestRelease(client, currentVersion)
            }
        }

    suspend fun downloadUpdateApk(
        url: String,
        targetFile: java.io.File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<java.io.File> = withContext(Dispatchers.IO) {
        suspend fun performDownload(client: OkHttpClient): java.io.File {
            val downloadClient = client.newBuilder()
                .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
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
            return targetFile
        }

        val directAttempt = runCatching {
            performDownload(httpClientFactory.create(null))
        }
        if (directAttempt.isSuccess) {
            return@withContext directAttempt
        }
        if (directAttempt.exceptionOrNull() is CancellationException) {
            runCatching { targetFile.delete() }
            throw directAttempt.exceptionOrNull() as CancellationException
        }
        runCatching { targetFile.delete() }

        val hasNodes = nodeDao.getAll().isNotEmpty()
        if (!hasNodes) {
            return@withContext directAttempt
        }
        executeWithRoutePolicy(RoutePolicy.DefaultNode) { client ->
            performDownload(client)
        }.onFailure { err ->
            runCatching { targetFile.delete() }
            if (err is CancellationException) throw err
        }
    }

    // endregion

    // region Nodes & Subscriptions

    suspend fun importNodesFromText(rawText: String, subscriptionUrl: String? = null): Int {
        val parsed = NodeUriParser.parseBatch(rawText, subscriptionUrl)
        if (parsed.isEmpty()) return 0
        return database.withTransaction {
            val existingDefault = nodeDao.getDefault()
            val preservedDefaultId = existingDefault?.id

            // Preserve existing node IDs (and measured latencies) when refreshing a subscription
            // so both isDefault and RoutePolicy.SpecificNode bindings remain intact.
            val reconciled = if (subscriptionUrl != null) {
                val existingSubNodes = nodeDao.getBySubscription(subscriptionUrl)
                val byFullKey = existingSubNodes
                    .groupBy { "${it.protocol}|${it.host}|${it.port}|${it.name}" }
                    .mapValues { it.value.toMutableList() }
                val byName = existingSubNodes
                    .groupBy { it.name }
                    .mapValues { it.value.toMutableList() }

                val matched = parsed.map { node ->
                    val fullKey = "${node.protocol}|${node.host}|${node.port}|${node.name}"
                    val prev = byFullKey[fullKey]?.removeFirstOrNull()
                        ?: byName[node.name]?.removeFirstOrNull()
                    if (prev != null) {
                        node.copy(id = prev.id, lastLatencyMs = prev.lastLatencyMs)
                    } else {
                        node
                    }
                }
                nodeDao.deleteBySubscription(subscriptionUrl)
                matched
            } else {
                parsed
            }

            val currentDefaultAfterDelete = nodeDao.getDefault()
            val entities = reconciled.mapIndexed { index, node ->
                val shouldBeDefault = if (currentDefaultAfterDelete == null) {
                    (preservedDefaultId != null && node.id == preservedDefaultId) ||
                        (index == 0 && reconciled.none { it.id == preservedDefaultId })
                } else {
                    false
                }
                node.copy(isDefault = shouldBeDefault).toEntity()
            }
            nodeDao.upsertAll(entities)
            entities.size
        }
    }

    suspend fun importSubscriptionUrl(
        url: String,
        viaDefaultNode: Boolean,
        customName: String? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        val existing = subscriptionDao.getByUrl(cleanUrl)
        val displayName = customName?.trim()?.takeIf { it.isNotBlank() }
            ?: existing?.name?.takeIf { it.isNotBlank() && it != cleanUrl }
            ?: deriveSubscriptionName(cleanUrl)

        val result = runCatching {
            val routePolicy = if (viaDefaultNode) RoutePolicy.DefaultNode else RoutePolicy.Direct
            val bodyText = executeWithRoutePolicy(routePolicy) { client ->
                fetchText(client, cleanUrl)
            }.getOrThrow()

            val trimmedBody = bodyText.trim()
            if (trimmedBody.startsWith("<!doctype", ignoreCase = true) ||
                trimmedBody.startsWith("<html", ignoreCase = true)
            ) {
                error("订阅返回了网页而非节点列表，请确认链接有效或开启「通过当前默认节点拉取」")
            }
            val count = importNodesFromText(bodyText, subscriptionUrl = cleanUrl)
            if (count == 0) error("未在订阅内容中解析到有效节点")
            count
        }

        val now = System.currentTimeMillis()
        result.fold(
            onSuccess = { count ->
                subscriptionDao.upsert(
                    SubscriptionEntity(
                        url = cleanUrl,
                        name = displayName,
                        viaDefaultNode = viaDefaultNode,
                        lastUpdatedEpochMs = now,
                        nodeCount = count,
                        lastError = null
                    )
                )
            },
            onFailure = { err ->
                subscriptionDao.upsert(
                    SubscriptionEntity(
                        url = cleanUrl,
                        name = displayName,
                        viaDefaultNode = viaDefaultNode,
                        lastUpdatedEpochMs = existing?.lastUpdatedEpochMs,
                        nodeCount = existing?.nodeCount ?: 0,
                        lastError = err.message ?: "订阅拉取失败"
                    )
                )
            }
        )
        result
    }

    suspend fun refreshSubscription(url: String): Result<Int> {
        val sub = subscriptionDao.getByUrl(url)
            ?: return Result.failure(IllegalArgumentException("未找到该订阅记录"))
        return importSubscriptionUrl(
            url = sub.url,
            viaDefaultNode = sub.viaDefaultNode,
            customName = sub.name
        )
    }

    suspend fun deleteSubscription(url: String, deleteNodes: Boolean = true) {
        subscriptionDao.deleteByUrl(url)
        if (deleteNodes) {
            nodeDao.deleteBySubscription(url)
        }
    }

    suspend fun setDefaultNode(nodeId: String) {
        nodeDao.setDefaultNode(nodeId)
    }

    suspend fun deleteNode(nodeId: String) {
        nodeDao.deleteById(nodeId)
    }

    suspend fun testNodeLatency(
        node: ProxyNode,
        testUrl: String = "https://www.googleapis.com/generate_204"
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val latency = proxyEngine.withProxy(node) { endpoint ->
                val client = httpClientFactory.create(endpoint)
                val start = System.currentTimeMillis()
                val req = Request.Builder().url(testUrl).head().build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code !in 200..399) {
                        error("HTTP ${resp.code}")
                    }
                }
                (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            }
            nodeDao.updateLatency(node.id, latency)
            Result.success(latency)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            nodeDao.updateLatency(node.id, null)
            Result.failure(err)
        }
    }

    suspend fun testAllNodesLatency(
        onProgress: (tested: Int, total: Int, ok: Int) -> Unit = { _, _, _ -> }
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val allNodes = nodeDao.getAll().map { it.toDomain() }
        val total = allNodes.size
        if (total == 0) return@withContext 0 to 0

        val semaphore = Semaphore(BATCH_TEST_CONCURRENCY)
        val testedCount = AtomicInteger(0)
        val okCount = AtomicInteger(0)

        coroutineScope {
            allNodes.map { node ->
                async {
                    semaphore.withPermit {
                        val res = testNodeLatency(node)
                        val ok = if (res.isSuccess) okCount.incrementAndGet() else okCount.get()
                        val tested = testedCount.incrementAndGet()
                        onProgress(tested, total, ok)
                    }
                }
            }.awaitAll()
        }
        okCount.get() to total
    }

    // endregion

    // region Accounts & Refresh

    suspend fun addAccount(
        providerType: ProviderType,
        label: String,
        credential: String,
        routePolicy: RoutePolicy,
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
            routePolicy = routePolicy,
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
        routePolicy: RoutePolicy,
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
            routePolicyJson = json.encodeToString(routePolicy),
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

    suspend fun updateAccountRoute(accountId: String, policy: RoutePolicy) {
        val existing = accountDao.getById(accountId) ?: return
        accountDao.upsert(existing.copy(routePolicyJson = json.encodeToString(policy)))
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

        val result = executeWithRoutePolicy(account.routePolicy) { client ->
            provider.fetchQuota(account, credential, client).getOrThrow()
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
                abs(window.usedPercent - latest.usedPercent) >= 1.0f -> true
                window.resetAtEpochMs != null && latest.resetAtEpochMs != null &&
                    abs(window.resetAtEpochMs - latest.resetAtEpochMs) > 5 * 60_000L -> true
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

    suspend fun exchangeAntigravityOAuthCode(
        code: String,
        session: AntigravityOAuthSession,
        routePolicy: RoutePolicy
    ): Result<AntigravityOAuthResult> = withContext(Dispatchers.IO) {
        executeWithRoutePolicy(routePolicy) { client ->
            AntigravityOAuthManager.exchangeCodeForCredential(code, session, client)
        }
    }

    // endregion

    /**
     * Executes [block] with an [OkHttpClient] routed according to [routePolicy].
     * For [RoutePolicy.DefaultNode], when auto-failover is enabled and the default node fails due
     * to a proxy or network error (not an auth or parse error), automatically falls back to up to
     * [MAX_FAILOVER_NODES] alternate nodes ordered by lowest measured latency.
     */
    private suspend fun <T> executeWithRoutePolicy(
        routePolicy: RoutePolicy,
        block: suspend (OkHttpClient) -> T
    ): Result<T> = when (routePolicy) {
        is RoutePolicy.Direct -> runCatchingNonCancellable {
            block(httpClientFactory.create(null))
        }
        is RoutePolicy.SpecificNode -> {
            val node = nodeDao.getById(routePolicy.nodeId)?.toDomain()
            if (node == null) {
                Result.failure(QuotaException.ProxyUnavailable("指定的独享节点已不存在，请编辑账号重新选择"))
            } else {
                runCatchingNonCancellable {
                    proxyEngine.withProxy(node) { endpoint ->
                        block(httpClientFactory.create(endpoint))
                    }
                }
            }
        }
        is RoutePolicy.DefaultNode -> {
            val allNodes = nodeDao.getAll().map { it.toDomain() }
            val primaryNode = allNodes.firstOrNull { it.isDefault } ?: allNodes.firstOrNull()
            if (primaryNode == null) {
                Result.failure(QuotaException.ProxyUnavailable("请先在「节点」页导入并设置默认节点"))
            } else {
                val primaryResult = runCatchingNonCancellable {
                    proxyEngine.withProxy(primaryNode) { endpoint ->
                        block(httpClientFactory.create(endpoint))
                    }
                }
                val firstError = primaryResult.exceptionOrNull()
                if (primaryResult.isSuccess || firstError == null || !shouldAttemptFailover(firstError)) {
                    primaryResult
                } else {
                    val autoFailover = runCatchingNonCancellable { settingsFlow.first().enableProxyAutoFailover }
                        .getOrDefault(true)
                    if (!autoFailover) {
                        primaryResult
                    } else {
                        val backups = allNodes
                            .filter { it.id != primaryNode.id }
                            .take(MAX_FAILOVER_NODES)
                        var finalResult: Result<T> = primaryResult
                        for (backup in backups) {
                            val attempt = runCatchingNonCancellable {
                                proxyEngine.withProxy(backup) { endpoint ->
                                    block(httpClientFactory.create(endpoint))
                                }
                            }
                            if (attempt.isSuccess) {
                                finalResult = attempt
                                break
                            }
                            val backupErr = attempt.exceptionOrNull()
                            if (backupErr != null && !shouldAttemptFailover(backupErr)) {
                                finalResult = attempt
                                break
                            }
                        }
                        finalResult
                    }
                }
            }
        }
    }

    private suspend fun <T> runCatchingNonCancellable(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    private fun shouldAttemptFailover(err: Throwable): Boolean = when (err) {
        is CancellationException,
        is QuotaException.AuthExpired,
        is QuotaException.ParseError -> false
        else -> true
    }

    private fun decodeNotifiedWindows(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
    }

    private fun deriveSubscriptionName(url: String): String {
        val host = runCatching { Uri.parse(url).host }.getOrNull()
        return host?.takeIf { it.isNotBlank() } ?: url.take(36)
    }

    private fun fetchText(client: OkHttpClient, url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "v2rayN/6.60")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("拉取订阅失败 (HTTP ${resp.code})")
            return resp.body?.string().orEmpty()
        }
    }

    private fun ProxyNodeEntity.toDomain() = ProxyNode(
        id = id,
        name = name,
        protocol = protocol,
        host = host,
        port = port,
        rawUri = rawUri,
        singBoxOutboundJson = singBoxOutboundJson,
        subscriptionUrl = subscriptionUrl,
        isDefault = isDefault,
        lastLatencyMs = lastLatencyMs
    )

    private fun ProxyNode.toEntity() = ProxyNodeEntity(
        id = id,
        name = name,
        protocol = protocol,
        host = host,
        port = port,
        rawUri = rawUri,
        singBoxOutboundJson = singBoxOutboundJson,
        subscriptionUrl = subscriptionUrl,
        isDefault = isDefault,
        lastLatencyMs = lastLatencyMs
    )

    private fun SubscriptionEntity.toDomain() = SubscriptionSource(
        url = url,
        name = name,
        viaDefaultNode = viaDefaultNode,
        lastUpdatedEpochMs = lastUpdatedEpochMs,
        nodeCount = nodeCount,
        lastError = lastError
    )

    private fun AccountEntity.toDomain() = AccountConfig(
        accountId = accountId,
        providerType = ProviderType.valueOf(providerType),
        label = label,
        routePolicy = runCatching { json.decodeFromString<RoutePolicy>(routePolicyJson) }
            .getOrDefault(RoutePolicy.DefaultNode),
        credentialKey = credentialKey,
        customEndpoint = customEndpoint,
        isEnabled = isEnabled,
        sortOrder = sortOrder
    )

    private fun AccountConfig.toEntity() = AccountEntity(
        accountId = accountId,
        providerType = providerType.name,
        label = label,
        routePolicyJson = json.encodeToString(routePolicy),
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
        private const val BATCH_TEST_CONCURRENCY = 3
        private const val MAX_FAILOVER_NODES = 3
        private const val HISTORY_RETENTION_MS = 7 * 86_400_000L
        private const val HISTORY_SAMPLE_MIN_INTERVAL_MS = 10 * 60_000L
    }
}
