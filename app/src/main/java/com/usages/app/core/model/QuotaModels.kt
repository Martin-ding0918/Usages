package com.usages.app.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ProviderType(val displayName: String, val defaultDirect: Boolean) {
    KIMI_CODE("Kimi Code", defaultDirect = true),
    OPENCODE_GO("OpenCode Go", defaultDirect = false),
    OPENCODE_ZEN("OpenCode Zen", defaultDirect = false),
    ANTIGRAVITY("Antigravity 反重力", defaultDirect = false),
    DEEPSEEK("DeepSeek", defaultDirect = true)
}

@Serializable
enum class ThemeMode(val displayName: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色")
}

@Serializable
sealed interface RoutePolicy {
    @Serializable
    data object Direct : RoutePolicy

    @Serializable
    data object DefaultNode : RoutePolicy

    @Serializable
    data class SpecificNode(val nodeId: String) : RoutePolicy
}

@Serializable
data class ProxyNode(
    val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val rawUri: String,
    val singBoxOutboundJson: String,
    val subscriptionUrl: String? = null,
    val isDefault: Boolean = false,
    val lastLatencyMs: Int? = null
)

@Serializable
data class AccountConfig(
    val accountId: String,
    val providerType: ProviderType,
    val label: String,
    val routePolicy: RoutePolicy,
    val credentialKey: String,
    val customEndpoint: String? = null,
    val isEnabled: Boolean = true,
    val sortOrder: Int = 0
)

@Serializable
data class QuotaWindow(
    val label: String,
    val usedPercent: Float,
    val usedText: String? = null,
    val resetAtEpochMs: Long? = null
)

@Serializable
data class QuotaHistoryPoint(
    val accountId: String,
    val windowLabel: String,
    val usedPercent: Float,
    val resetAtEpochMs: Long? = null,
    val recordedAtEpochMs: Long
) {
    val remainingPercent: Float
        get() = (100f - usedPercent).coerceIn(0f, 100f)
}

data class WindowTrendMetrics(
    val windowLabel: String,
    val burnRatePercentPerHour: Float?,
    val estimatedDepletionEpochMs: Long?,
    val willDepleteBeforeReset: Boolean,
    val sampleCount: Int
)

@Serializable
data class ModelQuota(
    val modelName: String,
    val remainingPercent: Float,
    val resetAtEpochMs: Long? = null
)

@Serializable
data class CreditBalance(
    val remainingAmount: Double,
    val currency: String = "USD",
    val grantedAmount: Double? = null,
    val toppedUpAmount: Double? = null,
    val isAvailable: Boolean = true,
    val extraCurrencies: List<String> = emptyList()
)

@Serializable
data class ProviderQuotaSnapshot(
    val accountId: String,
    val providerType: ProviderType,
    val accountLabel: String,
    val planName: String,
    val windows: List<QuotaWindow> = emptyList(),
    val modelQuotas: List<ModelQuota> = emptyList(),
    val credits: CreditBalance? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

sealed class QuotaException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class AuthExpired(message: String = "凭证无效或已过期，请重新导入") : QuotaException(message)
    class NetworkError(message: String, cause: Throwable? = null) : QuotaException(message, cause)
    class ProxyUnavailable(message: String = "请先在节点页导入并选择可用节点") : QuotaException(message)
    class ParseError(message: String, cause: Throwable? = null) : QuotaException(message)
}

@Serializable
data class SubscriptionSource(
    val url: String,
    val name: String,
    val viaDefaultNode: Boolean = false,
    val lastUpdatedEpochMs: Long? = null,
    val nodeCount: Int = 0,
    val lastError: String? = null
)

@Serializable
data class AppSettings(
    val refreshIntervalMinutes: Long = 30L,
    val lowQuotaAlertThresholdPercent: Int = 85,
    val enableLowQuotaAlert: Boolean = true,
    val enableResetReminder: Boolean = true,
    val enableProxyAutoFailover: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val widgetBackgroundOpacity: Int = 92,
    val autoRefreshOnResumeMinutes: Int = 5,
    val enablePersistentStatusNotification: Boolean = false
)
