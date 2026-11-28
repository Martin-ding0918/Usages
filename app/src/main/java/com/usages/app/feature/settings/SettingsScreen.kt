package com.usages.app.feature.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.usages.app.core.model.AppSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdateSettings: (AppSettings) -> Unit
) {
    val context = LocalContext.current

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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                intervals.forEach { (mins, label) ->
                    FilterChip(
                        selected = settings.refreshIntervalMinutes == mins,
                        onClick = { onUpdateSettings(settings.copy(refreshIntervalMinutes = mins)) },
                        label = { Text(label) }
                    )
                }
            }

            HorizontalDivider()

            Text("本地通知提醒", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("低余量预警（每周期仅提醒一次）")
                    Text(
                        "当前阈值：已用 ≥ ${settings.lowQuotaAlertThresholdPercent}%",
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
                        "到达重置时间后自动提醒并刷新小组件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.enableResetReminder,
                    onCheckedChange = { onUpdateSettings(settings.copy(enableResetReminder = it)) }
                )
            }

            HorizontalDivider()

            Text("国产系统省电与小组件排查", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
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
    }
}
