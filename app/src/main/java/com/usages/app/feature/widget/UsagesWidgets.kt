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
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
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
import com.usages.app.core.model.QuotaWindow
import com.usages.app.core.util.QuotaFormatters
import com.usages.app.worker.QuotaSyncWorker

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
        val allAccounts = app?.repository?.getAccountsWithQuotaOnce().orEmpty()
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrDefault(0)
        val boundAccountId = WidgetPrefsStore.getAccountId(context, appWidgetId)
        val item = boundAccountId?.let { targetId ->
            allAccounts.firstOrNull { it.account.accountId == targetId }
        } ?: allAccounts.firstOrNull()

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
        val items = app?.repository?.getAccountsWithQuotaOnce().orEmpty()
        provideContent {
            GlanceTheme {
                MultiAccountContent(items)
            }
        }
    }
}

class SingleAccountWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SingleAccountWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { widgetId ->
            WidgetPrefsStore.remove(context, widgetId)
        }
    }
}

class MultiAccountWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MultiAccountWidget()
}

@Composable
private fun SingleAccountContent(item: AccountWithQuota?) {
    val nowMs = System.currentTimeMillis()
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
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = item?.account?.label ?: "Usages",
                    style = TextStyle(
                        color = ColorProvider(Color.White),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )
                val subtitle = item?.snapshot?.planName ?: item?.account?.providerType?.displayName
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = TextStyle(
                            color = ColorProvider(Color(0xFF60A5FA)),
                            fontSize = 10.sp
                        ),
                        maxLines = 1
                    )
                }
            }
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

        val highlightWindows = item?.snapshot?.windows
            ?.let { QuotaFormatters.selectHighlightWindows(it, maxCount = 2) }
            .orEmpty()

        when {
            highlightWindows.size >= 2 -> {
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    highlightWindows.forEachIndexed { idx, window ->
                        SingleWidgetWindowRow(window = window, nowMs = nowMs)
                        if (idx == 0) {
                            Spacer(GlanceModifier.height(6.dp))
                        }
                    }
                }
            }
            highlightWindows.size == 1 -> {
                val primaryWindow = highlightWindows.first()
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
                    val resetInfo = primaryWindow.resetAtEpochMs?.let {
                        QuotaFormatters.formatResetCountdown(it, nowMs = nowMs, compact = false)
                    } ?: primaryWindow.label
                    Text(
                        text = resetInfo,
                        style = TextStyle(color = ColorProvider(Color(0xFF9CA3AF)), fontSize = 11.sp),
                        maxLines = 1
                    )
                }
            }
            else -> {
                Text(
                    text = item?.lastError ?: "点击打开 App 添加订阅",
                    style = TextStyle(color = ColorProvider(Color(0xFF9CA3AF)), fontSize = 12.sp),
                    maxLines = 2
                )
            }
        }
    }
}

@Composable
private fun SingleWidgetWindowRow(window: QuotaWindow, nowMs: Long) {
    val remaining = (100f - window.usedPercent).coerceIn(0f, 100f)
    val color = quotaColor(remaining)
    val tag = QuotaFormatters.shortWindowTag(window.label)
    val countdown = window.resetAtEpochMs?.let {
        " · ${QuotaFormatters.formatResetCountdown(it, nowMs = nowMs, compact = true)}"
    }.orEmpty()

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = tag,
                style = TextStyle(
                    color = ColorProvider(Color(0xFFD1D5DB)),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
            Text(
                text = "${remaining.toInt()}%$countdown",
                style = TextStyle(
                    color = ColorProvider(color),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
        }
        Spacer(GlanceModifier.height(3.dp))
        LinearProgressIndicator(
            progress = remaining / 100f,
            modifier = GlanceModifier.fillMaxWidth().height(5.dp),
            color = ColorProvider(color),
            backgroundColor = ColorProvider(Color(0xFF2A3142))
        )
    }
}

@Composable
private fun MultiAccountContent(items: List<AccountWithQuota>) {
    val nowMs = System.currentTimeMillis()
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
        Spacer(GlanceModifier.height(6.dp))
        if (items.isEmpty()) {
            Text(
                text = "暂无订阅账号，点击添加 Antigravity / Kimi Code / OpenCode",
                style = TextStyle(color = ColorProvider(Color(0xFF9CA3AF)), fontSize = 12.sp)
            )
        } else {
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                items(items) { item ->
                    val highlights = item.snapshot?.windows
                        ?.let { QuotaFormatters.selectHighlightWindows(it, maxCount = 2) }
                        .orEmpty()
                    val primaryWindow = highlights.firstOrNull()
                    val secondaryWindow = highlights.getOrNull(1)
                    val remaining = primaryWindow?.let { (100f - it.usedPercent).coerceIn(0f, 100f) } ?: 0f
                    val countdown = primaryWindow?.resetAtEpochMs?.let {
                        QuotaFormatters.formatResetCountdown(it, nowMs = nowMs, compact = true)
                    }
                    val secondaryTag = secondaryWindow?.let { w ->
                        val rem2 = (100f - w.usedPercent).coerceIn(0f, 100f).toInt()
                        "${QuotaFormatters.shortWindowTag(w.label)} $rem2%"
                    }

                    Column(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable(actionStartActivity<MainActivity>())
                    ) {
                        Row(
                            modifier = GlanceModifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.account.label,
                                style = TextStyle(
                                    color = ColorProvider(Color(0xFFE5E7EB)),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                maxLines = 1,
                                modifier = GlanceModifier.defaultWeight()
                            )
                            val rightSummary = buildString {
                                if (primaryWindow != null) {
                                    append("${remaining.toInt()}%")
                                    if (!countdown.isNullOrBlank()) append(" · $countdown")
                                    if (!secondaryTag.isNullOrBlank()) append(" | $secondaryTag")
                                } else {
                                    append("--")
                                }
                            }
                            Text(
                                text = rightSummary,
                                style = TextStyle(
                                    color = ColorProvider(
                                        if (primaryWindow != null) quotaColor(remaining) else Color(0xFF9CA3AF)
                                    ),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                maxLines = 1
                            )
                        }
                        Spacer(GlanceModifier.height(3.dp))
                        LinearProgressIndicator(
                            progress = if (primaryWindow != null) remaining / 100f else 0f,
                            modifier = GlanceModifier.fillMaxWidth().height(5.dp),
                            color = ColorProvider(quotaColor(remaining)),
                            backgroundColor = ColorProvider(Color(0xFF2A3142))
                        )
                    }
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
