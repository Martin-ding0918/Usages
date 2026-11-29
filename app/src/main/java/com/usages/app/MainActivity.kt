package com.usages.app

import android.Manifest
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.usages.app.feature.dashboard.DashboardScreen
import com.usages.app.feature.nodes.NodesScreen
import com.usages.app.feature.settings.SettingsScreen
import com.usages.app.ui.theme.UsagesTheme
import com.usages.app.ui.theme.resolveDarkTheme
import com.usages.app.worker.QuotaAlertManager

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: MainViewModel = viewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()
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
                UsagesRootApp(vm = vm)
            }
        }
    }
}

@Composable
private fun UsagesRootApp(vm: MainViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedTab by remember { mutableIntStateOf(0) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val nodes by vm.nodes.collectAsStateWithLifecycle()
    val subscriptions by vm.subscriptions.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val isRefreshing by vm.isRefreshing.collectAsStateWithLifecycle()
    val isBatchTestingNodes by vm.isBatchTestingNodes.collectAsStateWithLifecycle()
    val nodeStatus by vm.nodeStatusMessage.collectAsStateWithLifecycle()
    val antigravityOAuthState by vm.antigravityOAuthState.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val backupState by vm.backupState.collectAsStateWithLifecycle()

    var hasNotificationPermission by remember {
        mutableStateOf(QuotaAlertManager.hasNotificationPermission(context))
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || QuotaAlertManager.hasNotificationPermission(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationPermission = QuotaAlertManager.hasNotificationPermission(context)
                vm.refreshIfStaleOnResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            val prefs = context.getSharedPreferences("usages_ui_prefs", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("asked_notification_permission", false)) {
                prefs.edit().putBoolean("asked_notification_permission", true).apply()
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Dashboard, contentDescription = "额度") },
                    label = { Text("额度") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Hub, contentDescription = "节点") },
                    label = { Text("节点") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
                    label = { Text("设置") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    accounts = accounts,
                    nodes = nodes,
                    isRefreshing = isRefreshing,
                    antigravityOAuthState = antigravityOAuthState,
                    observeAccountHistory = { vm.observeAccountHistory(it) },
                    onRefreshAll = { vm.refreshAll(force = true) },
                    onRefreshAccount = { vm.refreshAccount(it) },
                    onAddAccount = { type, label, cred, policy, endpoint ->
                        vm.addAccount(type, label, cred, policy, endpoint)
                    },
                    onUpdateAccount = { accountId, label, policy, endpoint, newCred ->
                        vm.updateAccount(accountId, label, policy, endpoint, newCred)
                    },
                    onReorderAccounts = { vm.reorderAccounts(it) },
                    onDeleteAccount = { vm.deleteAccount(it) },
                    onStartAntigravityWebLogin = { policy, onOpenUrl ->
                        vm.startAntigravityWebLogin(policy, onOpenUrl)
                    },
                    onSubmitAntigravityManualCallback = { rawInput, policy ->
                        vm.submitAntigravityManualCallback(rawInput, policy)
                    },
                    onCancelAntigravityWebLogin = { vm.cancelAntigravityWebLogin() }
                )
                1 -> NodesScreen(
                    nodes = nodes,
                    subscriptions = subscriptions,
                    libboxAvailable = vm.isLibboxAvailable,
                    isBatchTesting = isBatchTestingNodes,
                    statusMessage = nodeStatus,
                    onImportRawText = { vm.importNodesFromText(it) },
                    onImportSubscription = { url, viaNode, name ->
                        vm.importSubscription(url, viaNode, name)
                    },
                    onRefreshSubscription = { vm.refreshSubscription(it) },
                    onDeleteSubscription = { url, deleteNodes ->
                        vm.deleteSubscription(url, deleteNodes)
                    },
                    onSetDefault = { vm.setDefaultNode(it) },
                    onTestLatency = { vm.testNodeLatency(it) },
                    onTestAllLatency = { vm.testAllNodesLatency() },
                    onDeleteNode = { vm.deleteNode(it) }
                )
                else -> SettingsScreen(
                    settings = settings,
                    hasNotificationPermission = hasNotificationPermission,
                    updateState = updateState,
                    backupState = backupState,
                    onRequestNotificationPermission = { requestNotificationPermissionIfNeeded() },
                    onUpdateSettings = { updated ->
                        if ((!settings.enableLowQuotaAlert && updated.enableLowQuotaAlert) ||
                            (!settings.enableResetReminder && updated.enableResetReminder) ||
                            (!settings.enablePersistentStatusNotification && updated.enablePersistentStatusNotification)
                        ) {
                            requestNotificationPermissionIfNeeded()
                        }
                        vm.updateSettings(updated)
                    },
                    onCheckForUpdate = { vm.checkForAppUpdate() },
                    onDownloadUpdate = { vm.downloadUpdateApk(it) },
                    onCancelUpdateDownload = { vm.cancelUpdateDownload() },
                    onDismissUpdateState = { vm.dismissUpdateState() },
                    onExportBackup = { uri, pass -> vm.exportBackupToUri(uri, pass) },
                    onInspectBackup = { uri, pass -> vm.inspectBackupFromUri(uri, pass) },
                    onConfirmRestoreBackup = { preview, mode -> vm.confirmRestoreBackup(preview, mode) },
                    onResetBackupState = { vm.resetBackupState() }
                )
            }
        }
    }
}
