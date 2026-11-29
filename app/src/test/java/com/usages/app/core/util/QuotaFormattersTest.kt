package com.usages.app.core.util

import com.usages.app.core.model.QuotaWindow
import org.junit.Assert.assertEquals
import org.junit.Test

class QuotaFormattersTest {

    @Test
    fun formatResetCountdown_handlesDaysHoursMinutesAndPast() {
        val now = 1_700_000_000_000L
        assertEquals(
            "即将重置",
            QuotaFormatters.formatResetCountdown(now - 10_000L, nowMs = now)
        )
        assertEquals(
            "已重置",
            QuotaFormatters.formatResetCountdown(now, nowMs = now, compact = true)
        )
        assertEquals(
            "45m 后重置",
            QuotaFormatters.formatResetCountdown(now + 45 * 60_000L, nowMs = now)
        )
        assertEquals(
            "3h 20m 后重置",
            QuotaFormatters.formatResetCountdown(now + (3 * 60 + 20) * 60_000L, nowMs = now)
        )
        assertEquals(
            "3h20m",
            QuotaFormatters.formatResetCountdown(now + (3 * 60 + 20) * 60_000L, nowMs = now, compact = true)
        )
        assertEquals(
            "2d 5h 后重置",
            QuotaFormatters.formatResetCountdown(now + ((2 * 24 + 5) * 60 + 10) * 60_000L, nowMs = now)
        )
        assertEquals(
            "2d5h",
            QuotaFormatters.formatResetCountdown(now + ((2 * 24 + 5) * 60 + 10) * 60_000L, nowMs = now, compact = true)
        )
    }

    @Test
    fun formatRelativeAgo_formatsSecondsMinutesHoursDays() {
        val now = 1_700_000_000_000L
        assertEquals("刚刚", QuotaFormatters.formatRelativeAgo(now - 25_000L, nowMs = now))
        assertEquals("12 分钟前", QuotaFormatters.formatRelativeAgo(now - 12 * 60_000L, nowMs = now))
        assertEquals("3 小时前", QuotaFormatters.formatRelativeAgo(now - 3 * 3_600_000L, nowMs = now))
        assertEquals("2 天前", QuotaFormatters.formatRelativeAgo(now - 2 * 86_400_000L, nowMs = now))
    }

    @Test
    fun selectHighlightWindows_pairsHighestShortAndLongWindow() {
        val windows = listOf(
            QuotaWindow(label = "Gemini · 5 小时窗口", usedPercent = 15f),
            QuotaWindow(label = "Gemini · 周限额", usedPercent = 30f),
            QuotaWindow(label = "Claude/GPT · 5 小时窗口", usedPercent = 65f),
            QuotaWindow(label = "Claude/GPT · 周限额", usedPercent = 80f)
        )

        val picked = QuotaFormatters.selectHighlightWindows(windows, maxCount = 2)
        assertEquals(2, picked.size)
        assertEquals("Claude/GPT · 5 小时窗口", picked[0].label)
        assertEquals("Claude/GPT · 周限额", picked[1].label)
    }

    @Test
    fun shortWindowTag_producesConciseLabels() {
        assertEquals("Gemini 5h", QuotaFormatters.shortWindowTag("Gemini · 5 小时窗口"))
        assertEquals("Claude 周", QuotaFormatters.shortWindowTag("Claude/GPT · 周限额"))
        assertEquals("5h", QuotaFormatters.shortWindowTag("5 小时限额"))
        assertEquals("周", QuotaFormatters.shortWindowTag("7 天周限额"))
        assertEquals("月", QuotaFormatters.shortWindowTag("月限额"))
    }

    @Test
    fun formatCompactAgo_and_formatCreditAmount() {
        val now = 1_760_000_000_000L
        assertEquals("刚刚", QuotaFormatters.formatCompactAgo(now - 20_000L, nowMs = now))
        assertEquals("12m前", QuotaFormatters.formatCompactAgo(now - 12 * 60_000L, nowMs = now))
        assertEquals("3h前", QuotaFormatters.formatCompactAgo(now - 3 * 3_600_000L, nowMs = now))
        assertEquals("2d前", QuotaFormatters.formatCompactAgo(now - 2 * 86_400_000L, nowMs = now))

        assertEquals("¥110.50", QuotaFormatters.formatCreditAmount(110.5, "CNY"))
        assertEquals("$5.00", QuotaFormatters.formatCreditAmount(5.0, "USD"))
        assertEquals("€12.34", QuotaFormatters.formatCreditAmount(12.34, "EUR"))
    }
}
