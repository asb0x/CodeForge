package io.codeforge.android.core.git

import android.content.Context
import android.util.Base64
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class GitCredentials(
    val username: String,
    val token: String,
)

/**
 * Stores Git personal access tokens encrypted with Google Tink AEAD backed by Android Keystore.
 */
@Singleton
class GitCredentialStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: CodeForgeDispatchers,
) {
    private val aead: Aead by lazy {
        AeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(context, "codeforge_git_keyset", "codeforge_git_prefs")
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri("android-keystore://codeforge_git_master_key")
            .build()
            .keysetHandle
            .getPrimitive(com.google.crypto.tink.RegistryConfiguration.get(), Aead::class.java)
    }

    private val credsFile: File
        get() = File(context.filesDir, "git_creds.enc")

    suspend fun save(credentials: GitCredentials) = withContext(dispatchers.io) {
        val payload = "${credentials.username}\n${credentials.token}".toByteArray(Charsets.UTF_8)
        val encrypted = aead.encrypt(payload, ASSOCIATED_DATA)
        credsFile.writeText(Base64.encodeToString(encrypted, Base64.NO_WRAP), Charsets.UTF_8)
    }

    suspend fun load(): GitCredentials? = withContext(dispatchers.io) {
        if (!credsFile.exists()) return@withContext null
        runCatching {
            val cipher = Base64.decode(credsFile.readText(Charsets.UTF_8), Base64.NO_WRAP)
            val plain = aead.decrypt(cipher, ASSOCIATED_DATA).toString(Charsets.UTF_8)
            val lines = plain.split('\n', limit = 2)
            if (lines.size == 2) GitCredentials(lines[0], lines[1]) else null
        }.getOrNull()
    }

    suspend fun clear() = withContext(dispatchers.io) {
        credsFile.delete()
        Unit
    }

    companion object {
        private val ASSOCIATED_DATA = "codeforge.git.credentials".toByteArray(Charsets.UTF_8)
    }
}
