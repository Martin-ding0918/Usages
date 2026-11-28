package com.usages.app.provider.antigravity

import com.usages.app.core.model.*
import com.usages.app.provider.api.QuotaProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant

/**
 * Google Antigravity quota provider.
 * Defaults to RoutePolicy.DefaultNode (recommend binding a dedicated node).
 *
 * Accepts either:
 * 1. JSON credentials exported from desktop Antigravity CLI/IDE:
 *    {"refresh_token":"...", "client_id":"...", "client_secret":"..."} (auto-refreshes access_token via proxy)
 * 2. Direct OAuth Bearer access token.
 */
class AntigravityProvider : QuotaProvider {
    override val providerType: ProviderType = ProviderType.ANTIGRAVITY
    override val defaultRoutePolicy: RoutePolicy = RoutePolicy.DefaultNode

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchQuota(
        account: AccountConfig,
        credential: String,
        client: OkHttpClient
    ): Result<ProviderQuotaSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val accessToken = resolveAccessToken(credential.trim(), client)
            val endpoint = account.customEndpoint?.takeIf { it.isNotBlank() }
                ?: DEFAULT_QUOTA_ENDPOINT

            val request = Request.Builder()
                .url(endpoint)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .header("User-Agent", "UsagesAndroid/1.0")
                .build()

            client.newCall(request).execute().use { response ->
                when (response.code) {
                    401, 403 -> throw QuotaException.AuthExpired("Antigravity 凭证无效或已失效，请重新从电脑端导入凭证")
                    !in 200..299 -> throw QuotaException.NetworkError("Antigravity 请求失败 (HTTP ${response.code})")
                }
                val body = response.body?.string().orEmpty()
                parseQuotaResponse(account, body)
            }
        }.recoverCatching { err ->
            if (err is QuotaException) throw err
            throw QuotaException.NetworkError("Antigravity 节点连接失败: ${err.message}", err)
        }
    }

    private fun resolveAccessToken(rawCredential: String, client: OkHttpClient): String {
        if (!rawCredential.startsWith("{")) {
            return rawCredential.removePrefix("Bearer ").trim()
        }
        val obj = runCatching { json.parseToJsonElement(rawCredential).jsonObject }
            .getOrElse { throw QuotaException.AuthExpired("凭证 JSON 格式不正确") }

        val refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull
        val clientId = obj["client_id"]?.jsonPrimitive?.contentOrNull
        val clientSecret = obj["client_secret"]?.jsonPrimitive?.contentOrNull
        val directAccessToken = obj["access_token"]?.jsonPrimitive?.contentOrNull

        if (!refreshToken.isNullOrBlank() && !clientId.isNullOrBlank()) {
            val formBuilder = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", clientId)
            if (!clientSecret.isNullOrBlank()) {
                formBuilder.add("client_secret", clientSecret)
            }
            val tokenReq = Request.Builder()
                .url(GOOGLE_TOKEN_ENDPOINT)
                .post(formBuilder.build())
                .build()

            client.newCall(tokenReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw QuotaException.AuthExpired("Google Refresh Token 换取失败 (HTTP ${resp.code})")
                }
                val tokenJson = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                return tokenJson["access_token"]?.jsonPrimitive?.contentOrNull
                    ?: throw QuotaException.AuthExpired("未返回有效 access_token")
            }
        }

        return directAccessToken ?: throw QuotaException.AuthExpired("JSON 中缺少 access_token 或 refresh_token")
    }

    internal fun parseQuotaResponse(account: AccountConfig, rawJson: String): ProviderQuotaSnapshot {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }
            .getOrElse { throw QuotaException.ParseError("Antigravity 响应解析失败", it) }

        val planName = root["planName"]?.jsonPrimitive?.contentOrNull
            ?: root["tier"]?.jsonPrimitive?.contentOrNull
            ?: "Antigravity"

        val modelQuotas = mutableListOf<ModelQuota>()
        val modelsObj = root["models"]?.jsonObject
        if (modelsObj != null) {
            for ((modelId, elem) in modelsObj) {
                val mObj = elem.jsonObject
                val displayName = mObj["displayName"]?.jsonPrimitive?.contentOrNull ?: modelId
                val quotaInfo = mObj["quotaInfo"]?.jsonObject ?: mObj
                val remainingFraction = quotaInfo["remainingFraction"]?.jsonPrimitive?.floatOrNull
                    ?: quotaInfo["remainingPercent"]?.jsonPrimitive?.floatOrNull?.let { if (it > 1f) it / 100f else it }
                    ?: 1f
                val resetMs = parseEpochMs(quotaInfo["resetTime"] ?: quotaInfo["resetAt"])
                modelQuotas.add(
                    ModelQuota(
                        modelName = displayName,
                        remainingPercent = (remainingFraction * 100f).coerceIn(0f, 100f),
                        resetAtEpochMs = resetMs
                    )
                )
            }
        }

        // Summarize most-constrained model into top-level window for uniform widget/alert handling
        val summaryWindows = mutableListOf<QuotaWindow>()
        val minModel = modelQuotas.minByOrNull { it.remainingPercent }
        if (minModel != null) {
            summaryWindows.add(
                QuotaWindow(
                    label = "${minModel.modelName} 额度",
                    usedPercent = (100f - minModel.remainingPercent).coerceIn(0f, 100f),
                    resetAtEpochMs = minModel.resetAtEpochMs
                )
            )
        }

        val creditsRemaining = root["aiCredits"]?.jsonObject?.get("remaining")?.jsonPrimitive?.doubleOrNull
            ?: root["creditsRemaining"]?.jsonPrimitive?.doubleOrNull
        val credits = creditsRemaining?.let { CreditBalance(remainingAmount = it, currency = "Credits") }

        return ProviderQuotaSnapshot(
            accountId = account.accountId,
            providerType = ProviderType.ANTIGRAVITY,
            accountLabel = account.label,
            planName = planName,
            windows = summaryWindows,
            modelQuotas = modelQuotas.sortedBy { it.remainingPercent },
            credits = credits,
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }

    private fun parseEpochMs(el: JsonElement?): Long? {
        val prim = el?.jsonPrimitive ?: return null
        prim.longOrNull?.let { raw ->
            return if (raw < 10_000_000_000L) raw * 1000L else raw
        }
        return runCatching { Instant.parse(prim.content).toEpochMilli() }.getOrNull()
    }

    companion object {
        const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        const val DEFAULT_QUOTA_ENDPOINT = "https://daily-cloudcode-pa.sandbox.googleapis.com/v1internal:fetchAvailableModels"
    }
}
