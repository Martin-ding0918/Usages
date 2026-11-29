package com.usages.app.feature.dashboard

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.usages.app.AntigravityOAuthUiState
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.*
import com.usages.app.core.util.QuotaFormatters
import com.usages.app.core.util.QuotaTrendAnalyzer
import com.usages.app.ui.theme.UsagesThemeExtras
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    accounts: List<AccountWithQuota>,
    nodes: List<ProxyNode>,
    isRefreshing: Boolean,
    antigravityOAuthState: AntigravityOAuthUiState,
    observeAccountHistory: (String) -> Flow<List<QuotaHistoryPoint>>,
    onRefreshAll: () -> Unit,
    onRefreshAccount: (String) -> Unit,
    onAddAccount: (ProviderType, String, String, RoutePolicy, String?) -> Unit,
    onUpdateAccount: (String, String, RoutePolicy, String?, String?) -> Unit,
    onReorderAccounts: (List<String>) -> Unit,
    onDeleteAccount: (String) -> Unit,
    onStartAntigravityWebLogin: (RoutePolicy, (String) -> Unit) -> Unit,
    onSubmitAntigravityManualCallback: (String, RoutePolicy) -> Unit,
    onCancelAntigravityWebLogin: () -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccountConfig?>(null) }
    var pendingDeleteAccount by remember { mutableStateOf<AccountConfig?>(null) }
    var trendAccountId by remember { mutableStateOf<String?>(null) }
    var isReorderMode by remember { mutableStateOf(false) }
    var reorderDraft by remember { mutableStateOf<List<AccountWithQuota>>(emptyList()) }

    // Exit reorder mode automatically if account count drops below 2
    LaunchedEffect(accounts.size) {
        if (accounts.size < 2 && isReorderMode) {
            isReorderMode = false
        }
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(accounts) {
        nowMs = System.currentTimeMillis()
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
                title = {
                    Text(
                        text = if (isReorderMode) "调整账号顺序" else "订阅额度",
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    if (isReorderMode) {
                        TextButton(
                            onClick = {
                                onReorderAccounts(reorderDraft.map { it.account.accountId })
                                isReorderMode = false
                            }
                        ) {
                            Text("完成排序", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        if (accounts.size >= 2) {
                            IconButton(
                                onClick = {
                                    reorderDraft = accounts
                                    isReorderMode = true
                                }
                            ) {
                                Icon(Icons.Default.SwapVert, contentDescription = "排序")
                            }
                        }
                        IconButton(onClick = onRefreshAll, enabled = !isRefreshing) {
                            Icon(Icons.Default.Refresh, contentDescription = "全部刷新")
                        }
                        IconButton(onClick = { showAddDialog = true }) {
                            Icon(Icons.Default.Add, contentDescription = "添加账号")
                        }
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
                            text = "支持 Kimi Code、DeepSeek 余额（直连）、OpenCode Go/Zen 与 Antigravity 反重力（支持 Google 网页登录）",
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
            } else if (isReorderMode) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "点击右侧按钮可置顶或上下移动账号，完成后首页与聚合小组件顺序将同步生效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(reorderDraft, key = { _, item -> item.account.accountId }) { index, item ->
                        ReorderAccountCard(
                            item = item,
                            index = index,
                            total = reorderDraft.size,
                            onMoveTop = {
                                if (index > 0) {
                                    val mutable = reorderDraft.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(0, moved)
                                    reorderDraft = mutable
                                }
                            },
                            onMoveUp = {
                                if (index > 0) {
                                    val mutable = reorderDraft.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(index - 1, moved)
                                    reorderDraft = mutable
                                }
                            },
                            onMoveDown = {
                                if (index < reorderDraft.lastIndex) {
                                    val mutable = reorderDraft.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(index + 1, moved)
                                    reorderDraft = mutable
                                }
                            }
                        )
                    }
                }
            } else {
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = onRefreshAll,
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(accounts, key = { it.account.accountId }) { item ->
                            AccountQuotaCard(
                                item = item,
                                nowMs = nowMs,
                                onShowTrend = { trendAccountId = item.account.accountId },
                                onRefresh = { onRefreshAccount(item.account.accountId) },
                                onEdit = { editingAccount = item.account },
                                onDelete = { pendingDeleteAccount = item.account }
                            )
                        }
                    }
                }
            }
        }
    }

    trendAccountId?.let { targetId ->
        val activeItem = accounts.firstOrNull { it.account.accountId == targetId }
        if (activeItem != null) {
            val historyFlow = remember(targetId) { observeAccountHistory(targetId) }
            val historyPoints by historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())
            QuotaTrendSheet(
                item = activeItem,
                historyPoints = historyPoints,
                onDismiss = { trendAccountId = null }
            )
        } else {
            trendAccountId = null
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

    editingAccount?.let { account ->
        EditAccountDialog(
            account = account,
            nodes = nodes,
            antigravityOAuthState = antigravityOAuthState,
            onDismiss = {
                onCancelAntigravityWebLogin()
                editingAccount = null
            },
            onConfirm = { label, policy, endpoint, newCred ->
                onCancelAntigravityWebLogin()
                onUpdateAccount(account.accountId, label, policy, endpoint, newCred)
                editingAccount = null
            },
            onStartAntigravityWebLogin = onStartAntigravityWebLogin,
            onSubmitAntigravityManualCallback = onSubmitAntigravityManualCallback
        )
    }

    pendingDeleteAccount?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAccount = null },
            title = { Text("删除订阅账号") },
            text = {
                Text("确定删除「${target.label}」吗？本地加密凭证、历史曲线与已预约的重置提醒将一并清除。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteAccount(target.accountId)
                        pendingDeleteAccount = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAccount = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun ReorderAccountCard(
    item: AccountWithQuota,
    index: Int,
    total: Int,
    onMoveTop: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.account.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.snapshot?.planName ?: item.account.providerType.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(onClick = onMoveTop, enabled = index > 0, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.VerticalAlignTop, contentDescription = "置顶", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onMoveUp, enabled = index > 0, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上移", modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onMoveDown, enabled = index < total - 1, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下移", modifier = Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun AccountQuotaCard(
    item: AccountWithQuota,
    nowMs: Long,
    onShowTrend: () -> Unit,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.account.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = item.snapshot?.planName ?: item.account.providerType.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                maxLines = 1
                            )
                        }
                        val routeBadge = when (item.account.routePolicy) {
                            is RoutePolicy.Direct -> "直连"
                            else -> "节点: ${item.resolvedNodeName ?: "默认"}"
                        }
                        Text(
                            text = routeBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (item.snapshot?.windows?.isNotEmpty() == true) {
                    IconButton(onClick = onShowTrend, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.ShowChart,
                            contentDescription = "历史趋势",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "编辑", modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(19.dp))
                }
            }

            if (item.lastError != null) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(
                            text = item.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        TextButton(
                            onClick = onEdit,
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                        ) {
                            Text("编辑路由或重新授权", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            val snapshot = item.snapshot
            if (snapshot != null) {
                if (snapshot.windows.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    snapshot.windows.forEachIndexed { idx, window ->
                        QuotaWindowBar(
                            window = window,
                            trendMetrics = item.trendMetrics[window.label],
                            nowMs = nowMs
                        )
                        if (idx < snapshot.windows.lastIndex) {
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }

                snapshot.credits?.let { credits ->
                    Spacer(Modifier.height(12.dp))
                    CreditBalanceBlock(credits = credits)
                }
            } else if (item.lastError == null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "点击右上角刷新按钮获取最新额度",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item.updatedAtEpochMs?.let { ts ->
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "更新于 ${QuotaFormatters.formatRelativeAgo(ts, nowMs = nowMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CreditBalanceBlock(credits: CreditBalance) {
    val extraColors = UsagesThemeExtras.colors
    val balanceColor = if (credits.isAvailable && credits.remainingAmount > 0.0) {
        extraColors.healthy
    } else {
        extraColors.danger
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "可用总余额",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = QuotaFormatters.formatCreditAmount(credits.remainingAmount, credits.currency),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = balanceColor
                    )
                }
                Text(
                    text = credits.currency.uppercase(Locale.US),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val breakdownParts = buildList {
                credits.toppedUpAmount?.let {
                    add("充值 ${QuotaFormatters.formatCreditAmount(it, credits.currency)}")
                }
                credits.grantedAmount?.let {
                    add("赠送 ${QuotaFormatters.formatCreditAmount(it, credits.currency)}")
                }
            }
            if (breakdownParts.isNotEmpty()) {
                Text(
                    text = breakdownParts.joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (credits.extraCurrencies.isNotEmpty()) {
                Text(
                    text = "其他币种：${credits.extraCurrencies.joinToString(" · ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun QuotaWindowBar(
    window: QuotaWindow,
    trendMetrics: WindowTrendMetrics?,
    nowMs: Long
) {
    val extraColors = UsagesThemeExtras.colors
    val remaining = (100f - window.usedPercent).coerceIn(0f, 100f)
    val barColor = quotaAccentColor(remaining)
    val burnSummary = trendMetrics?.let {
        QuotaTrendAnalyzer.formatBurnRateSummary(it, window.resetAtEpochMs, nowMs = nowMs)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = window.label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            val resetText = window.resetAtEpochMs?.let {
                " · ${QuotaFormatters.formatResetCountdown(it, nowMs = nowMs)}"
            }.orEmpty()
            Text(
                text = "剩 ${remaining.toInt()}%$resetText",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = barColor,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { remaining / 100f },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = barColor,
            trackColor = extraColors.progressTrack,
            strokeCap = StrokeCap.Round
        )
        if (!burnSummary.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = burnSummary,
                style = MaterialTheme.typography.labelSmall,
                color = if (trendMetrics.willDepleteBeforeReset) {
                    extraColors.warning
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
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
        ProviderType.DEEPSEEK -> "粘贴 DeepSeek 开放平台 API Key（sk-...），直连查询人民币/美元账户余额"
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

                RoutePolicyEditor(
                    useDirect = useDirect,
                    onUseDirectChange = { useDirect = it },
                    specificNodeId = specificNodeId,
                    onSpecificNodeChange = { specificNodeId = it },
                    nodes = nodes
                )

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
private fun EditAccountDialog(
    account: AccountConfig,
    nodes: List<ProxyNode>,
    antigravityOAuthState: AntigravityOAuthUiState,
    onDismiss: () -> Unit,
    onConfirm: (String, RoutePolicy, String?, String?) -> Unit,
    onStartAntigravityWebLogin: (RoutePolicy, (String) -> Unit) -> Unit,
    onSubmitAntigravityManualCallback: (String, RoutePolicy) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var label by remember(account.accountId) { mutableStateOf(account.label) }
    var customEndpoint by remember(account.accountId) { mutableStateOf(account.customEndpoint.orEmpty()) }
    var useDirect by remember(account.accountId) { mutableStateOf(account.routePolicy is RoutePolicy.Direct) }
    var specificNodeId by remember(account.accountId) {
        mutableStateOf((account.routePolicy as? RoutePolicy.SpecificNode)?.nodeId)
    }
    var newCredential by remember(account.accountId) { mutableStateOf("") }
    var manualCallbackUrl by remember(account.accountId) { mutableStateOf("") }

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

    LaunchedEffect(antigravityOAuthState) {
        if (antigravityOAuthState is AntigravityOAuthUiState.Success) {
            newCredential = antigravityOAuthState.credentialJson
            if (label.isBlank() && !antigravityOAuthState.email.isNullOrBlank()) {
                label = antigravityOAuthState.email
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑订阅账号") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = "平台：${account.providerType.displayName}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("账号备注") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                RoutePolicyEditor(
                    useDirect = useDirect,
                    onUseDirectChange = { useDirect = it },
                    specificNodeId = specificNodeId,
                    onSpecificNodeChange = { specificNodeId = it },
                    nodes = nodes
                )

                if (account.providerType == ProviderType.ANTIGRAVITY) {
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
                        },
                        titleText = "原地重新授权（Google 网页登录）"
                    )
                }

                OutlinedTextField(
                    value = newCredential,
                    onValueChange = { newCredential = it },
                    label = { Text("更新凭证 Key / Token（留空保持不变）") },
                    supportingText = { Text("仅在需要更换或重新导入凭证时填写") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = customEndpoint,
                    onValueChange = { customEndpoint = it },
                    label = { Text("自定义查询接口 URL（留空用默认）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        label,
                        currentRoutePolicy(),
                        customEndpoint.ifBlank { null },
                        newCredential.ifBlank { null }
                    )
                },
                enabled = antigravityOAuthState !is AntigravityOAuthUiState.ExchangingToken
            ) {
                Text("保存并刷新")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun RoutePolicyEditor(
    useDirect: Boolean,
    onUseDirectChange: (Boolean) -> Unit,
    specificNodeId: String?,
    onSpecificNodeChange: (String?) -> Unit,
    nodes: List<ProxyNode>
) {
    var showNodePicker by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("直连（不走代理节点）")
        Switch(checked = useDirect, onCheckedChange = onUseDirectChange)
    }

    if (!useDirect) {
        val selectedNode = nodes.firstOrNull { it.id == specificNodeId }
        val defaultNode = nodes.firstOrNull { it.isDefault }
        val currentSummary = when {
            selectedNode != null -> "独享节点：${selectedNode.name} (${selectedNode.protocol.uppercase()})"
            specificNodeId != null -> "已绑定的节点不存在（点击重选）"
            defaultNode != null -> "跟随全局默认（${defaultNode.name}）"
            else -> "跟随全局默认（尚未导入节点）"
        }

        OutlinedCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = nodes.isNotEmpty()) { showNodePicker = true }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "代理节点路由",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = currentSummary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (nodes.isNotEmpty()) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "选择节点")
                }
            }
        }
    }

    if (showNodePicker) {
        NodePickerDialog(
            nodes = nodes,
            selectedNodeId = specificNodeId,
            onSelect = { nodeId ->
                onSpecificNodeChange(nodeId)
                showNodePicker = false
            },
            onDismiss = { showNodePicker = false }
        )
    }
}

@Composable
private fun NodePickerDialog(
    nodes: List<ProxyNode>,
    selectedNodeId: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(nodes, query) {
        val q = query.trim().lowercase()
        if (q.isBlank()) nodes
        else nodes.filter {
            it.name.lowercase().contains(q) ||
                it.protocol.lowercase().contains(q) ||
                it.host.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择代理节点（共 ${nodes.size} 个）") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索节点名 / 协议 / 域名") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item(key = "follow_default") {
                        ListItem(
                            headlineContent = {
                                Text("跟随全局默认节点（支持故障自动切换）", fontWeight = FontWeight.Medium)
                            },
                            trailingContent = {
                                if (selectedNodeId == null) {
                                    Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                }
                            },
                            modifier = Modifier.clickable { onSelect(null) }
                        )
                        HorizontalDivider()
                    }
                    items(filtered, key = { it.id }) { node ->
                        val latencyText = node.lastLatencyMs?.let { "${it}ms" } ?: "未测速"
                        val defaultBadge = if (node.isDefault) " · 默认" else ""
                        ListItem(
                            headlineContent = {
                                Text(node.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text("${node.protocol.uppercase()} · $latencyText$defaultBadge")
                            },
                            trailingContent = {
                                if (selectedNodeId == node.id) {
                                    Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                }
                            },
                            modifier = Modifier.clickable { onSelect(node.id) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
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
    onSubmitManualCallback: () -> Unit,
    titleText: String = "方式一：Google 网页一键登录（推荐）"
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
                text = titleText,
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
                        text = "✓ 已成功获取 Google 授权凭证$who，直接点击下方保存即可刷新额度。",
                        style = MaterialTheme.typography.bodySmall,
                        color = UsagesThemeExtras.colors.healthy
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
