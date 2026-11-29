package com.usages.app.feature.nodes

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.usages.app.core.model.ProxyNode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodesScreen(
    nodes: List<ProxyNode>,
    libboxAvailable: Boolean,
    statusMessage: String?,
    onImportRawText: (String) -> Unit,
    onImportSubscription: (String, Boolean) -> Unit,
    onSetDefault: (String) -> Unit,
    onTestLatency: (ProxyNode) -> Unit,
    onDeleteNode: (String) -> Unit
) {
    var showImportDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("节点与订阅", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { showImportDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "导入节点")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            Surface(
                color = if (libboxAvailable) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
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

            if (nodes.isEmpty()) {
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
                    items(nodes, key = { it.id }) { node ->
                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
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
                                            maxLines = 1
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    val latencyStr = node.lastLatencyMs?.let { "${it}ms" } ?: "未测速"
                                    Text(
                                        text = "${node.protocol.uppercase()} · ${node.host}:${node.port} · $latencyStr",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!node.isDefault) {
                                    TextButton(onClick = { onSetDefault(node.id) }) {
                                        Text("设为默认")
                                    }
                                }
                                IconButton(onClick = { onTestLatency(node) }) {
                                    Icon(Icons.Default.Speed, contentDescription = "测速")
                                }
                                IconButton(onClick = { onDeleteNode(node.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "删除")
                                }
                            }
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
            onImportSub = { url, viaNode ->
                onImportSubscription(url, viaNode)
                showImportDialog = false
            }
        )
    }
}

@Composable
private fun ImportNodeDialog(
    hasDefaultNode: Boolean,
    onDismiss: () -> Unit,
    onImportRaw: (String) -> Unit,
    onImportSub: (String, Boolean) -> Unit
) {
    var tabIndex by remember { mutableIntStateOf(0) }
    var rawText by remember { mutableStateOf("") }
    var subUrl by remember { mutableStateOf("") }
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
                    if (tabIndex == 0) onImportRaw(rawText) else onImportSub(subUrl, viaDefaultNode)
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
