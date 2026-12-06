package id.sodium.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import id.sodium.android.agent.AgentChatMessage
import id.sodium.android.agent.AgentHistory
import id.sodium.android.agent.AgentMemory
import id.sodium.android.agent.MemoryEntry
import id.sodium.android.model.DownloadJson
import id.sodium.android.model.DownloadRecord
import id.sodium.android.model.Service
import id.sodium.android.model.ServiceJson
import id.sodium.android.model.Services
import id.sodium.android.webview.Adblock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sodium_settings",
)

/**
 * All persisted Sodium settings, in one DataStore.
 *
 * Services are stored as one JSON string (`services_json`, see
 * [ServiceJson]) — the list is the source of truth for order, pin,
 * enabled and per-service zoom. v0.1.0 only kept an enabled-ids set;
 * on first read after the upgrade that set is used to seed the list
 * (a service the user had disabled stays disabled), then the JSON
 * takes over. A corrupt/empty JSON re-seeds the 5 defaults.
 */
class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    private object PreferencesKeys {
        val enabledServiceIds = stringSetPreferencesKey("enabled_service_ids")
        val servicesJson = stringPreferencesKey("services_json")
        val notificationsEnabled = booleanPreferencesKey("notifications_enabled")
        val lastServiceId = stringPreferencesKey("last_service_id")
        val notificationPermissionAsked =
            booleanPreferencesKey("notification_permission_asked")
        val showNames = booleanPreferencesKey("show_names")
        val iconSizePx = intPreferencesKey("icon_size_px")
        val muteUntilMs = longPreferencesKey("mute_until_ms")
        val pinSalt = stringPreferencesKey("pin_salt")
        val pinHash = stringPreferencesKey("pin_hash")
        val downloadsJson = stringPreferencesKey("downloads_json")
        // Auto-update (v0.2.0): checked at most once a day on app
        // start, only when the toggle is on (default ON). Never
        // nags when up to date, never downloads without a tap.
        val autoUpdateEnabled = booleanPreferencesKey("auto_update_enabled")
        val updateLastCheck = longPreferencesKey("update_last_check")
        // Temporary downloads (v0.2.0): files live in the app cache
        // and are auto-deleted after being opened (on next app start)
        // or after 12 hours. Default ON; the user can keep files by
        // turning this off (or with "Simpan ke Unduhan").
        val autoDeleteDownloads = booleanPreferencesKey("auto_delete_downloads")
        // Adblock (desktop: sodium.ytAdblock*). Global default ON like
        // desktop; per-service opt-in lives on Service.adblock.
        val adblockEnabled = booleanPreferencesKey("adblock_enabled")
        val adblockScript = stringPreferencesKey("adblock_script")
        val adblockVersion = stringPreferencesKey("adblock_version")
        val adblockLastCheck = longPreferencesKey("adblock_last_check")
        // AI Agent (desktop: sodium.agent.*). Secrets are stored
        // ENCRYPTED (AndroidKeyStore, see SecretCodec) — never plaintext.
        val agentEnabled = booleanPreferencesKey("agent_enabled")
        val agentApiBase = stringPreferencesKey("agent_api_base")
        val agentApiKeyEnc = stringPreferencesKey("agent_api_key_enc")
        val agentModel = stringPreferencesKey("agent_model")
        val agentTgTokenEnc = stringPreferencesKey("agent_tg_token_enc")
        val agentTgChatId = stringPreferencesKey("agent_tg_chat_id")
        val agentMemoriesJson = stringPreferencesKey("agent_memories_json")
        val agentHistoryJson = stringPreferencesKey("agent_history_json")
        val tgOffset = longPreferencesKey("tg_offset")
        /**
         * Onboarding flag (v0.2.0 fix, user report 2026-12-06): true once
         * the user has added his first service or explicitly tapped
         * "Lewati" in the picker. A fresh install must start EMPTY —
         * the 5 v0.1.0 defaults were seeded without the user choosing
         * them. Only a v0.1.0 upgrade (legacy signals present, see
         * [services]) may seed the old 5.
         */
        val onboardingCompleted = booleanPreferencesKey("onboarding_completed")
    }

    val services: Flow<List<Service>> = dataStore.data.map { preferences ->
        val storedJson = preferences[PreferencesKeys.servicesJson]
        if (storedJson != null) {
            // Stored list wins, even when empty (user deleted everything).
            ServiceJson.decode(storedJson)
        } else if (preferences[PreferencesKeys.onboardingCompleted] == true) {
            // User finished onboarding (added a service, skipped, or
            // cleared all) — stay exactly as he left it: empty.
            emptyList()
        } else if (isLegacyV010User(preferences)) {
            // Upgrade from v0.1.0: that build wrote an enabled-ids set,
            // a last service, or the notification-permission flag the
            // first time it ran, so those keys prove a real v0.1.0 user
            // with sessions worth keeping. Seed the 5 defaults,
            // honouring the v0.1.0 enabled set if one was stored.
            val enabledIds = preferences[PreferencesKeys.enabledServiceIds]
                ?: Services.defaults.map { it.id }.toSet()
            Services.defaults.map { it.copy(enabled = it.id in enabledIds) }
        } else {
            // Truly fresh install: NO pre-filled services. The user
            // adds his own via the picker; Welcome shows instead.
            emptyList()
        }
    }

    /**
     * True when this DataStore was written by v0.1.0 (which never wrote
     * `services_json` or `onboarding_completed`, but did write one of
     * these three keys on first run). A fresh v0.2.0 install has none
     * of them, so it starts empty instead of being seeded.
     */
    private fun isLegacyV010User(preferences: Preferences): Boolean =
        preferences[PreferencesKeys.enabledServiceIds] != null ||
            preferences[PreferencesKeys.lastServiceId] != null ||
            preferences[PreferencesKeys.notificationPermissionAsked] == true

    val onboardingCompleted: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.onboardingCompleted] ?: false
    }

    /** Legacy v0.1.0 enabled set — only used to seed [services] above. */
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

    /** Desktop `sodium.showNames` — service name under the rail icon. Default off. */
    val showNames: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.showNames] ?: false
    }

    /** Desktop `sodium.iconSize` — 48 (normal) or 36 (small). Default 48. */
    val iconSizePx: Flow<Int> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.iconSizePx] ?: 48
    }

    /** Mute deadline epoch-ms (0 = off, Long.MAX_VALUE = until turned off). */
    val muteUntilMs: Flow<Long> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.muteUntilMs] ?: 0L
    }

    val pinSalt: Flow<String?> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.pinSalt]
    }

    val pinHash: Flow<String?> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.pinHash]
    }

    val downloads: Flow<List<DownloadRecord>> = dataStore.data.map { preferences ->
        DownloadJson.decode(preferences[PreferencesKeys.downloadsJson])
    }

    /** "Periksa update otomatis" — default ON. */
    val autoUpdateEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.autoUpdateEnabled] ?: true
    }

    /** Epoch-ms of the last update check (manual or automatic). */
    val updateLastCheck: Flow<Long> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.updateLastCheck] ?: 0L
    }

    /** "Hapus unduhan otomatis setelah dibuka" — default ON. */
    val autoDeleteDownloads: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.autoDeleteDownloads] ?: true
    }

    suspend fun setAutoDeleteDownloads(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.autoDeleteDownloads] = enabled
        }
    }

    suspend fun setAutoUpdateEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.autoUpdateEnabled] = enabled
        }
    }

    suspend fun setUpdateLastCheck(nowMs: Long) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.updateLastCheck] = nowMs
        }
    }

    /** Global Adblock switch — default ON, like desktop. */
    val adblockEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.adblockEnabled] ?: true
    }

    /** Downloaded adblock script (empty = use the bundled v1.1.0). */
    val adblockScript: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.adblockScript] ?: ""
    }

    val adblockVersion: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.adblockVersion] ?: Adblock.VERSION
    }

    val adblockLastCheck: Flow<Long> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.adblockLastCheck] ?: 0L
    }

    suspend fun saveServices(services: List<Service>) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.servicesJson] = ServiceJson.encode(services)
        }
    }

    /** Mark onboarding done: user added a service, skipped, or cleared all. */
    suspend fun setOnboardingCompleted() {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.onboardingCompleted] = true
        }
    }

    suspend fun setServiceEnabled(id: String, enabled: Boolean) {
        dataStore.edit { preferences ->
            val storedJson = preferences[PreferencesKeys.servicesJson]
            if (storedJson != null) {
                val stored = ServiceJson.decode(storedJson)
                preferences[PreferencesKeys.servicesJson] = ServiceJson.encode(
                    stored.map { if (it.id == id) it.copy(enabled = enabled) else it },
                )
            } else {
                val current = preferences[PreferencesKeys.enabledServiceIds]
                    ?: Services.defaults.map { it.id }.toSet()
                preferences[PreferencesKeys.enabledServiceIds] =
                    if (enabled) current + id else current - id
            }
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.notificationsEnabled] = enabled
        }
    }

    suspend fun setLastServiceId(id: String?) {
        dataStore.edit { preferences ->
            if (id == null) {
                preferences.remove(PreferencesKeys.lastServiceId)
            } else {
                preferences[PreferencesKeys.lastServiceId] = id
            }
        }
    }

    suspend fun setNotificationPermissionAsked() {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.notificationPermissionAsked] = true
        }
    }

    suspend fun setShowNames(show: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.showNames] = show }
    }

    suspend fun setIconSizePx(px: Int) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.iconSizePx] = px }
    }

    suspend fun setMuteUntilMs(untilMs: Long) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.muteUntilMs] = untilMs }
    }

    suspend fun setPin(salt: String?, hash: String?) {
        dataStore.edit { preferences ->
            if (salt == null || hash == null) {
                preferences.remove(PreferencesKeys.pinSalt)
                preferences.remove(PreferencesKeys.pinHash)
            } else {
                preferences[PreferencesKeys.pinSalt] = salt
                preferences[PreferencesKeys.pinHash] = hash
            }
        }
    }

    suspend fun saveDownloads(records: List<DownloadRecord>) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.downloadsJson] = DownloadJson.encode(records)
        }
    }

    suspend fun setAdblockEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.adblockEnabled] = enabled
        }
    }

    /** Store a downloaded script ("" clears back to the bundled copy). */
    suspend fun saveAdblockScript(script: String, version: String) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.adblockScript] = script
            preferences[PreferencesKeys.adblockVersion] = version
            preferences[PreferencesKeys.adblockLastCheck] = System.currentTimeMillis()
        }
    }

    suspend fun setAdblockLastCheck(nowMs: Long) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.adblockLastCheck] = nowMs
        }
    }

    // --- AI Agent ---

    val agentEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.agentEnabled] ?: false
    }

    val agentApiBase: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.agentApiBase] ?: ""
    }

    /** Encrypted LLM API key (empty = not set). Never log this value. */
    val agentApiKeyEnc: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.agentApiKeyEnc] ?: ""
    }

    val agentModel: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.agentModel] ?: ""
    }

    /** Encrypted Telegram bot token (empty = not set). Never log this value. */
    val agentTgTokenEnc: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.agentTgTokenEnc] ?: ""
    }

    /** Owner chat id bound on first /start ("" = not bound yet). */
    val agentTgChatId: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.agentTgChatId] ?: ""
    }

    val agentMemories: Flow<List<MemoryEntry>> = dataStore.data.map { preferences ->
        AgentMemory.decode(preferences[PreferencesKeys.agentMemoriesJson])
    }

    val agentHistoryJson: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.agentHistoryJson] ?: ""
    }

    val tgOffset: Flow<Long> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.tgOffset] ?: 0L
    }

    suspend fun setAgentEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.agentEnabled] = enabled }
    }

    suspend fun setAgentApiBase(base: String) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.agentApiBase] = base.trim() }
    }

    suspend fun setAgentApiKeyEnc(encrypted: String) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.agentApiKeyEnc] = encrypted }
    }

    suspend fun setAgentModel(model: String) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.agentModel] = model.trim() }
    }

    suspend fun setAgentTgTokenEnc(encrypted: String) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.agentTgTokenEnc] = encrypted }
    }

    suspend fun setAgentTgChatId(chatId: String) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.agentTgChatId] = chatId }
    }

    suspend fun saveAgentMemories(memories: List<MemoryEntry>) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.agentMemoriesJson] = AgentMemory.encode(memories)
        }
    }

    suspend fun saveAgentHistory(messages: List<AgentChatMessage>) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.agentHistoryJson] = AgentHistory.encode(messages)
        }
    }

    suspend fun setTgOffset(offset: Long) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.tgOffset] = offset }
    }
}
