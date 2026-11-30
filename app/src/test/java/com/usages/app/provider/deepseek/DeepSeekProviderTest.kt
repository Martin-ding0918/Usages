package com.usages.app.provider.deepseek

import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.ProviderType
import com.usages.app.core.model.RoutePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekProviderTest {

    private val provider = DeepSeekProvider()
    private val sampleAccount = AccountConfig(
        accountId = "ds-1",
        providerType = ProviderType.DEEPSEEK,
        label = "DeepSeek 主号",
        routePolicy = RoutePolicy.Direct,
        credentialKey = "cred_ds-1"
    )

    @Test
    fun parseBalanceResponse_parsesSingleCnyBalance() {
        val json = """
            {
              "is_available": true,
              "balance_infos": [
                {
                  "currency": "CNY",
                  "total_balance": "110.50",
                  "granted_balance": "10.50",
                  "topped_up_balance": "100.00"
                }
              ]
            }
        """.trimIndent()

        val snap = provider.parseBalanceResponse(sampleAccount, json)
        assertEquals("API 余额可用", snap.planName)
        assertTrue(snap.windows.isEmpty())
        val credits = snap.credits
        assertNotNull(credits)
        assertEquals(110.50, credits!!.remainingAmount, 0.001)
        assertEquals("CNY", credits.currency)
        assertEquals(10.50, credits.grantedAmount!!, 0.001)
        assertEquals(100.00, credits.toppedUpAmount!!, 0.001)
        assertTrue(credits.isAvailable)
        assertTrue(credits.extraCurrencies.isEmpty())
    }

    @Test
    fun parseBalanceResponse_prefersCnyAndRetainsExtraUsdCurrency() {
        val json = """
            {
              "is_available": true,
              "balance_infos": [
                {
                  "currency": "USD",
                  "total_balance": "5.00",
                  "granted_balance": "0.00",
                  "topped_up_balance": "5.00"
                },
                {
                  "currency": "CNY",
                  "total_balance": "42.30",
                  "granted_balance": "2.30",
                  "topped_up_balance": "40.00"
                }
              ]
            }
        """.trimIndent()

        val snap = provider.parseBalanceResponse(sampleAccount, json)
        val credits = snap.credits!!
        assertEquals("CNY", credits.currency)
        assertEquals(42.30, credits.remainingAmount, 0.001)
        assertEquals(1, credits.extraCurrencies.size)
        assertTrue(credits.extraCurrencies.first().contains("$5.00"))
    }

    @Test
    fun parseBalanceResponse_handlesUnavailableZeroBalance() {
        val json = """
            {
              "is_available": false,
              "balance_infos": [
                {
                  "currency": "CNY",
                  "total_balance": "0.00",
                  "granted_balance": "0.00",
                  "topped_up_balance": "0.00"
                }
              ]
            }
        """.trimIndent()

        val snap = provider.parseBalanceResponse(sampleAccount, json)
        assertEquals("余额不足", snap.planName)
        assertFalse(snap.credits!!.isAvailable)
        assertEquals(0.0, snap.credits!!.remainingAmount, 0.001)
    }

    @Test
    fun parseBalanceResponse_handlesNullFieldsAndRejectsNonObject() {
        val withNulls = """{"is_available": null, "balance_infos": null}"""
        val snap = provider.parseBalanceResponse(sampleAccount, withNulls)
        assertEquals("API 余额可用", snap.planName)
        assertEquals(0.0, snap.credits!!.remainingAmount, 0.001)

        val err = runCatching { provider.parseBalanceResponse(sampleAccount, "[]") }.exceptionOrNull()
        assertTrue(err is com.usages.app.core.model.QuotaException.ParseError)
    }
}
