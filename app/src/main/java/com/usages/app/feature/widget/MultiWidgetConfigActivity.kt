package com.usages.app.feature.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.usages.app.UsagesApplication
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.AppSettings
import com.usages.app.ui.theme.UsagesTheme
import com.usages.app.ui.theme.resolveDarkTheme
import kotlinx.coroutines.launch

class MultiWidgetConfigActivity : ComponentActivity() {

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val app = application as UsagesApplication
        val initialSelected = WidgetPrefsStore.getMultiAccountIds(this, appWidgetId)

        setContent {
            val settings by app.repository.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())
            val isDarkTheme = resolveDarkTheme(settings.themeMode)
            DisposableEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            UsagesTheme(darkTheme = isDarkTheme) {
                val accounts by app.repository.accountsWithQuotaFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                MultiWidgetConfigScreen(
                    accounts = accounts,
                    initialSelectedIds = initialSelected,
                    onConfirm = { chosenIds -> confirmSelection(chosenIds) },
                    onCancel = { finish() }
                )
            }
        }
    }

    private fun confirmSelection(selectedIds: Set<String>?) {
        WidgetPrefsStore.setMultiAccountIds(this, appWidgetId, selectedIds)
        lifecycleScope.launch {
            runCatching {
                val manager = GlanceAppWidgetManager(this@MultiWidgetConfigActivity)
                val glanceId = manager.getGlanceIdBy(appWidgetId)
                androidx.glance.appwidget.state.updateAppWidgetState(
                    this@MultiWidgetConfigActivity,
                    androidx.glance.state.PreferencesGlanceStateDefinition,
                    glanceId
                ) { prefs ->
                    prefs.toMutablePreferences().apply {
                        this[WidgetStateKeys.MULTI_ACCOUNT_IDS] = selectedIds.orEmpty()
                        this[WidgetStateKeys.REVISION] = System.currentTimeMillis()
                    }
                }

                // Only update the widget type that actually owns this appWidgetId
                val providerClass = AppWidgetManager.getInstance(this@MultiWidgetConfigActivity)
                    .getAppWidgetInfo(appWidgetId)?.provider?.className
                when (providerClass) {
                    BentoGridWidgetReceiver::class.java.name ->
                        BentoGridWidget().update(this@MultiWidgetConfigActivity, glanceId)
                    MultiAccountWidgetReceiver::class.java.name ->
                        MultiAccountWidget().update(this@MultiWidgetConfigActivity, glanceId)
                    SingleAccountWidgetReceiver::class.java.name ->
                        SingleAccountWidget().update(this@MultiWidgetConfigActivity, glanceId)
                    else ->
                        MultiAccountWidget().update(this@MultiWidgetConfigActivity, glanceId)
                }
            }
            val resultValue = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            setResult(RESULT_OK, resultValue)
            finish()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MultiWidgetConfigScreen(
    accounts: List<AccountWithQuota>,
    initialSelectedIds: Set<String>?,
    onConfirm: (Set<String>?) -> Unit,
    onCancel: () -> Unit
) {
    var showAll by remember { mutableStateOf(initialSelectedIds.isNullOrEmpty()) }
    var selectedIds by remember {
        mutableStateOf(initialSelectedIds ?: accounts.map { it.account.accountId }.toSet())
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = { Text("聚合小组件显示账号", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = onCancel) { Text("取消") }
                    TextButton(
                        onClick = {
                            if (showAll || selectedIds.isEmpty()) {
                                onConfirm(null)
                            } else {
                                onConfirm(selectedIds)
                            }
                        }
                    ) {
                        Text("保存", fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "show_all_toggle") {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "显示全部账号",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "关闭后可自由勾选要在桌面展示的账号（顺序跟随首页排序）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = showAll,
                            onCheckedChange = { checked ->
                                showAll = checked
                                if (!checked && selectedIds.isEmpty()) {
                                    selectedIds = accounts.map { it.account.accountId }.toSet()
                                }
                            }
                        )
                    }
                }
            }

            if (!showAll && accounts.isNotEmpty()) {
                items(accounts, key = { it.account.accountId }) { item ->
                    val checked = item.account.accountId in selectedIds
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedIds = if (checked) {
                                    selectedIds - item.account.accountId
                                } else {
                                    selectedIds + item.account.accountId
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { nowChecked ->
                                    selectedIds = if (nowChecked) {
                                        selectedIds + item.account.accountId
                                    } else {
                                        selectedIds - item.account.accountId
                                    }
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.account.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = item.snapshot?.planName ?: item.account.providerType.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
