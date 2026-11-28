package com.usages.app.feature.dashboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.*
import java.util.Locale
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    accounts: List<AccountWithQuota>,
    nodes: List<ProxyNode>,
    isRefreshing: Boolean,
    onRefreshAll: () -> Unit,
    onRefreshAccount: (String) -> Unit,
    onAddAccount: (ProviderType, String, String, RoutePolicy, String?) -> Unit,
    onDeleteAccount: (String) -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("订阅额度", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = onRefreshAll, enabled = !isRefreshing) {
                        Icon(Icons.Default.Refresh, contentDescription = "全部刷新")
                    }
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "添加账号")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (isRefreshing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (accounts.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "还没有添加 AI 订阅账号",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "支持 Kimi Code（直连）、OpenCode Go/Zen 与 Antigravity 反重力（走自备节点）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { showAddDialog = true }) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("添加第一个订阅")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(accounts, key = { it.account.accountId }) { item ->
                        AccountQuotaCard(
                            item = item,
                            onRefresh = { onRefreshAccount(item.account.accountId) },
                            onDelete = { onDeleteAccount(item.account.accountId) }
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddAccountDialog(
            nodes = nodes,
            onDismiss = { showAddDialog = false },
            onConfirm = { type, label, cred, policy, endpoint ->
                onAddAccount(type, label, cred, policy, endpoint)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun AccountQuotaCard(
    item: AccountWithQuota,
    onRefresh: () -> Unit,
    onDelete: () -> Unit
) {
    var expandModels by remember { mutableStateOf(false) }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.account.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = item.snapshot?.planName ?: item.account.providerType.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val routeBadge = when (item.account.routePolicy) {
                            is RoutePolicy.Direct -> "直连"
                            else -> "节点: ${item.resolvedNodeName ?: "默认"}"
                        }
                        Text(
                            text = routeBadge,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "删除")
                }
            }

            if (item.lastError != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = item.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            val snapshot = item.snapshot
            if (snapshot != null) {
                Spacer(Modifier.height(12.dp))
                snapshot.windows.forEach { window ->
                    QuotaWindowBar(window)
                    Spacer(Modifier.height(8.dp))
                }

                if (snapshot.credits != null) {
                    Text(
                        text = "余额: ${String.format(Locale.US, "%.2f", snapshot.credits.remainingAmount)} ${snapshot.credits.currency}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(6.dp))
                }

                if (snapshot.modelQuotas.isNotEmpty()) {
                    val displayed = if (expandModels) snapshot.modelQuotas else snapshot.modelQuotas.take(3)
                    displayed.forEach { mq ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = mq.modelName,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "剩 ${mq.remainingPercent.toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = remainingColor(mq.remainingPercent)
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (mq.remainingPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(5.dp),
                            color = remainingColor(mq.remainingPercent)
                        )
                    }
                    if (snapshot.modelQuotas.size > 3) {
                        TextButton(
                            onClick = { expandModels = !expandModels },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text(if (expandModels) "收起模型列表" else "展开全部 ${snapshot.modelQuotas.size} 个模型")
                            Icon(
                                if (expandModels) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null
                            )
                        }
                    }
                }
            } else if (item.lastError == null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "点击右上角刷新按钮获取最新额度",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item.updatedAtEpochMs?.let { ts ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "更新于 ${formatRelativeAgo(ts)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun QuotaWindowBar(window: QuotaWindow) {
    val remaining = (100f - window.usedPercent).coerceIn(0f, 100f)
    val barColor = remainingColor(remaining)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = window.label, style = MaterialTheme.typography.bodySmall)
            val resetText = window.resetAtEpochMs?.let { " · ${formatCountdown(it)}" }.orEmpty()
            Text(
                text = "剩 ${remaining.toInt()}%$resetText",
                style = MaterialTheme.typography.labelMedium,
                color = barColor
            )
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { remaining / 100f },
            modifier = Modifier.fillMaxWidth().height(7.dp),
            color = barColor
        )
    }
}

@Composable
private fun AddAccountDialog(
    nodes: List<ProxyNode>,
    onDismiss: () -> Unit,
    onConfirm: (ProviderType, String, String, RoutePolicy, String?) -> Unit
) {
    var selectedType by remember { mutableStateOf(ProviderType.KIMI_CODE) }
    var label by remember { mutableStateOf("") }
    var credential by remember { mutableStateOf("") }
    var customEndpoint by remember { mutableStateOf("") }
    var useDirect by remember { mutableStateOf(true) }
    var specificNodeId by remember { mutableStateOf<String?>(null) }

    val credentialHint = when (selectedType) {
        ProviderType.KIMI_CODE -> "粘贴 Kimi Code 专属 Coding Plan Key（非普通 API Key）"
        ProviderType.OPENCODE_GO, ProviderType.OPENCODE_ZEN -> "粘贴 OpenCode Console API Key"
        ProviderType.ANTIGRAVITY -> "粘贴电脑端导出的 OAuth JSON（含 refresh_token）或 Bearer Token"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加订阅账号") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("选择平台", style = MaterialTheme.typography.labelMedium)
                ProviderType.entries.forEach { type ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = selectedType == type,
                            onClick = {
                                selectedType = type
                                useDirect = type.defaultDirect
                                specificNodeId = null
                            }
                        )
                        Text(type.displayName)
                    }
                }

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("账号备注（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = credential,
                    onValueChange = { credential = it },
                    label = { Text("凭证 Key / Token") },
                    supportingText = { Text(credentialHint) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = customEndpoint,
                    onValueChange = { customEndpoint = it },
                    label = { Text("自定义查询接口 URL（可选，留空用默认）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("直连（不走代理节点）")
                    Switch(checked = useDirect, onCheckedChange = { useDirect = it })
                }

                if (!useDirect && nodes.isNotEmpty()) {
                    Text("可选：绑定独享节点（不选则走全局默认节点）", style = MaterialTheme.typography.labelSmall)
                    nodes.take(5).forEach { node ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = specificNodeId == node.id,
                                onClick = {
                                    specificNodeId = if (specificNodeId == node.id) null else node.id
                                }
                            )
                            Text("${node.name} (${node.protocol})", maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val policy = when {
                        useDirect -> RoutePolicy.Direct
                        specificNodeId != null -> RoutePolicy.SpecificNode(specificNodeId!!)
                        else -> RoutePolicy.DefaultNode
                    }
                    onConfirm(selectedType, label, credential, policy, customEndpoint.ifBlank { null })
                },
                enabled = credential.isNotBlank()
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun remainingColor(remainingPercent: Float): Color = when {
    remainingPercent >= 50f -> Color(0xFF10B981)
    remainingPercent >= 20f -> Color(0xFFF59E0B)
    else -> Color(0xFFEF4444)
}

private fun formatCountdown(resetAtEpochMs: Long): String {
    val diffMin = max(0L, (resetAtEpochMs - System.currentTimeMillis()) / 60_000L)
    val hours = diffMin / 60
    val mins = diffMin % 60
    return if (hours > 0) "${hours}h ${mins}m 后重置" else "${mins}m 后重置"
}

private fun formatRelativeAgo(updatedAtMs: Long): String {
    val diffSec = max(0L, (System.currentTimeMillis() - updatedAtMs) / 1000L)
    return when {
        diffSec < 60 -> "刚刚"
        diffSec < 3600 -> "${diffSec / 60} 分钟前"
        else -> "${diffSec / 3600} 小时前"
    }
}
