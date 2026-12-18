package io.codeforge.android.core.ai.security

import android.content.Context
import java.util.Base64
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android Keystore-backed AES-256-GCM vault for AI provider API keys.
 * Mirrors [io.codeforge.android.core.git.GitCredentialStore] and never logs key material.
 */
@Singleton
class AiApiKeyVault private constructor(
    private val keysFileProvider: () -> File,
    private val aeadProvider: () -> Aead,
    private val dispatchers: CodeForgeDispatchers,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        dispatchers: CodeForgeDispatchers,
    ) : this(
        keysFileProvider = { File(context.filesDir, "ai_keys.enc") },
        aeadProvider = {
            AeadConfig.register()
            AndroidKeysetManager.Builder()
                .withSharedPref(context, "codeforge_ai_keyset", "codeforge_ai_prefs")
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri("android-keystore://codeforge_ai_master_key")
                .build()
                .keysetHandle
                .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        },
        dispatchers = dispatchers,
    )

    internal constructor(
        storageFile: File,
        aead: Aead,
        dispatchers: CodeForgeDispatchers,
    ) : this(
        keysFileProvider = { storageFile },
        aeadProvider = { aead },
        dispatchers = dispatchers,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val aead: Aead by lazy(aeadProvider)

    suspend fun saveKey(providerId: String, apiKey: String) = withContext(dispatchers.io) {
        val current = loadAllInternal().toMutableMap()
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            current.remove(providerId)
        } else {
            current[providerId] = trimmed
        }
        persistInternal(current)
    }

    suspend fun getKey(providerId: String): String? = withContext(dispatchers.io) {
        loadAllInternal()[providerId]
    }

    suspend fun hasKey(providerId: String): Boolean = withContext(dispatchers.io) {
        !loadAllInternal()[providerId].isNullOrBlank()
    }

    suspend fun deleteKey(providerId: String) = withContext(dispatchers.io) {
        val current = loadAllInternal().toMutableMap()
        if (current.remove(providerId) != null) {
            persistInternal(current)
        }
    }

    suspend fun clearAll() = withContext(dispatchers.io) {
        keysFileProvider().delete()
        Unit
    }

    private fun loadAllInternal(): Map<String, String> {
        val file = keysFileProvider()
        if (!file.exists()) return emptyMap()
        return runCatching {
            val cipher = Base64.getDecoder().decode(file.readText(Charsets.UTF_8))
            val plain = aead.decrypt(cipher, ASSOCIATED_DATA).toString(Charsets.UTF_8)
            json.decodeFromString<Map<String, String>>(plain)
        }.getOrDefault(emptyMap())
    }

    private fun persistInternal(map: Map<String, String>) {
        val file = keysFileProvider()
        file.parentFile?.mkdirs()
        if (map.isEmpty()) {
            file.delete()
            return
        }
        val payload = json.encodeToString(map).toByteArray(Charsets.UTF_8)
        val encrypted = aead.encrypt(payload, ASSOCIATED_DATA)
        file.writeText(Base64.getEncoder().encodeToString(encrypted), Charsets.UTF_8)
    }

    companion object {
        private val ASSOCIATED_DATA = "codeforge.ai.api_keys.v1".toByteArray(Charsets.UTF_8)
    }
}
