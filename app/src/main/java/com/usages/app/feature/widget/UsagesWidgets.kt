package com.usages.app.feature.widget

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.*
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.usages.app.MainActivity
import com.usages.app.R
import com.usages.app.UsagesApplication
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.AppSettings
import com.usages.app.core.model.ProviderType
import com.usages.app.core.model.QuotaWindow
import com.usages.app.core.model.ThemeMode
import com.usages.app.core.util.QuotaFormatters
import com.usages.app.worker.QuotaSyncWorker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

object WidgetStateKeys {
    val SINGLE_ACCOUNT_ID = stringPreferencesKey("single_account_id")
    val MULTI_ACCOUNT_IDS = stringSetPreferencesKey("multi_account_ids")
    val REVISION = longPreferencesKey("state_revision")
}

private data class AppleWidgetPalette(
    val isDark: Boolean,
    val shellBg: Color,
    val tileBg: Color,
    val tileEmptyBg: Color,
    val title: Color,
    val tileLabel: Color,
    val heroText: Color,
    val muted: Color,
    val iconTint: Color,
    val accent: Color,
    val track: Color,
    val healthy: Color,
    val warning: Color,
    val danger: Color
) {
    fun brandBarColor(providerType: ProviderType, remainingPercent: Float): Color {
        if (remainingPercent < 20f) return danger
        return when (providerType) {
            ProviderType.KIMI_CODE -> if (isDark) Color(0xFF3B82F6) else Color(0xFF2563EB)
            ProviderType.ANTIGRAVITY -> if (isDark) Color(0xFF8B5CF6) else Color(0xFF7C3AED)
            ProviderType.OPENCODE_GO, ProviderType.OPENCODE_ZEN -> if (isDark) Color(0xFF34D399) else Color(0xFF059669)
            ProviderType.DEEPSEEK -> Color(0xFF4D6BFE)
        }
    }
}

private fun resolveAppleWidgetPalette(context: Context, settings: AppSettings): AppleWidgetPalette {
    val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val isDark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val shellAlpha = (settings.widgetBackgroundOpacity / 100f).coerceIn(0f, 1f)
    val tileAlpha = if (shellAlpha <= 0.05f) 0.22f else (shellAlpha * 0.92f).coerceIn(0.35f, 0.96f)

    return if (isDark) {
        AppleWidgetPalette(
            isDark = true,
            shellBg = Color(0xFF0E1216).copy(alpha = shellAlpha),
            tileBg = Color(0xFF232A32).copy(alpha = tileAlpha),
            tileEmptyBg = Color(0xFF1A2028).copy(alpha = tileAlpha * 0.7f),
            title = Color(0xFFF5F7FA),
            tileLabel = Color(0xFFD6DEE8),
            heroText = Color(0xFFF8FAFC),
            muted = Color(0xFFA8B3C2),
            iconTint = Color(0xFFEEF2F7),
            accent = Color(0xFF38BDF8),
            track = Color(0xFF3D4652),
            healthy = Color(0xFF30D158),
            warning = Color(0xFFFFD60A),
            danger = Color(0xFFFF453A)
        )
    } else {
        AppleWidgetPalette(
            isDark = false,
            shellBg = Color(0xFFECEFF4).copy(alpha = shellAlpha),
            tileBg = Color(0xFFFFFFFF).copy(alpha = tileAlpha),
            tileEmptyBg = Color(0xFFF6F8FB).copy(alpha = tileAlpha * 0.8f),
            title = Color(0xFF0F172A),
            tileLabel = Color(0xFF334155),
            heroText = Color(0xFF0F172A),
            muted = Color(0xFF64748B),
            iconTint = Color(0xFF1E293B),
            accent = Color(0xFF007AFF),
            track = Color(0xFFE2E8F0),
            healthy = Color(0xFF28CD41),
            warning = Color(0xFFFF9F0A),
            danger = Color(0xFFFF3B30)
        )
    }
}

private fun brandIconRes(providerType: ProviderType): Int = when (providerType) {
    ProviderType.KIMI_CODE -> R.drawable.ic_brand_kimi
    ProviderType.ANTIGRAVITY -> R.drawable.ic_brand_antigravity
    ProviderType.OPENCODE_GO, ProviderType.OPENCODE_ZEN -> R.drawable.ic_brand_opencode
    ProviderType.DEEPSEEK -> R.drawable.ic_brand_deepseek
}

private fun conciseTileName(item: AccountWithQuota): String {
    val label = item.account.label.trim()
    if (label.contains('@')) {
        return when (item.account.providerType) {
            ProviderType.ANTIGRAVITY -> "Antigravity"
            ProviderType.KIMI_CODE -> "Kimi"
            ProviderType.OPENCODE_GO -> "OpenCode"
            ProviderType.OPENCODE_ZEN -> "OpenCode"
            ProviderType.DEEPSEEK -> "DeepSeek"
        }
    }
    return when {
        label.equals("Kimi Code", ignoreCase = true) -> "Kimi"
        label.equals("Antigravity 反重力", ignoreCase = true) -> "Antigravity"
        label.equals("OpenCode Go", ignoreCase = true) -> "OpenCode"
        else -> label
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

/**
 * 2x2 Apple Bento 4-tile widget displaying up to 4 accounts with brand icons,
 * crisp metrics (percentage or balance), and rounded pill progress bars.
 */
class BentoGridWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? UsagesApplication
        val initialSettings = runCatching { app?.repository?.settingsFlow?.first() }.getOrNull() ?: AppSettings()
        val initialAccounts = runCatching { app?.repository?.getAccountsWithQuotaOnce() }.getOrNull().orEmpty()
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrDefault(0)

        provideContent {
            val glancePrefs = currentState<Preferences>()
            // Touch revision so explicit updateAppWidgetState always triggers recomposition
            val revision = glancePrefs[WidgetStateKeys.REVISION] ?: 0L
            val settings by (app?.repository?.settingsFlow ?: flowOf(initialSettings))
                .collectAsState(initial = initialSettings)
            val allAccounts by (app?.repository?.accountsWithQuotaFlow ?: flowOf(initialAccounts))
                .collectAsState(initial = initialAccounts)

            val selectedIds = if (glancePrefs.contains(WidgetStateKeys.MULTI_ACCOUNT_IDS)) {
                glancePrefs[WidgetStateKeys.MULTI_ACCOUNT_IDS]?.takeIf { it.isNotEmpty() }
            } else {
                WidgetPrefsStore.getMultiAccountIds(context, appWidgetId)
            }
            val items = (if (selectedIds.isNullOrEmpty()) {
                allAccounts
            } else {
                allAccounts.filter { it.account.accountId in selectedIds }.ifEmpty { allAccounts }
            }).take(4)

            val palette = resolveAppleWidgetPalette(context, settings)
            GlanceTheme {
                BentoGridContent(items = items, palette = palette, revision = revision)
            }
        }
    }
}

/**
 * 2x2 Apple-style single account focus card.
 */
class SingleAccountWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? UsagesApplication
        val initialSettings = runCatching { app?.repository?.settingsFlow?.first() }.getOrNull() ?: AppSettings()
        val initialAccounts = runCatching { app?.repository?.getAccountsWithQuotaOnce() }.getOrNull().orEmpty()
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrDefault(0)

        provideContent {
            val glancePrefs = currentState<Preferences>()
            val revision = glancePrefs[WidgetStateKeys.REVISION] ?: 0L
            val settings by (app?.repository?.settingsFlow ?: flowOf(initialSettings))
                .collectAsState(initial = initialSettings)
            val allAccounts by (app?.repository?.accountsWithQuotaFlow ?: flowOf(initialAccounts))
                .collectAsState(initial = initialAccounts)

            val boundAccountId = if (glancePrefs.contains(WidgetStateKeys.SINGLE_ACCOUNT_ID)) {
                glancePrefs[WidgetStateKeys.SINGLE_ACCOUNT_ID]?.takeIf { it.isNotBlank() }
            } else {
                WidgetPrefsStore.getAccountId(context, appWidgetId)
            }
            val item = boundAccountId?.let { targetId ->
                allAccounts.firstOrNull { it.account.accountId == targetId }
            } ?: allAccounts.firstOrNull()

            val palette = resolveAppleWidgetPalette(context, settings)
            GlanceTheme {
                SingleAccountContent(item = item, palette = palette, revision = revision)
            }
        }
    }
}

/**
 * 4x2 Apple Bento wide multi-account dashboard widget with 2-column cards,
 * countdowns, secondary window summaries, freshness badge, and one-tap refresh.
 */
class MultiAccountWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? UsagesApplication
        val initialSettings = runCatching { app?.repository?.settingsFlow?.first() }.getOrNull() ?: AppSettings()
        val initialAccounts = runCatching { app?.repository?.getAccountsWithQuotaOnce() }.getOrNull().orEmpty()
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrDefault(0)

        provideContent {
            val glancePrefs = currentState<Preferences>()
            val revision = glancePrefs[WidgetStateKeys.REVISION] ?: 0L
            val settings by (app?.repository?.settingsFlow ?: flowOf(initialSettings))
                .collectAsState(initial = initialSettings)
            val allAccounts by (app?.repository?.accountsWithQuotaFlow ?: flowOf(initialAccounts))
                .collectAsState(initial = initialAccounts)

            val selectedIds = if (glancePrefs.contains(WidgetStateKeys.MULTI_ACCOUNT_IDS)) {
                glancePrefs[WidgetStateKeys.MULTI_ACCOUNT_IDS]?.takeIf { it.isNotEmpty() }
            } else {
                WidgetPrefsStore.getMultiAccountIds(context, appWidgetId)
            }
            val items = if (selectedIds.isNullOrEmpty()) {
                allAccounts
            } else {
                allAccounts.filter { it.account.accountId in selectedIds }.ifEmpty { allAccounts }
            }

            val palette = resolveAppleWidgetPalette(context, settings)
            GlanceTheme {
                MultiAccountContent(items = items, palette = palette, revision = revision)
            }
        }
    }
}

class BentoGridWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BentoGridWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { widgetId ->
            WidgetPrefsStore.remove(context, widgetId)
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

// region Reusable Apple Widget Primitives

@Composable
private fun BrandIcon(
    providerType: ProviderType,
    palette: AppleWidgetPalette,
    sizeDp: Int = 14
) {
    val tint = if (providerType == ProviderType.DEEPSEEK) {
        null
    } else {
        ColorFilter.tint(ColorProvider(palette.iconTint))
    }
    Image(
        provider = ImageProvider(brandIconRes(providerType)),
        contentDescription = providerType.displayName,
        colorFilter = tint,
        modifier = GlanceModifier.size(sizeDp.dp)
    )
}

@Composable
private fun ApplePillProgressBar(
    progress: Float,
    fillColor: Color,
    trackColor: Color,
    heightDp: Int = 5
) {
    val bmp = WidgetDrawUtils.createPillProgressBitmap(
        progress = progress,
        fillColor = fillColor,
        trackColor = trackColor,
        widthPx = 240,
        heightPx = (heightDp * 3).coerceAtLeast(12)
    )
    Image(
        provider = ImageProvider(bmp),
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = GlanceModifier.fillMaxWidth().height(heightDp.dp)
    )
}

// endregion

// region 1. 2x2 Apple Bento Four-Tile Widget

@Composable
private fun BentoGridContent(
    items: List<AccountWithQuota>,
    palette: AppleWidgetPalette,
    @Suppress("UNUSED_PARAMETER") revision: Long
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(ColorProvider(palette.shellBg))
            .padding(6.dp)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        if (items.isEmpty()) {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .cornerRadius(16.dp)
                    .background(ColorProvider(palette.tileBg))
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "点击添加 AI 订阅",
                    style = TextStyle(color = ColorProvider(palette.muted), fontSize = 12.sp)
                )
            }
        } else {
            val topLeft = items.getOrNull(0)
            val topRight = items.getOrNull(1)
            val bottomLeft = items.getOrNull(2)
            val bottomRight = items.getOrNull(3)

            Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                BentoMiniTile(
                    item = topLeft,
                    palette = palette,
                    modifier = GlanceModifier.defaultWeight().fillMaxHeight()
                )
                Spacer(GlanceModifier.width(5.dp))
                BentoMiniTile(
                    item = topRight,
                    palette = palette,
                    modifier = GlanceModifier.defaultWeight().fillMaxHeight()
                )
            }

            Spacer(GlanceModifier.height(5.dp))

            Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                BentoMiniTile(
                    item = bottomLeft,
                    palette = palette,
                    modifier = GlanceModifier.defaultWeight().fillMaxHeight()
                )
                Spacer(GlanceModifier.width(5.dp))
                BentoMiniTile(
                    item = bottomRight,
                    palette = palette,
                    modifier = GlanceModifier.defaultWeight().fillMaxHeight()
                )
            }
        }
    }
}

@Composable
private fun BentoMiniTile(
    item: AccountWithQuota?,
    palette: AppleWidgetPalette,
    modifier: GlanceModifier
) {
    if (item == null) {
        Box(
            modifier = modifier
                .cornerRadius(16.dp)
                .background(ColorProvider(palette.tileEmptyBg))
                .clickable(actionStartActivity<MainActivity>()),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "+",
                style = TextStyle(color = ColorProvider(palette.muted), fontSize = 15.sp)
            )
        }
        return
    }

    val primaryWindow = item.snapshot?.windows
        ?.let { QuotaFormatters.selectHighlightWindows(it, maxCount = 1).firstOrNull() }
    val credits = item.snapshot?.credits

    Column(
        modifier = modifier
            .cornerRadius(16.dp)
            .background(ColorProvider(palette.tileBg))
            .padding(horizontal = 7.dp, vertical = 7.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.Top
    ) {
        // Brand icon + high-contrast concise name
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrandIcon(providerType = item.account.providerType, palette = palette, sizeDp = 12)
            Spacer(GlanceModifier.width(3.dp))
            Text(
                text = conciseTileName(item),
                style = TextStyle(
                    color = ColorProvider(palette.tileLabel),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
        }

        Spacer(GlanceModifier.defaultWeight())

        when {
            primaryWindow != null -> {
                val remaining = (100f - primaryWindow.usedPercent).coerceIn(0f, 100f)
                val barColor = palette.brandBarColor(item.account.providerType, remaining)
                Text(
                    text = "${remaining.toInt()}%",
                    style = TextStyle(
                        color = ColorProvider(palette.heroText),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
                Spacer(GlanceModifier.height(5.dp))
                ApplePillProgressBar(
                    progress = remaining / 100f,
                    fillColor = barColor,
                    trackColor = palette.track,
                    heightDp = 4
                )
            }
            credits != null -> {
                val amountText = QuotaFormatters.formatCreditAmount(credits.remainingAmount, credits.currency)
                val textColor = if (credits.isAvailable && credits.remainingAmount > 0.0) {
                    palette.heroText
                } else {
                    palette.danger
                }
                val balanceSp = when {
                    amountText.length <= 5 -> 15.sp
                    amountText.length == 6 -> 14.sp
                    amountText.length == 7 -> 12.sp
                    else -> 11.sp
                }
                Text(
                    text = amountText,
                    style = TextStyle(
                        color = ColorProvider(textColor),
                        fontSize = balanceSp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
                // Match horizontal baseline with sibling percentage tiles (5dp gap + 4dp bar)
                Spacer(GlanceModifier.height(9.dp))
            }
            else -> {
                Text(
                    text = "--",
                    style = TextStyle(
                        color = ColorProvider(palette.muted),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
                Spacer(GlanceModifier.height(5.dp))
                ApplePillProgressBar(
                    progress = 0f,
                    fillColor = palette.accent,
                    trackColor = palette.track,
                    heightDp = 4
                )
            }
        }
    }
}

// endregion

// region 2. 2x2 Apple Single Account Focus Card

@Composable
private fun SingleAccountContent(
    item: AccountWithQuota?,
    palette: AppleWidgetPalette,
    @Suppress("UNUSED_PARAMETER") revision: Long
) {
    val nowMs = System.currentTimeMillis()
    val freshness = item?.updatedAtEpochMs?.let { QuotaFormatters.formatCompactAgo(it, nowMs) }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(ColorProvider(palette.shellBg))
            .padding(7.dp)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .cornerRadius(16.dp)
                .background(ColorProvider(palette.tileBg))
                .padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (item != null) {
                    BrandIcon(providerType = item.account.providerType, palette = palette, sizeDp = 16)
                    Spacer(GlanceModifier.width(6.dp))
                }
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
                    if (freshness != null) {
                        Text(
                            text = freshness,
                            style = TextStyle(color = ColorProvider(palette.muted), fontSize = 10.sp),
                            maxLines = 1
                        )
                    }
                }
                Text(
                    text = "↻",
                    style = TextStyle(
                        color = ColorProvider(palette.muted),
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
                highlightWindows.size >= 2 && item != null -> {
                    Column(modifier = GlanceModifier.fillMaxWidth()) {
                        highlightWindows.forEachIndexed { idx, window ->
                            SingleWidgetWindowRow(
                                providerType = item.account.providerType,
                                window = window,
                                nowMs = nowMs,
                                palette = palette
                            )
                            if (idx == 0) {
                                Spacer(GlanceModifier.height(7.dp))
                            }
                        }
                    }
                }
                highlightWindows.size == 1 && item != null -> {
                    val primaryWindow = highlightWindows.first()
                    val remaining = (100f - primaryWindow.usedPercent).coerceIn(0f, 100f)
                    val barColor = palette.brandBarColor(item.account.providerType, remaining)
                    Column(modifier = GlanceModifier.fillMaxWidth()) {
                        Text(
                            text = "${remaining.toInt()}%",
                            style = TextStyle(
                                color = ColorProvider(palette.heroText),
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        Spacer(GlanceModifier.height(6.dp))
                        ApplePillProgressBar(
                            progress = remaining / 100f,
                            fillColor = barColor,
                            trackColor = palette.track,
                            heightDp = 6
                        )
                        Spacer(GlanceModifier.height(5.dp))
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
                        palette.heroText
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
}

@Composable
private fun SingleWidgetWindowRow(
    providerType: ProviderType,
    window: QuotaWindow,
    nowMs: Long,
    palette: AppleWidgetPalette
) {
    val remaining = (100f - window.usedPercent).coerceIn(0f, 100f)
    val barColor = palette.brandBarColor(providerType, remaining)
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
                    color = ColorProvider(palette.tileLabel),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
            Text(
                text = "${remaining.toInt()}%$countdown",
                style = TextStyle(
                    color = ColorProvider(palette.heroText),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
        }
        Spacer(GlanceModifier.height(4.dp))
        ApplePillProgressBar(
            progress = remaining / 100f,
            fillColor = barColor,
            trackColor = palette.track,
            heightDp = 5
        )
    }
}

// endregion

// region 3. 4x2 Apple Bento Wide Multi-Account Widget

@Composable
private fun MultiAccountContent(
    items: List<AccountWithQuota>,
    palette: AppleWidgetPalette,
    @Suppress("UNUSED_PARAMETER") revision: Long
) {
    val nowMs = System.currentTimeMillis()
    val latestUpdated = items.mapNotNull { it.updatedAtEpochMs }.maxOrNull()
    val freshness = latestUpdated?.let { QuotaFormatters.formatCompactAgo(it, nowMs) }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(ColorProvider(palette.shellBg))
            .padding(8.dp)
            .clickable(actionStartActivity<MainActivity>())
    ) {
        if (items.isEmpty()) {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .cornerRadius(16.dp)
                    .background(ColorProvider(palette.tileBg))
                    .padding(14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无订阅账号，点击添加 Kimi / Antigravity / OpenCode / DeepSeek",
                    style = TextStyle(color = ColorProvider(palette.muted), fontSize = 12.sp)
                )
            }
        } else {
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (freshness != null) "更新于 $freshness" else "AI 额度",
                    style = TextStyle(
                        color = ColorProvider(palette.muted),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight()
                )
                Text(
                    text = "↻",
                    style = TextStyle(
                        color = ColorProvider(palette.muted),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = GlanceModifier
                        .padding(horizontal = 4.dp)
                        .clickable(actionRunCallback<RefreshWidgetAction>())
                )
            }
            Spacer(GlanceModifier.height(4.dp))

            val rows = items.chunked(2)
            if (rows.size <= 2) {
                rows.forEachIndexed { rowIdx, pair ->
                    Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                        BentoWideTile(
                            item = pair[0],
                            nowMs = nowMs,
                            palette = palette,
                            modifier = GlanceModifier.defaultWeight().fillMaxHeight()
                        )
                        Spacer(GlanceModifier.width(6.dp))
                        if (pair.size > 1) {
                            BentoWideTile(
                                item = pair[1],
                                nowMs = nowMs,
                                palette = palette,
                                modifier = GlanceModifier.defaultWeight().fillMaxHeight()
                            )
                        } else {
                            Spacer(GlanceModifier.defaultWeight())
                        }
                    }
                    if (rowIdx == 0 && rows.size > 1) {
                        Spacer(GlanceModifier.height(6.dp))
                    }
                }
            } else {
                LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                    items(rows) { pair ->
                        Row(
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                        ) {
                            BentoWideTile(
                                item = pair[0],
                                nowMs = nowMs,
                                palette = palette,
                                modifier = GlanceModifier.defaultWeight().height(64.dp)
                            )
                            Spacer(GlanceModifier.width(6.dp))
                            if (pair.size > 1) {
                                BentoWideTile(
                                    item = pair[1],
                                    nowMs = nowMs,
                                    palette = palette,
                                    modifier = GlanceModifier.defaultWeight().height(64.dp)
                                )
                            } else {
                                Spacer(GlanceModifier.defaultWeight())
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BentoWideTile(
    item: AccountWithQuota,
    nowMs: Long,
    palette: AppleWidgetPalette,
    modifier: GlanceModifier
) {
    val highlights = item.snapshot?.windows
        ?.let { QuotaFormatters.selectHighlightWindows(it, maxCount = 2) }
        .orEmpty()
    val primaryWindow = highlights.firstOrNull()
    val secondaryWindow = highlights.getOrNull(1)
    val credits = item.snapshot?.credits

    Column(
        modifier = modifier
            .cornerRadius(15.dp)
            .background(ColorProvider(palette.tileBg))
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.Top
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrandIcon(providerType = item.account.providerType, palette = palette, sizeDp = 13)
            Spacer(GlanceModifier.width(5.dp))
            Text(
                text = conciseTileName(item),
                style = TextStyle(
                    color = ColorProvider(palette.tileLabel),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
            val countdown = primaryWindow?.resetAtEpochMs?.let {
                QuotaFormatters.formatResetCountdown(it, nowMs = nowMs, compact = true)
            }
            if (!countdown.isNullOrBlank()) {
                Text(
                    text = countdown,
                    style = TextStyle(color = ColorProvider(palette.muted), fontSize = 10.sp),
                    maxLines = 1
                )
            }
        }

        Spacer(GlanceModifier.defaultWeight())

        when {
            primaryWindow != null -> {
                val remaining = (100f - primaryWindow.usedPercent).coerceIn(0f, 100f)
                val barColor = palette.brandBarColor(item.account.providerType, remaining)
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = "${remaining.toInt()}%",
                        style = TextStyle(
                            color = ColorProvider(palette.heroText),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight()
                    )
                    if (secondaryWindow != null) {
                        val rem2 = (100f - secondaryWindow.usedPercent).coerceIn(0f, 100f).toInt()
                        Text(
                            text = "${QuotaFormatters.shortWindowTag(secondaryWindow.label)} $rem2%",
                            style = TextStyle(color = ColorProvider(palette.muted), fontSize = 10.sp),
                            maxLines = 1
                        )
                    }
                }
                Spacer(GlanceModifier.height(4.dp))
                ApplePillProgressBar(
                    progress = remaining / 100f,
                    fillColor = barColor,
                    trackColor = palette.track,
                    heightDp = 4
                )
            }
            credits != null -> {
                val textColor = if (credits.isAvailable && credits.remainingAmount > 0.0) {
                    palette.heroText
                } else {
                    palette.danger
                }
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = QuotaFormatters.formatCreditAmount(credits.remainingAmount, credits.currency),
                        style = TextStyle(
                            color = ColorProvider(textColor),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight()
                    )
                    Text(
                        text = if (credits.isAvailable) "可用" else "不足",
                        style = TextStyle(
                            color = ColorProvider(if (credits.isAvailable) palette.healthy else palette.danger),
                            fontSize = 10.sp
                        ),
                        maxLines = 1
                    )
                }
            }
            else -> {
                Text(
                    text = "--",
                    style = TextStyle(
                        color = ColorProvider(palette.muted),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

// endregion
