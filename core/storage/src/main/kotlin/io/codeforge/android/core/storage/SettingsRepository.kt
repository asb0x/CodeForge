package io.codeforge.android.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "codeforge_settings",
)

data class UserSettings(
    val themeKey: String = "catppuccin_mocha",
    val editorFontSizeSp: Float = 14f,
    val ligaturesEnabled: Boolean = true,
    val tabWidth: Int = 4,
    val autoSaveEnabled: Boolean = true,
    val wordWrapEnabled: Boolean = false,
    val runTimeoutSeconds: Int = 30,
    val preferTermuxRunner: Boolean = false,
    val gitUserName: String = "",
    val gitUserEmail: String = "",
    val lastProjectUri: String? = null,
    val onboardingCompleted: Boolean = false,
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val THEME = stringPreferencesKey("theme_key")
        val FONT_SIZE = floatPreferencesKey("editor_font_size_sp")
        val LIGATURES = booleanPreferencesKey("ligatures_enabled")
        val TAB_WIDTH = intPreferencesKey("tab_width")
        val AUTO_SAVE = booleanPreferencesKey("auto_save_enabled")
        val WORD_WRAP = booleanPreferencesKey("word_wrap_enabled")
        val RUN_TIMEOUT = intPreferencesKey("run_timeout_seconds")
        val PREFER_TERMUX = booleanPreferencesKey("prefer_termux_runner")
        val GIT_NAME = stringPreferencesKey("git_user_name")
        val GIT_EMAIL = stringPreferencesKey("git_user_email")
        val LAST_PROJECT_URI = stringPreferencesKey("last_project_uri")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_completed")
    }

    val settings: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        UserSettings(
            themeKey = prefs[Keys.THEME] ?: "catppuccin_mocha",
            editorFontSizeSp = (prefs[Keys.FONT_SIZE] ?: 14f).coerceIn(10f, 24f),
            ligaturesEnabled = prefs[Keys.LIGATURES] ?: true,
            tabWidth = (prefs[Keys.TAB_WIDTH] ?: 4).coerceIn(2, 8),
            autoSaveEnabled = prefs[Keys.AUTO_SAVE] ?: true,
            wordWrapEnabled = prefs[Keys.WORD_WRAP] ?: false,
            runTimeoutSeconds = (prefs[Keys.RUN_TIMEOUT] ?: 30).coerceIn(5, 300),
            preferTermuxRunner = prefs[Keys.PREFER_TERMUX] ?: false,
            gitUserName = prefs[Keys.GIT_NAME] ?: "",
            gitUserEmail = prefs[Keys.GIT_EMAIL] ?: "",
            lastProjectUri = prefs[Keys.LAST_PROJECT_URI],
            onboardingCompleted = prefs[Keys.ONBOARDING_DONE] ?: false,
        )
    }

    suspend fun setThemeKey(key: String) {
        context.settingsDataStore.edit { it[Keys.THEME] = key }
    }

    suspend fun setEditorFontSizeSp(sizeSp: Float) {
        context.settingsDataStore.edit { it[Keys.FONT_SIZE] = sizeSp.coerceIn(10f, 24f) }
    }

    suspend fun setLigaturesEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.LIGATURES] = enabled }
    }

    suspend fun setTabWidth(width: Int) {
        context.settingsDataStore.edit { it[Keys.TAB_WIDTH] = width.coerceIn(2, 8) }
    }

    suspend fun setAutoSaveEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_SAVE] = enabled }
    }

    suspend fun setWordWrapEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.WORD_WRAP] = enabled }
    }

    suspend fun setRunTimeoutSeconds(seconds: Int) {
        context.settingsDataStore.edit { it[Keys.RUN_TIMEOUT] = seconds.coerceIn(5, 300) }
    }

    suspend fun setPreferTermuxRunner(prefer: Boolean) {
        context.settingsDataStore.edit { it[Keys.PREFER_TERMUX] = prefer }
    }

    suspend fun setGitIdentity(name: String, email: String) {
        context.settingsDataStore.edit {
            it[Keys.GIT_NAME] = name.trim()
            it[Keys.GIT_EMAIL] = email.trim()
        }
    }

    suspend fun setLastProjectUri(uri: String?) {
        context.settingsDataStore.edit {
            if (uri == null) it.remove(Keys.LAST_PROJECT_URI) else it[Keys.LAST_PROJECT_URI] = uri
            it[Keys.ONBOARDING_DONE] = true
        }
    }
}
