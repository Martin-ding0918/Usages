package com.usages.app.feature.dashboard

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.usages.app.AntigravityOAuthUiState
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
    antigravityOAuthState: AntigravityOAuthUiState,
    onRefreshAll: () -> Unit,
    onRefreshAccount: (String) -> Unit,
    onAddAccount: (ProviderType, String, String, RoutePolicy, String?) -> Unit,
    onDeleteAccount: (String) -> Unit,
    onStartAntigravityWebLogin: (RoutePolicy, (String) -> Unit) -> Unit,
    onSubmitAntigravityManualCallback: (String, RoutePolicy) -> Unit,
    onCancelAntigravityWebLogin: () -> Unit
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
                            text = "支持 Kimi Code（直连）、OpenCode Go/Zen 与 Antigravity 反重力（支持 Google 网页登录）",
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
            antigravityOAuthState = antigravityOAuthState,
            onDismiss = {
                onCancelAntigravityWebLogin()
                showAddDialog = false
            },
            onConfirm = { type, label, cred, policy, endpoint ->
                onCancelAntigravityWebLogin()
                onAddAccount(type, label, cred, policy, endpoint)
                showAddDialog = false
            },
            onStartAntigravityWebLogin = onStartAntigravityWebLogin,
            onSubmitAntigravityManualCallback = onSubmitAntigravityManualCallback,
            onCancelAntigravityWebLogin = onCancelAntigravityWebLogin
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
    antigravityOAuthState: AntigravityOAuthUiState,
    onDismiss: () -> Unit,
    onConfirm: (ProviderType, String, String, RoutePolicy, String?) -> Unit,
    onStartAntigravityWebLogin: (RoutePolicy, (String) -> Unit) -> Unit,
    onSubmitAntigravityManualCallback: (String, RoutePolicy) -> Unit,
    onCancelAntigravityWebLogin: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var selectedType by remember { mutableStateOf(ProviderType.KIMI_CODE) }
    var label by remember { mutableStateOf("") }
    var credential by remember { mutableStateOf("") }
    var customEndpoint by remember { mutableStateOf("") }
    var useDirect by remember { mutableStateOf(true) }
    var specificNodeId by remember { mutableStateOf<String?>(null) }
    var manualCallbackUrl by remember { mutableStateOf("") }

    fun currentRoutePolicy(): RoutePolicy = when {
        useDirect -> RoutePolicy.Direct
        specificNodeId != null -> RoutePolicy.SpecificNode(specificNodeId!!)
        else -> RoutePolicy.DefaultNode
    }

    fun openBrowserUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, "未找到浏览器，请复制登录链接手动打开", Toast.LENGTH_LONG).show()
        }
    }

    // Auto-fill credential and email label once Google web OAuth succeeds
    LaunchedEffect(antigravityOAuthState) {
        if (antigravityOAuthState is AntigravityOAuthUiState.Success) {
            credential = antigravityOAuthState.credentialJson
            if (label.isBlank() && !antigravityOAuthState.email.isNullOrBlank()) {
                label = antigravityOAuthState.email
            }
        }
    }

    val credentialHint = when (selectedType) {
        ProviderType.KIMI_CODE -> "粘贴 Kimi Code 专属 Coding Plan Key（非普通 API Key）"
        ProviderType.OPENCODE_GO, ProviderType.OPENCODE_ZEN -> "粘贴 OpenCode Console API Key"
        ProviderType.ANTIGRAVITY -> "推荐上方网页一键登录；也可手动粘贴导出 JSON、裸 1//... Refresh Token 或 Bearer Token"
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
                                if (selectedType == ProviderType.ANTIGRAVITY && type != ProviderType.ANTIGRAVITY) {
                                    onCancelAntigravityWebLogin()
                                }
                                selectedType = type
                                useDirect = type.defaultDirect
                                specificNodeId = null
                            }
                        )
                        Text(type.displayName)
                    }
                }

                // Route selection placed before web login so token exchange uses the chosen proxy node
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

                if (selectedType == ProviderType.ANTIGRAVITY) {
                    AntigravityWebLoginSection(
                        state = antigravityOAuthState,
                        manualCallbackUrl = manualCallbackUrl,
                        onManualCallbackChange = { manualCallbackUrl = it },
                        onStartWebLogin = {
                            manualCallbackUrl = ""
                            onStartAntigravityWebLogin(currentRoutePolicy()) { url ->
                                openBrowserUrl(url)
                            }
                        },
                        onCopyAuthUrl = { url ->
                            clipboard.setText(AnnotatedString(url))
                            Toast.makeText(context, "已复制 Google 登录链接", Toast.LENGTH_SHORT).show()
                        },
                        onReopenUrl = { url -> openBrowserUrl(url) },
                        onSubmitManualCallback = {
                            onSubmitAntigravityManualCallback(manualCallbackUrl, currentRoutePolicy())
                        }
                    )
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
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(selectedType, label, credential, currentRoutePolicy(), customEndpoint.ifBlank { null })
                },
                enabled = credential.isNotBlank() && antigravityOAuthState !is AntigravityOAuthUiState.ExchangingToken
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun AntigravityWebLoginSection(
    state: AntigravityOAuthUiState,
    manualCallbackUrl: String,
    onManualCallbackChange: (String) -> Unit,
    onStartWebLogin: () -> Unit,
    onCopyAuthUrl: (String) -> Unit,
    onReopenUrl: (String) -> Unit,
    onSubmitManualCallback: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "方式一：Google 网页一键登录（推荐）",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "调起系统浏览器完成 Google 授权后自动回填 Refresh Token（换取 Token 将走上方所选节点）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = onStartWebLogin,
                enabled = state !is AntigravityOAuthUiState.ExchangingToken,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    when (state) {
                        is AntigravityOAuthUiState.WaitingForBrowser -> "重新发起 Google 网页登录"
                        is AntigravityOAuthUiState.ExchangingToken -> "正在换取 Token..."
                        is AntigravityOAuthUiState.Success -> "重新登录其他 Google 账号"
                        else -> "打开浏览器 Google 网页登录"
                    }
                )
            }

            when (state) {
                is AntigravityOAuthUiState.WaitingForBrowser -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "正在监听本地回调 (localhost:${state.port})，请在浏览器中完成登录授权后切回本 App。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onCopyAuthUrl(state.authUrl) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("复制链接", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { onReopenUrl(state.authUrl) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("再打开浏览器", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    OutlinedTextField(
                        value = manualCallbackUrl,
                        onValueChange = onManualCallbackChange,
                        label = { Text("兜底：手动粘贴回调链接 (http://localhost:...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (manualCallbackUrl.isNotBlank()) {
                        FilledTonalButton(
                            onClick = onSubmitManualCallback,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("解析回调链接完成登录")
                        }
                    }
                }
                is AntigravityOAuthUiState.ExchangingToken -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "已收到授权码，正在通过节点向 Google 换取凭证...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                is AntigravityOAuthUiState.Success -> {
                    val who = state.email?.let { "（$it）" }.orEmpty()
                    Text(
                        text = "✓ 已成功获取 Google 授权凭证$who，直接点击下方「保存」即可刷新额度。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF10B981)
                    )
                }
                is AntigravityOAuthUiState.Error -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    if (!state.authUrl.isNullOrBlank()) {
                        OutlinedTextField(
                            value = manualCallbackUrl,
                            onValueChange = onManualCallbackChange,
                            label = { Text("也可粘贴浏览器回调链接重试") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (manualCallbackUrl.isNotBlank()) {
                            FilledTonalButton(
                                onClick = onSubmitManualCallback,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("解析回调链接")
                            }
                        }
                    }
                }
                AntigravityOAuthUiState.Idle -> Unit
            }
        }
    }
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
