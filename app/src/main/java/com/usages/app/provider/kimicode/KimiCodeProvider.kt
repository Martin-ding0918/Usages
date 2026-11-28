package com.usages.app.provider.kimicode

import com.usages.app.core.model.*
import com.usages.app.provider.api.QuotaProvider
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
            if (err is QuotaException) throw err
            throw QuotaException.NetworkError("Kimi Code 连接失败: ${err.message}", err)
        }
    }

    internal fun parseUsageResponse(account: AccountConfig, rawJson: String): ProviderQuotaSnapshot {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }
            .getOrElse { throw QuotaException.ParseError("Kimi Code 响应解析失败", it) }

        val data = root["data"]?.jsonObject ?: root
        val planName = data["plan_name"]?.jsonPrimitive?.contentOrNull
            ?: data["tier"]?.jsonPrimitive?.contentOrNull
            ?: "Kimi Code"

        val windows = mutableListOf<QuotaWindow>()

        // Support array-based limits (e.g. [{name/label, used_percent/used/limit, reset_at}])
        val limitsArray = data["limits"]?.jsonArray ?: data["windows"]?.jsonArray
        if (limitsArray != null) {
            for (elem in limitsArray) {
                val obj = elem.jsonObject
                val label = obj["label"]?.jsonPrimitive?.contentOrNull
                    ?: obj["name"]?.jsonPrimitive?.contentOrNull
                    ?: obj["window"]?.jsonPrimitive?.contentOrNull
                    ?: "周期限额"
                val usedPct = extractUsedPercent(obj)
                val resetMs = parseEpochMs(obj["reset_at"] ?: obj["resetAt"] ?: obj["next_reset_at"])
                windows.add(QuotaWindow(label = label, usedPercent = usedPct, resetAtEpochMs = resetMs))
            }
        } else {
            // Fallback for object-keyed windows (5h / weekly / monthly)
            data["five_hour"]?.jsonObject?.let { obj ->
                windows.add(
                    QuotaWindow(
                        label = "5 小时窗口",
                        usedPercent = extractUsedPercent(obj),
                        resetAtEpochMs = parseEpochMs(obj["reset_at"] ?: obj["resetAt"])
                    )
                )
            }
            data["weekly"]?.jsonObject?.let { obj ->
                windows.add(
                    QuotaWindow(
                        label = "每周限额",
                        usedPercent = extractUsedPercent(obj),
                        resetAtEpochMs = parseEpochMs(obj["reset_at"] ?: obj["resetAt"])
                    )
                )
            }
            data["monthly"]?.jsonObject?.let { obj ->
                windows.add(
                    QuotaWindow(
                        label = "本月总额",
                        usedPercent = extractUsedPercent(obj),
                        resetAtEpochMs = parseEpochMs(obj["reset_at"] ?: obj["resetAt"])
                    )
                )
            }
        }

        val extraBalance = data["extra_usage"]?.jsonObject?.get("remaining")?.jsonPrimitive?.doubleOrNull
            ?: data["balance"]?.jsonPrimitive?.doubleOrNull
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

    private fun extractUsedPercent(obj: JsonObject): Float {
        obj["used_percent"]?.jsonPrimitive?.floatOrNull?.let { return it.coerceIn(0f, 100f) }
        obj["utilization"]?.jsonPrimitive?.floatOrNull?.let { v ->
            return (if (v <= 1f) v * 100f else v).coerceIn(0f, 100f)
        }
        val used = obj["used"]?.jsonPrimitive?.doubleOrNull
        val limit = obj["limit"]?.jsonPrimitive?.doubleOrNull
        if (used != null && limit != null && limit > 0) {
            return ((used / limit) * 100.0).toFloat().coerceIn(0f, 100f)
        }
        val remaining = obj["remaining_percent"]?.jsonPrimitive?.floatOrNull
        if (remaining != null) return (100f - remaining).coerceIn(0f, 100f)
        return 0f
    }

    private fun parseEpochMs(el: JsonElement?): Long? {
        val prim = el?.jsonPrimitive ?: return null
        prim.longOrNull?.let { raw ->
            return if (raw < 10_000_000_000L) raw * 1000L else raw
        }
        return runCatching { Instant.parse(prim.content).toEpochMilli() }.getOrNull()
    }

    companion object {
        const val DEFAULT_USAGE_ENDPOINT = "https://api.kimi.com/coding/v1/usages"
    }
}
