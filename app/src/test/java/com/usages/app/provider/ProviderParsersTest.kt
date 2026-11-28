package com.usages.app.provider

import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.ProviderType
import com.usages.app.core.model.RoutePolicy
import com.usages.app.provider.antigravity.AntigravityProvider
import com.usages.app.provider.kimicode.KimiCodeProvider
import com.usages.app.provider.opencode.OpenCodeProvider
import org.junit.Assert.*
import org.junit.Test

class ProviderParsersTest {

    @Test
    fun parsesKimiCodeResponse() {
        val provider = KimiCodeProvider()
        val account = AccountConfig("acc1", ProviderType.KIMI_CODE, "Kimi Pro", RoutePolicy.Direct, "k1")
        val sample = """
            {
              "data": {
                "plan_name": "Kimi Pro",
                "five_hour": { "used_percent": 42.5, "reset_at": 1764300000 },
                "monthly": { "used": 30, "limit": 100 },
                "extra_usage": { "remaining": 18.5 }
              }
            }
        """.trimIndent()
        val snap = provider.parseUsageResponse(account, sample)
        assertEquals("Kimi Pro", snap.planName)
        assertEquals(2, snap.windows.size)
        assertEquals(42.5f, snap.windows[0].usedPercent, 0.01f)
        assertEquals(30f, snap.windows[1].usedPercent, 0.01f)
        assertEquals(18.5, snap.credits!!.remainingAmount, 0.01)
    }

    @Test
    fun parsesOpenCodeGoResponse() {
        val provider = OpenCodeProvider(ProviderType.OPENCODE_GO)
        val account = AccountConfig("acc2", ProviderType.OPENCODE_GO, "Go Plus", RoutePolicy.DefaultNode, "k2")
        val sample = """
            {
              "plan": "Go Plus",
              "five_hour": { "utilization": 0.65, "reset_at": "2026-11-28T12:00:00Z" },
              "weekly": { "used_percent": 35.0 },
              "monthly": { "used_percent": 20.0 }
            }
        """.trimIndent()
        val snap = provider.parseResponse(account, sample)
        assertEquals("Go Plus", snap.planName)
        assertEquals(3, snap.windows.size)
        assertEquals(65f, snap.windows[0].usedPercent, 0.01f)
    }

    @Test
    fun parsesAntigravityModelsResponse() {
        val provider = AntigravityProvider()
        val account = AccountConfig("acc3", ProviderType.ANTIGRAVITY, "AG Ultra", RoutePolicy.DefaultNode, "k3")
        val sample = """
            {
              "planName": "AI Ultra",
              "models": {
                "gemini-2.5-pro": {
                  "displayName": "Gemini 2.5 Pro",
                  "quotaInfo": { "remainingFraction": 0.8, "resetTime": "2026-11-28T15:00:00Z" }
                },
                "claude-sonnet": {
                  "displayName": "Claude Sonnet",
                  "quotaInfo": { "remainingFraction": 0.25, "resetTime": "2026-11-28T14:00:00Z" }
                }
              },
              "aiCredits": { "remaining": 450.0 }
            }
        """.trimIndent()
        val snap = provider.parseQuotaResponse(account, sample)
        assertEquals("AI Ultra", snap.planName)
        assertEquals(2, snap.modelQuotas.size)
        // Sorted ascending by remainingPercent
        assertEquals("Claude Sonnet", snap.modelQuotas[0].modelName)
        assertEquals(25f, snap.modelQuotas[0].remainingPercent, 0.01f)
        assertEquals(75f, snap.windows[0].usedPercent, 0.01f)
        assertEquals(450.0, snap.credits!!.remainingAmount, 0.01)
    }
}
