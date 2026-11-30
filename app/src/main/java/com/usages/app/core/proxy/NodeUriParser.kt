package com.usages.app.core.proxy

import com.usages.app.core.model.ProxyNode
import kotlinx.serialization.json.*
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID

/**
 * Parses single proxy node URIs (vless, vmess, trojan, ss, hysteria2/hy2, socks5, http),
 * Base64-encoded subscription payloads, Clash/Mihomo YAML subscriptions, and sing-box JSON
 * subscriptions into normalized sing-box outbound JSON.
 */
object NodeUriParser {

    private val json = Json { ignoreUnknownKeys = true }

    private data class UriParts(
        val scheme: String,
        val userInfo: String?,
        val host: String,
        val port: Int?,
        val path: String,
        val rawQuery: String?,
        val rawFragment: String?
    )

    fun parseBatch(rawText: String, subscriptionUrl: String? = null): List<ProxyNode> {
        val trimmed = rawText.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return emptyList()

        val parsed = parseBatchInternal(trimmed, subscriptionUrl)
        return if (subscriptionUrl.isNullOrBlank()) {
            parsed
        } else {
            assignDeterministicSubscriptionIds(parsed, subscriptionUrl)
        }
    }

    private fun parseBatchInternal(trimmed: String, subscriptionUrl: String?): List<ProxyNode> {
        // 1. Sing-box JSON subscription
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val fromJson = parseSingBoxJson(trimmed, subscriptionUrl)
            if (fromJson.isNotEmpty()) return fromJson
        }

        // 2. Clash / Mihomo YAML subscription
        if (looksLikeClashYaml(trimmed)) {
            val fromYaml = parseClashYaml(trimmed, subscriptionUrl)
            if (fromYaml.isNotEmpty()) return fromYaml
        }

        // 3. Plain URI list
        if (looksLikeDirectUriList(trimmed)) {
            return parseUriLines(trimmed, subscriptionUrl)
        }

        // 4. Base64-encoded payload (which itself may be URI list, Clash YAML, or sing-box JSON)
        val decoded = decodeBase64Flexible(trimmed)?.removePrefix("\uFEFF")?.trim()
        if (!decoded.isNullOrEmpty() && decoded != trimmed) {
            if (decoded.startsWith("{") || decoded.startsWith("[")) {
                val fromJson = parseSingBoxJson(decoded, subscriptionUrl)
                if (fromJson.isNotEmpty()) return fromJson
            }
            if (looksLikeClashYaml(decoded)) {
                val fromYaml = parseClashYaml(decoded, subscriptionUrl)
                if (fromYaml.isNotEmpty()) return fromYaml
            }
            val fromLines = parseUriLines(decoded, subscriptionUrl)
            if (fromLines.isNotEmpty()) return fromLines
        }

        // 5. Fallback: try line-by-line URI parsing anyway
        return parseUriLines(trimmed, subscriptionUrl)
    }

    private fun assignDeterministicSubscriptionIds(
        nodes: List<ProxyNode>,
        subscriptionUrl: String
    ): List<ProxyNode> {
        val seenCounts = mutableMapOf<String, Int>()
        return nodes.map { node ->
            val fingerprint = "$subscriptionUrl|${node.protocol}|${node.host}|${node.port}|${node.name}"
            val occurrence = seenCounts[fingerprint] ?: 0
            seenCounts[fingerprint] = occurrence + 1
            val seed = if (occurrence == 0) fingerprint else "$fingerprint#$occurrence"
            val stableId = UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8)).toString()
            node.copy(id = stableId)
        }
    }

    private fun parseUriLines(text: String, subscriptionUrl: String?): List<ProxyNode> {
        return text.lines().mapNotNull { line ->
            val candidate = line.trim()
            if (candidate.isEmpty() || candidate.startsWith("#")) null
            else parseSingle(candidate, subscriptionUrl)
        }
    }

    fun parseSingle(uriString: String, subscriptionUrl: String? = null): ProxyNode? {
        val cleaned = uriString.removePrefix("\uFEFF").trim()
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

    /**
     * Tolerant URI splitter that does not fail on unencoded spaces, CJK characters,
     * emojis, brackets, or pipes in fragments/queries (unlike java.net.URI).
     */
    private fun splitUriParts(raw: String): UriParts {
        val schemeIdx = raw.indexOf("://")
        if (schemeIdx <= 0) error("Missing scheme")
        val scheme = raw.substring(0, schemeIdx).lowercase()
        var rest = raw.substring(schemeIdx + 3)

        val fragmentIdx = rest.indexOf('#')
        val rawFragment = if (fragmentIdx >= 0) {
            val f = rest.substring(fragmentIdx + 1)
            rest = rest.substring(0, fragmentIdx)
            f
        } else null

        val queryIdx = rest.indexOf('?')
        val rawQuery = if (queryIdx >= 0) {
            val q = rest.substring(queryIdx + 1)
            rest = rest.substring(0, queryIdx)
            q
        } else null

        val pathIdx = rest.indexOf('/')
        val authority: String
        val path: String
        if (pathIdx >= 0) {
            authority = rest.substring(0, pathIdx)
            path = rest.substring(pathIdx)
        } else {
            authority = rest
            path = ""
        }

        val atIdx = authority.lastIndexOf('@')
        val userInfo = if (atIdx >= 0) decodeUrlSafe(authority.substring(0, atIdx)) else null
        val hostPort = if (atIdx >= 0) authority.substring(atIdx + 1) else authority

        val (host, port) = parseHostPort(hostPort)
        if (host.isBlank()) error("Missing host")
        return UriParts(scheme, userInfo, host, port, path, rawQuery, rawFragment)
    }

    private fun parseHostPort(hostPort: String): Pair<String, Int?> {
        val trimmed = hostPort.trim()
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx <= 1) error("Invalid IPv6 host")
            val host = trimmed.substring(1, closeIdx)
            val after = trimmed.substring(closeIdx + 1)
            val port = if (after.startsWith(":")) after.substring(1).toIntOrNull() else null
            return host to port
        }
        val colonIdx = trimmed.lastIndexOf(':')
        return if (colonIdx > 0) {
            val maybePort = trimmed.substring(colonIdx + 1).toIntOrNull()
            if (maybePort != null) trimmed.substring(0, colonIdx) to maybePort
            else trimmed to null
        } else {
            trimmed to null
        }
    }

    private fun parseVless(raw: String, subUrl: String?): ProxyNode {
        val parts = splitUriParts(raw)
        val uuid = parts.userInfo?.takeIf { it.isNotBlank() } ?: error("Missing UUID")
        val host = parts.host
        val port = parts.port ?: 443
        val params = parseQuery(parts.rawQuery)
        val name = decodeFragment(parts.rawFragment).ifBlank { "VLESS $host:$port" }

        val security = params["security"].orEmpty().lowercase().ifBlank {
            if (!params["pbk"].isNullOrBlank()) "reality" else ""
        }

        val outbound = buildJsonObject {
            put("type", "vless")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            params["flow"]?.takeIf { it.isNotBlank() }?.let { put("flow", it) }

            if (security == "tls" || security == "reality") {
                putJsonObject("tls") {
                    put("enabled", true)
                    put("server_name", params["sni"]?.takeIf { it.isNotBlank() } ?: host)
                    if (params["allowInsecure"] == "1" || params["insecure"] == "1" || params["insecure"] == "true") {
                        put("insecure", true)
                    }
                    params["alpn"]?.takeIf { it.isNotBlank() }?.let { alpnRaw ->
                        val alpns = alpnRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        if (alpns.isNotEmpty()) {
                            putJsonArray("alpn") { alpns.forEach { add(it) } }
                        }
                    }
                    val fp = params["fp"]?.takeIf { it.isNotBlank() }
                        ?: if (security == "reality") "chrome" else null
                    if (fp != null) {
                        putJsonObject("utls") {
                            put("enabled", true)
                            put("fingerprint", fp)
                        }
                    }
                    if (security == "reality") {
                        putJsonObject("reality") {
                            put("enabled", true)
                            put("public_key", params["pbk"].orEmpty())
                            params["sid"]?.takeIf { it.isNotBlank() }?.let { put("short_id", it) }
                        }
                    }
                }
            }

            when (params["type"]?.lowercase()) {
                "ws" -> putJsonObject("transport") {
                    put("type", "ws")
                    put("path", params["path"]?.takeIf { it.isNotBlank() } ?: "/")
                    params["host"]?.takeIf { it.isNotBlank() }?.let { wsHost ->
                        putJsonObject("headers") { put("Host", wsHost) }
                    }
                }
                "httpupgrade" -> putJsonObject("transport") {
                    put("type", "httpupgrade")
                    put("path", params["path"]?.takeIf { it.isNotBlank() } ?: "/")
                    params["host"]?.takeIf { it.isNotBlank() }?.let { put("host", it) }
                }
                "grpc" -> putJsonObject("transport") {
                    put("type", "grpc")
                    put("service_name", params["serviceName"] ?: params["sn"] ?: "")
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
        val security = obj["scy"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "auto"
        val name = obj["ps"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "VMess $host:$port"
        val tls = obj["tls"]?.jsonPrimitive?.content.orEmpty().lowercase()
        val sni = obj["sni"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: obj["host"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: host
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
                    obj["fp"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { fp ->
                        putJsonObject("utls") {
                            put("enabled", true)
                            put("fingerprint", fp)
                        }
                    }
                }
            }
            when (net) {
                "ws" -> putJsonObject("transport") {
                    put("type", "ws")
                    put("path", obj["path"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "/")
                    obj["host"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { wsHost ->
                        putJsonObject("headers") { put("Host", wsHost) }
                    }
                }
                "grpc" -> putJsonObject("transport") {
                    put("type", "grpc")
                    put("service_name", obj["path"]?.jsonPrimitive?.content.orEmpty())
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
        val parts = splitUriParts(raw)
        val password = parts.userInfo?.takeIf { it.isNotBlank() } ?: error("Missing password")
        val host = parts.host
        val port = parts.port ?: 443
        val params = parseQuery(parts.rawQuery)
        val name = decodeFragment(parts.rawFragment).ifBlank { "Trojan $host:$port" }

        val outbound = buildJsonObject {
            put("type", "trojan")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("password", password)
            putJsonObject("tls") {
                put("enabled", true)
                put("server_name", params["sni"]?.takeIf { it.isNotBlank() } ?: params["peer"]?.takeIf { it.isNotBlank() } ?: host)
                if (params["allowInsecure"] == "1" || params["insecure"] == "1" || params["insecure"] == "true") {
                    put("insecure", true)
                }
                params["fp"]?.takeIf { it.isNotBlank() }?.let { fp ->
                    putJsonObject("utls") {
                        put("enabled", true)
                        put("fingerprint", fp)
                    }
                }
            }
            when (params["type"]?.lowercase()) {
                "ws" -> putJsonObject("transport") {
                    put("type", "ws")
                    put("path", params["path"]?.takeIf { it.isNotBlank() } ?: "/")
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
        val body = withoutScheme.substringBefore("#").substringBefore("?").trimEnd('/')
        val name = decodeFragment(fragment).ifBlank { "SS Node" }

        val (methodAndPass, hostPort) = if (body.contains("@")) {
            val left = body.substringBeforeLast("@")
            val decodedLeft = if (left.contains(":")) decodeUrlSafe(left) else (decodeBase64Flexible(left) ?: left)
            decodedLeft to body.substringAfterLast("@")
        } else {
            val decoded = decodeBase64Flexible(body) ?: error("Invalid SS base64")
            decoded.substringBeforeLast("@") to decoded.substringAfterLast("@")
        }

        val method = methodAndPass.substringBefore(":")
        val password = methodAndPass.substringAfter(":")
        val (host, parsedPort) = parseHostPort(hostPort)
        val port = parsedPort ?: error("Missing SS port")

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
        val parts = splitUriParts(normalized)
        val password = parts.userInfo?.takeIf { it.isNotBlank() } ?: error("Missing password")
        val host = parts.host
        val port = parts.port ?: 443
        val params = parseQuery(parts.rawQuery)
        val name = decodeFragment(parts.rawFragment).ifBlank { "Hysteria2 $host:$port" }

        val outbound = buildJsonObject {
            put("type", "hysteria2")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("password", password)
            params["obfs"]?.takeIf { it.isNotBlank() && it != "none" }?.let { obfsType ->
                putJsonObject("obfs") {
                    put("type", obfsType)
                    params["obfs-password"]?.takeIf { it.isNotBlank() }?.let { put("password", it) }
                }
            }
            putJsonObject("tls") {
                put("enabled", true)
                put("server_name", params["sni"]?.takeIf { it.isNotBlank() } ?: host)
                if (params["insecure"] == "1" || params["allowInsecure"] == "1" || params["insecure"] == "true") {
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
        val parts = splitUriParts(raw)
        val host = parts.host
        val port = parts.port ?: if (protocol == "socks") 1080 else 8080
        val name = decodeFragment(parts.rawFragment).ifBlank { "${protocol.uppercase()} $host:$port" }
        val userInfo = parts.userInfo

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

    // region Sing-box JSON Subscription Parser

    private fun parseSingBoxJson(raw: String, subUrl: String?): List<ProxyNode> = runCatching {
        val root = json.parseToJsonElement(raw)
        val outbounds = when (root) {
            is JsonObject -> root["outbounds"] as? JsonArray
            is JsonArray -> root
            else -> null
        } ?: return emptyList()

        val supportedTypes = setOf("vless", "vmess", "trojan", "shadowsocks", "hysteria2", "socks", "http")
        outbounds.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull?.lowercase() ?: return@mapNotNull null
            if (type !in supportedTypes) return@mapNotNull null
            val server = (obj["server"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val port = (obj["server_port"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val tag = (obj["tag"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: "${type.uppercase()} $server:$port"
            val normalizedOutbound = buildJsonObject {
                obj.forEach { (k, v) ->
                    if (k == "tag") put("tag", "proxy") else put(k, v)
                }
                if (!obj.containsKey("tag")) put("tag", "proxy")
            }
            val protocol = if (type == "shadowsocks") "ss" else type
            ProxyNode(
                id = UUID.randomUUID().toString(),
                name = tag,
                protocol = protocol,
                host = server,
                port = port,
                rawUri = "$protocol://$server:$port#$tag",
                singBoxOutboundJson = normalizedOutbound.toString(),
                subscriptionUrl = subUrl
            )
        }
    }.getOrDefault(emptyList())

    // endregion

    // region Clash / Mihomo YAML Subscription Parser

    private fun looksLikeClashYaml(text: String): Boolean {
        return text.lineSequence().any { line ->
            val trimmed = line.trim()
            trimmed == "proxies:" || trimmed.startsWith("proxies:")
        }
    }

    private fun parseClashYaml(yamlText: String, subUrl: String?): List<ProxyNode> {
        val lines = yamlText.lines()
        val proxiesStart = lines.indexOfFirst { line ->
            val t = line.trim()
            t == "proxies:" || t.startsWith("proxies:")
        }
        if (proxiesStart < 0) return emptyList()

        val result = mutableListOf<ProxyNode>()
        val items = mutableListOf<Map<String, Any>>()
        var current: MutableMap<String, Any>? = null
        var currentSection: String? = null
        var sectionIndent = -1
        var currentSubSection: String? = null
        var subSectionIndent = -1

        for (i in (proxiesStart + 1) until lines.size) {
            val rawLine = lines[i]
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            val indent = rawLine.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            // Reached next top-level YAML key (e.g. proxy-groups:, rules:)
            if (indent == 0 && !trimmed.startsWith("-")) break

            if (trimmed.startsWith("- ")) {
                val afterDash = trimmed.removePrefix("- ").trim()
                if (afterDash.startsWith("{") && afterDash.endsWith("}")) {
                    // Inline flow map: - {name: ..., type: ..., ...}
                    parseClashFlowMap(afterDash)?.let { items.add(it) }
                    current = null
                    currentSection = null
                    currentSubSection = null
                    continue
                }
                val newMap = mutableMapOf<String, Any>()
                items.add(newMap)
                current = newMap
                currentSection = null
                sectionIndent = -1
                currentSubSection = null
                subSectionIndent = -1
                val kv = splitYamlKeyValue(afterDash)
                if (kv != null) {
                    newMap[kv.first] = kv.second
                }
                continue
            } else if (trimmed == "-") {
                val newMap = mutableMapOf<String, Any>()
                items.add(newMap)
                current = newMap
                currentSection = null
                sectionIndent = -1
                currentSubSection = null
                subSectionIndent = -1
                continue
            }

            val map = current ?: continue
            val kv = splitYamlKeyValue(trimmed) ?: continue
            val (key, value) = kv

            if (currentSubSection != null && indent <= subSectionIndent) {
                currentSubSection = null
                subSectionIndent = -1
            }
            if (currentSection != null && indent <= sectionIndent) {
                currentSection = null
                sectionIndent = -1
            }

            if (value.isEmpty()) {
                if (currentSection == null) {
                    currentSection = key
                    sectionIndent = indent
                    map[key] = mutableMapOf<String, Any>()
                } else {
                    currentSubSection = key
                    subSectionIndent = indent
                    @Suppress("UNCHECKED_CAST")
                    val sec = map[currentSection] as? MutableMap<String, Any>
                    sec?.set(key, mutableMapOf<String, Any>())
                }
            } else if (value.startsWith("{") && value.endsWith("}")) {
                val nested = parseClashFlowMap(value) ?: emptyMap()
                if (currentSection == null) {
                    map[key] = nested
                } else {
                    @Suppress("UNCHECKED_CAST")
                    (map[currentSection] as? MutableMap<String, Any>)?.set(key, nested)
                }
            } else {
                if (currentSubSection != null && currentSection != null) {
                    @Suppress("UNCHECKED_CAST")
                    val sec = map[currentSection] as? MutableMap<String, Any>
                    @Suppress("UNCHECKED_CAST")
                    val sub = sec?.get(currentSubSection) as? MutableMap<String, Any>
                    sub?.set(key, value)
                } else if (currentSection != null) {
                    @Suppress("UNCHECKED_CAST")
                    (map[currentSection] as? MutableMap<String, Any>)?.set(key, value)
                } else {
                    map[key] = value
                }
            }
        }

        for (item in items) {
            convertClashProxyMap(item, subUrl)?.let { result.add(it) }
        }
        return result
    }

    private fun splitYamlKeyValue(line: String): Pair<String, String>? {
        val idx = line.indexOf(':')
        if (idx <= 0) return null
        val key = line.substring(0, idx).trim().trim('"', '\'')
        val rawVal = line.substring(idx + 1).trim()
        val cleanedVal = stripYamlInlineComment(rawVal).trim().trim('"', '\'')
        return key to cleanedVal
    }

    private fun stripYamlInlineComment(value: String): String {
        if (value.startsWith("\"") || value.startsWith("'") || value.startsWith("{") || value.startsWith("[")) {
            return value
        }
        val hashIdx = value.indexOf(" #")
        return if (hashIdx >= 0) value.substring(0, hashIdx) else value
    }

    private fun parseClashFlowMap(flow: String): Map<String, Any>? {
        val inner = flow.trim().removePrefix("{").removeSuffix("}").trim()
        if (inner.isEmpty()) return emptyMap()
        val result = mutableMapOf<String, Any>()
        val tokens = splitTopLevelCommas(inner)
        for (token in tokens) {
            val idx = token.indexOf(':')
            if (idx <= 0) continue
            val k = token.substring(0, idx).trim().trim('"', '\'')
            val vRaw = token.substring(idx + 1).trim()
            if (vRaw.startsWith("{") && vRaw.endsWith("}")) {
                parseClashFlowMap(vRaw)?.let { result[k] = it }
            } else {
                result[k] = vRaw.trim('"', '\'')
            }
        }
        return result
    }

    private fun splitTopLevelCommas(input: String): List<String> {
        val parts = mutableListOf<String>()
        val sb = StringBuilder()
        var braceDepth = 0
        var bracketDepth = 0
        var inSingle = false
        var inDouble = false
        var escaped = false

        for (ch in input) {
            if (escaped) {
                sb.append(ch)
                escaped = false
                continue
            }
            if (ch == '\\' && (inDouble || inSingle)) {
                sb.append(ch)
                escaped = true
                continue
            }
            when {
                ch == '\'' && !inDouble -> { inSingle = !inSingle; sb.append(ch) }
                ch == '"' && !inSingle -> { inDouble = !inDouble; sb.append(ch) }
                !inSingle && !inDouble && ch == '{' -> { braceDepth++; sb.append(ch) }
                !inSingle && !inDouble && ch == '}' -> { braceDepth--; sb.append(ch) }
                !inSingle && !inDouble && ch == '[' -> { bracketDepth++; sb.append(ch) }
                !inSingle && !inDouble && ch == ']' -> { bracketDepth--; sb.append(ch) }
                !inSingle && !inDouble && braceDepth == 0 && bracketDepth == 0 && ch == ',' -> {
                    parts.add(sb.toString().trim())
                    sb.setLength(0)
                }
                else -> sb.append(ch)
            }
        }
        if (sb.isNotEmpty()) parts.add(sb.toString().trim())
        return parts
    }

    @Suppress("UNCHECKED_CAST")
    private fun convertClashProxyMap(map: Map<String, Any>, subUrl: String?): ProxyNode? = runCatching {
        fun str(key: String): String? = (map[key] as? String)?.takeIf { it.isNotBlank() }
        fun bool(key: String): Boolean = str(key)?.equals("true", ignoreCase = true) == true
        fun subMap(key: String): Map<String, Any>? = map[key] as? Map<String, Any>

        val type = str("type")?.lowercase() ?: return null
        val server = str("server") ?: return null
        val port = str("port")?.toIntOrNull() ?: return null
        val name = str("name") ?: "${type.uppercase()} $server:$port"

        val (protocol, outbound) = when (type) {
            "vless" -> {
                val uuid = str("uuid") ?: return null
                val realityOpts = subMap("reality-opts")
                val wsOpts = subMap("ws-opts")
                val grpcOpts = subMap("grpc-opts")
                val network = str("network")?.lowercase()
                val sni = str("servername") ?: str("sni") ?: server
                val fp = str("client-fingerprint") ?: if (realityOpts != null) "chrome" else null
                val tlsEnabled = bool("tls") || realityOpts != null

                "vless" to buildJsonObject {
                    put("type", "vless")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("uuid", uuid)
                    str("flow")?.let { put("flow", it) }
                    if (tlsEnabled) {
                        putJsonObject("tls") {
                            put("enabled", true)
                            put("server_name", sni)
                            if (bool("skip-cert-verify")) put("insecure", true)
                            if (fp != null) {
                                putJsonObject("utls") {
                                    put("enabled", true)
                                    put("fingerprint", fp)
                                }
                            }
                            if (realityOpts != null) {
                                putJsonObject("reality") {
                                    put("enabled", true)
                                    put("public_key", (realityOpts["public-key"] as? String).orEmpty())
                                    (realityOpts["short-id"] as? String)?.takeIf { it.isNotBlank() }?.let {
                                        put("short_id", it)
                                    }
                                }
                            }
                        }
                    }
                    when (network) {
                        "ws" -> putJsonObject("transport") {
                            put("type", "ws")
                            put("path", (wsOpts?.get("path") as? String)?.takeIf { it.isNotBlank() } ?: "/")
                            val headers = wsOpts?.get("headers") as? Map<String, Any>
                            val wsHost = (headers?.get("Host") ?: headers?.get("host")) as? String
                            if (!wsHost.isNullOrBlank()) {
                                putJsonObject("headers") { put("Host", wsHost) }
                            }
                        }
                        "grpc" -> putJsonObject("transport") {
                            put("type", "grpc")
                            put("service_name", (grpcOpts?.get("grpc-service-name") as? String).orEmpty())
                        }
                    }
                }
            }
            "vmess" -> {
                val uuid = str("uuid") ?: return null
                val wsOpts = subMap("ws-opts")
                val grpcOpts = subMap("grpc-opts")
                val network = str("network")?.lowercase()
                val sni = str("servername") ?: str("sni") ?: server

                "vmess" to buildJsonObject {
                    put("type", "vmess")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("uuid", uuid)
                    put("security", str("cipher") ?: "auto")
                    put("alter_id", str("alterId")?.toIntOrNull() ?: 0)
                    if (bool("tls")) {
                        putJsonObject("tls") {
                            put("enabled", true)
                            put("server_name", sni)
                            if (bool("skip-cert-verify")) put("insecure", true)
                        }
                    }
                    when (network) {
                        "ws" -> putJsonObject("transport") {
                            put("type", "ws")
                            put("path", (wsOpts?.get("path") as? String)?.takeIf { it.isNotBlank() } ?: "/")
                            val headers = wsOpts?.get("headers") as? Map<String, Any>
                            val wsHost = (headers?.get("Host") ?: headers?.get("host")) as? String
                            if (!wsHost.isNullOrBlank()) {
                                putJsonObject("headers") { put("Host", wsHost) }
                            }
                        }
                        "grpc" -> putJsonObject("transport") {
                            put("type", "grpc")
                            put("service_name", (grpcOpts?.get("grpc-service-name") as? String).orEmpty())
                        }
                    }
                }
            }
            "trojan" -> {
                val password = str("password") ?: return null
                val wsOpts = subMap("ws-opts")
                val grpcOpts = subMap("grpc-opts")
                val network = str("network")?.lowercase()
                "trojan" to buildJsonObject {
                    put("type", "trojan")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("password", password)
                    putJsonObject("tls") {
                        put("enabled", true)
                        put("server_name", str("sni") ?: str("servername") ?: server)
                        if (bool("skip-cert-verify")) put("insecure", true)
                        str("client-fingerprint")?.let { fp ->
                            putJsonObject("utls") {
                                put("enabled", true)
                                put("fingerprint", fp)
                            }
                        }
                    }
                    when (network) {
                        "ws" -> putJsonObject("transport") {
                            put("type", "ws")
                            put("path", (wsOpts?.get("path") as? String)?.takeIf { it.isNotBlank() } ?: "/")
                            val headers = wsOpts?.get("headers") as? Map<String, Any>
                            val wsHost = (headers?.get("Host") ?: headers?.get("host")) as? String
                            if (!wsHost.isNullOrBlank()) {
                                putJsonObject("headers") { put("Host", wsHost) }
                            }
                        }
                        "grpc" -> putJsonObject("transport") {
                            put("type", "grpc")
                            put("service_name", (grpcOpts?.get("grpc-service-name") as? String).orEmpty())
                        }
                    }
                }
            }
            "ss", "shadowsocks" -> {
                val method = str("cipher") ?: str("method") ?: return null
                val password = str("password") ?: return null
                "ss" to buildJsonObject {
                    put("type", "shadowsocks")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("method", method)
                    put("password", password)
                }
            }
            "hysteria2", "hy2" -> {
                val password = str("password") ?: str("auth") ?: return null
                "hysteria2" to buildJsonObject {
                    put("type", "hysteria2")
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    put("password", password)
                    str("obfs")?.takeIf { it != "none" }?.let { obfsType ->
                        putJsonObject("obfs") {
                            put("type", obfsType)
                            str("obfs-password")?.let { put("password", it) }
                        }
                    }
                    putJsonObject("tls") {
                        put("enabled", true)
                        put("server_name", str("sni") ?: str("servername") ?: server)
                        if (bool("skip-cert-verify")) put("insecure", true)
                    }
                }
            }
            "socks5", "socks", "http" -> {
                val sbType = if (type.startsWith("socks")) "socks" else "http"
                sbType to buildJsonObject {
                    put("type", sbType)
                    put("tag", "proxy")
                    put("server", server)
                    put("server_port", port)
                    str("username")?.let { put("username", it) }
                    str("password")?.let { put("password", it) }
                }
            }
            else -> return null
        }

        ProxyNode(
            id = UUID.randomUUID().toString(),
            name = name,
            protocol = protocol,
            host = server,
            port = port,
            rawUri = "$protocol://$server:$port#$name",
            singBoxOutboundJson = outbound.toString(),
            subscriptionUrl = subUrl
        )
    }.getOrNull()

    // endregion

    private fun looksLikeDirectUriList(text: String): Boolean {
        val prefixes = listOf(
            "vless://", "vmess://", "trojan://", "ss://",
            "hysteria2://", "hy2://", "socks5://", "socks://", "http://", "https://"
        )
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
                val k = decodeUrlSafe(pair.substring(0, idx))
                val v = decodeUrlSafe(pair.substring(idx + 1))
                k to v
            }
        }.toMap()
    }

    private fun decodeFragment(rawFragment: String?): String {
        if (rawFragment.isNullOrBlank()) return ""
        return decodeUrlSafe(rawFragment).trim()
    }

    private fun decodeUrlSafe(value: String): String {
        return runCatching {
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(value)
    }

    private fun decodeBase64Flexible(input: String): String? {
        val cleaned = input.replace(Regex("\\s+"), "")
        if (cleaned.length < 4) return null
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            1 -> return null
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
