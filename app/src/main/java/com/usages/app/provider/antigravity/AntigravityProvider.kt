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
 * Accepts:
 * 1. Any JSON exported from Antigravity IDE / CLI / Antigravity-Manager / opencode-antigravity-auth
 *    (supports flat or nested `accounts[0]` / `token` / `tokens` / `oauth` / `credentials`,
 *    both snake_case and camelCase keys, optional client_id/client_secret).
 * 2. Bare Google OAuth refresh token (`1//...`).
 * 3. Direct OAuth Bearer access token (`ya29...`).
 */
class AntigravityProvider : QuotaProvider {
    override val providerType: ProviderType = ProviderType.ANTIGRAVITY
    override val defaultRoutePolicy: RoutePolicy = RoutePolicy.DefaultNode

    private val json = Json { ignoreUnknownKeys = true }

    internal data class ParsedCredential(
        val refreshToken: String? = null,
        val accessToken: String? = null,
        val clientId: String? = null,
        val clientSecret: String? = null,
        val projectId: String? = null,
        val userAgentOverride: String? = null
    )

    private data class CodeAssistInfo(
        val projectId: String?,
        val tierName: String?
    )

    override suspend fun fetchQuota(
        account: AccountConfig,
        credential: String,
        client: OkHttpClient
    ): Result<ProviderQuotaSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val parsed = parseCredential(credential)
            val accessToken = resolveAccessToken(parsed, client)
            val userAgent = parsed.userAgentOverride?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT

            val endpoints = account.customEndpoint?.takeIf { it.isNotBlank() }
                ?.let { listOf(it) }
                ?: DEFAULT_QUOTA_ENDPOINTS

            // Resolve project ID and subscription tier via loadCodeAssist when not supplied
            val codeAssist = loadCodeAssistInfo(accessToken, userAgent, parsed.projectId, client)
            val projectId = parsed.projectId?.takeIf { it.isNotBlank() } ?: codeAssist?.projectId

            val requestBodyJson = if (!projectId.isNullOrBlank()) {
                buildJsonObject { put("project", projectId) }.toString()
            } else {
                "{}"
            }

            var lastError: Throwable? = null
            for (endpoint in endpoints) {
                val request = Request.Builder()
                    .url(endpoint)
                    .post(requestBodyJson.toRequestBody("application/json".toMediaType()))
                    .header("Authorization", "Bearer $accessToken")
                    .header("Accept", "application/json")
                    .header("User-Agent", userAgent)
                    .header("X-Goog-Api-Client", DEFAULT_API_CLIENT)
                    .build()

                try {
                    client.newCall(request).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        when (response.code) {
                            in 200..299 -> {
                                return@runCatching parseQuotaResponse(
                                    account = account,
                                    rawJson = body,
                                    fallbackPlanName = codeAssist?.tierName
                                )
                            }
                            401 -> throw QuotaException.AuthExpired("Antigravity 凭证无效或已失效 (HTTP 401)，请重新登录或导出凭证")
                            403 -> {
                                lastError = QuotaException.AuthExpired("Antigravity 无权限访问该端点 (HTTP 403)")
                            }
                            else -> {
                                lastError = QuotaException.NetworkError("Antigravity 请求失败 (HTTP ${response.code})")
                            }
                        }
                    }
                } catch (e: QuotaException.AuthExpired) {
                    if (endpoints.size == 1 || e.message?.contains("401") == true) throw e
                    lastError = e
                } catch (e: Exception) {
                    lastError = e
                }
            }

            throw lastError ?: QuotaException.NetworkError("Antigravity 所有配额端点均不可用")
        }.recoverCatching { err ->
            if (err is QuotaException) throw err
            throw QuotaException.NetworkError("Antigravity 节点连接失败: ${err.message}", err)
        }
    }

    internal fun parseCredential(rawInput: String): ParsedCredential {
        val trimmed = rawInput.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) {
            throw QuotaException.AuthExpired("凭证不能为空")
        }

        // Handle bare tokens (not JSON)
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) {
            val cleaned = trimmed.removePrefix("Bearer ").trim().trim('"', '\'')
            val normalizedRefresh = normalizeRefreshToken(cleaned)
            return if (normalizedRefresh.startsWith("1//")) {
                ParsedCredential(refreshToken = normalizedRefresh)
            } else {
                ParsedCredential(accessToken = cleaned)
            }
        }

        val root = runCatching { json.parseToJsonElement(trimmed) }
            .getOrElse { throw QuotaException.AuthExpired("凭证 JSON 格式不正确，请检查是否粘贴完整") }

        val candidateObjects = collectCandidateObjects(root)

        fun findString(vararg keys: String): String? {
            for (obj in candidateObjects) {
                for (k in keys) {
                    val v = (obj[k] as? JsonPrimitive)?.contentOrNull?.trim()
                    if (!v.isNullOrBlank()) return v
                }
            }
            return null
        }

        val rawRefresh = findString(
            "refresh_token", "refreshToken", "google_refresh_token", "oauth_refresh_token"
        )
        val rawAccess = findString(
            "access_token", "accessToken", "oauth_access_token", "apiKey", "api_key", "id_token"
        )
        val clientId = findString("client_id", "clientId")
        val clientSecret = findString("client_secret", "clientSecret")
        val projectId = findString(
            "project_id", "projectId", "managedProjectId", "managed_project_id",
            "cloudaicompanionProject", "project"
        )
        val userAgent = candidateObjects.firstNotNullOfOrNull { obj ->
            (obj["headers"] as? JsonObject)?.get("User-Agent")?.let { it as? JsonPrimitive }?.contentOrNull
                ?: (obj["userAgent"] as? JsonPrimitive)?.contentOrNull
                ?: (obj["user_agent"] as? JsonPrimitive)?.contentOrNull
        }

        val refreshToken = rawRefresh?.let { normalizeRefreshToken(it) }?.takeIf { it.isNotBlank() }
        val accessToken = rawAccess?.removePrefix("Bearer ")?.trim()?.takeIf { it.isNotBlank() }

        if (refreshToken.isNullOrBlank() && accessToken.isNullOrBlank()) {
            val topKeys = (root as? JsonObject)?.keys?.take(6)?.joinToString(", ").orEmpty()
            val hint = if (topKeys.isNotBlank()) "（当前顶层字段: $topKeys）" else ""
            throw QuotaException.AuthExpired("JSON 中未找到 refresh_token / refreshToken / access_token 字段$hint")
        }

        return ParsedCredential(
            refreshToken = refreshToken,
            accessToken = accessToken,
            clientId = clientId,
            clientSecret = clientSecret,
            projectId = projectId,
            userAgentOverride = userAgent
        )
    }

    private fun collectCandidateObjects(root: JsonElement): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        val nestedObjectKeys = listOf(
            "token", "tokens", "oauth", "auth", "credentials", "credential",
            "account", "data", "installed", "web"
        )
        val nestedArrayKeys = listOf("accounts", "items", "users", "credentials")

        fun visit(el: JsonElement, depth: Int) {
            if (depth > 4) return
            when (el) {
                is JsonObject -> {
                    result.add(el)
                    for (k in nestedObjectKeys) {
                        el[k]?.let { visit(it, depth + 1) }
                    }
                    for (k in nestedArrayKeys) {
                        (el[k] as? JsonArray)?.firstOrNull()?.let { visit(it, depth + 1) }
                    }
                    // Also inspect any direct child object we didn't explicitly list (e.g. map keyed by email)
                    if (depth == 0) {
                        for ((k, v) in el) {
                            if (v is JsonObject && k !in nestedObjectKeys && k != "headers") {
                                visit(v, depth + 1)
                            }
                        }
                    }
                }
                is JsonArray -> {
                    el.firstOrNull()?.let { visit(it, depth + 1) }
                }
                else -> Unit
            }
        }

        visit(root, 0)
        return result
    }

    private fun normalizeRefreshToken(raw: String): String {
        val t = raw.trim().trim('"', '\'')
        return if (t.startsWith("-1//")) t.removePrefix("-") else t
    }

    private fun resolveAccessToken(parsed: ParsedCredential, client: OkHttpClient): String {
        val refreshToken = parsed.refreshToken
        if (!refreshToken.isNullOrBlank()) {
            val clientId = parsed.clientId?.takeIf { it.isNotBlank() } ?: DEFAULT_CLIENT_ID
            val clientSecret = if (parsed.clientId.isNullOrBlank()) {
                DEFAULT_CLIENT_SECRET
            } else {
                parsed.clientSecret
            }

            val refreshed = runCatching {
                exchangeRefreshToken(refreshToken, clientId, clientSecret, client)
            }
            refreshed.onSuccess { return it }

            // If refresh failed but a direct access token was also supplied, fall back to it
            if (!parsed.accessToken.isNullOrBlank()) {
                return parsed.accessToken
            }
            throw refreshed.exceptionOrNull()!!
        }

        return parsed.accessToken
            ?: throw QuotaException.AuthExpired("JSON 中未找到有效的 access_token 或 refresh_token")
    }

    private fun exchangeRefreshToken(
        refreshToken: String,
        clientId: String,
        clientSecret: String?,
        client: OkHttpClient
    ): String {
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
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errDetail = runCatching {
                    val errObj = json.parseToJsonElement(respBody).jsonObject
                    val code = (errObj["error"] as? JsonPrimitive)?.contentOrNull
                    val desc = (errObj["error_description"] as? JsonPrimitive)?.contentOrNull
                    listOfNotNull(code, desc).joinToString(": ")
                }.getOrNull().orEmpty()
                val suffix = if (errDetail.isNotBlank()) " - $errDetail" else ""
                throw QuotaException.AuthExpired("Google Refresh Token 换取失败 (HTTP ${resp.code}$suffix)")
            }
            val tokenJson = json.parseToJsonElement(respBody).jsonObject
            return (tokenJson["access_token"] as? JsonPrimitive)?.contentOrNull
                ?: throw QuotaException.AuthExpired("Google Token 响应中未返回 access_token")
        }
    }

    private fun loadCodeAssistInfo(
        accessToken: String,
        userAgent: String,
        existingProjectId: String?,
        client: OkHttpClient
    ): CodeAssistInfo? {
        val payload = buildJsonObject {
            if (!existingProjectId.isNullOrBlank()) {
                put("cloudaicompanionProject", existingProjectId)
            }
            putJsonObject("metadata") {
                put("ideType", "ANTIGRAVITY")
                put("platform", "PLATFORM_UNSPECIFIED")
                put("pluginType", "GEMINI")
            }
        }.toString()

        for (base in DEFAULT_BASE_HOSTS) {
            val req = Request.Builder()
                .url("$base/v1internal:loadCodeAssist")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .header("X-Goog-Api-Client", DEFAULT_API_CLIENT)
                .build()

            val parsed = runCatching {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    val obj = json.parseToJsonElement(body).jsonObject
                    val project = when (val p = obj["cloudaicompanionProject"]) {
                        is JsonPrimitive -> p.contentOrNull
                        is JsonObject -> (p["id"] as? JsonPrimitive)?.contentOrNull
                        else -> null
                    }
                    val tier = (obj["paidTier"] as? JsonObject)?.get("name")?.let { it as? JsonPrimitive }?.contentOrNull
                        ?: (obj["currentTier"] as? JsonObject)?.get("name")?.let { it as? JsonPrimitive }?.contentOrNull
                        ?: (obj["paidTier"] as? JsonObject)?.get("id")?.let { it as? JsonPrimitive }?.contentOrNull
                        ?: (obj["currentTier"] as? JsonObject)?.get("id")?.let { it as? JsonPrimitive }?.contentOrNull
                    CodeAssistInfo(projectId = project, tierName = tier)
                }
            }.getOrNull()

            if (parsed != null && (!parsed.projectId.isNullOrBlank() || !parsed.tierName.isNullOrBlank())) {
                return parsed
            }
        }
        return null
    }

    internal fun parseQuotaResponse(
        account: AccountConfig,
        rawJson: String,
        fallbackPlanName: String? = null
    ): ProviderQuotaSnapshot {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }
            .getOrElse { throw QuotaException.ParseError("Antigravity 响应解析失败", it) }

        val planName = (root["planName"] as? JsonPrimitive)?.contentOrNull
            ?: (root["tier"] as? JsonPrimitive)?.contentOrNull
            ?: fallbackPlanName?.takeIf { it.isNotBlank() }
            ?: "Antigravity"

        val modelQuotas = mutableListOf<ModelQuota>()
        val modelsObj = root["models"] as? JsonObject
        if (modelsObj != null) {
            val withExplicitQuota = mutableListOf<ModelQuota>()
            val allEntries = mutableListOf<ModelQuota>()

            for ((modelId, elem) in modelsObj) {
                val mObj = elem as? JsonObject ?: continue
                val displayName = (mObj["displayName"] as? JsonPrimitive)?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: modelId
                val quotaInfo = mObj["quotaInfo"] as? JsonObject
                val source = quotaInfo ?: mObj
                val isExhausted = (source["isExhausted"] as? JsonPrimitive)?.booleanOrNull == true
                val rawFrac = (source["remainingFraction"] as? JsonPrimitive)?.floatOrNull
                    ?: (source["remainingPercent"] as? JsonPrimitive)?.floatOrNull?.let { if (it > 1f) it / 100f else it }
                    ?: if (isExhausted) 0f else null
                val resetMs = parseEpochMs(
                    source["resetTime"] ?: source["resetAt"] ?: source["resetsAt"]
                )

                val mq = ModelQuota(
                    modelName = displayName,
                    remainingPercent = ((rawFrac ?: 1f) * 100f).coerceIn(0f, 100f),
                    resetAtEpochMs = resetMs
                )
                allEntries.add(mq)
                if (quotaInfo != null || rawFrac != null) {
                    withExplicitQuota.add(mq)
                }
            }
            modelQuotas.addAll(if (withExplicitQuota.isNotEmpty()) withExplicitQuota else allEntries)
        }

        // Also support retrieveUserQuota buckets format if returned by a custom endpoint
        if (modelQuotas.isEmpty()) {
            (root["buckets"] as? JsonArray)?.forEach { elem ->
                val bObj = elem as? JsonObject ?: return@forEach
                val modelName = (bObj["modelId"] as? JsonPrimitive)?.contentOrNull
                    ?: (bObj["label"] as? JsonPrimitive)?.contentOrNull
                    ?: "Quota Bucket"
                val rawFrac = (bObj["remainingFraction"] as? JsonPrimitive)?.floatOrNull ?: 1f
                val resetMs = parseEpochMs(bObj["resetTime"] ?: bObj["resetAt"])
                modelQuotas.add(
                    ModelQuota(
                        modelName = modelName,
                        remainingPercent = (rawFrac * 100f).coerceIn(0f, 100f),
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

        val creditsRemaining = (root["aiCredits"] as? JsonObject)?.get("remaining")?.let { it as? JsonPrimitive }?.doubleOrNull
            ?: (root["creditsRemaining"] as? JsonPrimitive)?.doubleOrNull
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
        val prim = el as? JsonPrimitive ?: return null
        prim.longOrNull?.let { raw ->
            return if (raw < 10_000_000_000L) raw * 1000L else raw
        }
        return runCatching { Instant.parse(prim.content).toEpochMilli() }.getOrNull()
    }

    companion object {
        const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        const val DEFAULT_CLIENT_ID =
            "1071006060591-tmhssin2h21lcre235vtolojh4g403ep.apps.googleusercontent.com"
        const val DEFAULT_CLIENT_SECRET =
            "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"
        const val DEFAULT_USER_AGENT = "antigravity/hub/2.17.0 darwin/arm64"
        const val DEFAULT_API_CLIENT = "google-cloud-sdk vscode_cloudshelleditor/0.1"

        private val DEFAULT_BASE_HOSTS = listOf(
            "https://daily-cloudcode-pa.googleapis.com",
            "https://daily-cloudcode-pa.sandbox.googleapis.com",
            "https://cloudcode-pa.googleapis.com"
        )

        val DEFAULT_QUOTA_ENDPOINTS = DEFAULT_BASE_HOSTS.map {
            "$it/v1internal:fetchAvailableModels"
        }

        const val DEFAULT_QUOTA_ENDPOINT =
            "https://daily-cloudcode-pa.googleapis.com/v1internal:fetchAvailableModels"
    }
}
