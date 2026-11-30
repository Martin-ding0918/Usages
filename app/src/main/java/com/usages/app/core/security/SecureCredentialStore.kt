package com.usages.app.core.security

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

private val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "usages_secrets"
)

interface CredentialStore {
    suspend fun saveSecret(key: String, plainText: String)
    suspend fun readSecret(key: String): String?
    suspend fun deleteSecret(key: String)
}

/**
 * Encrypts API keys, coding plan tokens, and OAuth refresh tokens using
 * Google Tink AEAD backed by Android Keystore before persisting to DataStore.
 */
class SecureCredentialStore(private val context: Context) : CredentialStore {

    private val aead: Aead by lazy {
        AeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(context, "usages_tink_keyset", "usages_tink_prefs")
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri("android-keystore://usages_master_key")
            .build()
            .keysetHandle
            .getPrimitive(Aead::class.java)
    }

    override suspend fun saveSecret(key: String, plainText: String) = withContext(Dispatchers.IO) {
        val cipherBytes = aead.encrypt(
            plainText.toByteArray(StandardCharsets.UTF_8),
            key.toByteArray(StandardCharsets.UTF_8)
        )
        val encoded = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        context.secretsDataStore.edit { prefs ->
            prefs[stringPreferencesKey(key)] = encoded
        }
        Unit
    }

    override suspend fun readSecret(key: String): String? = withContext(Dispatchers.IO) {
        val encoded = context.secretsDataStore.data.first()[stringPreferencesKey(key)] ?: return@withContext null
        runCatching {
            val cipherBytes = Base64.decode(encoded, Base64.NO_WRAP)
            val plainBytes = aead.decrypt(cipherBytes, key.toByteArray(StandardCharsets.UTF_8))
            String(plainBytes, StandardCharsets.UTF_8)
        }.onFailure { err ->
            Log.w(TAG, "Failed to decrypt credential for key=$key", err)
        }.getOrNull()
    }

    override suspend fun deleteSecret(key: String) = withContext(Dispatchers.IO) {
        context.secretsDataStore.edit { prefs ->
            prefs.remove(stringPreferencesKey(key))
        }
        Unit
    }

    companion object {
        private const val TAG = "SecureCredentialStore"
    }
}
