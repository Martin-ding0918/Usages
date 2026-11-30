package com.usages.app.provider.kimicode

import com.usages.app.core.model.*
import com.usages.app.provider.api.QuotaProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant

/**
 * Kimi Code (Moonshot AI Coding Plan) provider.
 * Defaults to RoutePolicy.Direct so domestic users query directly without proxy overhead.
 * Supports Coding Plan API key (Authorization: Bearer <key>) or Cookie session.
 */
class KimiCodeProvider : QuotaProvider {
    override val providerType: ProviderType = ProviderType.KIMI_CODE
    override val defaultRoutePolicy: RoutePolicy = RoutePolicy.Direct

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchQuota(
        account: AccountConfig,
        credential: String,
        client: OkHttpClient
    ): Result<ProviderQuotaSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = account.customEndpoint?.takeIf { it.isNotBlank() }
                ?: DEFAULT_USAGE_ENDPOINT
            val trimmedCred = credential.trim()
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .header("Accept", "application/json")
                .header("User-Agent", "UsagesAndroid/1.0")

            if (trimmedCred.contains("=") && trimmedCred.contains(";")) {
                reqBuilder.header("Cookie", trimmedCred)
            } else {
                val token = trimmedCred.removePrefix("Bearer ").trim()
                reqBuilder.header("Authorization", "Bearer $token")
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                when (response.code) {
                    401, 403 -> throw QuotaException.AuthExpired("Kimi Code 凭证无效或已过期，请检查 Coding Plan Key")
                    !in 200..299 -> throw QuotaException.NetworkError("Kimi Code 请求失败 (HTTP ${response.code})")
                }
                val body = response.body?.string().orEmpty()
                parseUsageResponse(account, body)
            }
        }.recoverCatching { err ->
            if (err is CancellationException) throw err
            if (err is QuotaException) throw err
            throw QuotaException.NetworkError("Kimi Code 连接失败: ${err.message}", err)
        }
    }

    internal fun parseUsageResponse(account: AccountConfig, rawJson: String): ProviderQuotaSnapshot {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }
            .getOrElse { throw QuotaException.ParseError("Kimi Code 响应解析失败", it) }

        val data = root["data"] as? JsonObject ?: root
        val membershipLevel = (data["user"] as? JsonObject)
            ?.get("membership")?.let { it as? JsonObject }
            ?.get("level")?.let { it as? JsonPrimitive }?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != "LEVEL_UNSPECIFIED" }
            ?.let { mapKimiMembershipTier(it) }

        val planName = (data["plan_name"] as? JsonPrimitive)?.contentOrNull
            ?: (data["tier"] as? JsonPrimitive)?.contentOrNull
            ?: membershipLevel?.let { "Kimi Code ($it)" }
            ?: "Kimi Code"

        val windows = mutableListOf<QuotaWindow>()
        var has5h = false
        var hasWeekly = false
        var hasMonthly = false

        // 1. Newer Kimi Code API ratio pools: `usages: { limit_5h, limit_7d, limit_month_total, limit_month_code }`
        val usagesPools = data["usages"] as? JsonObject
        if (usagesPools != null) {
            parseRatioPool("5 小时窗口", usagesPools["limit_5h"] as? JsonObject)?.let {
                windows.add(it)
                has5h = true
            }
            parseRatioPool("每周限额", usagesPools["limit_7d"] as? JsonObject)?.let {
                windows.add(it)
                hasWeekly = true
            }
            val monthlyPool = (usagesPools["limit_month_total"] as? JsonObject)
                ?: (usagesPools["limit_month_code"] as? JsonObject)
            parseRatioPool("本月总额", monthlyPool)?.let {
                windows.add(it)
                hasMonthly = true
            }
        }

        // Also support Kimi web billing `usages: [{ scope: "FEATURE_CODING", detail, limits }]`
        val usagesArray = data["usages"] as? JsonArray
        val codingEntry = usagesArray?.mapNotNull { it as? JsonObject }?.firstOrNull {
            (it["scope"] as? JsonPrimitive)?.contentOrNull == "FEATURE_CODING"
        }

        // 2. Legacy / count-based top-level `usage` (weekly quota) if not already supplied by `usages.limit_7d`
        val legacyWeeklyObj = (data["usage"] as? JsonObject) ?: (codingEntry?.get("detail") as? JsonObject)
        if (!hasWeekly && legacyWeeklyObj != null && hasQuotaMetrics(legacyWeeklyObj)) {
            windows.add(
                QuotaWindow(
                    label = "每周限额",
                    usedPercent = extractUsedPercent(legacyWeeklyObj),
                    resetAtEpochMs = parseEpochMs(
                        legacyWeeklyObj["resetTime"]
                            ?: legacyWeeklyObj["reset_time"]
                            ?: legacyWeeklyObj["reset_at"]
                            ?: legacyWeeklyObj["resetAt"]
                    )
                )
            )
            hasWeekly = true
        }

        // 3. Array-based `limits[]` (e.g. 300-minute 5h window) — supplement any missing window without duplicating
        val limitsArray = (data["limits"] as? JsonArray)
            ?: (codingEntry?.get("limits") as? JsonArray)
            ?: (data["windows"] as? JsonArray)
        if (limitsArray != null) {
            for (elem in limitsArray) {
                val obj = elem as? JsonObject ?: continue
                val detailObj = (obj["detail"] as? JsonObject) ?: obj
                val windowObj = obj["window"] as? JsonObject
                val label = (obj["label"] as? JsonPrimitive)?.contentOrNull
                    ?: (obj["name"] as? JsonPrimitive)?.contentOrNull
                    ?: (obj["window"] as? JsonPrimitive)?.contentOrNull
                    ?: formatKimiWindowLabel(windowObj)
                    ?: "周期限额"

                if (has5h && label == "5 小时窗口") continue
                if (hasWeekly && (label == "每周限额" || label == "7 天窗口")) continue
                if (hasMonthly && (label == "本月总额" || label == "30 天窗口")) continue

                val usedPct = extractUsedPercent(detailObj)
                val resetMs = parseEpochMs(
                    detailObj["resetTime"]
                        ?: detailObj["reset_time"]
                        ?: detailObj["reset_at"]
                        ?: detailObj["resetAt"]
                        ?: obj["resetTime"]
                        ?: obj["reset_time"]
                        ?: obj["reset_at"]
                        ?: obj["resetAt"]
                        ?: obj["next_reset_at"]
                )
                windows.add(QuotaWindow(label = label, usedPercent = usedPct, resetAtEpochMs = resetMs))
            }
        }

        if (windows.isEmpty()) {
            // Fallback for object-keyed windows (5h / weekly / monthly)
            (data["five_hour"] as? JsonObject)?.let { obj ->
                windows.add(
                    QuotaWindow(
                        label = "5 小时窗口",
                        usedPercent = extractUsedPercent(obj),
                        resetAtEpochMs = parseEpochMs(
                            obj["reset_at"] ?: obj["resetAt"] ?: obj["resetTime"] ?: obj["reset_time"]
                        )
                    )
                )
            }
            (data["weekly"] as? JsonObject)?.let { obj ->
                windows.add(
                    QuotaWindow(
                        label = "每周限额",
                        usedPercent = extractUsedPercent(obj),
                        resetAtEpochMs = parseEpochMs(
                            obj["reset_at"] ?: obj["resetAt"] ?: obj["resetTime"] ?: obj["reset_time"]
                        )
                    )
                )
            }
            (data["monthly"] as? JsonObject)?.let { obj ->
                windows.add(
                    QuotaWindow(
                        label = "本月总额",
                        usedPercent = extractUsedPercent(obj),
                        resetAtEpochMs = parseEpochMs(
                            obj["reset_at"] ?: obj["resetAt"] ?: obj["resetTime"] ?: obj["reset_time"]
                        )
                    )
                )
            }
        }

        val extraBalance = (data["extra_usage"] as? JsonObject)?.get("remaining")?.let { it as? JsonPrimitive }?.doubleOrNull
            ?: (data["balance"] as? JsonPrimitive)?.doubleOrNull
        val credits = extraBalance?.let { CreditBalance(remainingAmount = it, currency = "CNY") }

        return ProviderQuotaSnapshot(
            accountId = account.accountId,
            providerType = ProviderType.KIMI_CODE,
            accountLabel = account.label,
            planName = planName,
            windows = windows,
            credits = credits,
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }

    private fun parseRatioPool(label: String, obj: JsonObject?): QuotaWindow? {
        if (obj == null) return null
        val ratio = (obj["used_ratio"] as? JsonPrimitive)?.doubleOrNull
            ?: (obj["usedRatio"] as? JsonPrimitive)?.doubleOrNull
            ?: return null
        if (!ratio.isFinite() || ratio < 0.0) return null
        val usedPct = (if (ratio <= 1.0) ratio * 100.0 else ratio).toFloat().coerceIn(0f, 100f)
        val resetMs = parseEpochMs(
            obj["reset_time"] ?: obj["resetTime"] ?: obj["reset_at"] ?: obj["resetAt"]
        )
        return QuotaWindow(label = label, usedPercent = usedPct, resetAtEpochMs = resetMs)
    }

    private fun hasQuotaMetrics(obj: JsonObject): Boolean {
        return obj.containsKey("limit") ||
            obj.containsKey("used") ||
            obj.containsKey("remaining") ||
            obj.containsKey("used_percent") ||
            obj.containsKey("used_ratio") ||
            obj.containsKey("percent") ||
            obj.containsKey("utilization")
    }

    private fun mapKimiMembershipTier(level: String): String = when (level) {
        "LEVEL_FREE" -> "Adagio"
        "LEVEL_TRIAL" -> "Andante"
        "LEVEL_BASIC" -> "Moderato"
        "LEVEL_INTERMEDIATE" -> "Allegretto"
        "LEVEL_ADVANCED" -> "Allegro"
        else -> level.removePrefix("LEVEL_").lowercase().replaceFirstChar { it.uppercase() }
    }

    private fun formatKimiWindowLabel(windowObj: JsonObject?): String? {
        if (windowObj == null) return null
        val duration = (windowObj["duration"] as? JsonPrimitive)?.intOrNull ?: return null
        val unit = (windowObj["timeUnit"] as? JsonPrimitive)?.contentOrNull.orEmpty().uppercase()
        return when {
            unit.contains("MINUTE") && duration % 60 == 0 -> "${duration / 60} 小时窗口"
            unit.contains("MINUTE") -> "${duration} 分钟窗口"
            unit.contains("HOUR") -> "${duration} 小时窗口"
            unit.contains("DAY") -> "${duration} 天窗口"
            else -> "滚动窗口"
        }
    }

    private fun extractUsedPercent(obj: JsonObject): Float {
        (obj["used_percent"] as? JsonPrimitive)?.floatOrNull?.let { return it.coerceIn(0f, 100f) }
        (obj["used_ratio"] as? JsonPrimitive)?.doubleOrNull?.let { r ->
            return (if (r <= 1.0) r * 100.0 else r).toFloat().coerceIn(0f, 100f)
        }
        (obj["percent"] as? JsonPrimitive)?.floatOrNull?.let { return it.coerceIn(0f, 100f) }
        (obj["utilization"] as? JsonPrimitive)?.floatOrNull?.let { v ->
            return (if (v <= 1f) v * 100f else v).coerceIn(0f, 100f)
        }
        val used = (obj["used"] as? JsonPrimitive)?.doubleOrNull
        val limit = (obj["limit"] as? JsonPrimitive)?.doubleOrNull
        if (used != null && limit != null && limit > 0) {
            return ((used / limit) * 100.0).toFloat().coerceIn(0f, 100f)
        }
        val remaining = (obj["remaining"] as? JsonPrimitive)?.doubleOrNull
        if (remaining != null && limit != null && limit > 0) {
            return (((limit - remaining) / limit) * 100.0).toFloat().coerceIn(0f, 100f)
        }
        val remainingPct = (obj["remaining_percent"] as? JsonPrimitive)?.floatOrNull
        if (remainingPct != null) return (100f - remainingPct).coerceIn(0f, 100f)
        return 0f
    }

    private fun parseEpochMs(el: JsonElement?): Long? {
        val prim = el as? JsonPrimitive ?: return null
        prim.longOrNull?.let { raw ->
            return if (raw < 10_000_000_000L) raw * 1000L else raw
        }
        return runCatching { Instant.parse(prim.content).toEpochMilli() }.getOrNull()
    }

    companion object {
        const val DEFAULT_USAGE_ENDPOINT = "https://api.kimi.com/coding/v1/usages"
    }
}
