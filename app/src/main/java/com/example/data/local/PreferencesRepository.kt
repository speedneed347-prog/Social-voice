package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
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
            else -> ThemeMode.DARK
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

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setBackgroundMode(mode: BackgroundMode) {
        context.dataStore.edit { it[KEY_BACKGROUND_MODE] = mode.name }
    }

    suspend fun setWarnOnKeyChange(enabled: Boolean) {
        context.dataStore.edit { it[KEY_WARN_ON_KEY_CHANGE] = enabled }
    }

    suspend fun clearAll() {
        context.dataStore.edit { it.clear() }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_BACKGROUND_MODE = stringPreferencesKey("background_mode")
        private val KEY_WARN_ON_KEY_CHANGE = booleanPreferencesKey("warn_on_key_change")
    }
}
