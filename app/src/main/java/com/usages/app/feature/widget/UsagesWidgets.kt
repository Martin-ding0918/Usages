package com.usages.app.feature.widget

import android.content.Context
import android.content.res.Configuration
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
import com.usages.app.core.model.AppSettings
import com.usages.app.core.model.QuotaWindow
import com.usages.app.core.model.ThemeMode
import com.usages.app.core.util.QuotaFormatters
import com.usages.app.worker.QuotaSyncWorker
import kotlinx.coroutines.flow.first

private data class WidgetPalette(
    val background: Color,
    val title: Color,
    val body: Color,
    val muted: Color,
    val accent: Color,
    val track: Color,
    val healthy: Color,
    val warning: Color,
    val danger: Color
) {
    fun quotaColor(remainingPercent: Float): Color = when {
        remainingPercent >= 50f -> healthy
        remainingPercent >= 20f -> warning
        else -> danger
    }
}

private fun resolveWidgetPalette(context: Context, settings: AppSettings): WidgetPalette {
    val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val isDark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val alpha = (settings.widgetBackgroundOpacity / 100f).coerceIn(0f, 1f)
    return if (isDark) {
        WidgetPalette(
            background = Color(0xFF111827).copy(alpha = alpha),
            title = Color(0xFFF8FAFC),
            body = Color(0xFFE2E8F0),
            muted = Color(0xFF94A3B8),
            accent = Color(0xFF38BDF8),
            track = Color(0xFF24324D),
            healthy = Color(0xFF34D399),
            warning = Color(0xFFFBBF24),
            danger = Color(0xFFF87171)
        )
    } else {
        WidgetPalette(
            background = Color(0xFFFFFFFF).copy(alpha = alpha),
            title = Color(0xFF0F172A),
            body = Color(0xFF1E293B),
            muted = Color(0xFF64748B),
            accent = Color(0xFF0284C7),
            track = Color(0xFFE2E8F0),
            healthy = Color(0xFF059669),
            warning = Color(0xFFD97706),
            danger = Color(0xFFE11D48)
        )
    }
}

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
        val settings = runCatching { app?.repository?.settingsFlow?.first() }.getOrNull() ?: AppSettings()
        val palette = resolveWidgetPalette(context, settings)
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
                SingleAccountContent(item = item, palette = palette)
            }
        }
    }
}

class MultiAccountWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? UsagesApplication
        val settings = runCatching { app?.repository?.settingsFlow?.first() }.getOrNull() ?: AppSettings()
        val palette = resolveWidgetPalette(context, settings)
        val allAccounts = app?.repository?.getAccountsWithQuotaOnce().orEmpty()
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrDefault(0)
        val selectedIds = WidgetPrefsStore.getMultiAccountIds(context, appWidgetId)
        val items = if (selectedIds.isNullOrEmpty()) {
            allAccounts
        } else {
            allAccounts.filter { it.account.accountId in selectedIds }.ifEmpty { allAccounts }
        }

        provideContent {
            GlanceTheme {
                MultiAccountContent(items = items, palette = palette)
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

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { widgetId ->
            WidgetPrefsStore.remove(context, widgetId)
        }
    }
}

@Composable
private fun SingleAccountContent(item: AccountWithQuota?, palette: WidgetPalette) {
    val nowMs = System.currentTimeMillis()
    val freshness = item?.updatedAtEpochMs?.let { QuotaFormatters.formatCompactAgo(it, nowMs) }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(16.dp)
            .background(ColorProvider(palette.background))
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
                        color = ColorProvider(palette.title),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )
                val subtitle = item?.snapshot?.planName ?: item?.account?.providerType?.displayName
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = if (freshness != null) "$subtitle · $freshness" else subtitle,
                        style = TextStyle(
                            color = ColorProvider(palette.accent),
                            fontSize = 10.sp
                        ),
                        maxLines = 1
                    )
                }
            }
            Text(
                text = "↻",
                style = TextStyle(
                    color = ColorProvider(palette.accent),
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
        val credits = item?.snapshot?.credits

        when {
            highlightWindows.size >= 2 -> {
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    highlightWindows.forEachIndexed { idx, window ->
                        SingleWidgetWindowRow(window = window, nowMs = nowMs, palette = palette)
                        if (idx == 0) {
                            Spacer(GlanceModifier.height(6.dp))
                        }
                    }
                }
            }
            highlightWindows.size == 1 -> {
                val primaryWindow = highlightWindows.first()
                val remaining = (100f - primaryWindow.usedPercent).coerceIn(0f, 100f)
                val statusColor = palette.quotaColor(remaining)
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    Text(
                        text = "剩 ${remaining.toInt()}%",
                        style = TextStyle(
                            color = ColorProvider(statusColor),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Spacer(GlanceModifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = remaining / 100f,
                        modifier = GlanceModifier.fillMaxWidth().height(6.dp),
                        color = ColorProvider(statusColor),
                        backgroundColor = ColorProvider(palette.track)
                    )
                    Spacer(GlanceModifier.height(4.dp))
                    val resetInfo = primaryWindow.resetAtEpochMs?.let {
                        QuotaFormatters.formatResetCountdown(it, nowMs = nowMs, compact = false)
                    } ?: primaryWindow.label
                    Text(
                        text = resetInfo,
                        style = TextStyle(color = ColorProvider(palette.muted), fontSize = 11.sp),
                        maxLines = 1
                    )
                }
            }
            credits != null -> {
                val balanceColor = if (credits.isAvailable && credits.remainingAmount > 0.0) {
                    palette.healthy
                } else {
                    palette.danger
                }
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    Text(
                        text = QuotaFormatters.formatCreditAmount(credits.remainingAmount, credits.currency),
                        style = TextStyle(
                            color = ColorProvider(balanceColor),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Spacer(GlanceModifier.height(4.dp))
                    val breakdown = buildList {
                        credits.toppedUpAmount?.let {
                            add("充值 ${QuotaFormatters.formatCreditAmount(it, credits.currency)}")
                        }
                        credits.grantedAmount?.let {
                            if (it > 0.0) add("赠 ${QuotaFormatters.formatCreditAmount(it, credits.currency)}")
                        }
                    }.joinToString(" · ").ifBlank {
                        if (credits.isAvailable) "API 余额可用" else "余额不足"
                    }
                    Text(
                        text = breakdown,
                        style = TextStyle(color = ColorProvider(palette.muted), fontSize = 11.sp),
                        maxLines = 1
                    )
                }
            }
            else -> {
                Text(
                    text = item?.lastError ?: "点击打开 App 添加订阅",
                    style = TextStyle(color = ColorProvider(palette.muted), fontSize = 12.sp),
                    maxLines = 2
                )
            }
        }
    }
}

@Composable
private fun SingleWidgetWindowRow(window: QuotaWindow, nowMs: Long, palette: WidgetPalette) {
    val remaining = (100f - window.usedPercent).coerceIn(0f, 100f)
    val color = palette.quotaColor(remaining)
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
                    color = ColorProvider(palette.body),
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
            backgroundColor = ColorProvider(palette.track)
        )
    }
}

@Composable
private fun MultiAccountContent(items: List<AccountWithQuota>, palette: WidgetPalette) {
    val nowMs = System.currentTimeMillis()
    val latestUpdated = items.mapNotNull { it.updatedAtEpochMs }.maxOrNull()
    val freshness = latestUpdated?.let { QuotaFormatters.formatCompactAgo(it, nowMs) }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(16.dp)
            .background(ColorProvider(palette.background))
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (freshness != null) "AI 订阅额度 · $freshness" else "AI 订阅额度",
                style = TextStyle(
                    color = ColorProvider(palette.title),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
            Text(
                text = "刷新 ↻",
                style = TextStyle(color = ColorProvider(palette.accent), fontSize = 12.sp),
                modifier = GlanceModifier
                    .padding(horizontal = 4.dp)
                    .clickable(actionRunCallback<RefreshWidgetAction>())
            )
        }
        Spacer(GlanceModifier.height(6.dp))
        if (items.isEmpty()) {
            Text(
                text = "暂无订阅账号，点击添加 Antigravity / Kimi Code / OpenCode / DeepSeek",
                style = TextStyle(color = ColorProvider(palette.muted), fontSize = 12.sp)
            )
        } else {
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                items(items) { item ->
                    val highlights = item.snapshot?.windows
                        ?.let { QuotaFormatters.selectHighlightWindows(it, maxCount = 2) }
                        .orEmpty()
                    val primaryWindow = highlights.firstOrNull()
                    val secondaryWindow = highlights.getOrNull(1)
                    val credits = item.snapshot?.credits

                    if (primaryWindow != null) {
                        val remaining = (100f - primaryWindow.usedPercent).coerceIn(0f, 100f)
                        val color = palette.quotaColor(remaining)
                        val countdown = primaryWindow.resetAtEpochMs?.let {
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
                                        color = ColorProvider(palette.body),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    maxLines = 1,
                                    modifier = GlanceModifier.defaultWeight()
                                )
                                val rightSummary = buildString {
                                    append("${remaining.toInt()}%")
                                    if (!countdown.isNullOrBlank()) append(" · $countdown")
                                    if (!secondaryTag.isNullOrBlank()) append(" | $secondaryTag")
                                }
                                Text(
                                    text = rightSummary,
                                    style = TextStyle(
                                        color = ColorProvider(color),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    maxLines = 1
                                )
                            }
                            Spacer(GlanceModifier.height(3.dp))
                            LinearProgressIndicator(
                                progress = remaining / 100f,
                                modifier = GlanceModifier.fillMaxWidth().height(5.dp),
                                color = ColorProvider(color),
                                backgroundColor = ColorProvider(palette.track)
                            )
                        }
                    } else if (credits != null) {
                        val balColor = if (credits.isAvailable && credits.remainingAmount > 0.0) {
                            palette.healthy
                        } else {
                            palette.danger
                        }
                        Row(
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                                .clickable(actionStartActivity<MainActivity>()),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.account.label,
                                style = TextStyle(
                                    color = ColorProvider(palette.body),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                maxLines = 1,
                                modifier = GlanceModifier.defaultWeight()
                            )
                            Text(
                                text = "余额 ${QuotaFormatters.formatCreditAmount(credits.remainingAmount, credits.currency)}",
                                style = TextStyle(
                                    color = ColorProvider(balColor),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                        }
                    } else {
                        Row(
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable(actionStartActivity<MainActivity>()),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.account.label,
                                style = TextStyle(color = ColorProvider(palette.body), fontSize = 12.sp),
                                maxLines = 1,
                                modifier = GlanceModifier.defaultWeight()
                            )
                            Text(
                                text = "--",
                                style = TextStyle(color = ColorProvider(palette.muted), fontSize = 11.sp)
                            )
                        }
                    }
                }
            }
        }
    }
}
