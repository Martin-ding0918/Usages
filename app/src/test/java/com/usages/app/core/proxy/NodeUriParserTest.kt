package com.usages.app.core.proxy

import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class NodeUriParserTest {

    @Test
    fun parsesVlessRealityUri() {
        val uri = "vless://11111111-2222-3333-4444-555555555555@example.com:443?encryption=none&security=reality&sni=www.google.com&fp=chrome&pbk=pubKey123&sid=ab12&type=tcp#JP-Node"
        val node = NodeUriParser.parseSingle(uri)
        assertNotNull(node)
        assertEquals("vless", node!!.protocol)
        assertEquals("JP-Node", node.name)
        assertEquals("example.com", node.host)
        assertEquals(443, node.port)
        assertTrue(node.singBoxOutboundJson.contains("\"reality\""))
        assertTrue(node.singBoxOutboundJson.contains("pubKey123"))
    }

    @Test
    fun parsesTrojanAndHysteria2() {
        val trojan = NodeUriParser.parseSingle("trojan://secretpass@t.example.com:443?sni=t.example.com#SG-Trojan")
        assertNotNull(trojan)
        assertEquals("trojan", trojan!!.protocol)
        assertEquals("SG-Trojan", trojan.name)

        val hy2 = NodeUriParser.parseSingle("hy2://pass123@h.example.com:8443?sni=h.example.com#US-Hy2")
        assertNotNull(hy2)
        assertEquals("hysteria2", hy2!!.protocol)
        assertEquals(8443, hy2.port)
    }

    @Test
    fun parsesShadowsocksSip002() {
        val userInfo = Base64.getEncoder().encodeToString("aes-256-gcm:mypassword".toByteArray(StandardCharsets.UTF_8))
        val node = NodeUriParser.parseSingle("ss://$userInfo@ss.example.com:8388#HK-SS")
        assertNotNull(node)
        assertEquals("ss", node!!.protocol)
        assertEquals("HK-SS", node.name)
        assertTrue(node.singBoxOutboundJson.contains("aes-256-gcm"))
    }

    @Test
    fun parsesBase64SubscriptionBatch() {
        val raw = listOf(
            "trojan://p1@a.example.com:443#NodeA",
            "socks5://user:pass@127.0.0.1:1080#LocalSocks"
        ).joinToString("\n")
        val b64 = Base64.getEncoder().encodeToString(raw.toByteArray(StandardCharsets.UTF_8))
        val nodes = NodeUriParser.parseBatch(b64, subscriptionUrl = "https://sub.example.com")
        assertEquals(2, nodes.size)
        assertEquals("NodeA", nodes[0].name)
        assertEquals("LocalSocks", nodes[1].name)
        assertEquals("https://sub.example.com", nodes[0].subscriptionUrl)
    }

    @Test
    fun parsesUnencodedFragmentAndAutoEnablesUtlsForReality() {
        val uri = "vless://11111111-2222-3333-4444-555555555555@34.70.14.34:443?security=reality&sni=www.google.com&pbk=pubKey123&type=tcp#[US] GCP Gemini | 节点 01"
        val node = NodeUriParser.parseSingle(uri)
        assertNotNull(node)
        assertEquals("[US] GCP Gemini | 节点 01", node!!.name)
        assertTrue(node.singBoxOutboundJson.contains("\"utls\""))
        assertTrue(node.singBoxOutboundJson.contains("\"chrome\""))
    }

    @Test
    fun parsesClashYamlBlockAndFlowSubscriptions() {
        val yaml = """
            port: 7890
            proxies:
              - name: "🇭🇰 香港 01"
                type: vless
                server: hk.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                tls: true
                servername: www.cloudflare.com
                reality-opts:
                  public-key: pubKeyABC
                  short-id: 1234
              - {name: "JP Trojan", type: trojan, server: jp.example.com, port: 443, password: pass, sni: jp.example.com}
              - {name: "SG SS", type: ss, server: sg.example.com, port: 8388, cipher: aes-256-gcm, password: sspwd}
            proxy-groups:
              - name: Proxy
                type: select
        """.trimIndent()
        val nodes = NodeUriParser.parseBatch(yaml, subscriptionUrl = "https://clash.sub/yaml")
        assertEquals(3, nodes.size)
        assertEquals("🇭🇰 香港 01", nodes[0].name)
        assertEquals("vless", nodes[0].protocol)
        assertTrue(nodes[0].singBoxOutboundJson.contains("pubKeyABC"))
        assertTrue(nodes[0].singBoxOutboundJson.contains("\"utls\""))
        assertEquals("JP Trojan", nodes[1].name)
        assertEquals("trojan", nodes[1].protocol)
        assertEquals("SG SS", nodes[2].name)
        assertEquals("ss", nodes[2].protocol)
    }

    @Test
    fun parsesSingBoxJsonSubscription() {
        val sbJson = """
            {
              "outbounds": [
                {
                  "type": "vless",
                  "tag": "US-Reality",
                  "server": "1.2.3.4",
                  "server_port": 443,
                  "uuid": "11111111-2222-3333-4444-555555555555"
                },
                { "type": "direct", "tag": "direct" }
              ]
            }
        """.trimIndent()
        val nodes = NodeUriParser.parseBatch(sbJson)
        assertEquals(1, nodes.size)
        assertEquals("US-Reality", nodes[0].name)
        assertEquals("vless", nodes[0].protocol)
        assertTrue(nodes[0].singBoxOutboundJson.contains("\"tag\":\"proxy\""))
    }

    @Test
    fun subscriptionBatchProducesDeterministicIdsAcrossRefreshes() {
        val raw = listOf(
            "trojan://p1@a.example.com:443#NodeA",
            "trojan://p2@b.example.com:443#NodeB",
            "trojan://p1@a.example.com:443#NodeA"
        ).joinToString("\n")

        val first = NodeUriParser.parseBatch(raw, subscriptionUrl = "https://sub.example.com/list")
        val second = NodeUriParser.parseBatch(raw, subscriptionUrl = "https://sub.example.com/list")

        assertEquals(3, first.size)
        assertEquals(first.map { it.id }, second.map { it.id })
        assertEquals(3, first.map { it.id }.toSet().size)
    }
}
