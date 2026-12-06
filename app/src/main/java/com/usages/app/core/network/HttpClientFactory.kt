package com.usages.app.core.network

import okhttp3.OkHttpClient
import java.net.Proxy
import java.util.concurrent.TimeUnit

class HttpClientFactory(private val baseClient: OkHttpClient = OkHttpClient()) {

    fun create(): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .proxy(Proxy.NO_PROXY)
        .build()
}
