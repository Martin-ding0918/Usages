package com.usages.app.core.backup

import com.usages.app.core.model.AccountConfig
import com.usages.app.core.model.AppSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupAccountItem(
    val config: AccountConfig,
    val credential: String
)

@Serializable
data class UsagesBackupPayload(
    val exportedAtEpochMs: Long,
    val appVersion: String,
    val settings: AppSettings,
    val accounts: List<BackupAccountItem>,
    val ignoredAccountCount: Int = 0
)

@Serializable
data class EncryptedBackupEnvelope(
    val format: String = FORMAT_MAGIC,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val kdf: String = KDF_ALGORITHM,
    val iterations: Int = DEFAULT_ITERATIONS,
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String
) {
    companion object {
        const val FORMAT_MAGIC = "usages-backup"
        const val CURRENT_SCHEMA_VERSION = 2
        const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
        const val DEFAULT_ITERATIONS = 120_000
    }
}

object BackupCrypto {

    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    const val MIN_PASSPHRASE_LENGTH = 6

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encrypt(payload: UsagesBackupPayload, passphrase: String): ByteArray {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "备份密码长度至少需要 $MIN_PASSPHRASE_LENGTH 位"
        }

        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }

        val key = deriveKey(passphrase.toCharArray(), salt, EncryptedBackupEnvelope.DEFAULT_ITERATIONS)
        val plainBytes = json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(EncryptedBackupEnvelope.FORMAT_MAGIC.toByteArray(StandardCharsets.UTF_8))
        val cipherBytes = cipher.doFinal(plainBytes)

        val envelope = EncryptedBackupEnvelope(
            saltBase64 = Base64.getEncoder().encodeToString(salt),
            ivBase64 = Base64.getEncoder().encodeToString(iv),
            ciphertextBase64 = Base64.getEncoder().encodeToString(cipherBytes)
        )
        return json.encodeToString(envelope).toByteArray(StandardCharsets.UTF_8)
    }

    fun decrypt(rawBytes: ByteArray, passphrase: String): UsagesBackupPayload {
        require(passphrase.isNotEmpty()) { "请输入备份密码" }
        val rawText = String(rawBytes, StandardCharsets.UTF_8).trim()
        val envelope = runCatching {
            json.decodeFromString<EncryptedBackupEnvelope>(rawText)
        }.getOrElse {
            throw IllegalArgumentException("无法识别的备份文件格式，请选择有效的 .usages 备份文件")
        }

        if (envelope.format != EncryptedBackupEnvelope.FORMAT_MAGIC) {
            throw IllegalArgumentException("备份文件头不匹配，不是有效的 Usages 备份")
        }
        if (envelope.schemaVersion > EncryptedBackupEnvelope.CURRENT_SCHEMA_VERSION) {
            throw IllegalArgumentException("该备份文件来自更新版本的 Usages，请先升级 App 后再导入")
        }
        if (envelope.iterations < 10_000 || envelope.iterations > 1_000_000) {
            throw IllegalArgumentException("备份文件加密参数异常")
        }

        val salt = runCatching { Base64.getDecoder().decode(envelope.saltBase64) }
            .getOrElse { throw IllegalArgumentException("备份文件已损坏（盐值无效）") }
        val iv = runCatching { Base64.getDecoder().decode(envelope.ivBase64) }
            .getOrElse { throw IllegalArgumentException("备份文件已损坏（IV 无效）") }
        val cipherBytes = runCatching { Base64.getDecoder().decode(envelope.ciphertextBase64) }
            .getOrElse { throw IllegalArgumentException("备份文件已损坏（密文无效）") }

        val key = deriveKey(passphrase.toCharArray(), salt, envelope.iterations)
        val plainBytes = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(envelope.format.toByteArray(StandardCharsets.UTF_8))
            cipher.doFinal(cipherBytes)
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("备份密码错误或文件已被篡改")
        } catch (_: Exception) {
            throw IllegalArgumentException("解密失败，请检查密码是否正确")
        }

        return runCatching {
            decodePayload(String(plainBytes, StandardCharsets.UTF_8), envelope.schemaVersion)
        }.getOrElse {
            throw IllegalArgumentException("解密成功但备份内容解析失败", it)
        }
    }

    internal fun decodePayload(rawJson: String, schemaVersion: Int): UsagesBackupPayload = when (schemaVersion) {
        1 -> decodeLegacyPayload(rawJson)
        EncryptedBackupEnvelope.CURRENT_SCHEMA_VERSION -> json.decodeFromString(rawJson)
        else -> throw IllegalArgumentException("不支持的备份版本")
    }

    private fun decodeLegacyPayload(rawJson: String): UsagesBackupPayload {
        val root = json.parseToJsonElement(rawJson).jsonObject
        var ignoredAccountCount = 0
        val accounts = root["accounts"]?.jsonArray.orEmpty().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val config = item["config"] as? JsonObject ?: return@mapNotNull null
            val provider = (config["providerType"] as? JsonPrimitive)?.contentOrNull
            if (provider == "ANTIGRAVITY") {
                ignoredAccountCount++
                return@mapNotNull null
            }
            BackupAccountItem(
                config = json.decodeFromJsonElement<AccountConfig>(config),
                credential = item["credential"]?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("账号凭证缺失")
            )
        }
        return UsagesBackupPayload(
            exportedAtEpochMs = root.getValue("exportedAtEpochMs").jsonPrimitive.long,
            appVersion = root.getValue("appVersion").jsonPrimitive.content,
            settings = json.decodeFromJsonElement(root.getValue("settings")),
            accounts = accounts,
            ignoredAccountCount = ignoredAccountCount
        )
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(EncryptedBackupEnvelope.KDF_ALGORITHM)
            val encoded = factory.generateSecret(spec).encoded
            SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
