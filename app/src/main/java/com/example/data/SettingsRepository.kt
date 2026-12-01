package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.castSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "airbridge_settings"
)

class SettingsRepository(private val context: Context) {

    companion object {
        const val DEFAULT_DEVICE_NAME = "华为智慧屏 · AirBridge"
        private val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
    }

    val deviceNameFlow: Flow<String> = context.castSettingsDataStore.data.map { prefs ->
        prefs[KEY_DEVICE_NAME]?.takeIf { it.isNotBlank() } ?: DEFAULT_DEVICE_NAME
    }

    suspend fun updateDeviceName(newName: String) {
        val sanitized = newName.trim().take(28).ifEmpty { DEFAULT_DEVICE_NAME }
        context.castSettingsDataStore.edit { prefs ->
            prefs[KEY_DEVICE_NAME] = sanitized
        }
    }
}
