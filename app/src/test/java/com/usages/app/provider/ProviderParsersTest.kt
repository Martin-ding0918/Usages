package com.usages.app.provider

import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.ProviderType
import com.usages.app.core.model.RoutePolicy
import com.usages.app.provider.antigravity.AntigravityOAuthManager
import com.usages.app.provider.antigravity.AntigravityProvider
import com.usages.app.provider.kimicode.KimiCodeProvider
import com.usages.app.provider.opencode.OpenCodeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.URL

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

    @Test
    fun parsesLiveOpenCodeGoUsageResponse() {
        val provider = OpenCodeProvider(ProviderType.OPENCODE_GO)
        val account = AccountConfig("acc4", ProviderType.OPENCODE_GO, "OpenCode Go", RoutePolicy.DefaultNode, "k4")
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
        val account = AccountConfig("acc5", ProviderType.KIMI_CODE, "Kimi", RoutePolicy.Direct, "k5")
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
        val account = AccountConfig("acc5b", ProviderType.KIMI_CODE, "Kimi", RoutePolicy.Direct, "k5b")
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
                  "detail": { "limit": "100", "used": "0", "remaining": "100", "resetTime": "2026-11-29T05:00:00Z" }
                }
              ]
            }
        """.trimIndent()
        val snap = provider.parseUsageResponse(account, sample)
        assertEquals("Kimi Code (Moderato)", snap.planName)
        // Must have 5h + weekly + monthly without duplicating 5h from legacy limits[]
        assertEquals(3, snap.windows.size)
        assertEquals("5 小时窗口", snap.windows[0].label)
        assertEquals(15f, snap.windows[0].usedPercent, 0.01f)
        assertEquals("每周限额", snap.windows[1].label)
        assertEquals(42f, snap.windows[1].usedPercent, 0.01f)
        assertEquals("本月总额", snap.windows[2].label)
        assertEquals(30f, snap.windows[2].usedPercent, 0.01f)
    }

    @Test
    fun parsesAntigravityFlexibleCredentialFormats() {
        val provider = AntigravityProvider()

        // 1. Refresh token only (no client_id)
        val c1 = provider.parseCredential("""{"refresh_token":"1//abc-token"}""")
        assertEquals("1//abc-token", c1.refreshToken)
        assertNull(c1.clientId)

        // 2. Nested accounts[] with camelCase (opencode-antigravity-auth)
        val c2 = provider.parseCredential(
            """{"version":1,"accounts":[{"email":"a@b.com","refreshToken":"1//nested-rt","managedProjectId":"proj-123"}]}"""
        )
        assertEquals("1//nested-rt", c2.refreshToken)
        assertEquals("proj-123", c2.projectId)

        // 3. Nested token object (Antigravity-Manager export)
        val c3 = provider.parseCredential(
            """[{"email":"a@b.com","token":{"refresh_token":"1//mgr-rt","access_token":"ya29.xxx","project_id":"proj-456"}}]"""
        )
        assertEquals("1//mgr-rt", c3.refreshToken)
        assertEquals("ya29.xxx", c3.accessToken)
        assertEquals("proj-456", c3.projectId)

        // 4. Bare refresh token with accidental leading hyphen
        val c4 = provider.parseCredential("-1//bare-rt")
        assertEquals("1//bare-rt", c4.refreshToken)
    }

    @Test
    fun antigravityOAuthBuildsUrlAndCapturesLoopbackCallback() = runBlocking {
        val active = AntigravityOAuthManager.startSession()
        try {
            val session = active.session
            assertTrue(session.authUrl.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"))
            assertTrue(session.authUrl.contains("code_challenge_method=S256"))
            assertTrue(session.authUrl.contains("access_type=offline"))

            val extracted = AntigravityOAuthManager.extractCodeFromManualInput(
                "http://localhost:${session.port}/oauth-callback?code=4/0AtestCode&state=${session.state}",
                expectedState = session.state
            )
            assertEquals("4/0AtestCode", extracted)

            // Simulate browser redirect hitting the loopback HTTP server
            val callbackJob = async(Dispatchers.IO) {
                AntigravityOAuthManager.awaitCallbackCode(active, timeoutMs = 5_000L)
            }
            delay(100)
            URL("http://127.0.0.1:${session.port}/oauth-callback?code=4/0Aloopback&state=${session.state}")
                .openStream()
                .use { it.readBytes() }

            assertEquals("4/0Aloopback", callbackJob.await())
        } finally {
            active.close()
        }
    }

    @Test
    fun parsesAntigravityQuotaSummary5hAndWeeklyWindows() {
        val provider = AntigravityProvider()
        val account = AccountConfig("acc6", ProviderType.ANTIGRAVITY, "AG Pro", RoutePolicy.DefaultNode, "k6")
        val nowMs = java.time.Instant.parse("2026-11-29T00:00:00Z").toEpochMilli()
        val sample = """
            {
              "groups": [
                {
                  "displayName": "Gemini Models",
                  "buckets": [
                    {
                      "bucketId": "gemini-5h",
                      "window": "5h",
                      "remainingFraction": 0.78,
                      "resetTime": "2026-11-29T02:34:00Z",
                      "description": "You have used some of your 5-hour limit."
                    },
                    {
                      "bucketId": "gemini-weekly",
                      "window": "weekly",
                      "remainingFraction": 0.65,
                      "resetTime": "2026-12-04T00:00:00Z"
                    }
                  ]
                },
                {
                  "displayName": "Claude and GPT models",
                  "buckets": [
                    {
                      "bucketId": "3p-5h",
                      "window": "5h",
                      "remainingFraction": 1.0,
                      "resetTime": "2026-11-29T05:00:00Z"
                    },
                    {
                      "bucketId": "3p-weekly",
                      "window": "weekly",
                      "remainingFraction": 0.90,
                      "resetTime": "2026-12-05T12:00:00Z"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val snap = provider.parseQuotaSummaryResponse(account, sample, fallbackPlanName = "Google AI Pro", nowMs = nowMs)
        assertNotNull(snap)
        assertEquals("Google AI Pro", snap!!.planName)
        assertEquals(4, snap.windows.size)
        assertEquals("Gemini · 5 小时窗口", snap.windows[0].label)
        assertEquals(22f, snap.windows[0].usedPercent, 0.1f)
        assertNotNull(snap.windows[0].resetAtEpochMs)
        assertEquals("Gemini · 周限额", snap.windows[1].label)
        assertEquals(35f, snap.windows[1].usedPercent, 0.1f)
        assertNotNull(snap.windows[1].resetAtEpochMs)
        // Untouched full 3p-5h bucket hides synthetic reset countdown
        assertEquals("Claude/GPT · 5 小时窗口", snap.windows[2].label)
        assertNull(snap.windows[2].resetAtEpochMs)
        assertEquals("Claude/GPT · 周限额", snap.windows[3].label)
        assertNotNull(snap.windows[3].resetAtEpochMs)
    }

    @Test
    fun openCodeHandlesNullAndUnexpectedFieldTypesGracefully() {
        val provider = OpenCodeProvider(ProviderType.OPENCODE_GO)
        val account = AccountConfig("acc7", ProviderType.OPENCODE_GO, "OpenCode", RoutePolicy.DefaultNode, "k7")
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

    @Test
    fun antigravityOAuthEscapesHtmlInCallbackPage() {
        val escaped = AntigravityOAuthManager.escapeHtml("""<script>alert("x&'y")</script>""")
        assertEquals("&lt;script&gt;alert(&quot;x&amp;&#39;y&quot;)&lt;/script&gt;", escaped)
    }
}
