package com.usages.app

import android.Manifest
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.usages.app.feature.dashboard.DashboardScreen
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

    var showSettings by rememberSaveable { mutableStateOf(false) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val isRefreshing by vm.isRefreshing.collectAsStateWithLifecycle()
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

    BackHandler(enabled = showSettings) {
        showSettings = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (showSettings) {
            SettingsScreen(
                settings = settings,
                hasNotificationPermission = hasNotificationPermission,
                updateState = updateState,
                backupState = backupState,
                onNavigateBack = { showSettings = false },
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
        } else {
            DashboardScreen(
                accounts = accounts,
                isRefreshing = isRefreshing,
                observeAccountHistory = { vm.observeAccountHistory(it) },
                onRefreshAll = { vm.refreshAll(force = true) },
                onRefreshAccount = { vm.refreshAccount(it) },
                onAddAccount = { type, label, cred, endpoint ->
                    vm.addAccount(type, label, cred, endpoint)
                },
                onUpdateAccount = { accountId, label, endpoint, newCred ->
                    vm.updateAccount(accountId, label, endpoint, newCred)
                },
                onReorderAccounts = { vm.reorderAccounts(it) },
                onDeleteAccount = { vm.deleteAccount(it) },
                onOpenSettings = { showSettings = true }
            )
        }
    }
}
