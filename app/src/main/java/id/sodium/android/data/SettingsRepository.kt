package id.sodium.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import id.sodium.android.model.Services
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sodium_settings",
)

class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    private object PreferencesKeys {
        val enabledServiceIds = stringSetPreferencesKey("enabled_service_ids")
        val notificationsEnabled = booleanPreferencesKey("notifications_enabled")
        val lastServiceId = stringPreferencesKey("last_service_id")
        val notificationPermissionAsked =
            booleanPreferencesKey("notification_permission_asked")
    }

    val enabledServiceIds: Flow<Set<String>> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.enabledServiceIds]
            ?: Services.defaults.map { it.id }.toSet()
    }

    val notificationsEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.notificationsEnabled] ?: true
    }

    val lastServiceId: Flow<String?> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.lastServiceId]
    }

    val notificationPermissionAsked: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.notificationPermissionAsked] ?: false
    }

    suspend fun setServiceEnabled(id: String, enabled: Boolean) {
        dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.enabledServiceIds]
                ?: Services.defaults.map { it.id }.toSet()
            preferences[PreferencesKeys.enabledServiceIds] = if (enabled) {
                current + id
            } else {
                current - id
            }
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.notificationsEnabled] = enabled
        }
    }

    suspend fun setLastServiceId(id: String) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.lastServiceId] = id
        }
    }

    suspend fun setNotificationPermissionAsked() {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.notificationPermissionAsked] = true
        }
    }
}
