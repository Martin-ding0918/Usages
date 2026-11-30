package com.usages.app.provider.deepseek

import com.usages.app.core.model.*
import com.usages.app.core.util.QuotaFormatters
import com.usages.app.provider.api.QuotaProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request

class DeepSeekProvider : QuotaProvider {

    override val providerType: ProviderType = ProviderType.DEEPSEEK
    override val defaultRoutePolicy: RoutePolicy = RoutePolicy.Direct

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchQuota(
        account: AccountConfig,
        credential: String,
        client: OkHttpClient
    ): Result<ProviderQuotaSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = credential.trim().removePrefix("Bearer ").trim()
            if (apiKey.isBlank()) {
                throw QuotaException.AuthExpired("请填写 DeepSeek API Key")
            }

            val endpoint = account.customEndpoint?.takeIf { it.isNotBlank() } ?: DEFAULT_BALANCE_URL
            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Accept", "application/json")
                .get()
                .build()

            client.newCall(request).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                when (resp.code) {
                    401, 403 -> throw QuotaException.AuthExpired(
                        "DeepSeek API Key 无效或已失效，请检查并重新填写"
                    )
                    !in 200..299 -> throw QuotaException.NetworkError(
                        "DeepSeek 请求失败 (HTTP ${resp.code}): ${bodyStr.take(160)}"
                    )
                }
                parseBalanceResponse(account, bodyStr)
            }
        }.recoverCatching { err ->
            if (err is CancellationException) throw err
            if (err is QuotaException) throw err
            throw QuotaException.NetworkError("DeepSeek 连接失败: ${err.message}", err)
        }
    }

    internal fun parseBalanceResponse(account: AccountConfig, bodyStr: String): ProviderQuotaSnapshot {
        val root = try {
            json.parseToJsonElement(bodyStr) as? JsonObject
                ?: throw IllegalArgumentException("Expected JSON object")
        } catch (e: Exception) {
            throw QuotaException.ParseError("DeepSeek 返回了无法解析的 JSON", e)
        }

        val isAvailable = (root["is_available"] as? JsonPrimitive)?.booleanOrNull ?: true
        val balanceInfos = (root["balance_infos"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }

        if (balanceInfos.isEmpty()) {
            return ProviderQuotaSnapshot(
                accountId = account.accountId,
                providerType = ProviderType.DEEPSEEK,
                accountLabel = account.label,
                planName = if (isAvailable) "API 余额可用" else "余额不足",
                credits = CreditBalance(
                    remainingAmount = 0.0,
                    currency = "CNY",
                    isAvailable = isAvailable
                )
            )
        }

        val parsedEntries = balanceInfos.map { entry ->
            val currency = (entry["currency"] as? JsonPrimitive)?.contentOrNull?.uppercase() ?: "CNY"
            val totalPrim = entry["total_balance"] as? JsonPrimitive
            val total = totalPrim?.contentOrNull?.toDoubleOrNull()
                ?: totalPrim?.doubleOrNull
                ?: 0.0
            val grantedPrim = entry["granted_balance"] as? JsonPrimitive
            val granted = grantedPrim?.contentOrNull?.toDoubleOrNull()
                ?: grantedPrim?.doubleOrNull
            val toppedUpPrim = entry["topped_up_balance"] as? JsonPrimitive
            val toppedUp = toppedUpPrim?.contentOrNull?.toDoubleOrNull()
                ?: toppedUpPrim?.doubleOrNull
            BalanceEntry(currency, total, granted, toppedUp)
        }

        // Prefer CNY (with non-zero balance first), else first non-zero, else first entry
        val primary = parsedEntries.firstOrNull { it.currency == "CNY" && it.total > 0.0 }
            ?: parsedEntries.firstOrNull { it.total > 0.0 }
            ?: parsedEntries.firstOrNull { it.currency == "CNY" }
            ?: parsedEntries.first()

        val extras = parsedEntries
            .filter { it !== primary }
            .map { "${QuotaFormatters.formatCreditAmount(it.total, it.currency)} (${it.currency})" }

        return ProviderQuotaSnapshot(
            accountId = account.accountId,
            providerType = ProviderType.DEEPSEEK,
            accountLabel = account.label,
            planName = if (isAvailable) "API 余额可用" else "余额不足",
            windows = emptyList(),
            credits = CreditBalance(
                remainingAmount = primary.total,
                currency = primary.currency,
                grantedAmount = primary.granted,
                toppedUpAmount = primary.toppedUp,
                isAvailable = isAvailable,
                extraCurrencies = extras
            )
        )
    }

    private data class BalanceEntry(
        val currency: String,
        val total: Double,
        val granted: Double?,
        val toppedUp: Double?
    )

    companion object {
        const val DEFAULT_BALANCE_URL = "https://api.deepseek.com/user/balance"
    }
}
