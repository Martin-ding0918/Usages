package com.usages.app

import android.app.Application
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.AppSettings
import com.usages.app.core.model.ProviderType
import com.usages.app.core.model.ProxyNode
import com.usages.app.core.model.RoutePolicy
import com.usages.app.feature.widget.MultiAccountWidget
import com.usages.app.feature.widget.SingleAccountWidget
import com.usages.app.worker.QuotaSyncWorker
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as UsagesApplication
    private val repository = app.repository

    val accounts: StateFlow<List<AccountWithQuota>> = repository.accountsWithQuotaFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val nodes: StateFlow<List<ProxyNode>> = repository.nodesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<AppSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _nodeStatusMessage = MutableStateFlow<String?>(null)
    val nodeStatusMessage: StateFlow<String?> = _nodeStatusMessage.asStateFlow()

    val isLibboxAvailable: Boolean = app.proxyEngine.isLibboxAvailable()

    fun refreshAll(force: Boolean = false) {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                repository.refreshAll(force = force)
                updateWidgets()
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
                updateWidgets()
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
            val created = repository.addAccount(providerType, label, credential, routePolicy, customEndpoint)
            repository.refreshAccount(created, force = true)
            updateWidgets()
        }
    }

    fun deleteAccount(accountId: String) {
        viewModelScope.launch {
            repository.deleteAccount(accountId)
            updateWidgets()
        }
    }

    fun importNodesFromText(rawText: String) {
        viewModelScope.launch {
            val count = repository.importNodesFromText(rawText)
            _nodeStatusMessage.value = if (count > 0) "成功导入 $count 个节点" else "未识别到有效节点链接"
        }
    }

    fun importSubscription(url: String, viaDefaultNode: Boolean) {
        viewModelScope.launch {
            _nodeStatusMessage.value = "正在拉取订阅..."
            val result = repository.importSubscriptionUrl(url, viaDefaultNode)
            _nodeStatusMessage.value = result.fold(
                onSuccess = { "订阅更新成功，共导入 $it 个节点" },
                onFailure = { "订阅拉取失败: ${it.message}" }
            )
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

    fun deleteNode(nodeId: String) {
        viewModelScope.launch {
            repository.deleteNode(nodeId)
        }
    }

    fun updateSettings(newSettings: AppSettings) {
        viewModelScope.launch {
            repository.updateSettings(newSettings)
            QuotaSyncWorker.schedulePeriodic(app, newSettings.refreshIntervalMinutes)
        }
    }

    private suspend fun updateWidgets() {
        runCatching {
            SingleAccountWidget().updateAll(app)
            MultiAccountWidget().updateAll(app)
        }
    }
}
