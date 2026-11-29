package com.usages.app

import android.app.Application
import android.net.Uri
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.usages.app.core.backup.BackupPreview
import com.usages.app.core.backup.RestoreMode
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.AppSettings
import com.usages.app.core.model.ProviderType
import com.usages.app.core.model.ProxyNode
import com.usages.app.core.model.QuotaHistoryPoint
import com.usages.app.core.model.RoutePolicy
import com.usages.app.core.model.SubscriptionSource
import com.usages.app.core.update.AppReleaseInfo
import com.usages.app.core.update.AppUpdateCheckResult
import com.usages.app.core.update.AppUpdateInstaller
import com.usages.app.feature.widget.MultiAccountWidget
import com.usages.app.feature.widget.SingleAccountWidget
import com.usages.app.provider.antigravity.ActiveAntigravityOAuthSession
import com.usages.app.provider.antigravity.AntigravityOAuthManager
import com.usages.app.worker.QuotaAlertManager
import com.usages.app.worker.QuotaSyncWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface AntigravityOAuthUiState {
    data object Idle : AntigravityOAuthUiState
    data class WaitingForBrowser(val authUrl: String, val port: Int) : AntigravityOAuthUiState
    data object ExchangingToken : AntigravityOAuthUiState
    data class Success(val credentialJson: String, val email: String?) : AntigravityOAuthUiState
    data class Error(val message: String, val authUrl: String? = null) : AntigravityOAuthUiState
}

sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data object Checking : AppUpdateUiState
    data class UpToDate(val currentVersion: String) : AppUpdateUiState
    data class UpdateAvailable(val result: AppUpdateCheckResult) : AppUpdateUiState
    data class Downloading(
        val release: AppReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateUiState
    data class ReadyToInstall(
        val release: AppReleaseInfo,
        val apkFile: File
    ) : AppUpdateUiState
    data class Error(val message: String) : AppUpdateUiState
}

sealed interface BackupUiState {
    data object Idle : BackupUiState
    data class Working(val message: String) : BackupUiState
    data class PreviewReady(val preview: BackupPreview) : BackupUiState
    data class ResultMessage(val message: String, val isError: Boolean = false) : BackupUiState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as UsagesApplication
    private val repository = app.repository
    private val backupManager = app.backupManager

    val accounts: StateFlow<List<AccountWithQuota>> = repository.accountsWithQuotaFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val nodes: StateFlow<List<ProxyNode>> = repository.nodesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val subscriptions: StateFlow<List<SubscriptionSource>> = repository.subscriptionsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isBatchTestingNodes = MutableStateFlow(false)
    val isBatchTestingNodes: StateFlow<Boolean> = _isBatchTestingNodes.asStateFlow()

    private val _nodeStatusMessage = MutableStateFlow<String?>(null)
    val nodeStatusMessage: StateFlow<String?> = _nodeStatusMessage.asStateFlow()

    private val _antigravityOAuthState = MutableStateFlow<AntigravityOAuthUiState>(AntigravityOAuthUiState.Idle)
    val antigravityOAuthState: StateFlow<AntigravityOAuthUiState> = _antigravityOAuthState.asStateFlow()

    private val _updateState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val updateState: StateFlow<AppUpdateUiState> = _updateState.asStateFlow()

    private val _backupState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val backupState: StateFlow<BackupUiState> = _backupState.asStateFlow()

    private var activeOAuthSession: ActiveAntigravityOAuthSession? = null
    private var oauthWaitJob: Job? = null
    private var batchTestJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var lastAutoResumeCheckMs: Long = 0L

    val isLibboxAvailable: Boolean = app.proxyEngine.isLibboxAvailable()

    fun observeAccountHistory(accountId: String): Flow<List<QuotaHistoryPoint>> =
        repository.observeAccountHistory(accountId, days = 7)

    fun refreshIfStaleOnResume() {
        viewModelScope.launch {
            if (_isRefreshing.value) return@launch
            val currentSettings = repository.settingsFlow.first()
            val thresholdMin = currentSettings.autoRefreshOnResumeMinutes
            if (thresholdMin <= 0) return@launch

            val now = System.currentTimeMillis()
            if (now - lastAutoResumeCheckMs < 60_000L) return@launch
            lastAutoResumeCheckMs = now

            val currentAccounts = repository.getAccountsWithQuotaOnce()
            if (currentAccounts.isEmpty()) return@launch

            val thresholdMs = thresholdMin * 60_000L
            val hasStale = currentAccounts.any { item ->
                val updatedAt = item.updatedAtEpochMs
                updatedAt == null || (now - updatedAt) >= thresholdMs
            }
            if (hasStale) {
                refreshAll(force = false)
            }
        }
    }

    fun refreshAll(force: Boolean = true) {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                repository.refreshAll(force = force)
                updateWidgetsAndBrief()
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun refreshAccount(accountId: String) {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                repository.refreshAccountById(accountId, force = true)
                updateWidgetsAndBrief()
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun addAccount(
        providerType: ProviderType,
        label: String,
        credential: String,
        routePolicy: RoutePolicy,
        customEndpoint: String?
    ) {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val created = repository.addAccount(providerType, label, credential, routePolicy, customEndpoint)
                repository.refreshAccount(created, force = true)
                updateWidgetsAndBrief()
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun updateAccount(
        accountId: String,
        label: String,
        routePolicy: RoutePolicy,
        customEndpoint: String?,
        newCredential: String?
    ) {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val updated = repository.updateAccount(
                    accountId = accountId,
                    label = label,
                    routePolicy = routePolicy,
                    customEndpoint = customEndpoint,
                    newCredential = newCredential
                )
                if (updated != null) {
                    repository.refreshAccount(updated, force = true)
                    updateWidgetsAndBrief()
                }
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun reorderAccounts(orderedAccountIds: List<String>) {
        viewModelScope.launch {
            repository.reorderAccounts(orderedAccountIds)
            updateWidgetsAndBrief()
        }
    }

    fun deleteAccount(accountId: String) {
        viewModelScope.launch {
            repository.deleteAccount(accountId)
            updateWidgetsAndBrief()
        }
    }

    fun startAntigravityWebLogin(routePolicy: RoutePolicy, onOpenUrl: (String) -> Unit) {
        cancelAntigravityWebLogin()
        oauthWaitJob = viewModelScope.launch {
            val active = runCatching {
                withContext(Dispatchers.IO) { AntigravityOAuthManager.startSession() }
            }.getOrElse { err ->
                _antigravityOAuthState.value = AntigravityOAuthUiState.Error(
                    "启动本地回调端口失败: ${err.message}"
                )
                return@launch
            }
            activeOAuthSession = active
            _antigravityOAuthState.value = AntigravityOAuthUiState.WaitingForBrowser(
                authUrl = active.session.authUrl,
                port = active.session.port
            )
            onOpenUrl(active.session.authUrl)

            try {
                val code = AntigravityOAuthManager.awaitCallbackCode(active)
                active.close()
                completeOAuthCodeExchange(code, active, routePolicy)
            } catch (_: CancellationException) {
                active.close()
            } catch (err: Exception) {
                active.close()
                if (_antigravityOAuthState.value is AntigravityOAuthUiState.WaitingForBrowser) {
                    _antigravityOAuthState.value = AntigravityOAuthUiState.Error(
                        message = err.message ?: "网页授权失败",
                        authUrl = active.session.authUrl
                    )
                }
            }
        }
    }

    fun submitAntigravityManualCallback(rawCallbackInput: String, routePolicy: RoutePolicy) {
        val active = activeOAuthSession
        if (active == null) {
            _antigravityOAuthState.value = AntigravityOAuthUiState.Error("请先点击「Google 网页登录」生成登录链接")
            return
        }
        val code = runCatching {
            AntigravityOAuthManager.extractCodeFromManualInput(rawCallbackInput, active.session.state)
        }.getOrElse { err ->
            _antigravityOAuthState.value = AntigravityOAuthUiState.Error(
                message = err.message ?: "无法从回调链接提取授权码",
                authUrl = active.session.authUrl
            )
            return
        }

        oauthWaitJob?.cancel()
        active.close()
        viewModelScope.launch {
            completeOAuthCodeExchange(code, active, routePolicy)
        }
    }

    private suspend fun completeOAuthCodeExchange(
        code: String,
        active: ActiveAntigravityOAuthSession,
        routePolicy: RoutePolicy
    ) {
        _antigravityOAuthState.value = AntigravityOAuthUiState.ExchangingToken
        val result = repository.exchangeAntigravityOAuthCode(code, active.session, routePolicy)
        result.fold(
            onSuccess = { oauth ->
                activeOAuthSession = null
                _antigravityOAuthState.value = AntigravityOAuthUiState.Success(
                    credentialJson = oauth.credentialJson,
                    email = oauth.email
                )
            },
            onFailure = { err ->
                _antigravityOAuthState.value = AntigravityOAuthUiState.Error(
                    message = err.message ?: "换取 Google Token 失败",
                    authUrl = active.session.authUrl
                )
            }
        )
    }

    fun cancelAntigravityWebLogin() {
        oauthWaitJob?.cancel()
        oauthWaitJob = null
        activeOAuthSession?.close()
        activeOAuthSession = null
        _antigravityOAuthState.value = AntigravityOAuthUiState.Idle
    }

    fun importNodesFromText(rawText: String) {
        viewModelScope.launch {
            val count = repository.importNodesFromText(rawText)
            _nodeStatusMessage.value = if (count > 0) "成功导入 $count 个节点" else "未识别到有效节点链接"
        }
    }

    fun importSubscription(url: String, viaDefaultNode: Boolean, name: String? = null) {
        viewModelScope.launch {
            _nodeStatusMessage.value = "正在拉取订阅..."
            val result = repository.importSubscriptionUrl(url, viaDefaultNode, customName = name)
            _nodeStatusMessage.value = result.fold(
                onSuccess = { "订阅更新成功，共导入 $it 个节点" },
                onFailure = { "订阅拉取失败: ${it.message}" }
            )
        }
    }

    fun refreshSubscription(url: String) {
        viewModelScope.launch {
            _nodeStatusMessage.value = "正在更新订阅..."
            val result = repository.refreshSubscription(url)
            _nodeStatusMessage.value = result.fold(
                onSuccess = { "订阅已更新，共 $it 个节点" },
                onFailure = { "订阅更新失败: ${it.message}" }
            )
        }
    }

    fun deleteSubscription(url: String, deleteNodes: Boolean = true) {
        viewModelScope.launch {
            repository.deleteSubscription(url, deleteNodes = deleteNodes)
            _nodeStatusMessage.value = if (deleteNodes) "已删除订阅及其节点" else "已移除订阅记录"
        }
    }

    fun setDefaultNode(nodeId: String) {
        viewModelScope.launch {
            repository.setDefaultNode(nodeId)
            _nodeStatusMessage.value = "已更新全局默认节点"
        }
    }

    fun testNodeLatency(node: ProxyNode) {
        viewModelScope.launch {
            _nodeStatusMessage.value = "正在测速 ${node.name}..."
            val res = repository.testNodeLatency(node)
            _nodeStatusMessage.value = res.fold(
                onSuccess = { "${node.name} 连通正常 (${it}ms)" },
                onFailure = { "${node.name} 测速失败: ${it.message}" }
            )
        }
    }

    fun testAllNodesLatency() {
        if (_isBatchTestingNodes.value) return
        batchTestJob = viewModelScope.launch {
            _isBatchTestingNodes.value = true
            _nodeStatusMessage.value = "正在批量测速..."
            try {
                val (ok, total) = repository.testAllNodesLatency { tested, all, passed ->
                    _nodeStatusMessage.value = "正在测速 $tested/$all（可用 $passed）..."
                }
                _nodeStatusMessage.value = if (total == 0) {
                    "暂无可测速的节点"
                } else {
                    "全部测速完成：$ok/$total 个节点可用，已按延迟排序"
                }
            } finally {
                _isBatchTestingNodes.value = false
            }
        }
    }

    fun deleteNode(nodeId: String) {
        viewModelScope.launch {
            repository.deleteNode(nodeId)
        }
    }

    fun updateSettings(newSettings: AppSettings) {
        viewModelScope.launch {
            repository.updateSettings(newSettings)
            QuotaSyncWorker.schedulePeriodic(app, newSettings.refreshIntervalMinutes)
            updateWidgetsAndBrief(newSettings)
        }
    }

    // region App Update Check & In-App Download

    fun checkForAppUpdate() {
        if (_updateState.value is AppUpdateUiState.Checking ||
            _updateState.value is AppUpdateUiState.Downloading
        ) return
        viewModelScope.launch {
            _updateState.value = AppUpdateUiState.Checking
            val res = repository.checkForAppUpdate()
            _updateState.value = res.fold(
                onSuccess = { check ->
                    if (check.hasUpdate) {
                        AppUpdateUiState.UpdateAvailable(check)
                    } else {
                        AppUpdateUiState.UpToDate(check.currentVersion)
                    }
                },
                onFailure = { err ->
                    AppUpdateUiState.Error(err.message ?: "检查更新失败，请检查网络或代理节点")
                }
            )
        }
    }

    fun downloadUpdateApk(release: AppReleaseInfo) {
        val url = release.apkDownloadUrl
        if (url.isNullOrBlank()) {
            _updateState.value = AppUpdateUiState.Error("该版本未提供可直接下载的 APK 文件")
            return
        }
        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            val expectedSize = release.apkSizeBytes ?: -1L
            _updateState.value = AppUpdateUiState.Downloading(
                release = release,
                downloadedBytes = 0L,
                totalBytes = expectedSize
            )
            val targetFile = withContext(Dispatchers.IO) {
                AppUpdateInstaller.prepareTargetApkFile(app, release.apkName)
            }
            var lastEmitMs = 0L
            try {
                val res = repository.downloadUpdateApk(url, targetFile) { downloaded, total ->
                    val now = System.currentTimeMillis()
                    val resolvedTotal = if (total > 0L) total else expectedSize
                    if (now - lastEmitMs >= 150L || (resolvedTotal > 0L && downloaded >= resolvedTotal)) {
                        lastEmitMs = now
                        _updateState.value = AppUpdateUiState.Downloading(
                            release = release,
                            downloadedBytes = downloaded,
                            totalBytes = resolvedTotal
                        )
                    }
                }
                _updateState.value = res.fold(
                    onSuccess = { file -> AppUpdateUiState.ReadyToInstall(release, file) },
                    onFailure = { err ->
                        AppUpdateUiState.Error("下载失败: ${err.message ?: "网络异常"}")
                    }
                )
            } catch (_: CancellationException) {
                _updateState.value = AppUpdateUiState.Idle
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _updateState.value = AppUpdateUiState.Idle
    }

    fun dismissUpdateState() {
        if (_updateState.value !is AppUpdateUiState.Downloading) {
            _updateState.value = AppUpdateUiState.Idle
        }
    }

    // endregion

    // region Encrypted Backup & Restore

    fun exportBackupToUri(uri: Uri, passphrase: String) {
        viewModelScope.launch {
            _backupState.value = BackupUiState.Working("正在加密并导出备份...")
            val result = backupManager.exportEncryptedBackup(passphrase)
            result.fold(
                onSuccess = { encryptedBytes ->
                    val writeRes = withContext(Dispatchers.IO) {
                        runCatching {
                            app.contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(encryptedBytes)
                                out.flush()
                            } ?: error("无法打开目标文件进行写入")
                        }
                    }
                    _backupState.value = writeRes.fold(
                        onSuccess = {
                            BackupUiState.ResultMessage("加密备份导出成功（${encryptedBytes.size / 1024 + 1} KB）")
                        },
                        onFailure = { err ->
                            BackupUiState.ResultMessage("写入备份文件失败: ${err.message}", isError = true)
                        }
                    )
                },
                onFailure = { err ->
                    _backupState.value = BackupUiState.ResultMessage(
                        err.message ?: "生成加密备份失败",
                        isError = true
                    )
                }
            )
        }
    }

    fun inspectBackupFromUri(uri: Uri, passphrase: String) {
        viewModelScope.launch {
            _backupState.value = BackupUiState.Working("正在解密校验备份文件...")
            val bytesRes = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("无法读取所选备份文件")
                }
            }
            val rawBytes = bytesRes.getOrElse { err ->
                _backupState.value = BackupUiState.ResultMessage("读取文件失败: ${err.message}", isError = true)
                return@launch
            }
            val inspectRes = backupManager.inspectBackup(rawBytes, passphrase)
            _backupState.value = inspectRes.fold(
                onSuccess = { preview -> BackupUiState.PreviewReady(preview) },
                onFailure = { err ->
                    BackupUiState.ResultMessage(err.message ?: "备份解密失败", isError = true)
                }
            )
        }
    }

    fun confirmRestoreBackup(preview: BackupPreview, mode: RestoreMode) {
        viewModelScope.launch {
            _backupState.value = BackupUiState.Working("正在恢复账号、节点与设置...")
            val res = backupManager.restoreBackup(preview.payload, mode)
            res.fold(
                onSuccess = { summary ->
                    val currentSettings = repository.settingsFlow.first()
                    QuotaSyncWorker.schedulePeriodic(app, currentSettings.refreshIntervalMinutes)
                    updateWidgetsAndBrief(currentSettings)
                    val modeText = if (mode == RestoreMode.REPLACE) "覆盖恢复" else "合并恢复"
                    _backupState.value = BackupUiState.ResultMessage(
                        "${modeText}完成：${summary.accountsRestored} 个账号、${summary.nodesRestored} 个节点、${summary.subscriptionsRestored} 个订阅"
                    )
                },
                onFailure = { err ->
                    _backupState.value = BackupUiState.ResultMessage(
                        "恢复失败: ${err.message}",
                        isError = true
                    )
                }
            )
        }
    }

    fun resetBackupState() {
        _backupState.value = BackupUiState.Idle
    }

    // endregion

    private suspend fun updateWidgetsAndBrief(overrideSettings: AppSettings? = null) {
        runCatching {
            com.usages.app.feature.widget.BentoGridWidget().updateAll(app)
            SingleAccountWidget().updateAll(app)
            MultiAccountWidget().updateAll(app)
        }
        runCatching {
            val currentSettings = overrideSettings ?: repository.settingsFlow.first()
            val currentAccounts = repository.getAccountsWithQuotaOnce()
            QuotaAlertManager.updatePersistentStatusBrief(
                context = app,
                accounts = currentAccounts,
                enabled = currentSettings.enablePersistentStatusNotification
            )
        }
    }

    override fun onCleared() {
        cancelAntigravityWebLogin()
        batchTestJob?.cancel()
        updateDownloadJob?.cancel()
        super.onCleared()
    }
}
