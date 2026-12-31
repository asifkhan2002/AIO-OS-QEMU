package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "aio_os_prefs")

data class AppPreferences(
    val languageCode: String = "en", // "en" or "hi"
    val themeMode: String = "dark",  // "dark", "light", "system"
    val audioEnabled: Boolean = true,
    val userNetworkingEnabled: Boolean = true,
    val keepScreenOn: Boolean = true,
    val baseVncPort: Int = 5900,
    val preferKvmIfAvailable: Boolean = true,
    val vncScalingFit: Boolean = true,
    val updateRepo: String = DEFAULT_UPDATE_REPO,
    val autoCheckUpdates: Boolean = true
) {
    companion object {
        const val DEFAULT_UPDATE_REPO = "asifkhan2002/AIO-OS-QEMU"
    }
}

class AppPreferencesRepository(private val context: Context) {
    private object Keys {
        val LANGUAGE = stringPreferencesKey("language_code")
        val THEME = stringPreferencesKey("theme_mode")
        val AUDIO = booleanPreferencesKey("audio_enabled")
        val NETWORK = booleanPreferencesKey("user_networking_enabled")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val BASE_VNC_PORT = intPreferencesKey("base_vnc_port")
        val PREFER_KVM = booleanPreferencesKey("prefer_kvm")
        val VNC_FIT = booleanPreferencesKey("vnc_fit")
        val UPDATE_REPO = stringPreferencesKey("update_repo")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
    }

    val preferences: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        AppPreferences(
            languageCode = prefs[Keys.LANGUAGE] ?: "en",
            themeMode = prefs[Keys.THEME] ?: "dark",
            audioEnabled = prefs[Keys.AUDIO] ?: true,
            userNetworkingEnabled = prefs[Keys.NETWORK] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            baseVncPort = prefs[Keys.BASE_VNC_PORT] ?: 5900,
            preferKvmIfAvailable = prefs[Keys.PREFER_KVM] ?: true,
            vncScalingFit = prefs[Keys.VNC_FIT] ?: true,
            updateRepo = prefs[Keys.UPDATE_REPO].takeUnless { it.isNullOrBlank() }
                ?: AppPreferences.DEFAULT_UPDATE_REPO,
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true
        )
    }

    suspend fun setLanguage(code: String) {
        context.dataStore.edit { it[Keys.LANGUAGE] = code }
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[Keys.THEME] = mode }
    }

    suspend fun setAudioEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUDIO] = enabled }
    }

    suspend fun setNetworkingEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NETWORK] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setBaseVncPort(port: Int) {
        context.dataStore.edit { it[Keys.BASE_VNC_PORT] = port.coerceIn(5900, 5999) }
    }

    suspend fun setPreferKvm(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PREFER_KVM] = enabled }
    }

    suspend fun setVncFit(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VNC_FIT] = enabled }
    }

    suspend fun setUpdateRepo(repo: String) {
        context.dataStore.edit { it[Keys.UPDATE_REPO] = repo.trim() }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }
}
