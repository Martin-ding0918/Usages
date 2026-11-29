package com.usages.app.feature.nodes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.usages.app.core.model.ProxyNode
import com.usages.app.core.model.SubscriptionSource
import com.usages.app.core.util.QuotaFormatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodesScreen(
    nodes: List<ProxyNode>,
    subscriptions: List<SubscriptionSource>,
    libboxAvailable: Boolean,
    isBatchTesting: Boolean,
    statusMessage: String?,
    onImportRawText: (String) -> Unit,
    onImportSubscription: (String, Boolean, String?) -> Unit,
    onRefreshSubscription: (String) -> Unit,
    onDeleteSubscription: (String, Boolean) -> Unit,
    onSetDefault: (String) -> Unit,
    onTestLatency: (ProxyNode) -> Unit,
    onTestAllLatency: () -> Unit,
    onDeleteNode: (String) -> Unit
) {
    var showImportDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingDeleteSub by remember { mutableStateOf<SubscriptionSource?>(null) }

    val filteredNodes = remember(nodes, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) nodes
        else nodes.filter {
            it.name.lowercase().contains(q) ||
                it.protocol.lowercase().contains(q) ||
                it.host.lowercase().contains(q)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = { Text("节点与订阅", fontWeight = FontWeight.Bold) },
                actions = {
                    if (nodes.isNotEmpty()) {
                        TextButton(
                            onClick = onTestAllLatency,
                            enabled = !isBatchTesting
                        ) {
                            Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isBatchTesting) "测速中..." else "全部测速")
                        }
                    }
                    IconButton(onClick = { showImportDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "导入节点")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (isBatchTesting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Surface(
                color = if (libboxAvailable) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (libboxAvailable) {
                        "内置 sing-box 代理内核已就绪 · 仅本 App 生效，不抢占系统 VPN"
                    } else {
                        "未内置 sing-box 内核：当前原生支持 SOCKS5 / HTTP 节点；通过 GitHub Actions 编译将自动内置 sing-box 解锁 VLESS / VMess / Trojan / SS / Hysteria2"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (libboxAvailable) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            if (!statusMessage.isNullOrBlank()) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            if (nodes.isEmpty() && subscriptions.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("尚未导入节点", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "支持节点 URI、Base64 / Clash YAML / sing-box JSON 订阅，仅用于 Antigravity 和 OpenCode 刷新",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { showImportDialog = true }) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("导入节点 / 订阅")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (subscriptions.isNotEmpty()) {
                        item(key = "header_subscriptions") {
                            Text(
                                text = "已保存订阅（${subscriptions.size}）",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        items(subscriptions, key = { "sub_${it.url}" }) { sub ->
                            SubscriptionCard(
                                subscription = sub,
                                onRefresh = { onRefreshSubscription(sub.url) },
                                onDelete = { pendingDeleteSub = sub }
                            )
                        }
                    }

                    if (nodes.isNotEmpty()) {
                        item(key = "header_nodes") {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "节点列表（${nodes.size}）",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (nodes.size > 6) {
                            item(key = "node_search") {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("搜索节点名 / 协议 / 域名") },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        items(filteredNodes, key = { it.id }) { node ->
                            NodeCard(
                                node = node,
                                isBatchTesting = isBatchTesting,
                                onSetDefault = { onSetDefault(node.id) },
                                onTestLatency = { onTestLatency(node) },
                                onDelete = { onDeleteNode(node.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showImportDialog) {
        ImportNodeDialog(
            hasDefaultNode = nodes.any { it.isDefault },
            onDismiss = { showImportDialog = false },
            onImportRaw = {
                onImportRawText(it)
                showImportDialog = false
            },
            onImportSub = { url, viaNode, name ->
                onImportSubscription(url, viaNode, name)
                showImportDialog = false
            }
        )
    }

    pendingDeleteSub?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSub = null },
            title = { Text("删除订阅") },
            text = { Text("确定删除订阅「${target.name}」及其导入的所有节点吗？") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSubscription(target.url, true)
                        pendingDeleteSub = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("删除订阅和节点")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        onDeleteSubscription(target.url, false)
                        pendingDeleteSub = null
                    }) {
                        Text("仅删记录")
                    }
                    TextButton(onClick = { pendingDeleteSub = null }) {
                        Text("取消")
                    }
                }
            }
        )
    }
}

@Composable
private fun SubscriptionCard(
    subscription: SubscriptionSource,
    onRefresh: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = subscription.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    val updatedText = subscription.lastUpdatedEpochMs?.let {
                        "更新于 ${QuotaFormatters.formatRelativeAgo(it)}"
                    } ?: "尚未刷新"
                    val modeText = if (subscription.viaDefaultNode) "经默认节点" else "直连"
                    Text(
                        text = "${subscription.nodeCount} 个节点 · $modeText · $updatedText",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Sync, contentDescription = "更新订阅")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "删除订阅")
                }
            }
            if (!subscription.lastError.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subscription.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun NodeCard(
    node: ProxyNode,
    isBatchTesting: Boolean,
    onSetDefault: () -> Unit,
    onTestLatency: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = if (node.isDefault) 1.5.dp else 1.dp,
            color = if (node.isDefault) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (node.isDefault) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = "默认节点",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(2.dp))
                val latencyStr = node.lastLatencyMs?.let { "${it}ms" } ?: "未测速"
                Text(
                    text = "${node.protocol.uppercase()} · ${node.host}:${node.port} · $latencyStr",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!node.isDefault) {
                TextButton(onClick = onSetDefault) {
                    Text("设为默认")
                }
            }
            IconButton(onClick = onTestLatency, enabled = !isBatchTesting) {
                Icon(Icons.Default.Speed, contentDescription = "测速")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "删除")
            }
        }
    }
}

@Composable
private fun ImportNodeDialog(
    hasDefaultNode: Boolean,
    onDismiss: () -> Unit,
    onImportRaw: (String) -> Unit,
    onImportSub: (String, Boolean, String?) -> Unit
) {
    var tabIndex by remember { mutableIntStateOf(0) }
    var rawText by remember { mutableStateOf("") }
    var subUrl by remember { mutableStateOf("") }
    var subName by remember { mutableStateOf("") }
    var viaDefaultNode by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入节点 / 订阅") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TabRow(selectedTabIndex = tabIndex) {
                    Tab(selected = tabIndex == 0, onClick = { tabIndex = 0 }, text = { Text("节点 URI") })
                    Tab(selected = tabIndex == 1, onClick = { tabIndex = 1 }, text = { Text("订阅链接") })
                }
                if (tabIndex == 0) {
                    OutlinedTextField(
                        value = rawText,
                        onValueChange = { rawText = it },
                        label = { Text("粘贴节点链接 / Base64 / Clash YAML") },
                        supportingText = { Text("支持 vless / vmess / trojan / ss / hysteria2 / socks5 / http") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = subName,
                        onValueChange = { subName = it },
                        label = { Text("订阅名称（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = subUrl,
                        onValueChange = { subUrl = it },
                        label = { Text("订阅 URL") },
                        supportingText = { Text("支持 Base64、Clash/Mihomo YAML 与 sing-box JSON 订阅") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("通过当前默认节点拉取", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = viaDefaultNode,
                            onCheckedChange = { viaDefaultNode = it },
                            enabled = hasDefaultNode
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (tabIndex == 0) {
                        onImportRaw(rawText)
                    } else {
                        onImportSub(subUrl, viaDefaultNode, subName.ifBlank { null })
                    }
                },
                enabled = if (tabIndex == 0) rawText.isNotBlank() else subUrl.isNotBlank()
            ) {
                Text("导入")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
