package com.usages.app.core.util

import com.usages.app.core.model.QuotaHistoryPoint
import com.usages.app.core.model.QuotaWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaTrendAnalyzerTest {

    @Test
    fun analyzeWindow_computesBurnRateAndEarlyDepletionWarning() {
        val now = 1_760_000_000_000L
        val resetAt = now + 4 * 3_600_000L // resets in 4h
        val window = QuotaWindow(
            label = "5 小时窗口",
            usedPercent = 60f, // 40% remaining
            resetAtEpochMs = resetAt
        )
        // Used grew from 20% -> 60% over 2 hours => 20%/h burn rate => 40% left => depletes in ~2h (before 4h reset)
        val history = listOf(
            QuotaHistoryPoint("a1", "5 小时窗口", 20f, resetAt, now - 2 * 3_600_000L),
            QuotaHistoryPoint("a1", "5 小时窗口", 40f, resetAt, now - 1 * 3_600_000L),
            QuotaHistoryPoint("a1", "5 小时窗口", 60f, resetAt, now)
        )

        val metrics = QuotaTrendAnalyzer.analyzeWindow(window, history, nowMs = now)
        assertNotNull(metrics.burnRatePercentPerHour)
        assertEquals(20f, metrics.burnRatePercentPerHour!!, 0.5f)
        assertTrue(metrics.willDepleteBeforeReset)

        val summary = QuotaTrendAnalyzer.formatBurnRateSummary(metrics, resetAt, nowMs = now)
        assertNotNull(summary)
        assertTrue(summary!!.contains("20%/h"))
        assertTrue(summary.contains("耗尽"))
    }

    @Test
    fun analyzeWindow_slicesOutPreviousResetCycle() {
        val now = 1_760_000_000_000L
        val oldReset = now - 2 * 3_600_000L
        val newReset = now + 3 * 3_600_000L
        val window = QuotaWindow(
            label = "5 小时窗口",
            usedPercent = 20f, // 80% remaining
            resetAtEpochMs = newReset
        )
        val history = listOf(
            QuotaHistoryPoint("a1", "5 小时窗口", 95f, oldReset, now - 3 * 3_600_000L),
            // Reset happened! Now current cycle went 10% -> 20% over 1 hour => 10%/h => 8h left (outlasts 3h reset)
            QuotaHistoryPoint("a1", "5 小时窗口", 10f, newReset, now - 1 * 3_600_000L),
            QuotaHistoryPoint("a1", "5 小时窗口", 20f, newReset, now)
        )

        val metrics = QuotaTrendAnalyzer.analyzeWindow(window, history, nowMs = now)
        assertNotNull(metrics.burnRatePercentPerHour)
        assertEquals(10f, metrics.burnRatePercentPerHour!!, 0.5f)
        assertFalse(metrics.willDepleteBeforeReset)

        val summary = QuotaTrendAnalyzer.formatBurnRateSummary(metrics, newReset, nowMs = now)
        assertNotNull(summary)
        assertTrue(summary!!.contains("可撑到重置"))
    }

    @Test
    fun analyzeWindow_returnsNullRateWhenSpanTooShort() {
        val now = 1_760_000_000_000L
        val window = QuotaWindow(label = "5 小时窗口", usedPercent = 30f, resetAtEpochMs = now + 3_600_000L)
        val history = listOf(
            QuotaHistoryPoint("a1", "5 小时窗口", 25f, window.resetAtEpochMs, now - 3 * 60_000L),
            QuotaHistoryPoint("a1", "5 小时窗口", 30f, window.resetAtEpochMs, now)
        )
        val metrics = QuotaTrendAnalyzer.analyzeWindow(window, history, nowMs = now)
        assertNull(metrics.burnRatePercentPerHour)
    }
}
