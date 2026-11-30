package com.usages.app.core.backup

import com.usages.app.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCryptoTest {

    private fun samplePayload(): UsagesBackupPayload = UsagesBackupPayload(
        exportedAtEpochMs = 1_760_000_000_000L,
        appVersion = "1.2.0",
        settings = AppSettings(
            refreshIntervalMinutes = 60L,
            lowQuotaAlertThresholdPercent = 80,
            enableLowQuotaAlert = true,
            enableResetReminder = true,
            enableProxyAutoFailover = false
        ),
        subscriptions = listOf(
            SubscriptionSource(
                url = "https://sub.example.com/clash.yaml",
                name = "MySub",
                viaDefaultNode = true,
                lastUpdatedEpochMs = 1_760_000_000_000L,
                nodeCount = 12
            )
        ),
        nodes = listOf(
            ProxyNode(
                id = "node-1",
                name = "JP-01",
                protocol = "vless",
                host = "jp.example.com",
                port = 443,
                rawUri = "vless://uuid@jp.example.com:443#JP-01",
                singBoxOutboundJson = "{\"type\":\"vless\"}",
                subscriptionUrl = "https://sub.example.com/clash.yaml",
                isDefault = true,
                lastLatencyMs = 88
            )
        ),
        accounts = listOf(
            BackupAccountItem(
                config = AccountConfig(
                    accountId = "acc-1",
                    providerType = ProviderType.ANTIGRAVITY,
                    label = "test@gmail.com",
                    routePolicy = RoutePolicy.SpecificNode("node-1"),
                    credentialKey = "cred_acc-1",
                    sortOrder = 2
                ),
                credential = "{\"refresh_token\":\"1//secret-refresh\"}"
            )
        )
    )

    @Test
    fun encryptAndDecrypt_roundTripsFullPayload() {
        val original = samplePayload()
        val encrypted = BackupCrypto.encrypt(original, "my-strong-pass-123")
        val envelopeText = String(encrypted)
        assertTrue(envelopeText.contains("\"usages-backup\""))
        assertTrue(!envelopeText.contains("secret-refresh"))

        val decrypted = BackupCrypto.decrypt(encrypted, "my-strong-pass-123")
        assertEquals(original, decrypted)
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
