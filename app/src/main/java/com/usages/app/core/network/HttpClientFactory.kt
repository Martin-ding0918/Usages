package com.usages.app.core.network

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.usages.app.core.proxy.LocalProxyEndpoint
import com.usages.app.core.proxy.LocalProxyType
import okhttp3.Credentials
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

class HttpClientFactory(private val baseClient: OkHttpClient = OkHttpClient()) {

    fun create(endpoint: LocalProxyEndpoint?): OkHttpClient {
        val builder = baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)

        if (endpoint != null) {
            val proxyType = when (endpoint.type) {
                LocalProxyType.SOCKS5 -> Proxy.Type.SOCKS
                LocalProxyType.HTTP -> Proxy.Type.HTTP
            }
            builder.proxy(Proxy(proxyType, InetSocketAddress(endpoint.host, endpoint.port)))
            if (endpoint.type == LocalProxyType.HTTP && !endpoint.username.isNullOrBlank()) {
                val credential = Credentials.basic(endpoint.username, endpoint.password.orEmpty())
                builder.proxyAuthenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) {
                        null
                    } else {
                        response.request.newBuilder()
                            .header("Proxy-Authorization", credential)
                            .build()
                    }
                }
            }
        } else {
            builder.proxy(Proxy.NO_PROXY)
        }
        return builder.build()
    }
}

object WebViewProxyHelper {
    fun applyLocalProxy(endpoint: LocalProxyEndpoint, onApplied: () -> Unit = {}) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            onApplied()
            return
        }
        val scheme = if (endpoint.type == LocalProxyType.SOCKS5) "socks5" else "http"
        val config = ProxyConfig.Builder()
            .addProxyRule("$scheme://${endpoint.host}:${endpoint.port}")
            .build()
        ProxyController.getInstance().setProxyOverride(config, { it.run() }, onApplied)
    }

    fun clearProxy(onCleared: () -> Unit = {}) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            onCleared()
            return
        }
        ProxyController.getInstance().clearProxyOverride({ it.run() }, onCleared)
    }
}
