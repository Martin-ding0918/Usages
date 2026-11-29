package com.usages.app.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.usages.app.core.model.*
import com.usages.app.core.network.HttpClientFactory
import com.usages.app.core.proxy.NodeUriParser
import com.usages.app.core.proxy.ProxyEngine
import com.usages.app.core.security.CredentialStore
import com.usages.app.provider.antigravity.AntigravityOAuthManager
import com.usages.app.provider.antigravity.AntigravityOAuthResult
import com.usages.app.provider.antigravity.AntigravityOAuthSession
import com.usages.app.provider.api.QuotaProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.util.UUID

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "usages_settings"
)

data class AccountWithQuota(
    val account: AccountConfig,
    val snapshot: ProviderQuotaSnapshot?,
    val lastError: String?,
    val updatedAtEpochMs: Long?,
    val resolvedNodeName: String?
)

class UsagesRepository(
    private val context: Context,
    private val database: UsagesDatabase,
    private val credentialStore: CredentialStore,
    private val proxyEngine: ProxyEngine,
    private val httpClientFactory: HttpClientFactory,
    private val providers: Map<ProviderType, QuotaProvider>,
    private val onSnapshotUpdated: suspend (AccountConfig, ProviderQuotaSnapshot, Long?) -> Unit = { _, _, _ -> }
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val nodeDao = database.proxyNodeDao()
    private val accountDao = database.accountDao()
    private val snapshotDao = database.quotaSnapshotDao()

    private val keyRefreshInterval = longPreferencesKey("refresh_interval_min")
    private val keyAlertThreshold = intPreferencesKey("alert_threshold_pct")
    private val keyEnableLowAlert = booleanPreferencesKey("enable_low_alert")
    private val keyEnableResetReminder = booleanPreferencesKey("enable_reset_reminder")

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            refreshIntervalMinutes = prefs[keyRefreshInterval] ?: 30L,
            lowQuotaAlertThresholdPercent = prefs[keyAlertThreshold] ?: 85,
            enableLowQuotaAlert = prefs[keyEnableLowAlert] ?: true,
            enableResetReminder = prefs[keyEnableResetReminder] ?: true
        )
    }

    suspend fun updateSettings(settings: AppSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[keyRefreshInterval] = settings.refreshIntervalMinutes
            prefs[keyAlertThreshold] = settings.lowQuotaAlertThresholdPercent
            prefs[keyEnableLowAlert] = settings.enableLowQuotaAlert
            prefs[keyEnableResetReminder] = settings.enableResetReminder
        }
    }

    val nodesFlow: Flow<List<ProxyNode>> = nodeDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val accountsWithQuotaFlow: Flow<List<AccountWithQuota>> = combine(
        accountDao.observeEnabled(),
        snapshotDao.observeAll(),
        nodeDao.observeAll()
    ) { accounts, snapshots, nodes ->
        val snapMap = snapshots.associateBy { it.accountId }
        val nodeMap = nodes.associateBy { it.id }
        val defaultNode = nodes.firstOrNull { it.isDefault }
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
            AccountWithQuota(
                account = account,
                snapshot = parsedSnap,
                lastError = snapEntity?.lastError,
                updatedAtEpochMs = snapEntity?.updatedAtEpochMs,
                resolvedNodeName = nodeName
            )
        }
    }

    suspend fun getAccountsWithQuotaOnce(): List<AccountWithQuota> = accountsWithQuotaFlow.first()

    // region Nodes & Subscriptions

    suspend fun importNodesFromText(rawText: String, subscriptionUrl: String? = null): Int {
        val parsed = NodeUriParser.parseBatch(rawText, subscriptionUrl)
        if (parsed.isEmpty()) return 0
        if (subscriptionUrl != null) {
            nodeDao.deleteBySubscription(subscriptionUrl)
        }
        val existingDefault = nodeDao.getDefault()
        val entities = parsed.mapIndexed { index, node ->
            node.copy(isDefault = existingDefault == null && index == 0).toEntity()
        }
        nodeDao.upsertAll(entities)
        return entities.size
    }

    suspend fun importSubscriptionUrl(url: String, viaDefaultNode: Boolean): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanUrl = url.trim()
                val bodyText = if (viaDefaultNode) {
                    val node = nodeDao.getDefault()?.toDomain()
                        ?: throw QuotaException.ProxyUnavailable("请先设置默认节点再通过节点拉取订阅")
                    proxyEngine.withProxy(node) { endpoint ->
                        val client = httpClientFactory.create(endpoint)
                        fetchText(client, cleanUrl)
                    }
                } else {
                    val client = httpClientFactory.create(null)
                    fetchText(client, cleanUrl)
                }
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
        }

    suspend fun setDefaultNode(nodeId: String) {
        nodeDao.setDefaultNode(nodeId)
    }

    suspend fun deleteNode(nodeId: String) {
        nodeDao.deleteById(nodeId)
    }

    suspend fun testNodeLatency(node: ProxyNode, testUrl: String = "https://www.googleapis.com/generate_204"): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                proxyEngine.withProxy(node) { endpoint ->
                    val client = httpClientFactory.create(endpoint)
                    val start = System.currentTimeMillis()
                    val req = Request.Builder().url(testUrl).head().build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.code !in 200..399) {
                            error("HTTP ${resp.code}")
                        }
                    }
                    val latency = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
                    nodeDao.updateLatency(node.id, latency)
                    latency
                }
            }.onFailure {
                nodeDao.updateLatency(node.id, null)
            }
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
        val config = AccountConfig(
            accountId = accountId,
            providerType = providerType,
            label = label.ifBlank { providerType.displayName },
            routePolicy = routePolicy,
            credentialKey = credKey,
            customEndpoint = customEndpoint?.takeIf { it.isNotBlank() }
        )
        accountDao.upsert(config.toEntity())
        return config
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
            ?: return Result.failure(QuotaException.AuthExpired("本地凭证缺失，请重新添加"))

        val result = when (val policy = account.routePolicy) {
            is RoutePolicy.Direct -> {
                val client = httpClientFactory.create(null)
                provider.fetchQuota(account, credential, client)
            }
            is RoutePolicy.DefaultNode -> {
                val node = nodeDao.getDefault()?.toDomain()
                if (node == null) {
                    Result.failure(QuotaException.ProxyUnavailable("请先在「节点」页导入并设置默认节点"))
                } else {
                    runCatching {
                        proxyEngine.withProxy(node) { endpoint ->
                            val client = httpClientFactory.create(endpoint)
                            provider.fetchQuota(account, credential, client).getOrThrow()
                        }
                    }
                }
            }
            is RoutePolicy.SpecificNode -> {
                val node = nodeDao.getById(policy.nodeId)?.toDomain()
                if (node == null) {
                    Result.failure(QuotaException.ProxyUnavailable("指定的独享节点已不存在，请重新绑定"))
                } else {
                    runCatching {
                        proxyEngine.withProxy(node) { endpoint ->
                            val client = httpClientFactory.create(endpoint)
                            provider.fetchQuota(account, credential, client).getOrThrow()
                        }
                    }
                }
            }
        }

        val now = System.currentTimeMillis()
        result.onSuccess { snapshot ->
            snapshotDao.upsert(
                QuotaSnapshotEntity(
                    accountId = account.accountId,
                    snapshotJson = json.encodeToString(snapshot),
                    lastError = null,
                    updatedAtEpochMs = now,
                    lastNotifiedResetEpochMs = cached?.lastNotifiedResetEpochMs
                )
            )
            onSnapshotUpdated(account, snapshot, cached?.lastNotifiedResetEpochMs)
        }.onFailure { err ->
            snapshotDao.upsert(
                QuotaSnapshotEntity(
                    accountId = account.accountId,
                    snapshotJson = cached?.snapshotJson,
                    lastError = err.message ?: "刷新失败",
                    updatedAtEpochMs = cached?.updatedAtEpochMs ?: now,
                    lastNotifiedResetEpochMs = cached?.lastNotifiedResetEpochMs
                )
            )
        }

        return result
    }

    suspend fun markResetNotified(accountId: String, resetEpochMs: Long) {
        snapshotDao.updateLastNotifiedReset(accountId, resetEpochMs)
    }

    suspend fun exchangeAntigravityOAuthCode(
        code: String,
        session: AntigravityOAuthSession,
        routePolicy: RoutePolicy
    ): Result<AntigravityOAuthResult> = withContext(Dispatchers.IO) {
        when (routePolicy) {
            is RoutePolicy.Direct -> runCatching {
                val client = httpClientFactory.create(null)
                AntigravityOAuthManager.exchangeCodeForCredential(code, session, client)
            }
            is RoutePolicy.DefaultNode -> {
                val node = nodeDao.getDefault()?.toDomain()
                if (node == null) {
                    Result.failure(QuotaException.ProxyUnavailable("请先在「节点」页导入并设置默认节点，或切换为直连"))
                } else {
                    runCatching {
                        proxyEngine.withProxy(node) { endpoint ->
                            val client = httpClientFactory.create(endpoint)
                            AntigravityOAuthManager.exchangeCodeForCredential(code, session, client)
                        }
                    }
                }
            }
            is RoutePolicy.SpecificNode -> {
                val node = nodeDao.getById(routePolicy.nodeId)?.toDomain()
                if (node == null) {
                    Result.failure(QuotaException.ProxyUnavailable("指定的独享节点已不存在，请重新选择"))
                } else {
                    runCatching {
                        proxyEngine.withProxy(node) { endpoint ->
                            val client = httpClientFactory.create(endpoint)
                            AntigravityOAuthManager.exchangeCodeForCredential(code, session, client)
                        }
                    }
                }
            }
        }
    }

    // endregion

    private fun fetchText(client: okhttp3.OkHttpClient, url: String): String {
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

    private fun AccountEntity.toDomain() = AccountConfig(
        accountId = accountId,
        providerType = ProviderType.valueOf(providerType),
        label = label,
        routePolicy = runCatching { json.decodeFromString<RoutePolicy>(routePolicyJson) }
            .getOrDefault(RoutePolicy.DefaultNode),
        credentialKey = credentialKey,
        customEndpoint = customEndpoint,
        isEnabled = isEnabled
    )

    private fun AccountConfig.toEntity() = AccountEntity(
        accountId = accountId,
        providerType = providerType.name,
        label = label,
        routePolicyJson = json.encodeToString(routePolicy),
        credentialKey = credentialKey,
        customEndpoint = customEndpoint,
        isEnabled = isEnabled
    )

    companion object {
        private const val DEBOUNCE_MS = 30_000L
    }
}
