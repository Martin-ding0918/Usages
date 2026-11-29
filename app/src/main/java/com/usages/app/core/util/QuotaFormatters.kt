package com.usages.app.core.util

import com.usages.app.core.model.QuotaWindow
import java.util.Locale
import kotlin.math.max

object QuotaFormatters {

    fun formatResetCountdown(
        resetAtEpochMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        compact: Boolean = false
    ): String {
        val diffMs = resetAtEpochMs - nowMs
        if (diffMs <= 0L) {
            return if (compact) "已重置" else "即将重置"
        }
        val diffMin = max(1L, (diffMs + 59_999L) / 60_000L)
        val days = diffMin / (60 * 24)
        val hours = (diffMin % (60 * 24)) / 60
        val mins = diffMin % 60
        return if (compact) {
            when {
                days > 0 -> "${days}d${hours}h"
                hours > 0 -> "${hours}h${mins}m"
                else -> "${mins}m"
            }
        } else {
            when {
                days > 0 -> "${days}d ${hours}h 后重置"
                hours > 0 -> "${hours}h ${mins}m 后重置"
                else -> "${mins}m 后重置"
            }
        }
    }

    fun formatRelativeAgo(
        updatedAtMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val diffSec = max(0L, (nowMs - updatedAtMs) / 1000L)
        return when {
            diffSec < 60 -> "刚刚"
            diffSec < 3600 -> "${diffSec / 60} 分钟前"
            diffSec < 86_400 -> "${diffSec / 3600} 小时前"
            else -> "${diffSec / 86_400} 天前"
        }
    }

    fun formatCompactAgo(
        updatedAtMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val diffSec = max(0L, (nowMs - updatedAtMs) / 1000L)
        return when {
            diffSec < 60 -> "刚刚"
            diffSec < 3600 -> "${diffSec / 60}m前"
            diffSec < 86_400 -> "${diffSec / 3600}h前"
            else -> "${diffSec / 86_400}d前"
        }
    }

    fun formatCreditAmount(amount: Double, currency: String): String {
        val formatted = String.format(Locale.US, "%.2f", amount)
        return when (currency.trim().uppercase(Locale.US)) {
            "CNY", "RMB" -> "¥$formatted"
            "USD" -> "$$formatted"
            "EUR" -> "€$formatted"
            else -> "$formatted ${currency.uppercase(Locale.US)}"
        }
    }

    /**
     * Selects up to [maxCount] representative windows for compact surfaces (such as home widgets).
     * When more than [maxCount] windows exist (e.g. Antigravity's 4 family/period buckets), prefers
     * pairing the highest-usage short window (5h/rolling) with the highest-usage long window (weekly/monthly).
     */
    fun selectHighlightWindows(
        windows: List<QuotaWindow>,
        maxCount: Int = 2
    ): List<QuotaWindow> {
        if (maxCount <= 0) return emptyList()
        if (windows.size <= maxCount) return windows

        val shortWindow = windows
            .filter { isShortWindowLabel(it.label) }
            .maxByOrNull { it.usedPercent }
        val longWindow = windows
            .filter { isLongWindowLabel(it.label) && it !== shortWindow }
            .maxByOrNull { it.usedPercent }

        val picked = mutableListOf<QuotaWindow>()
        if (shortWindow != null) picked += shortWindow
        if (longWindow != null && picked.size < maxCount) picked += longWindow

        if (picked.size < maxCount) {
            windows
                .filter { w -> picked.none { it === w } }
                .sortedByDescending { it.usedPercent }
                .take(maxCount - picked.size)
                .forEach { picked += it }
        }
        return picked
    }

    fun shortWindowTag(label: String): String {
        val lower = label.lowercase()
        val prefix = when {
            lower.contains("claude") || lower.contains("gpt") -> "Claude "
            lower.contains("gemini") -> "Gemini "
            else -> ""
        }
        return when {
            lower.contains("5 小时") || lower.contains("5h") || lower.contains("5小时") || lower.contains("滚动") -> "${prefix}5h"
            lower.contains("周") || lower.contains("7d") || lower.contains("7 天") || lower.contains("weekly") -> "${prefix}周"
            lower.contains("月") || lower.contains("monthly") -> "${prefix}月"
            else -> label.take(10)
        }
    }

    private fun isShortWindowLabel(label: String): Boolean {
        val lower = label.lowercase()
        return lower.contains("5 小时") || lower.contains("5小时") || lower.contains("5h") ||
            lower.contains("滚动") || lower.contains("rolling") || lower.contains("小时")
    }

    private fun isLongWindowLabel(label: String): Boolean {
        val lower = label.lowercase()
        return lower.contains("周") || lower.contains("7d") || lower.contains("7 天") ||
            lower.contains("weekly") || lower.contains("月") || lower.contains("monthly")
    }
}
