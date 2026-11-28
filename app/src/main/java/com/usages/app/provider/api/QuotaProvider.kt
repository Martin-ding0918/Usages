package com.usages.app.provider.api

import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.ProviderQuotaSnapshot
import com.usages.app.core.model.ProviderType
import com.usages.app.core.model.RoutePolicy
import okhttp3.OkHttpClient

interface QuotaProvider {
    val providerType: ProviderType
    val defaultRoutePolicy: RoutePolicy

    suspend fun fetchQuota(
        account: AccountConfig,
        credential: String,
        client: OkHttpClient
    ): Result<ProviderQuotaSnapshot>
}
