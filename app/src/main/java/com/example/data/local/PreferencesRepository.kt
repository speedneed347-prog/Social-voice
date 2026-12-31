package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import com.example.network.ServerProtocolConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "privatelink_prefs")

enum class ThemeMode { SYSTEM, DARK, LIGHT }
enum class BackgroundMode { NORMAL, ALWAYS_CONNECTED }

class PreferencesRepository(private val context: Context) {

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        when (prefs[KEY_THEME_MODE]) {
            ThemeMode.LIGHT.name -> ThemeMode.LIGHT
            ThemeMode.DARK.name -> ThemeMode.DARK
            else -> ThemeMode.DARK // Default to calm dark Obsidian Vault aesthetic
        }
    }

    val backgroundMode: Flow<BackgroundMode> = context.dataStore.data.map { prefs ->
        if (prefs[KEY_BACKGROUND_MODE] == BackgroundMode.ALWAYS_CONNECTED.name) {
            BackgroundMode.ALWAYS_CONNECTED
        } else {
            BackgroundMode.NORMAL
        }
    }

    val warnOnKeyChange: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_WARN_ON_KEY_CHANGE] ?: true
    }

    val protocolConfig: Flow<ServerProtocolConfig> = context.dataStore.data.map { prefs ->
        ServerProtocolConfig(
            baseUrl = prefs[KEY_SERVER_URL]?.takeIf { it.isNotBlank() }
                ?: BuildConfig.SIGNALING_SERVER_URL,
            isProtocolConfigured = prefs[KEY_PROTOCOL_CONFIGURED] ?: false,
            healthPath = prefs[KEY_HEALTH_PATH] ?: "",
            webSocketPath = prefs[KEY_WS_PATH] ?: "",
            registerPath = prefs[KEY_REGISTER_PATH] ?: "",
            lookupPath = prefs[KEY_LOOKUP_PATH] ?: "",
            preKeyBundlePath = prefs[KEY_PREKEY_PATH] ?: "",
            chatRequestPath = prefs[KEY_CHAT_REQUEST_PATH] ?: "",
            respondRequestPath = prefs[KEY_RESPOND_REQUEST_PATH] ?: "",
            blockPath = prefs[KEY_BLOCK_PATH] ?: "",
            authHeaderName = prefs[KEY_AUTH_HEADER] ?: "",
            offerEventName = prefs[KEY_OFFER_EVENT] ?: "",
            answerEventName = prefs[KEY_ANSWER_EVENT] ?: "",
            iceEventName = prefs[KEY_ICE_EVENT] ?: "",
            chatRequestEventName = prefs[KEY_REQ_EVENT] ?: "",
            presenceEventName = prefs[KEY_PRESENCE_EVENT] ?: ""
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setBackgroundMode(mode: BackgroundMode) {
        context.dataStore.edit { it[KEY_BACKGROUND_MODE] = mode.name }
    }

    suspend fun setWarnOnKeyChange(enabled: Boolean) {
        context.dataStore.edit { it[KEY_WARN_ON_KEY_CHANGE] = enabled }
    }

    suspend fun saveProtocolConfig(config: ServerProtocolConfig) {
        context.dataStore.edit { prefs ->
            prefs[KEY_SERVER_URL] = config.baseUrl.trim().trimEnd('/')
            prefs[KEY_PROTOCOL_CONFIGURED] = config.isProtocolConfigured
            prefs[KEY_HEALTH_PATH] = config.healthPath.trim()
            prefs[KEY_WS_PATH] = config.webSocketPath.trim()
            prefs[KEY_REGISTER_PATH] = config.registerPath.trim()
            prefs[KEY_LOOKUP_PATH] = config.lookupPath.trim()
            prefs[KEY_PREKEY_PATH] = config.preKeyBundlePath.trim()
            prefs[KEY_CHAT_REQUEST_PATH] = config.chatRequestPath.trim()
            prefs[KEY_RESPOND_REQUEST_PATH] = config.respondRequestPath.trim()
            prefs[KEY_BLOCK_PATH] = config.blockPath.trim()
            prefs[KEY_AUTH_HEADER] = config.authHeaderName.trim()
            prefs[KEY_OFFER_EVENT] = config.offerEventName.trim()
            prefs[KEY_ANSWER_EVENT] = config.answerEventName.trim()
            prefs[KEY_ICE_EVENT] = config.iceEventName.trim()
            prefs[KEY_REQ_EVENT] = config.chatRequestEventName.trim()
            prefs[KEY_PRESENCE_EVENT] = config.presenceEventName.trim()
        }
    }

    suspend fun clearAll() {
        context.dataStore.edit { it.clear() }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_BACKGROUND_MODE = stringPreferencesKey("background_mode")
        private val KEY_WARN_ON_KEY_CHANGE = booleanPreferencesKey("warn_on_key_change")
        private val KEY_SERVER_URL = stringPreferencesKey("server_base_url")
        private val KEY_PROTOCOL_CONFIGURED = booleanPreferencesKey("protocol_configured")
        private val KEY_HEALTH_PATH = stringPreferencesKey("health_path")
        private val KEY_WS_PATH = stringPreferencesKey("ws_path")
        private val KEY_REGISTER_PATH = stringPreferencesKey("register_path")
        private val KEY_LOOKUP_PATH = stringPreferencesKey("lookup_path")
        private val KEY_PREKEY_PATH = stringPreferencesKey("prekey_path")
        private val KEY_CHAT_REQUEST_PATH = stringPreferencesKey("chat_request_path")
        private val KEY_RESPOND_REQUEST_PATH = stringPreferencesKey("respond_request_path")
        private val KEY_BLOCK_PATH = stringPreferencesKey("block_path")
        private val KEY_AUTH_HEADER = stringPreferencesKey("auth_header")
        private val KEY_OFFER_EVENT = stringPreferencesKey("offer_event")
        private val KEY_ANSWER_EVENT = stringPreferencesKey("answer_event")
        private val KEY_ICE_EVENT = stringPreferencesKey("ice_event")
        private val KEY_REQ_EVENT = stringPreferencesKey("req_event")
        private val KEY_PRESENCE_EVENT = stringPreferencesKey("presence_event")
    }
}
