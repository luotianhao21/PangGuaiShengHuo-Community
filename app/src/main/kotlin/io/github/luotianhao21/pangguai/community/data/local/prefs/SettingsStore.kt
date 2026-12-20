package io.github.luotianhao21.pangguai.community.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.luotianhao21.pangguai.community.core.id.IdGenerator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Non-secret user preferences. Tokens never live here (see `KeystoreSessionStore`). */
data class UserSettings(
    val serverBaseUrl: String,
    val syncEnabled: Boolean,
    val themeMode: String,
    val installId: String,
    val lastSyncAtMillis: Long?,
    val deviceStateTtlMillis: Long,
    val notifyOnDeviceIdle: Boolean,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "pangguai_settings")

class SettingsStore(
    private val context: Context,
    private val idGenerator: IdGenerator,
    private val defaultBaseUrl: String,
) {
    val settings: Flow<UserSettings> = context.dataStore.data.map { prefs -> prefs.toSettings() }

    suspend fun current(): UserSettings = settings.first()

    /** A stable per-install id used as the HLC device id and the server device key. */
    suspend fun installId(): String {
        ensureInstallId()
        return (settings.first()).installId
    }

    suspend fun ensureInstallId() {
        context.dataStore.edit { prefs ->
            if (prefs[KEY_INSTALL_ID].isNullOrBlank()) {
                prefs[KEY_INSTALL_ID] = "android-" + idGenerator.newId().replace("-", "").take(12)
            }
        }
    }

    suspend fun setServerBaseUrl(url: String) = context.dataStore.edit { prefs ->
        prefs[KEY_SERVER_URL] = url
    }

    suspend fun setSyncEnabled(enabled: Boolean) = context.dataStore.edit { prefs ->
        prefs[KEY_SYNC_ENABLED] = enabled
    }

    suspend fun setThemeMode(mode: String) = context.dataStore.edit { prefs ->
        prefs[KEY_THEME_MODE] = mode
    }

    suspend fun setLastSyncAt(millis: Long) = context.dataStore.edit { prefs ->
        prefs[KEY_LAST_SYNC_AT] = millis
    }

    suspend fun setNotifyOnDeviceIdle(enabled: Boolean) = context.dataStore.edit { prefs ->
        prefs[KEY_NOTIFY_IDLE] = enabled
    }

    private fun Preferences.toSettings(): UserSettings = UserSettings(
        serverBaseUrl = this[KEY_SERVER_URL] ?: defaultBaseUrl,
        syncEnabled = this[KEY_SYNC_ENABLED] ?: true,
        themeMode = this[KEY_THEME_MODE] ?: "system",
        installId = this[KEY_INSTALL_ID] ?: "",
        lastSyncAtMillis = this[KEY_LAST_SYNC_AT],
        deviceStateTtlMillis = this[KEY_DEVICE_TTL] ?: DEFAULT_TTL_MILLIS,
        notifyOnDeviceIdle = this[KEY_NOTIFY_IDLE] ?: false,
    )

    companion object {
        const val DEFAULT_TTL_MILLIS = 30_000L
        private val KEY_SERVER_URL = stringPreferencesKey("server_base_url")
        private val KEY_SYNC_ENABLED = booleanPreferencesKey("sync_enabled")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_INSTALL_ID = stringPreferencesKey("install_id")
        private val KEY_LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        private val KEY_DEVICE_TTL = longPreferencesKey("device_state_ttl_millis")
        private val KEY_NOTIFY_IDLE = booleanPreferencesKey("notify_on_device_idle")
    }
}
