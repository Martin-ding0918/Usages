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
}
