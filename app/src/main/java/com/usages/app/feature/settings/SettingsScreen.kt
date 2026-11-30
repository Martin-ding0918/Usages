package com.usages.app.feature.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.usages.app.AppUpdateUiState
import com.usages.app.BackupUiState
import com.usages.app.BuildConfig
import com.usages.app.core.backup.BackupPreview
import com.usages.app.core.backup.RestoreMode
import com.usages.app.core.model.AppSettings
import com.usages.app.core.model.ThemeMode
import com.usages.app.core.update.AppReleaseInfo
import com.usages.app.core.update.AppUpdateInstaller
import com.usages.app.ui.theme.UsagesThemeExtras
import com.usages.app.worker.QuotaAlertManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    hasNotificationPermission: Boolean,
    updateState: AppUpdateUiState,
    backupState: BackupUiState,
    onRequestNotificationPermission: () -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onCheckForUpdate: () -> Unit,
    onDownloadUpdate: (AppReleaseInfo) -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onDismissUpdateState: () -> Unit,
    onExportBackup: (Uri, String) -> Unit,
    onInspectBackup: (Uri, String) -> Unit,
    onConfirmRestoreBackup: (BackupPreview, RestoreMode) -> Unit,
    onResetBackupState: () -> Unit
) {
    val context = LocalContext.current
    val extraColors = UsagesThemeExtras.colors

    var showExportPassDialog by remember { mutableStateOf(false) }
    var pendingExportPassphrase by remember { mutableStateOf("") }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val pass = pendingExportPassphrase
        pendingExportPassphrase = ""
        if (uri != null && pass.isNotBlank()) {
            onExportBackup(uri, pass)
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingImportUri = uri
        }
    }

    fun openExternalUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchApkInstaller(apkFile: File) {
        if (!AppUpdateInstaller.canRequestPackageInstalls(context)) {
            Toast.makeText(context, "请先允许「安装未知应用」，授权后返回再点立即安装", Toast.LENGTH_LONG).show()
            runCatching { context.startActivity(AppUpdateInstaller.buildInstallSettingsIntent(context)) }
            return
        }
        runCatching {
            context.startActivity(AppUpdateInstaller.buildInstallApkIntent(context, apkFile))
        }.onFailure { err ->
            Toast.makeText(context, "调起安装器失败: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    // Automatically trigger installer once APK finishes downloading if install permission is already granted
    LaunchedEffect(updateState) {
        if (updateState is AppUpdateUiState.ReadyToInstall &&
            AppUpdateInstaller.canRequestPackageInstalls(context)
        ) {
            launchApkInstaller(updateState.apkFile)
        }
    }

    fun openAppNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
            context.startActivity(fallback)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = { Text("设置", fontWeight = FontWeight.Bold) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Section 1: Appearance & Widgets
            SettingsSectionCard(title = "外观与小组件") {
                Text("主题模式", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onUpdateSettings(settings.copy(themeMode = mode)) },
                            label = { Text(mode.displayName) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = "桌面小组件背景不透明度（当前 ${settings.widgetBackgroundOpacity}%）",
                    style = MaterialTheme.typography.labelLarge
                )
                val opacities = listOf(100 to "100%", 92 to "92%", 75 to "75%", 50 to "50%", 25 to "25%", 0 to "全透明")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    opacities.forEach { (pct, label) ->
                        FilterChip(
                            selected = settings.widgetBackgroundOpacity == pct,
                            onClick = { onUpdateSettings(settings.copy(widgetBackgroundOpacity = pct)) },
                            label = { Text(label) }
                        )
                    }
                }
                Text(
                    text = "切换主题或透明度会立即同步到桌面 2×2 / 4×2 小组件；长按 4×2 聚合卡可自选展示账号。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Section 2: Sync & Proxy
            SettingsSectionCard(title = "同步与代理") {
                Text("后台定时刷新频率", style = MaterialTheme.typography.labelLarge)
                val intervals = listOf(30L to "每 30 分钟", 60L to "每 1 小时", 120L to "每 2 小时", 0L to "仅手动刷新")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    intervals.forEach { (mins, label) ->
                        FilterChip(
                            selected = settings.refreshIntervalMinutes == mins,
                            onClick = { onUpdateSettings(settings.copy(refreshIntervalMinutes = mins)) },
                            label = { Text(label) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text("打开 / 切回前台自动静默刷新", style = MaterialTheme.typography.labelLarge)
                val resumeOptions = listOf(0 to "关闭", 5 to "超 5 分钟", 15 to "超 15 分钟", 30 to "超 30 分钟")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    resumeOptions.forEach { (mins, label) ->
                        FilterChip(
                            selected = settings.autoRefreshOnResumeMinutes == mins,
                            onClick = { onUpdateSettings(settings.copy(autoRefreshOnResumeMinutes = mins)) },
                            label = { Text(label) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("默认节点故障自动切换")
                        Text(
                            "使用「全局默认节点」的账号请求失败时，自动按延迟顺位尝试最多 3 个备用节点",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.enableProxyAutoFailover,
                        onCheckedChange = { onUpdateSettings(settings.copy(enableProxyAutoFailover = it)) }
                    )
                }
            }

            // Section 3: Alerts & Persistent Brief
            SettingsSectionCard(title = "本地通知提醒") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.NotificationsOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "未开启系统通知权限",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = "Android 13+ 需要授予通知权限，低余量预警、重置提醒与通知栏简报才能正常显示。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onRequestNotificationPermission) {
                                    Text("授予通知权限")
                                }
                                OutlinedButton(onClick = { openAppNotificationSettings() }) {
                                    Text("系统通知设置")
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("通知栏常驻额度简报（静默）")
                        Text(
                            "下拉状态栏即可查看主力账号剩余额度/余额并支持一键刷新，不响铃不弹窗",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.enablePersistentStatusNotification,
                        onCheckedChange = {
                            onUpdateSettings(settings.copy(enablePersistentStatusNotification = it))
                        }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("低余量预警（每窗口每周期一次）")
                        Text(
                            "当前阈值：已用 ≥ ${settings.lowQuotaAlertThresholdPercent}%（5 小时与周限额独立统计）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.enableLowQuotaAlert,
                        onCheckedChange = { onUpdateSettings(settings.copy(enableLowQuotaAlert = it)) }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(80, 85, 90).forEach { pct ->
                        FilterChip(
                            selected = settings.lowQuotaAlertThresholdPercent == pct,
                            onClick = { onUpdateSettings(settings.copy(lowQuotaAlertThresholdPercent = pct)) },
                            label = { Text("$pct%") }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("额度已重置提醒")
                        Text(
                            "高用量窗口到达重置时间后自动提醒并刷新小组件",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.enableResetReminder,
                        onCheckedChange = { onUpdateSettings(settings.copy(enableResetReminder = it)) }
                    )
                }

                OutlinedButton(
                    onClick = {
                        val sent = QuotaAlertManager.sendTestNotification(context)
                        if (sent) {
                            Toast.makeText(context, "已发送测试通知", Toast.LENGTH_SHORT).show()
                        } else {
                            onRequestNotificationPermission()
                        }
                    }
                ) {
                    Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("发送测试通知")
                }
            }

            // Section 4: Encrypted Backup & Restore
            SettingsSectionCard(title = "加密备份与恢复") {
                Text(
                    text = "使用自定义口令（PBKDF2 + AES-256-GCM）导出账号凭证、订阅链接、节点与设置到本地 .usages 文件，换机或重装可一键还原。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when (backupState) {
                    is BackupUiState.Working -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = backupState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    is BackupUiState.ResultMessage -> {
                        Text(
                            text = backupState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (backupState.isError) MaterialTheme.colorScheme.error else extraColors.healthy
                        )
                    }
                    else -> Unit
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            onResetBackupState()
                            showExportPassDialog = true
                        },
                        enabled = backupState !is BackupUiState.Working,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导出备份")
                    }
                    OutlinedButton(
                        onClick = {
                            onResetBackupState()
                            importFileLauncher.launch(arrayOf("*/*"))
                        },
                        enabled = backupState !is BackupUiState.Working,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导入恢复")
                    }
                }
            }

            // Section 5: System Battery & Widgets
            SettingsSectionCard(title = "省电白名单与小组件排查") {
                Text(
                    text = "如果桌面小组件长时间未自动刷新，可将本应用加入系统电池优化白名单（后台代理内核仅按需短暂拉起，不常驻耗电）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    }
                ) {
                    Text("前往应用电池与通知设置")
                }
            }

            // Section 6: About & In-App Update
            SettingsSectionCard(title = "关于与版本更新") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Usages v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Build ${BuildConfig.VERSION_CODE} · arm64-v8a",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onCheckForUpdate,
                        enabled = updateState !is AppUpdateUiState.Checking &&
                            updateState !is AppUpdateUiState.Downloading
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (updateState is AppUpdateUiState.Checking) "检查中..." else "检查更新")
                    }
                }

                when (updateState) {
                    is AppUpdateUiState.Checking -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is AppUpdateUiState.UpToDate -> {
                        Text(
                            text = "✓ 当前已是最新版本（v${updateState.currentVersion}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = extraColors.healthy
                        )
                    }
                    is AppUpdateUiState.Error -> {
                        Text(
                            text = updateState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    else -> Unit
                }
            }
        }
    }

    // Export Passphrase Dialog
    if (showExportPassDialog) {
        ExportBackupPassphraseDialog(
            onDismiss = { showExportPassDialog = false },
            onConfirm = { passphrase ->
                showExportPassDialog = false
                pendingExportPassphrase = passphrase
                val dateTag = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                exportFileLauncher.launch("Usages-backup-$dateTag.usages")
            }
        )
    }

    // Import Passphrase Dialog
    pendingImportUri?.let { uri ->
        ImportBackupPassphraseDialog(
            onDismiss = { pendingImportUri = null },
            onConfirm = { passphrase ->
                pendingImportUri = null
                onInspectBackup(uri, passphrase)
            }
        )
    }

    // Restore Preview & Mode Confirmation Dialog
    if (backupState is BackupUiState.PreviewReady) {
        RestoreBackupConfirmDialog(
            preview = backupState.preview,
            onDismiss = onResetBackupState,
            onConfirm = { mode ->
                onConfirmRestoreBackup(backupState.preview, mode)
            }
        )
    }

    // Update Available / Downloading / Ready-to-Install Dialogs
    when (val state = updateState) {
        is AppUpdateUiState.UpdateAvailable -> {
            val release = state.result.latestRelease
            val sizeText = release.apkSizeBytes?.let { bytes ->
                String.format(Locale.US, "（%.1f MB）", bytes / (1024.0 * 1024.0))
            }.orEmpty()
            AlertDialog(
                onDismissRequest = onDismissUpdateState,
                title = { Text("发现新版本 ${release.versionTag}") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "当前版本：v${state.result.currentVersion} → 最新版本：${release.versionTag}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (release.releaseNotes.isNotBlank()) {
                            Text(
                                text = release.releaseNotes.take(1200),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                confirmButton = {
                    if (release.apkDownloadUrl != null) {
                        Button(onClick = { onDownloadUpdate(release) }) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("应用内下载$sizeText")
                        }
                    } else {
                        Button(
                            onClick = {
                                openExternalUrl(release.htmlUrl)
                                onDismissUpdateState()
                            }
                        ) {
                            Text("前往 Release")
                        }
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(
                            onClick = {
                                openExternalUrl(release.htmlUrl)
                                onDismissUpdateState()
                            }
                        ) {
                            Text("浏览器打开")
                        }
                        TextButton(onClick = onDismissUpdateState) { Text("稍后") }
                    }
                }
            )
        }
        is AppUpdateUiState.Downloading -> {
            val progress = if (state.totalBytes > 0L) {
                (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else null
            val downloadedMb = state.downloadedBytes / (1024.0 * 1024.0)
            val progressText = if (state.totalBytes > 0L && progress != null) {
                val totalMb = state.totalBytes / (1024.0 * 1024.0)
                String.format(Locale.US, "%.1f / %.1f MB（%d%%）", downloadedMb, totalMb, (progress * 100).toInt())
            } else {
                String.format(Locale.US, "已下载 %.1f MB...", downloadedMb)
            }
            AlertDialog(
                onDismissRequest = {},
                title = { Text("正在下载 ${state.release.versionTag}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Text(
                            text = "$progressText（如直连较慢将自动切换代理节点）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = onCancelUpdateDownload) {
                        Text("取消下载")
                    }
                }
            )
        }
        is AppUpdateUiState.ReadyToInstall -> {
            val canInstall = AppUpdateInstaller.canRequestPackageInstalls(context)
            AlertDialog(
                onDismissRequest = onDismissUpdateState,
                title = { Text("${state.release.versionTag} 下载完成") },
                text = {
                    Text(
                        text = if (canInstall) {
                            "安装包已准备就绪，点击下方按钮立即调起系统安装器完成覆盖升级。"
                        } else {
                            "安装包已下载完成。请先授予本应用「安装未知应用」权限，授权后返回点击「立即安装」即可。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                confirmButton = {
                    Button(onClick = { launchApkInstaller(state.apkFile) }) {
                        Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (canInstall) "立即安装" else "去授权并安装")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissUpdateState) { Text("稍后") }
                }
            )
        }
        else -> Unit
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun ExportBackupPassphraseDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var pass1 by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    val minLen = com.usages.app.core.backup.BackupCrypto.MIN_PASSPHRASE_LENGTH
    val mismatch = pass2.isNotEmpty() && pass1 != pass2
    val valid = pass1.length >= minLen && pass1 == pass2

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置备份加密密码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "请牢记此密码，恢复备份时需要用同一密码解密（至少 $minLen 位）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = pass1,
                    onValueChange = { pass1 = it },
                    label = { Text("输入密码（至少 $minLen 位）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pass2,
                    onValueChange = { pass2 = it },
                    label = { Text("再次确认密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    isError = mismatch,
                    supportingText = if (mismatch) {
                        { Text("两次输入的密码不一致") }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(pass1) }, enabled = valid) {
                Text("选择保存位置")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun ImportBackupPassphraseDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var pass by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("输入备份解密密码") },
        text = {
            OutlinedTextField(
                value = pass,
                onValueChange = { pass = it },
                label = { Text("备份密码") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(pass) }, enabled = pass.isNotBlank()) {
                Text("解密预览")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun RestoreBackupConfirmDialog(
    preview: BackupPreview,
    onDismiss: () -> Unit,
    onConfirm: (RestoreMode) -> Unit
) {
    val exportedAtStr = remember(preview.exportedAtEpochMs) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(preview.exportedAtEpochMs))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认恢复备份") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "解密成功！备份信息如下：",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "• 导出时间：$exportedAtStr（v${preview.appVersion}）\n" +
                        "• 订阅账号：${preview.accountCount} 个\n" +
                        "• 代理节点：${preview.nodeCount} 个\n" +
                        "• 保存订阅：${preview.subscriptionCount} 个",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "「合并恢复」会保留当前已有数据并追加/更新；「覆盖恢复」会先清空现有数据再完整还原。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(RestoreMode.MERGE) }) {
                Text("合并恢复（推荐）")
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = { onConfirm(RestoreMode.REPLACE) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("覆盖恢复")
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}
