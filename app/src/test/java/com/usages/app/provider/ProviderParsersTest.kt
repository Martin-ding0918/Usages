package com.usages.app.provider

import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.ProviderType
import com.usages.app.provider.kimicode.KimiCodeProvider
import com.usages.app.provider.opencode.OpenCodeProvider
import org.junit.Assert.*
import org.junit.Test

class ProviderParsersTest {

    @Test
    fun parsesKimiCodeResponse() {
        val provider = KimiCodeProvider()
        val account = AccountConfig("acc1", ProviderType.KIMI_CODE, "Kimi Pro", "k1")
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
        val account = AccountConfig("acc2", ProviderType.OPENCODE_GO, "Go Plus", "k2")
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
    fun parsesLiveOpenCodeGoUsageResponse() {
        val provider = OpenCodeProvider(ProviderType.OPENCODE_GO)
        val account = AccountConfig("acc4", ProviderType.OPENCODE_GO, "OpenCode Go", "k4")
        val sample = """
            {
              "usage": {
                "rolling": { "status": "ok", "percent": 12, "resetsAt": "2026-11-29T01:15:45.084Z" },
                "weekly": { "status": "ok", "percent": 25, "resetsAt": "2026-12-01T00:00:00.000Z" },
                "monthly": { "status": "ok", "percent": 29, "resetsAt": "2026-12-21T07:45:46.000Z" }
              }
            }
        """.trimIndent()
        val snap = provider.parseResponse(account, sample)
        assertEquals("OpenCode Go", snap.planName)
        assertEquals(3, snap.windows.size)
        assertEquals(12f, snap.windows[0].usedPercent, 0.01f)
        assertNotNull(snap.windows[0].resetAtEpochMs)
        assertEquals(25f, snap.windows[1].usedPercent, 0.01f)
        assertEquals(29f, snap.windows[2].usedPercent, 0.01f)
    }

    @Test
    fun parsesLiveKimiCodeUsagesResponse() {
        val provider = KimiCodeProvider()
        val account = AccountConfig("acc5", ProviderType.KIMI_CODE, "Kimi", "k5")
        val sample = """
            {
              "user": { "membership": { "level": "LEVEL_ADVANCED" } },
              "usage": { "limit": "100", "used": "26", "remaining": "74", "resetTime": "2026-12-05T15:53:05.519605Z" },
              "limits": [
                {
                  "window": { "duration": 300, "timeUnit": "TIME_UNIT_MINUTE" },
                  "detail": { "limit": "100", "used": "27", "remaining": "73", "resetTime": "2026-11-29T14:53:05.519605Z" }
                }
              ]
            }
        """.trimIndent()
        val snap = provider.parseUsageResponse(account, sample)
        assertEquals("Kimi Code (Allegro)", snap.planName)
        assertEquals(2, snap.windows.size)
        assertEquals("每周限额", snap.windows[0].label)
        assertEquals(26f, snap.windows[0].usedPercent, 0.01f)
        assertNotNull(snap.windows[0].resetAtEpochMs)
        assertEquals("5 小时窗口", snap.windows[1].label)
        assertEquals(27f, snap.windows[1].usedPercent, 0.01f)
        assertNotNull(snap.windows[1].resetAtEpochMs)
    }

    @Test
    fun parsesKimiCodeNewRatioPoolsResponse() {
        val provider = KimiCodeProvider()
        val account = AccountConfig("acc5b", ProviderType.KIMI_CODE, "Kimi", "k5b")
        val sample = """
            {
              "user": { "membership": { "level": "LEVEL_BASIC" } },
              "usages": {
                "limit_5h": { "used_ratio": 0.15, "reset_time": "2026-11-29T05:00:00Z" },
                "limit_7d": { "used_ratio": 0.42, "reset_time": "2026-12-05T00:00:00Z" },
                "limit_month_total": { "used_ratio": 0.30, "reset_time": "2026-12-28T00:00:00Z" }
              },
              "limits": [
                {
                  "window": { "duration": 300, "timeUnit": "TIME_UNIT_MINUTE" },
                  "detail": { "limit": "100", "used": "0", "remaining": "0", "resetTime": "2026-11-29T05:00:00Z" }
                }
              ]
            }
        """.trimIndent()
        val snap = provider.parseUsageResponse(account, sample)
        assertEquals("Kimi Code (Moderato)", snap.planName)
        assertEquals(3, snap.windows.size)
        assertEquals("5 小时窗口", snap.windows[0].label)
        assertEquals(15f, snap.windows[0].usedPercent, 0.01f)
        assertEquals("每周限额", snap.windows[1].label)
        assertEquals(42f, snap.windows[1].usedPercent, 0.01f)
        assertEquals("本月总额", snap.windows[2].label)
        assertEquals(30f, snap.windows[2].usedPercent, 0.01f)
    }

    @Test
    fun openCodeHandlesNullAndUnexpectedFieldTypesGracefully() {
        val provider = OpenCodeProvider(ProviderType.OPENCODE_GO)
        val account = AccountConfig("acc7", ProviderType.OPENCODE_GO, "OpenCode", "k7")
        val withNulls = """
            {
              "plan": null,
              "usage": null,
              "rolling": null,
              "windows": [null, "unexpected", {"label": "5h", "percent": 40}],
              "balance": null
            }
        """.trimIndent()
        val snap = provider.parseResponse(account, withNulls)
        assertEquals("OpenCode Go", snap.planName)
        assertEquals(1, snap.windows.size)
        assertEquals(40f, snap.windows[0].usedPercent, 0.01f)
        assertNull(snap.credits)

        val badResult = runCatching { provider.parseResponse(account, "[1,2,3]") }
        assertTrue(badResult.exceptionOrNull() is com.usages.app.core.model.QuotaException.ParseError)
    }
}
