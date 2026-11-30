package com.usages.app.core.proxy

import android.content.Context
import com.usages.app.core.model.ProxyNode
import com.usages.app.core.model.QuotaException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

enum class LocalProxyType {
    SOCKS5,
    HTTP
}

data class LocalProxyEndpoint(
    val host: String = "127.0.0.1",
    val port: Int,
    val type: LocalProxyType = LocalProxyType.HTTP,
    val username: String? = null,
    val password: String? = null
)

interface ProxyEngine {
    suspend fun <T> withProxy(
        node: ProxyNode,
        block: suspend (LocalProxyEndpoint) -> T
    ): T

    suspend fun stopIfIdle()

    suspend fun stopNow()

    fun isLibboxAvailable(): Boolean
}

internal interface ProxyInstanceHandle {
    val port: Int
    fun isAlive(): Boolean
    fun stop()
}

/**
 * On-demand, reference-counted, multi-instance process-scoped proxy engine.
 * - Never acquires Android VpnService (won't disconnect user's system VPN).
 * - Maintains independent per-node instances so concurrent requests / batch latency tests
 *   across different nodes never kill each other.
 * - Direct HTTP (with optional Basic auth) and unauthenticated SOCKS5 nodes work natively
 *   without sing-box; authenticated SOCKS5 nodes automatically route through sing-box when available.
 * - VLESS / VMess / Trojan / SS / Hysteria2 nodes launch bundled `libsingbox.so`
 *   from nativeLibraryDir (or fall back to `libbox.aar` when present in app/libs/).
 * - Auto-shuts down idle instances after idleTimeoutMs; WorkManager calls stopIfIdle() in finally{}.
 */
class SingBoxLocalProxyEngine internal constructor(
    private val scope: CoroutineScope,
    private val context: Context? = null,
    private val idleTimeoutMs: Long = 15_000L,
    private val instanceStarterOverride: (suspend (ProxyNode) -> ProxyInstanceHandle)? = null
) : ProxyEngine {

    constructor(
        scope: CoroutineScope,
        context: Context? = null,
        idleTimeoutMs: Long = 15_000L
    ) : this(scope, context, idleTimeoutMs, null)

    private class ManagedInstance(
        val handle: ProxyInstanceHandle,
        var refCount: Int = 0,
        var idleShutdownJob: Job? = null
    )

    private val mapMutex = Mutex()
    private val nodeMutexes = mutableMapOf<String, Mutex>()
    private val instances = mutableMapOf<String, ManagedInstance>()

    init {
        cleanupOrphanedConfigs()
    }

    private fun cleanupOrphanedConfigs() {
        val cacheDir = context?.cacheDir ?: return
        runCatching {
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("singbox-") && file.name.endsWith(".json")) {
                    file.delete()
                }
            }
        }
    }

    override fun isLibboxAvailable(): Boolean {
        if (instanceStarterOverride != null) return true
        if (findSingBoxBinary() != null) return true
        return runCatching {
            Class.forName("io.nekohasekai.libbox.Libbox")
            true
        }.getOrDefault(false)
    }

    private fun findSingBoxBinary(): File? {
        val nativeDir = context?.applicationInfo?.nativeLibraryDir ?: return null
        val candidate = File(nativeDir, "libsingbox.so")
        return candidate.takeIf { it.exists() }
    }

    private suspend fun mutexForNode(nodeId: String): Mutex = mapMutex.withLock {
        nodeMutexes.getOrPut(nodeId) { Mutex() }
    }

    override suspend fun <T> withProxy(
        node: ProxyNode,
        block: suspend (LocalProxyEndpoint) -> T
    ): T {
        if (node.protocol == "http") {
            val (user, pass) = extractOutboundAuth(node.singBoxOutboundJson)
            val endpoint = LocalProxyEndpoint(
                host = node.host,
                port = node.port,
                type = LocalProxyType.HTTP,
                username = user,
                password = pass
            )
            return block(endpoint)
        }

        if (node.protocol == "socks") {
            val (user, pass) = extractOutboundAuth(node.singBoxOutboundJson)
            val hasAuth = !user.isNullOrBlank() || !pass.isNullOrBlank()
            if (!hasAuth || !isLibboxAvailable()) {
                val endpoint = LocalProxyEndpoint(
                    host = node.host,
                    port = node.port,
                    type = LocalProxyType.SOCKS5,
                    username = user,
                    password = pass
                )
                return block(endpoint)
            }
            // Authenticated SOCKS5 routes through sing-box so credentials stay isolated per node
        }

        val endpoint = acquireSingBox(node)
        return try {
            block(endpoint)
        } finally {
            withContext(NonCancellable) {
                releaseSingBox(node.id)
            }
        }
    }

    private suspend fun acquireSingBox(node: ProxyNode): LocalProxyEndpoint {
        val nodeLock = mutexForNode(node.id)
        return nodeLock.withLock {
            var managed = mapMutex.withLock { instances[node.id] }
            if (managed != null && !managed.handle.isAlive()) {
                managed.idleShutdownJob?.cancel()
                runCatching { managed.handle.stop() }
                mapMutex.withLock { instances.remove(node.id) }
                managed = null
            }

            if (managed == null) {
                val handle = startInstance(node)
                managed = ManagedInstance(handle = handle, refCount = 0)
                mapMutex.withLock { instances[node.id] = managed }
            }

            managed.idleShutdownJob?.cancel()
            managed.idleShutdownJob = null
            managed.refCount++

            LocalProxyEndpoint(
                host = "127.0.0.1",
                port = managed.handle.port,
                type = LocalProxyType.HTTP
            )
        }
    }

    private suspend fun releaseSingBox(nodeId: String) {
        val nodeLock = mutexForNode(nodeId)
        nodeLock.withLock {
            val managed = mapMutex.withLock { instances[nodeId] } ?: return
            managed.refCount = (managed.refCount - 1).coerceAtLeast(0)
            if (managed.refCount == 0) {
                managed.idleShutdownJob?.cancel()
                managed.idleShutdownJob = scope.launch {
                    delay(idleTimeoutMs)
                    stopNodeIfIdle(nodeId)
                }
            }
        }
    }

    private suspend fun stopNodeIfIdle(nodeId: String) {
        val nodeLock = mutexForNode(nodeId)
        nodeLock.withLock {
            val managed = mapMutex.withLock { instances[nodeId] } ?: return
            if (managed.refCount == 0) {
                managed.idleShutdownJob?.cancel()
                managed.idleShutdownJob = null
                runCatching { managed.handle.stop() }
                mapMutex.withLock { instances.remove(nodeId) }
            }
        }
    }

    override suspend fun stopIfIdle() {
        val nodeIds = mapMutex.withLock { instances.keys.toList() }
        for (nodeId in nodeIds) {
            stopNodeIfIdle(nodeId)
        }
    }

    override suspend fun stopNow() {
        val nodeIds = mapMutex.withLock { instances.keys.toList() }
        for (nodeId in nodeIds) {
            val nodeLock = mutexForNode(nodeId)
            nodeLock.withLock {
                val managed = mapMutex.withLock { instances.remove(nodeId) } ?: return@withLock
                managed.idleShutdownJob?.cancel()
                managed.idleShutdownJob = null
                managed.refCount = 0
                runCatching { managed.handle.stop() }
            }
        }
    }

    private suspend fun startInstance(node: ProxyNode): ProxyInstanceHandle {
        instanceStarterOverride?.let { return it(node) }
        val port = findFreePort()
        val configJson = buildSingBoxMixedConfig(port = port, outboundJson = node.singBoxOutboundJson)
        val binary = findSingBoxBinary()
        return if (binary != null) {
            startSingBoxProcess(binary, port, configJson)
        } else {
            startLibboxService(port, configJson)
        }
    }

    private suspend fun startSingBoxProcess(
        binary: File,
        port: Int,
        configJson: String
    ): ProxyInstanceHandle = withContext(Dispatchers.IO) {
        val cacheDir = context?.cacheDir ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        val cfgFile = File(cacheDir, "singbox-$port.json")
        cfgFile.writeText(configJson)

        val outputBuffer = StringBuilder()
        val process = try {
            ProcessBuilder(binary.absolutePath, "run", "-c", cfgFile.absolutePath)
                .directory(cacheDir)
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            cfgFile.delete()
            throw QuotaException.ProxyUnavailable("无法启动 sing-box 内核: ${e.message}")
        }

        // Drain process stdout/stderr on a daemon thread so the pipe never blocks
        Thread({
            runCatching {
                process.inputStream.bufferedReader().use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        synchronized(outputBuffer) {
                            if (outputBuffer.length < 4096) {
                                if (outputBuffer.isNotEmpty()) outputBuffer.append('\n')
                                outputBuffer.append(line)
                            }
                        }
                        line = reader.readLine()
                    }
                }
            }
        }, "singbox-log-$port").apply { isDaemon = true }.start()

        // Wait up to 5 seconds for 127.0.0.1:<port> to accept TCP connections
        val deadline = System.currentTimeMillis() + 5_000L
        var ready = false
        try {
            while (System.currentTimeMillis() < deadline) {
                currentCoroutineContext().ensureActive()
                if (!process.isAlive) {
                    break
                }
                val connected = runCatching {
                    Socket().use { s ->
                        s.connect(InetSocketAddress("127.0.0.1", port), 150)
                        true
                    }
                }.getOrDefault(false)
                if (connected) {
                    ready = true
                    break
                }
                delay(50)
            }
        } catch (ce: CancellationException) {
            runCatching { process.destroyForcibly() }
            runCatching { cfgFile.delete() }
            throw ce
        }

        if (!ready) {
            runCatching { process.destroyForcibly() }
            runCatching { cfgFile.delete() }
            val errLog = synchronized(outputBuffer) { outputBuffer.toString().trim() }
            val detail = errLog.lineSequence().lastOrNull { it.isNotBlank() }
                ?: if (!process.isAlive) "进程异常退出 (exit=${runCatching { process.exitValue() }.getOrNull()})" else "监听端口超时"
            throw QuotaException.ProxyUnavailable("启动 sing-box 失败: $detail")
        }

        object : ProxyInstanceHandle {
            override val port: Int = port
            override fun isAlive(): Boolean = process.isAlive
            override fun stop() {
                runCatching { process.destroy() }
                runCatching {
                    if (process.isAlive) process.destroyForcibly()
                }
                runCatching { cfgFile.delete() }
            }
        }
    }

    private fun startLibboxService(port: Int, configJson: String): ProxyInstanceHandle {
        val service = try {
            val libboxClass = Class.forName("io.nekohasekai.libbox.Libbox")
            val platformInterfaceClass = Class.forName("io.nekohasekai.libbox.PlatformInterface")
            val newServiceMethod = libboxClass.getMethod(
                "newService",
                String::class.java,
                platformInterfaceClass
            )
            val svc = newServiceMethod.invoke(null, configJson, null)
                ?: throw QuotaException.ProxyUnavailable("libbox 初始化失败")
            svc.javaClass.getMethod("start").invoke(svc)
            svc
        } catch (e: ClassNotFoundException) {
            throw QuotaException.ProxyUnavailable(
                "当前安装包未内置 sing-box 内核，请使用 GitHub Actions 重新编译安装包，或使用 SOCKS5/HTTP 节点"
            )
        } catch (e: Exception) {
            throw QuotaException.ProxyUnavailable("启动本地代理失败: ${e.cause?.message ?: e.message}")
        }

        return object : ProxyInstanceHandle {
            private var closed = false
            override val port: Int = port
            override fun isAlive(): Boolean = !closed
            override fun stop() {
                if (!closed) {
                    closed = true
                    runCatching { service.javaClass.getMethod("close").invoke(service) }
                }
            }
        }
    }

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    internal fun extractOutboundAuth(outboundJson: String): Pair<String?, String?> = runCatching {
        val obj = json.parseToJsonElement(outboundJson) as? JsonObject ?: return null to null
        val user = (obj["username"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val pass = (obj["password"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        user to pass
    }.getOrDefault(null to null)

    internal fun buildSingBoxMixedConfig(port: Int, outboundJson: String): String = """
        {
          "log": { "level": "warn" },
          "dns": {
            "servers": [
              {
                "tag": "direct-dns",
                "type": "udp",
                "server": "223.5.5.5"
              },
              {
                "tag": "remote-dns",
                "type": "https",
                "server": "1.1.1.1",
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
            "default_domain_resolver": "direct-dns",
            "final": "proxy"
          }
        }
    """.trimIndent()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
    }
}
