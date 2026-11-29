package com.usages.app.feature.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.usages.app.core.database.AccountWithQuota
import com.usages.app.core.model.QuotaHistoryPoint
import com.usages.app.core.util.QuotaFormatters
import com.usages.app.core.util.QuotaTrendAnalyzer
import com.usages.app.ui.theme.UsagesColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class TrendTimeRange(val label: String, val durationMs: Long, val timeFormat: String) {
    HOURS_24("近 24 小时", 24 * 3_600_000L, "HH:mm"),
    DAYS_7("近 7 天", 7 * 86_400_000L, "MM/dd")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuotaTrendSheet(
    item: AccountWithQuota,
    historyPoints: List<QuotaHistoryPoint>,
    onDismiss: () -> Unit
) {
    val windows = item.snapshot?.windows.orEmpty()
    val windowLabels = remember(windows, historyPoints) {
        (windows.map { it.label } + historyPoints.map { it.windowLabel }).distinct()
    }
    var selectedWindowLabel by remember(windowLabels) {
        mutableStateOf(windowLabels.firstOrNull().orEmpty())
    }
    var selectedRange by remember { mutableStateOf(TrendTimeRange.HOURS_24) }

    val nowMs = System.currentTimeMillis()
    val filteredPoints = remember(historyPoints, selectedWindowLabel, selectedRange, nowMs) {
        val cutoff = nowMs - selectedRange.durationMs
        historyPoints
            .filter { it.windowLabel == selectedWindowLabel && it.recordedAtEpochMs >= cutoff }
            .sortedBy { it.recordedAtEpochMs }
    }

    val activeWindow = windows.firstOrNull { it.label == selectedWindowLabel }
    val activeMetrics = item.trendMetrics[selectedWindowLabel]
        ?: activeWindow?.let { QuotaTrendAnalyzer.analyzeWindow(it, historyPoints, nowMs = nowMs) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                Text(
                    text = "${item.account.label} · 用量趋势",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.snapshot?.planName ?: item.account.providerType.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (windowLabels.size > 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    windowLabels.forEach { label ->
                        FilterChip(
                            selected = selectedWindowLabel == label,
                            onClick = { selectedWindowLabel = label },
                            label = { Text(label) }
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TrendTimeRange.entries.forEach { range ->
                    FilterChip(
                        selected = selectedRange == range,
                        onClick = { selectedRange = range },
                        label = { Text(range.label) }
                    )
                }
            }

            // Summary metrics row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val remainingStr = activeWindow?.let {
                    "${(100f - it.usedPercent).coerceIn(0f, 100f).toInt()}%"
                } ?: "--"
                val rateStr = activeMetrics?.burnRatePercentPerHour?.let { rate ->
                    if (rate >= 10f) String.format(Locale.US, "%.0f%%/h", rate)
                    else String.format(Locale.US, "%.1f%%/h", rate)
                } ?: "收集中"
                val forecastStr = when {
                    activeMetrics?.burnRatePercentPerHour == null -> "样本不足"
                    activeMetrics.willDepleteBeforeReset && activeMetrics.estimatedDepletionEpochMs != null ->
                        QuotaFormatters.formatResetCountdown(
                            activeMetrics.estimatedDepletionEpochMs,
                            nowMs = nowMs,
                            compact = true
                        ) + " 耗尽"
                    activeWindow?.resetAtEpochMs != null -> "可撑到重置"
                    else -> "平稳消耗"
                }

                MetricMiniCard(
                    title = "当前剩余",
                    value = remainingStr,
                    valueColor = activeWindow?.let {
                        quotaAccentColor((100f - it.usedPercent).coerceIn(0f, 100f))
                    } ?: MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniCard(
                    title = "消耗速率",
                    value = rateStr,
                    valueColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniCard(
                    title = "周期预测",
                    value = forecastStr,
                    valueColor = if (activeMetrics?.willDepleteBeforeReset == true) {
                        UsagesColors.WarningAmber
                    } else {
                        UsagesColors.HealthyGreen
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // Chart box
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (filteredPoints.size < 2) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "历史数据收集中（当前 ${filteredPoints.size} 个采样点）",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "每次后台自动刷新或手动刷新都会记录剩余额度，积累 2 个以上采样点后自动生成趋势曲线与消耗速率。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "剩余额度变化 (%)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${filteredPoints.size} 个采样点",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        RemainingQuotaChart(
                            points = filteredPoints,
                            range = selectedRange,
                            nowMs = nowMs,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricMiniCard(
    title: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RemainingQuotaChart(
    points: List<QuotaHistoryPoint>,
    range: TrendTimeRange,
    nowMs: Long,
    modifier: Modifier = Modifier
) {
    val minTime = points.first().recordedAtEpochMs
    val maxTime = maxOf(points.last().recordedAtEpochMs, minTime + 60_000L)
    val lineColor = UsagesColors.SkyAccent
    val gridColor = UsagesColors.CardBorder

    val fmt = remember(range) { SimpleDateFormat(range.timeFormat, Locale.getDefault()) }
    val startLabel = fmt.format(Date(minTime))
    val midLabel = fmt.format(Date((minTime + maxTime) / 2L))
    val endLabel = fmt.format(Date(maxTime))

    Column(modifier = modifier) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Canvas(modifier = Modifier.fillMaxSize().padding(vertical = 6.dp, horizontal = 4.dp)) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                // Horizontal reference lines (100%, 50%, 0%)
                listOf(0f, 0.5f, 1f).forEach { frac ->
                    val y = h * frac
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                val span = (maxTime - minTime).coerceAtLeast(1L).toFloat()
                val coords = points.map { pt ->
                    val x = ((pt.recordedAtEpochMs - minTime).toFloat() / span).coerceIn(0f, 1f) * w
                    val y = (1f - (pt.remainingPercent / 100f).coerceIn(0f, 1f)) * h
                    Offset(x, y)
                }

                val strokePath = Path().apply {
                    coords.forEachIndexed { idx, offset ->
                        if (idx == 0) moveTo(offset.x, offset.y)
                        else lineTo(offset.x, offset.y)
                    }
                }

                val fillPath = Path().apply {
                    addPath(strokePath)
                    lineTo(coords.last().x, h)
                    lineTo(coords.first().x, h)
                    close()
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            lineColor.copy(alpha = 0.30f),
                            lineColor.copy(alpha = 0.02f)
                        ),
                        startY = 0f,
                        endY = h
                    )
                )

                drawPath(
                    path = strokePath,
                    color = lineColor,
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )

                coords.forEach { offset ->
                    drawCircle(
                        color = UsagesColors.Background,
                        radius = 4.dp.toPx(),
                        center = offset
                    )
                    drawCircle(
                        color = lineColor,
                        radius = 2.5.dp.toPx(),
                        center = offset
                    )
                }
            }

            // Y-axis percentage labels
            Column(
                modifier = Modifier.fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("100%", style = MaterialTheme.typography.labelSmall, color = UsagesColors.TextSecondary.copy(alpha = 0.7f))
                Text("50%", style = MaterialTheme.typography.labelSmall, color = UsagesColors.TextSecondary.copy(alpha = 0.7f))
                Text("0%", style = MaterialTheme.typography.labelSmall, color = UsagesColors.TextSecondary.copy(alpha = 0.7f))
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(startLabel, style = MaterialTheme.typography.labelSmall, color = UsagesColors.TextSecondary)
            Text(midLabel, style = MaterialTheme.typography.labelSmall, color = UsagesColors.TextSecondary)
            Text(endLabel, style = MaterialTheme.typography.labelSmall, color = UsagesColors.TextSecondary)
        }
    }
}

internal fun quotaAccentColor(remainingPercent: Float): Color = when {
    remainingPercent >= 50f -> UsagesColors.HealthyGreen
    remainingPercent >= 20f -> UsagesColors.WarningAmber
    else -> UsagesColors.DangerRose
}
