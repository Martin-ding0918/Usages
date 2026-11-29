package com.usages.app.feature.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.usages.app.BuildConfig
import com.usages.app.core.model.AppSettings
import com.usages.app.worker.QuotaAlertManager

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onUpdateSettings: (AppSettings) -> Unit
) {
    val context = LocalContext.current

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
        topBar = {
            TopAppBar(title = { Text("设置", fontWeight = FontWeight.Bold) })
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("后台刷新频率", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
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

            HorizontalDivider()

            Text("代理与路由", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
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

            HorizontalDivider()

            Text("本地通知提醒", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    shape = MaterialTheme.shapes.medium,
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
                            text = "Android 13+ 需要授予通知权限，低余量预警与额度重置提醒才能正常弹出。",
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
                Column(modifier = Modifier.weight(1f)) {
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
                Column(modifier = Modifier.weight(1f)) {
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

            HorizontalDivider()

            Text("国产系统省电与小组件排查", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                text = "如果桌面小组件长时间未自动刷新，可将本应用加入系统电池优化白名单（后台代理内核仅按需短暂拉起，不常驻耗电）。单卡小组件长按可重新选择绑定账号。",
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

            Spacer(Modifier.height(4.dp))
            Text(
                text = "Usages v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
