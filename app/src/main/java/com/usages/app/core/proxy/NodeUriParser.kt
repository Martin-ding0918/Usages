package com.usages.app.core.proxy

import com.usages.app.core.model.ProxyNode
import kotlinx.serialization.json.*
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID

/**
 * Parses single proxy node URIs (vless, vmess, trojan, ss, hysteria2/hy2, socks5, http)
 * and Base64-encoded subscription payloads into normalized sing-box outbound JSON.
 */
object NodeUriParser {

    private val json = Json { ignoreUnknownKeys = true }

    fun parseBatch(rawText: String, subscriptionUrl: String? = null): List<ProxyNode> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyList()

        val lines = if (looksLikeDirectUriList(trimmed)) {
            trimmed.lines()
        } else {
            val decoded = decodeBase64Flexible(trimmed) ?: trimmed
            decoded.lines()
        }

        return lines.mapNotNull { line ->
            val candidate = line.trim()
            if (candidate.isEmpty() || candidate.startsWith("#")) null
            else parseSingle(candidate, subscriptionUrl)
        }
    }

    fun parseSingle(uriString: String, subscriptionUrl: String? = null): ProxyNode? {
        val cleaned = uriString.trim()
        val scheme = cleaned.substringBefore("://", "").lowercase()
        return runCatching {
            when (scheme) {
                "vless" -> parseVless(cleaned, subscriptionUrl)
                "vmess" -> parseVmess(cleaned, subscriptionUrl)
                "trojan" -> parseTrojan(cleaned, subscriptionUrl)
                "ss" -> parseShadowsocks(cleaned, subscriptionUrl)
                "hysteria2", "hy2" -> parseHysteria2(cleaned, subscriptionUrl)
                "socks", "socks5" -> parseSocksOrHttp(cleaned, "socks", subscriptionUrl)
                "http", "https" -> parseSocksOrHttp(cleaned, "http", subscriptionUrl)
                else -> null
            }
        }.getOrNull()
    }

    private fun parseVless(raw: String, subUrl: String?): ProxyNode {
        val uri = URI(raw)
        val uuid = uri.userInfo ?: error("Missing UUID")
        val host = uri.host ?: error("Missing host")
        val port = if (uri.port > 0) uri.port else 443
        val params = parseQuery(uri.rawQuery)
        val name = decodeFragment(uri.rawFragment).ifBlank { "VLESS $host:$port" }

        val outbound = buildJsonObject {
            put("type", "vless")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            params["flow"]?.takeIf { it.isNotBlank() }?.let { put("flow", it) }

            val security = params["security"].orEmpty().lowercase()
            if (security == "tls" || security == "reality") {
                putJsonObject("tls") {
                    put("enabled", true)
                    put("server_name", params["sni"] ?: host)
                    params["fp"]?.takeIf { it.isNotBlank() }?.let { fp ->
                        putJsonObject("utls") {
                            put("enabled", true)
                            put("fingerprint", fp)
                        }
                    }
                    if (security == "reality") {
                        putJsonObject("reality") {
                            put("enabled", true)
                            put("public_key", params["pbk"].orEmpty())
                            put("short_id", params["sid"].orEmpty())
                        }
                    }
                }
            }

            when (params["type"]?.lowercase()) {
                "ws" -> putJsonObject("transport") {
                    put("type", "ws")
                    put("path", params["path"] ?: "/")
                    params["host"]?.takeIf { it.isNotBlank() }?.let { wsHost ->
                        putJsonObject("headers") { put("Host", wsHost) }
                    }
                }
                "grpc" -> putJsonObject("transport") {
                    put("type", "grpc")
                    put("service_name", params["serviceName"].orEmpty())
                }
            }
        }

        return ProxyNode(
            id = UUID.randomUUID().toString(),
            name = name,
            protocol = "vless",
            host = host,
            port = port,
            rawUri = raw,
            singBoxOutboundJson = outbound.toString(),
            subscriptionUrl = subUrl
        )
    }

    private fun parseVmess(raw: String, subUrl: String?): ProxyNode {
        val payload = raw.removePrefix("vmess://").trim()
        val decoded = decodeBase64Flexible(payload) ?: error("Invalid VMess base64")
        val obj = json.parseToJsonElement(decoded).jsonObject

        val host = obj["add"]?.jsonPrimitive?.content ?: error("Missing add")
        val port = obj["port"]?.jsonPrimitive?.content?.toIntOrNull() ?: 443
        val uuid = obj["id"]?.jsonPrimitive?.content ?: error("Missing id")
        val alterId = obj["aid"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val security = obj["scy"]?.jsonPrimitive?.content ?: "auto"
        val name = obj["ps"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "VMess $host:$port"
        val tls = obj["tls"]?.jsonPrimitive?.content.orEmpty().lowercase()
        val sni = obj["sni"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: host
        val net = obj["net"]?.jsonPrimitive?.content.orEmpty().lowercase()

        val outbound = buildJsonObject {
            put("type", "vmess")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            put("security", security)
            put("alter_id", alterId)
            if (tls == "tls") {
                putJsonObject("tls") {
                    put("enabled", true)
                    put("server_name", sni)
                }
            }
            if (net == "ws") {
                putJsonObject("transport") {
                    put("type", "ws")
                    put("path", obj["path"]?.jsonPrimitive?.content ?: "/")
                    obj["host"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { wsHost ->
                        putJsonObject("headers") { put("Host", wsHost) }
                    }
                }
            }
        }

        return ProxyNode(
            id = UUID.randomUUID().toString(),
            name = name,
            protocol = "vmess",
            host = host,
            port = port,
            rawUri = raw,
            singBoxOutboundJson = outbound.toString(),
            subscriptionUrl = subUrl
        )
    }

    private fun parseTrojan(raw: String, subUrl: String?): ProxyNode {
        val uri = URI(raw)
        val password = uri.userInfo ?: error("Missing password")
        val host = uri.host ?: error("Missing host")
        val port = if (uri.port > 0) uri.port else 443
        val params = parseQuery(uri.rawQuery)
        val name = decodeFragment(uri.rawFragment).ifBlank { "Trojan $host:$port" }

        val outbound = buildJsonObject {
            put("type", "trojan")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("password", password)
            putJsonObject("tls") {
                put("enabled", true)
                put("server_name", params["sni"] ?: host)
                if (params["allowInsecure"] == "1") {
                    put("insecure", true)
                }
            }
        }

        return ProxyNode(
            id = UUID.randomUUID().toString(),
            name = name,
            protocol = "trojan",
            host = host,
            port = port,
            rawUri = raw,
            singBoxOutboundJson = outbound.toString(),
            subscriptionUrl = subUrl
        )
    }

    private fun parseShadowsocks(raw: String, subUrl: String?): ProxyNode {
        val withoutScheme = raw.removePrefix("ss://")
        val fragment = withoutScheme.substringAfter("#", "")
        val body = withoutScheme.substringBefore("#").substringBefore("?")
        val name = decodeFragment(fragment).ifBlank { "SS Node" }

        val (methodAndPass, hostPort) = if (body.contains("@")) {
            val left = body.substringBefore("@")
            val decodedLeft = if (left.contains(":")) left else (decodeBase64Flexible(left) ?: left)
            decodedLeft to body.substringAfter("@")
        } else {
            val decoded = decodeBase64Flexible(body) ?: error("Invalid SS base64")
            decoded.substringBefore("@") to decoded.substringAfter("@")
        }

        val method = methodAndPass.substringBefore(":")
        val password = methodAndPass.substringAfter(":")
        val host = hostPort.substringBeforeLast(":").trim('[', ']')
        val port = hostPort.substringAfterLast(":").toInt()

        val outbound = buildJsonObject {
            put("type", "shadowsocks")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("method", method)
            put("password", password)
        }

        return ProxyNode(
            id = UUID.randomUUID().toString(),
            name = if (name == "SS Node") "SS $host:$port" else name,
            protocol = "ss",
            host = host,
            port = port,
            rawUri = raw,
            singBoxOutboundJson = outbound.toString(),
            subscriptionUrl = subUrl
        )
    }

    private fun parseHysteria2(raw: String, subUrl: String?): ProxyNode {
        val normalized = raw.replaceFirst("hy2://", "hysteria2://", ignoreCase = true)
        val uri = URI(normalized)
        val password = uri.userInfo ?: error("Missing password")
        val host = uri.host ?: error("Missing host")
        val port = if (uri.port > 0) uri.port else 443
        val params = parseQuery(uri.rawQuery)
        val name = decodeFragment(uri.rawFragment).ifBlank { "Hysteria2 $host:$port" }

        val outbound = buildJsonObject {
            put("type", "hysteria2")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("password", password)
            putJsonObject("tls") {
                put("enabled", true)
                put("server_name", params["sni"] ?: host)
                if (params["insecure"] == "1") {
                    put("insecure", true)
                }
            }
        }

        return ProxyNode(
            id = UUID.randomUUID().toString(),
            name = name,
            protocol = "hysteria2",
            host = host,
            port = port,
            rawUri = raw,
            singBoxOutboundJson = outbound.toString(),
            subscriptionUrl = subUrl
        )
    }

    private fun parseSocksOrHttp(raw: String, protocol: String, subUrl: String?): ProxyNode {
        val uri = URI(raw)
        val host = uri.host ?: error("Missing host")
        val port = if (uri.port > 0) uri.port else if (protocol == "socks") 1080 else 8080
        val name = decodeFragment(uri.rawFragment).ifBlank { "${protocol.uppercase()} $host:$port" }
        val userInfo = uri.userInfo

        val outbound = buildJsonObject {
            put("type", protocol)
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            if (!userInfo.isNullOrBlank()) {
                put("username", userInfo.substringBefore(":"))
                if (userInfo.contains(":")) {
                    put("password", userInfo.substringAfter(":"))
                }
            }
        }

        return ProxyNode(
            id = UUID.randomUUID().toString(),
            name = name,
            protocol = protocol,
            host = host,
            port = port,
            rawUri = raw,
            singBoxOutboundJson = outbound.toString(),
            subscriptionUrl = subUrl
        )
    }

    private fun looksLikeDirectUriList(text: String): Boolean {
        val prefixes = listOf("vless://", "vmess://", "trojan://", "ss://", "hysteria2://", "hy2://", "socks5://", "socks://", "http://", "https://")
        return text.lines().any { line ->
            val l = line.trim().lowercase()
            prefixes.any { l.startsWith(it) }
        }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
                val v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                k to v
            }
        }.toMap()
    }

    private fun decodeFragment(rawFragment: String?): String {
        if (rawFragment.isNullOrBlank()) return ""
        return runCatching {
            URLDecoder.decode(rawFragment, StandardCharsets.UTF_8.name())
        }.getOrDefault(rawFragment)
    }

    private fun decodeBase64Flexible(input: String): String? {
        val cleaned = input.replace("\n", "").replace("\r", "").trim()
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            else -> cleaned
        }
        return runCatching {
            val bytes = if (padded.contains('-') || padded.contains('_')) {
                Base64.getUrlDecoder().decode(padded)
            } else {
                Base64.getDecoder().decode(padded)
            }
            String(bytes, StandardCharsets.UTF_8)
        }.getOrNull()
    }
}
