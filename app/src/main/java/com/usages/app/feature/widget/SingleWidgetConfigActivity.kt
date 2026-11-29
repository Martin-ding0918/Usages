package com.usages.app.feature.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.usages.app.MainActivity
import com.usages.app.UsagesApplication
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.AppSettings
import com.usages.app.ui.theme.UsagesTheme
import com.usages.app.ui.theme.resolveDarkTheme
import kotlinx.coroutines.launch

class SingleWidgetConfigActivity : ComponentActivity() {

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
        val currentBoundId = WidgetPrefsStore.getAccountId(this, appWidgetId)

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
                WidgetConfigScreen(
                    accounts = accounts,
                    selectedAccountId = currentBoundId,
                    onSelectAccount = { accountId ->
                        confirmSelection(accountId)
                    },
                    onOpenMainApp = {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    },
                    onCancel = { finish() }
                )
            }
        }
    }

    private fun confirmSelection(accountId: String?) {
        WidgetPrefsStore.setAccountId(this, appWidgetId, accountId)
        lifecycleScope.launch {
            runCatching {
                val manager = GlanceAppWidgetManager(this@SingleWidgetConfigActivity)
                val glanceId = manager.getGlanceIdBy(appWidgetId)
                androidx.glance.appwidget.state.updateAppWidgetState(
                    this@SingleWidgetConfigActivity,
                    androidx.glance.state.PreferencesGlanceStateDefinition,
                    glanceId
                ) { prefs ->
                    prefs.toMutablePreferences().apply {
                        this[WidgetStateKeys.SINGLE_ACCOUNT_ID] = accountId.orEmpty()
                        this[WidgetStateKeys.REVISION] = System.currentTimeMillis()
                    }
                }
                SingleAccountWidget().update(this@SingleWidgetConfigActivity, glanceId)
            }
            val resultValue = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            setResult(RESULT_OK, resultValue)
            finish()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WidgetConfigScreen(
    accounts: List<AccountWithQuota>,
    selectedAccountId: String?,
    onSelectAccount: (String?) -> Unit,
    onOpenMainApp: () -> Unit,
    onCancel: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = { Text("选择小组件绑定账号", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = onCancel) {
                        Text("取消")
                    }
                }
            )
        }
    ) { innerPadding ->
        if (accounts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("尚未添加任何订阅账号", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "你可以先放置自动跟随小组件，或先打开 App 添加账号后再绑定",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onOpenMainApp) {
                            Text("打开 App")
                        }
                        Button(onClick = { onSelectAccount(null) }) {
                            Text("先放置小组件")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "auto_first") {
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectAccount(null) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "自动跟随第一个账号",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "始终显示列表中首个订阅账号",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (selectedAccountId == null) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = "已选",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                items(accounts, key = { it.account.accountId }) { item ->
                    val isSelected = selectedAccountId == item.account.accountId
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectAccount(item.account.accountId) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.account.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = item.snapshot?.planName ?: item.account.providerType.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = "已选",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
