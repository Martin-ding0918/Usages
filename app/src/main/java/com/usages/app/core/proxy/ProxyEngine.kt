package com.usages.app.core.proxy

import com.usages.app.core.model.ProxyNode
import com.usages.app.core.model.QuotaException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.ServerSocket

enum class LocalProxyType {
    SOCKS5,
    HTTP
}

data class LocalProxyEndpoint(
    val host: String = "127.0.0.1",
    val port: Int,
    val type: LocalProxyType = LocalProxyType.SOCKS5
)

interface ProxyEngine {
    suspend fun <T> withProxy(
        node: ProxyNode,
        block: suspend (LocalProxyEndpoint) -> T
    ): T

    suspend fun stopNow()

    fun isLibboxAvailable(): Boolean
}

/**
 * On-demand, reference-counted process-scoped proxy engine.
 * - Never acquires Android VpnService (won't disconnect user's system VPN).
 * - Direct HTTP / SOCKS5 nodes work natively without libbox.aar.
 * - VLESS / VMess / Trojan / SS / Hysteria2 nodes bind dynamically to sing-box libbox.aar when present in app/libs/.
 * - Auto-shuts down after idleTimeoutMs of inactivity; WorkManager calls stopNow() immediately in finally{}.
 */
class SingBoxLocalProxyEngine(
    private val scope: CoroutineScope,
    private val idleTimeoutMs: Long = 15_000L
) : ProxyEngine {

    private val mutex = Mutex()
    private var activeNodeId: String? = null
    private var activePort: Int? = null
    private var activeRefCount = 0
    private var idleShutdownJob: Job? = null
    private var boxServiceHandle: Any? = null

    override fun isLibboxAvailable(): Boolean = runCatching {
        Class.forName("io.nekohasekai.libbox.Libbox")
        true
    }.getOrDefault(false)

    override suspend fun <T> withProxy(
        node: ProxyNode,
        block: suspend (LocalProxyEndpoint) -> T
    ): T {
        // Direct SOCKS5 / HTTP proxy nodes can be routed directly by OkHttp without launching sing-box
        if (node.protocol == "socks" || node.protocol == "http") {
            val endpoint = LocalProxyEndpoint(
                host = node.host,
                port = node.port,
                type = if (node.protocol == "socks") LocalProxyType.SOCKS5 else LocalProxyType.HTTP
            )
            return block(endpoint)
        }

        val endpoint = acquireSingBox(node)
        return try {
            block(endpoint)
        } finally {
            releaseSingBox()
        }
    }

    private suspend fun acquireSingBox(node: ProxyNode): LocalProxyEndpoint = mutex.withLock {
        idleShutdownJob?.cancel()
        idleShutdownJob = null

        if (boxServiceHandle != null && activeNodeId != node.id) {
            stopInternal()
        }

        if (boxServiceHandle == null) {
            val port = findFreePort()
            val configJson = buildSingBoxMixedConfig(port = port, outboundJson = node.singBoxOutboundJson)
            boxServiceHandle = startLibboxService(configJson)
            activeNodeId = node.id
            activePort = port
        }

        activeRefCount++
        LocalProxyEndpoint(
            host = "127.0.0.1",
            port = requireNotNull(activePort),
            type = LocalProxyType.SOCKS5
        )
    }

    private suspend fun releaseSingBox() = mutex.withLock {
        activeRefCount = (activeRefCount - 1).coerceAtLeast(0)
        if (activeRefCount == 0) {
            idleShutdownJob = scope.launch {
                delay(idleTimeoutMs)
                mutex.withLock {
                    if (activeRefCount == 0) {
                        stopInternal()
                    }
                }
            }
        }
    }

    override suspend fun stopNow() = mutex.withLock {
        idleShutdownJob?.cancel()
        idleShutdownJob = null
        activeRefCount = 0
        stopInternal()
    }

    private fun startLibboxService(configJson: String): Any {
        return try {
            val libboxClass = Class.forName("io.nekohasekai.libbox.Libbox")
            val platformInterfaceClass = Class.forName("io.nekohasekai.libbox.PlatformInterface")
            val newServiceMethod = libboxClass.getMethod(
                "newService",
                String::class.java,
                platformInterfaceClass
            )
            val service = newServiceMethod.invoke(null, configJson, null)
                ?: throw QuotaException.ProxyUnavailable("libbox 初始化失败")
            service.javaClass.getMethod("start").invoke(service)
            service
        } catch (e: ClassNotFoundException) {
            throw QuotaException.ProxyUnavailable(
                "当前安装包未内置 sing-box 内核 (libbox.aar)，请放入 app/libs/libbox.aar 重新编译，或使用 SOCKS5/HTTP 节点"
            )
        } catch (e: Exception) {
            throw QuotaException.ProxyUnavailable("启动本地代理失败: ${e.cause?.message ?: e.message}")
        }
    }

    private fun stopInternal() {
        val handle = boxServiceHandle
        if (handle != null) {
            runCatching { handle.javaClass.getMethod("close").invoke(handle) }
        }
        boxServiceHandle = null
        activeNodeId = null
        activePort = null
    }

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    internal fun buildSingBoxMixedConfig(port: Int, outboundJson: String): String = """
        {
          "log": { "level": "warn" },
          "dns": {
            "servers": [
              {
                "tag": "remote-dns",
                "address": "https://1.1.1.1/dns-query",
                "detour": "proxy"
              }
            ],
            "final": "remote-dns"
          },
          "inbounds": [
            {
              "type": "mixed",
              "tag": "mixed-in",
              "listen": "127.0.0.1",
              "listen_port": $port
            }
          ],
          "outbounds": [
            $outboundJson,
            { "type": "direct", "tag": "direct" }
          ],
          "route": {
            "final": "proxy"
          }
        }
    """.trimIndent()
}
