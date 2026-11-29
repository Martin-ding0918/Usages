package com.usages.app.core.util

import com.usages.app.core.model.QuotaHistoryPoint
import com.usages.app.core.model.QuotaWindow
import com.usages.app.core.model.WindowTrendMetrics
import java.util.Locale
import kotlin.math.abs

object QuotaTrendAnalyzer {

    private const val MIN_SPAN_MS = 10 * 60_000L // 10 minutes minimum span for reliable burn-rate
    private const val MIN_DELTA_PERCENT = 0.5f
    private const val RESET_DROP_THRESHOLD_PERCENT = 15f
    private const val RESET_TIME_TOLERANCE_MS = 5 * 60_000L

    /**
     * Computes burn rate (% per hour) and estimated depletion time for [window] using
     * only history samples belonging to the current reset cycle.
     */
    fun analyzeWindow(
        window: QuotaWindow,
        historyPoints: List<QuotaHistoryPoint>,
        nowMs: Long = System.currentTimeMillis()
    ): WindowTrendMetrics {
        val sorted = historyPoints
            .filter { it.windowLabel == window.label }
            .sortedBy { it.recordedAtEpochMs }

        if (sorted.size < 2) {
            return WindowTrendMetrics(
                windowLabel = window.label,
                burnRatePercentPerHour = null,
                estimatedDepletionEpochMs = null,
                willDepleteBeforeReset = false,
                sampleCount = sorted.size
            )
        }

        val cyclePoints = sliceCurrentResetCycle(sorted, window.resetAtEpochMs)
        if (cyclePoints.size < 2) {
            return WindowTrendMetrics(
                windowLabel = window.label,
                burnRatePercentPerHour = null,
                estimatedDepletionEpochMs = null,
                willDepleteBeforeReset = false,
                sampleCount = cyclePoints.size
            )
        }

        val first = cyclePoints.first()
        val last = cyclePoints.last()
        val spanMs = last.recordedAtEpochMs - first.recordedAtEpochMs
        val deltaUsed = last.usedPercent - first.usedPercent

        if (spanMs < MIN_SPAN_MS || deltaUsed < MIN_DELTA_PERCENT) {
            return WindowTrendMetrics(
                windowLabel = window.label,
                burnRatePercentPerHour = null,
                estimatedDepletionEpochMs = null,
                willDepleteBeforeReset = false,
                sampleCount = cyclePoints.size
            )
        }

        val spanHours = spanMs.toDouble() / 3_600_000.0
        val burnRate = (deltaUsed.toDouble() / spanHours).toFloat().coerceAtLeast(0.01f)
        val remaining = (100f - window.usedPercent).coerceIn(0f, 100f)

        val estimatedDepletionMs = if (remaining <= 0f) {
            nowMs
        } else {
            val hoursRemaining = remaining.toDouble() / burnRate.toDouble()
            // Cap overflow at 30 days
            val cappedMs = (hoursRemaining.coerceAtMost(24.0 * 30.0) * 3_600_000.0).toLong()
            nowMs + cappedMs
        }

        val resetAt = window.resetAtEpochMs
        val willDepleteBeforeReset = resetAt != null &&
            resetAt > nowMs &&
            estimatedDepletionMs < resetAt

        return WindowTrendMetrics(
            windowLabel = window.label,
            burnRatePercentPerHour = burnRate,
            estimatedDepletionEpochMs = estimatedDepletionMs,
            willDepleteBeforeReset = willDepleteBeforeReset,
            sampleCount = cyclePoints.size
        )
    }

    /**
     * Extracts the contiguous suffix of samples that belong to the latest/current reset cycle.
     */
    internal fun sliceCurrentResetCycle(
        sortedPoints: List<QuotaHistoryPoint>,
        currentResetAtMs: Long?
    ): List<QuotaHistoryPoint> {
        if (sortedPoints.isEmpty()) return emptyList()

        // First find the latest significant reset drop (usedPercent dropped >= 15%)
        var startIndex = 0
        for (i in 1 until sortedPoints.size) {
            val prev = sortedPoints[i - 1]
            val curr = sortedPoints[i]
            val usageDropped = (prev.usedPercent - curr.usedPercent) >= RESET_DROP_THRESHOLD_PERCENT
            val resetChanged = prev.resetAtEpochMs != null &&
                curr.resetAtEpochMs != null &&
                abs(curr.resetAtEpochMs - prev.resetAtEpochMs) > RESET_TIME_TOLERANCE_MS
            if (usageDropped || resetChanged) {
                startIndex = i
            }
        }

        val candidate = sortedPoints.subList(startIndex, sortedPoints.size)
        if (currentResetAtMs == null) return candidate

        val matchedByReset = candidate.filter { pt ->
            pt.resetAtEpochMs == null || abs(pt.resetAtEpochMs - currentResetAtMs) <= RESET_TIME_TOLERANCE_MS
        }
        return if (matchedByReset.size >= 2) matchedByReset else candidate
    }

    fun formatBurnRateSummary(
        metrics: WindowTrendMetrics,
        resetAtEpochMs: Long?,
        nowMs: Long = System.currentTimeMillis()
    ): String? {
        val rate = metrics.burnRatePercentPerHour ?: return null
        val rateText = if (rate >= 10f) {
            String.format(Locale.US, "%.0f%%/h", rate)
        } else {
            String.format(Locale.US, "%.1f%%/h", rate)
        }
        val depleteMs = metrics.estimatedDepletionEpochMs ?: return "速率 ~$rateText"
        if (depleteMs <= nowMs) {
            return "速率 ~$rateText · 已耗尽"
        }
        return if (metrics.willDepleteBeforeReset) {
            val left = QuotaFormatters.formatResetCountdown(depleteMs, nowMs = nowMs, compact = true)
            "速率 ~$rateText · 预计 $left 耗尽"
        } else if (resetAtEpochMs != null && resetAtEpochMs > nowMs) {
            "速率 ~$rateText · 可撑到重置"
        } else {
            val left = QuotaFormatters.formatResetCountdown(depleteMs, nowMs = nowMs, compact = true)
            "速率 ~$rateText · 预计可用 $left"
        }
    }
}
