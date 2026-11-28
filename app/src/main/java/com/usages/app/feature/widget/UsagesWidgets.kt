package com.usages.app.feature.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.usages.app.MainActivity
import com.usages.app.UsagesApplication
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.worker.QuotaSyncWorker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        QuotaSyncWorker.enqueueOneTime(context, force = true)
    }
}

class SingleAccountWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? UsagesApplication
        val item = app?.repository?.getAccountsWithQuotaOnce()?.firstOrNull()
        provideContent {
            GlanceTheme {
                SingleAccountContent(item)
            }
        }
    }
}

class MultiAccountWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? UsagesApplication
        val items = app?.repository?.getAccountsWithQuotaOnce()?.take(3).orEmpty()
        provideContent {
            GlanceTheme {
                MultiAccountContent(items)
            }
        }
    }
}

class SingleAccountWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SingleAccountWidget()
}

class MultiAccountWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MultiAccountWidget()
}

@Composable
private fun SingleAccountContent(item: AccountWithQuota?) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(16.dp)
            .background(ColorProvider(Color(0xFF141821)))
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.Top
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = item?.account?.label ?: "Usages",
                style = TextStyle(
                    color = ColorProvider(Color.White),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
            Text(
                text = "↻",
                style = TextStyle(
                    color = ColorProvider(Color(0xFF60A5FA)),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                ),
                modifier = GlanceModifier
                    .padding(horizontal = 4.dp)
                    .clickable(actionRunCallback<RefreshWidgetAction>())
            )
        }

        Spacer(GlanceModifier.defaultWeight())

        val primaryWindow = item?.snapshot?.windows?.firstOrNull()
        if (primaryWindow != null) {
            val remaining = (100f - primaryWindow.usedPercent).coerceIn(0f, 100f)
            Column(modifier = GlanceModifier.fillMaxWidth()) {
                Text(
                    text = "剩 ${remaining.toInt()}%",
                    style = TextStyle(
                        color = ColorProvider(quotaColor(remaining)),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(GlanceModifier.height(4.dp))
                LinearProgressIndicator(
                    progress = remaining / 100f,
                    modifier = GlanceModifier.fillMaxWidth().height(6.dp),
                    color = ColorProvider(quotaColor(remaining)),
                    backgroundColor = ColorProvider(Color(0xFF2A3142))
                )
                Spacer(GlanceModifier.height(4.dp))
                Text(
                    text = primaryWindow.resetAtEpochMs?.let { formatResetTime(it) } ?: primaryWindow.label,
                    style = TextStyle(color = ColorProvider(Color(0xFF9CA3AF)), fontSize = 11.sp),
                    maxLines = 1
                )
            }
        } else {
            Text(
                text = item?.lastError ?: "点击打开 App 添加订阅",
                style = TextStyle(color = ColorProvider(Color(0xFF9CA3AF)), fontSize = 12.sp),
                maxLines = 2
            )
        }
    }
}

@Composable
private fun MultiAccountContent(items: List<AccountWithQuota>) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(16.dp)
            .background(ColorProvider(Color(0xFF141821)))
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "AI 订阅额度",
                style = TextStyle(
                    color = ColorProvider(Color.White),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                ),
                modifier = GlanceModifier.defaultWeight()
            )
            Text(
                text = "刷新 ↻",
                style = TextStyle(color = ColorProvider(Color(0xFF60A5FA)), fontSize = 12.sp),
                modifier = GlanceModifier
                    .padding(horizontal = 4.dp)
                    .clickable(actionRunCallback<RefreshWidgetAction>())
            )
        }
        Spacer(GlanceModifier.height(8.dp))
        if (items.isEmpty()) {
            Text(
                text = "暂无订阅账号，点击添加 Antigravity / Kimi Code / OpenCode",
                style = TextStyle(color = ColorProvider(Color(0xFF9CA3AF)), fontSize = 12.sp)
            )
        } else {
            items.forEach { item ->
                val primaryWindow = item.snapshot?.windows?.firstOrNull()
                val remaining = primaryWindow?.let { (100f - it.usedPercent).coerceIn(0f, 100f) } ?: 0f
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.account.label,
                        style = TextStyle(color = ColorProvider(Color(0xFFE5E7EB)), fontSize = 12.sp),
                        maxLines = 1,
                        modifier = GlanceModifier.width(96.dp)
                    )
                    Spacer(GlanceModifier.width(6.dp))
                    LinearProgressIndicator(
                        progress = if (primaryWindow != null) remaining / 100f else 0f,
                        modifier = GlanceModifier.defaultWeight().height(6.dp),
                        color = ColorProvider(quotaColor(remaining)),
                        backgroundColor = ColorProvider(Color(0xFF2A3142))
                    )
                    Spacer(GlanceModifier.width(6.dp))
                    Text(
                        text = if (primaryWindow != null) "${remaining.toInt()}%" else "--",
                        style = TextStyle(
                            color = ColorProvider(if (primaryWindow != null) quotaColor(remaining) else Color(0xFF9CA3AF)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }
        }
    }
}

private fun quotaColor(remainingPercent: Float): Color = when {
    remainingPercent >= 50f -> Color(0xFF34D399)
    remainingPercent >= 20f -> Color(0xFFFBBF24)
    else -> Color(0xFFF87171)
}

private fun formatResetTime(epochMs: Long): String {
    val fmt = SimpleDateFormat("HH:mm 重置", Locale.getDefault())
    return fmt.format(Date(epochMs))
}
