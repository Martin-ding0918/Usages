package com.usages.app.provider.opencode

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
 * OpenCode provider supporting both OpenCode Go (5h / 7d / 1mo subscription windows)
 * and OpenCode Zen (prepaid credit balance). Defaults to RoutePolicy.DefaultNode.
 */
class OpenCodeProvider(
    override val providerType: ProviderType
) : QuotaProvider {
    override val defaultRoutePolicy: RoutePolicy = RoutePolicy.DefaultNode

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchQuota(
        account: AccountConfig,
        credential: String,
        client: OkHttpClient
    ): Result<ProviderQuotaSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val defaultUrl = when (providerType) {
                ProviderType.OPENCODE_GO -> DEFAULT_GO_ENDPOINT
                ProviderType.OPENCODE_ZEN -> DEFAULT_ZEN_ENDPOINT
                else -> DEFAULT_GO_ENDPOINT
            }
            val endpoint = account.customEndpoint?.takeIf { it.isNotBlank() } ?: defaultUrl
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
                    401, 403 -> throw QuotaException.AuthExpired("OpenCode 凭证无效或已过期，请检查 API Key")
                    404 -> {
                        if (providerType == ProviderType.OPENCODE_ZEN && account.customEndpoint.isNullOrBlank()) {
                            throw QuotaException.NetworkError("OpenCode 官方暂未开放 Zen 余额 API (HTTP 404)，如需查询请填写自定义接口 URL")
                        }
                        throw QuotaException.NetworkError("OpenCode 请求失败 (HTTP 404): $endpoint")
                    }
                    !in 200..299 -> throw QuotaException.NetworkError("OpenCode 请求失败 (HTTP ${response.code})")
                }
                val body = response.body?.string().orEmpty()
                parseResponse(account, body)
            }
        }.recoverCatching { err ->
            if (err is CancellationException) throw err
            if (err is QuotaException) throw err
            throw QuotaException.NetworkError("OpenCode 节点连接失败: ${err.message}", err)
        }
    }

    internal fun parseResponse(account: AccountConfig, rawJson: String): ProviderQuotaSnapshot {
        val root = runCatching {
            json.parseToJsonElement(rawJson) as? JsonObject
                ?: throw IllegalArgumentException("Expected JSON object")
        }.getOrElse { throw QuotaException.ParseError("OpenCode 响应解析失败", it) }

        val data = (root["usage"] as? JsonObject)
            ?: (root["data"] as? JsonObject)
            ?: root
        val planName = (root["plan"] as? JsonPrimitive)?.contentOrNull
            ?: (root["planType"] as? JsonPrimitive)?.contentOrNull
            ?: (data["plan"] as? JsonPrimitive)?.contentOrNull
            ?: (data["tier"] as? JsonPrimitive)?.contentOrNull
            ?: if (providerType == ProviderType.OPENCODE_GO) "OpenCode Go" else "OpenCode Zen"

        val windows = mutableListOf<QuotaWindow>()
        ((data["rolling"] as? JsonObject) ?: (data["five_hour"] as? JsonObject))?.let { w ->
            windows.add(parseWindow("5 小时滚动窗口", w))
        }
        (data["weekly"] as? JsonObject)?.let { w ->
            windows.add(parseWindow("本周限额", w))
        }
        (data["monthly"] as? JsonObject)?.let { w ->
            windows.add(parseWindow("本月总额", w))
        }

        // Also accept generic windows array
        if (windows.isEmpty()) {
            (data["windows"] as? JsonArray)?.forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                val label = (obj["label"] as? JsonPrimitive)?.contentOrNull
                    ?: (obj["window"] as? JsonPrimitive)?.contentOrNull
                    ?: "窗口限额"
                windows.add(parseWindow(label, obj))
            }
        }

        val balance = (root["balance"] as? JsonPrimitive)?.doubleOrNull
            ?: (data["balance"] as? JsonPrimitive)?.doubleOrNull
            ?: (data["credits_remaining"] as? JsonPrimitive)?.doubleOrNull
            ?: ((data["credits"] as? JsonObject)?.get("remaining") as? JsonPrimitive)?.doubleOrNull
        val credits = balance?.let { CreditBalance(remainingAmount = it, currency = "USD") }

        return ProviderQuotaSnapshot(
            accountId = account.accountId,
            providerType = providerType,
            accountLabel = account.label,
            planName = planName,
            windows = windows,
            credits = credits,
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }

    private fun parseWindow(label: String, obj: JsonObject): QuotaWindow {
        val usedPct = (obj["percent"] as? JsonPrimitive)?.floatOrNull
            ?: (obj["used_percent"] as? JsonPrimitive)?.floatOrNull
            ?: (obj["utilization"] as? JsonPrimitive)?.floatOrNull?.let { if (it <= 1f) it * 100f else it }
            ?: run {
                val used = (obj["used"] as? JsonPrimitive)?.doubleOrNull
                val limit = (obj["limit"] as? JsonPrimitive)?.doubleOrNull
                if (used != null && limit != null && limit > 0) ((used / limit) * 100.0).toFloat() else 0f
            }
        val resetMs = parseEpochMs(
            obj["resetsAt"] ?: obj["reset_at"] ?: obj["resetAt"] ?: obj["resetTime"]
        )
        return QuotaWindow(
            label = label,
            usedPercent = usedPct.coerceIn(0f, 100f),
            resetAtEpochMs = resetMs
        )
    }

    private fun parseEpochMs(el: JsonElement?): Long? {
        val prim = el as? JsonPrimitive ?: return null
        prim.longOrNull?.let { raw ->
            return if (raw < 10_000_000_000L) raw * 1000L else raw
        }
        return runCatching { Instant.parse(prim.content).toEpochMilli() }.getOrNull()
    }

    companion object {
        const val DEFAULT_GO_ENDPOINT = "https://opencode.ai/zen/go/v1/usage"
        const val DEFAULT_ZEN_ENDPOINT = "https://opencode.ai/zen/v1/balance"
    }
}
