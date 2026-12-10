package com.usages.app.feature.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlin.math.abs
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    isRefreshing: Boolean,
    observeAccountHistory: (String) -> Flow<List<QuotaHistoryPoint>>,
    onRefreshAll: () -> Unit,
    onRefreshAccount: (String) -> Unit,
    onAddAccount: (ProviderType, String, String, String?) -> Unit,
    onUpdateAccount: (String, String, String?, String?) -> Unit,
    onReorderAccounts: (List<String>) -> Unit,
    onDeleteAccount: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccountConfig?>(null) }
    var pendingDeleteAccount by remember { mutableStateOf<AccountConfig?>(null) }
    var trendAccountId by remember { mutableStateOf<String?>(null) }
    var isReorderMode by remember { mutableStateOf(false) }
    var reorderDraft by remember { mutableStateOf<List<AccountWithQuota>>(emptyList()) }
    var draggingAccountId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()

    LaunchedEffect(accounts.size) {
        if (accounts.isEmpty() && isReorderMode) {
            isReorderMode = false
            draggingAccountId = null
            dragOffset = 0f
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
        if (isReorderMode && draggingAccountId == null) {
            reorderDraft = accounts
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.systemBars.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
        ),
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
                                draggingAccountId = null
                                dragOffset = 0f
                            }
                        ) {
                            Text("完成排序", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        IconButton(onClick = onRefreshAll, enabled = !isRefreshing) {
                            Icon(Icons.Default.Refresh, contentDescription = "全部刷新")
                        }
                        IconButton(onClick = { showAddDialog = true }) {
                            Icon(Icons.Default.Add, contentDescription = "添加账号")
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Default.Settings, contentDescription = "设置")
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
                            text = "支持 Kimi Code、DeepSeek 余额与 OpenCode Go/Zen，所有查询均通过当前网络直连",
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
                if (isReorderMode) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "长按并拖动卡片调整顺序，也可编辑或删除账号。完成后点击右上角保存。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }
                PullToRefreshBox(
                    isRefreshing = isRefreshing && !isReorderMode,
                    onRefresh = { if (!isReorderMode) onRefreshAll() },
                    modifier = Modifier.fillMaxSize()
                ) {
                    val displayedAccounts = if (isReorderMode) reorderDraft else accounts
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 16.dp,
                            bottom = 16.dp + WindowInsets.navigationBars
                                .asPaddingValues()
                                .calculateBottomPadding()
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (!isReorderMode) {
                            item(key = "account_list_header") {
                                Text(
                                    text = "长按卡片可拖动调整顺序，并显示编辑、删除选项",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        items(displayedAccounts, key = { it.account.accountId }) { item ->
                            val accountId = item.account.accountId
                            AccountQuotaCard(
                                item = item,
                                nowMs = nowMs,
                                isReorderMode = isReorderMode,
                                isDragging = draggingAccountId == accountId,
                                onShowTrend = { trendAccountId = accountId },
                                onRefresh = { onRefreshAccount(accountId) },
                                onEdit = { editingAccount = item.account },
                                onDelete = { pendingDeleteAccount = item.account },
                                modifier = Modifier
                                    .zIndex(if (draggingAccountId == accountId) 1f else 0f)
                                    .graphicsLayer {
                                        if (draggingAccountId == accountId) {
                                            translationY = dragOffset
                                            shadowElevation = 8.dp.toPx()
                                        }
                                    }
                                    .pointerInput(accountId) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                if (!isReorderMode) {
                                                    reorderDraft = accounts
                                                    isReorderMode = true
                                                }
                                                draggingAccountId = accountId
                                                dragOffset = 0f
                                            },
                                            onDrag = drag@{ change, amount ->
                                                change.consume()
                                                if (draggingAccountId != accountId) return@drag
                                                dragOffset += amount.y
                                                val visibleItems = listState.layoutInfo.visibleItemsInfo
                                                val currentItem = visibleItems.firstOrNull { it.key == accountId }
                                                    ?: return@drag
                                                val draggedCenter = currentItem.offset + currentItem.size / 2f + dragOffset
                                                val targetItem = visibleItems
                                                    .filter { it.key != "account_list_header" }
                                                    .minByOrNull {
                                                        abs(it.offset + it.size / 2f - draggedCenter)
                                                    }
                                                    ?: return@drag
                                                val targetId = targetItem.key as? String ?: return@drag
                                                if (targetId != accountId) {
                                                    val fromIndex = reorderDraft.indexOfFirst {
                                                        it.account.accountId == accountId
                                                    }
                                                    val toIndex = reorderDraft.indexOfFirst {
                                                        it.account.accountId == targetId
                                                    }
                                                    if (fromIndex >= 0 && toIndex >= 0) {
                                                        reorderDraft = reorderDraft.toMutableList().apply {
                                                            add(toIndex, removeAt(fromIndex))
                                                        }
                                                        dragOffset -= (targetItem.offset - currentItem.offset).toFloat()
                                                    }
                                                }
                                            },
                                            onDragEnd = {
                                                onReorderAccounts(reorderDraft.map { it.account.accountId })
                                                draggingAccountId = null
                                                dragOffset = 0f
                                            },
                                            onDragCancel = {
                                                draggingAccountId = null
                                                dragOffset = 0f
                                            }
                                        )
                                    }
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
            onDismiss = { showAddDialog = false },
            onConfirm = { type, label, cred, endpoint ->
                onAddAccount(type, label, cred, endpoint)
                showAddDialog = false
            }
        )
    }

    editingAccount?.let { account ->
        EditAccountDialog(
            account = account,
            onDismiss = { editingAccount = null },
            onConfirm = { label, endpoint, newCred ->
                onUpdateAccount(account.accountId, label, endpoint, newCred)
                editingAccount = null
            }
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
private fun AccountQuotaCard(
    item: AccountWithQuota,
    nowMs: Long,
    isReorderMode: Boolean,
    isDragging: Boolean,
    onShowTrend: () -> Unit,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isDragging) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            }
        ),
        border = BorderStroke(
            1.dp,
            if (isDragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.fillMaxWidth()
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
                    }
                }
                if (isReorderMode) {
                    Icon(
                        Icons.Default.DragIndicator,
                        contentDescription = "长按拖动排序",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "编辑", modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(19.dp))
                    }
                } else {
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
                            Text("编辑账号或重新授权", style = MaterialTheme.typography.labelMedium)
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
    onDismiss: () -> Unit,
    onConfirm: (ProviderType, String, String, String?) -> Unit
) {
    var selectedType by remember { mutableStateOf(ProviderType.KIMI_CODE) }
    var label by remember { mutableStateOf("") }
    var credential by remember { mutableStateOf("") }
    var customEndpoint by remember { mutableStateOf("") }

    val credentialHint = when (selectedType) {
        ProviderType.KIMI_CODE -> "粘贴 Kimi Code 专属 Coding Plan Key（非普通 API Key）"
        ProviderType.OPENCODE_GO, ProviderType.OPENCODE_ZEN -> "粘贴 OpenCode Console API Key"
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
                            onClick = { selectedType = type }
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
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(selectedType, label, credential, customEndpoint.ifBlank { null })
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

@Composable
private fun EditAccountDialog(
    account: AccountConfig,
    onDismiss: () -> Unit,
    onConfirm: (String, String?, String?) -> Unit
) {
    var label by remember(account.accountId) { mutableStateOf(account.label) }
    var customEndpoint by remember(account.accountId) { mutableStateOf(account.customEndpoint.orEmpty()) }
    var newCredential by remember(account.accountId) { mutableStateOf("") }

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
                        customEndpoint.ifBlank { null },
                        newCredential.ifBlank { null }
                    )
                }
            ) {
                Text("保存并刷新")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
