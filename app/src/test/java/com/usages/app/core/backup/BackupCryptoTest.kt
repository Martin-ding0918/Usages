package com.usages.app.core.backup

import com.usages.app.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCryptoTest {

    private fun samplePayload(): UsagesBackupPayload = UsagesBackupPayload(
        exportedAtEpochMs = 1_760_000_000_000L,
        appVersion = "1.5.0",
        settings = AppSettings(
            refreshIntervalMinutes = 60L,
            lowQuotaAlertThresholdPercent = 80,
            enableLowQuotaAlert = true,
            enableResetReminder = true
        ),
        accounts = listOf(
            BackupAccountItem(
                config = AccountConfig(
                    accountId = "acc-1",
                    providerType = ProviderType.KIMI_CODE,
                    label = "Kimi 主号",
                    credentialKey = "cred_acc-1",
                    sortOrder = 2
                ),
                credential = "secret-coding-plan-key"
            )
        )
    )

    @Test
    fun encryptAndDecrypt_roundTripsFullPayload() {
        val original = samplePayload()
        val encrypted = BackupCrypto.encrypt(original, "my-strong-pass-123")
        val envelopeText = String(encrypted)
        assertTrue(envelopeText.contains("\"usages-backup\""))
        assertTrue(envelopeText.contains("\"schemaVersion\": 2"))
        assertTrue(!envelopeText.contains("secret-coding-plan-key"))

        val decrypted = BackupCrypto.decrypt(encrypted, "my-strong-pass-123")
        assertEquals(original, decrypted)
    }

    @Test
    fun decodeLegacyPayload_keepsSupportedAccountsAndSkipsRemovedFeatures() {
        val legacyJson = """
            {
              "exportedAtEpochMs": 1760000000000,
              "appVersion": "1.4.2",
              "settings": {
                "refreshIntervalMinutes": 60,
                "enableProxyAutoFailover": true
              },
              "subscriptions": [{"url": "https://example.com/sub"}],
              "nodes": [{"id": "node-1", "rawUri": "vless://secret"}],
              "accounts": [
                {
                  "config": {
                    "accountId": "ag-1",
                    "providerType": "ANTIGRAVITY",
                    "label": "旧反重力账号",
                    "routePolicy": {"type": "DefaultNode"},
                    "credentialKey": "cred_ag-1"
                  },
                  "credential": "ag-secret"
                },
                {
                  "config": {
                    "accountId": "kimi-1",
                    "providerType": "KIMI_CODE",
                    "label": "Kimi 主号",
                    "routePolicy": {"type": "Direct"},
                    "credentialKey": "cred_kimi-1",
                    "customEndpoint": null,
                    "isEnabled": true,
                    "sortOrder": 3
                  },
                  "credential": "kimi-secret"
                }
              ]
            }
        """.trimIndent()

        val payload = BackupCrypto.decodePayload(legacyJson, schemaVersion = 1)

        assertEquals(1, payload.ignoredAccountCount)
        assertEquals(1, payload.accounts.size)
        assertEquals("kimi-1", payload.accounts.single().config.accountId)
        assertEquals(ProviderType.KIMI_CODE, payload.accounts.single().config.providerType)
        assertEquals("kimi-secret", payload.accounts.single().credential)
        assertEquals(60L, payload.settings.refreshIntervalMinutes)
    }

    @Test
    fun decrypt_rejectsWrongPassphrase() {
        val encrypted = BackupCrypto.encrypt(samplePayload(), "correct-pass")
        val result = runCatching { BackupCrypto.decrypt(encrypted, "wrong-pass") }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("密码错误") == true)
    }

    @Test
    fun decrypt_rejectsTamperedCiphertext() {
        val encrypted = BackupCrypto.encrypt(samplePayload(), "correct-pass")
        val tampered = String(encrypted).replace("ciphertextBase64\": \"", "ciphertextBase64\": \"AAAA")
        val result = runCatching { BackupCrypto.decrypt(tampered.toByteArray(), "correct-pass") }
        assertTrue(result.isFailure)
    }

    @Test
    fun encrypt_rejectsShortPassphrase() {
        assertTrue(runCatching { BackupCrypto.encrypt(samplePayload(), "123") }.isFailure)
        assertTrue(runCatching { BackupCrypto.encrypt(samplePayload(), "12345") }.isFailure)
    }
}
