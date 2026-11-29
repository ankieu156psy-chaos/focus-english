package com.thanhan.focusenglish.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.syncDataStore: DataStore<Preferences> by preferencesDataStore(name = "focus_english_prefs")

/**
 * Persists delta sync cursors and optional Gemini API key locally using DataStore.
 */
class SyncPreferences(private val context: Context) {

    private object Keys {
        val LAST_SYNC_TS = longPreferencesKey("last_sync_ts")
        val LAST_SYNC_STATUS = stringPreferencesKey("last_sync_status")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
    }

    val lastSyncTsFlow: Flow<Long> = context.syncDataStore.data.map { prefs ->
        prefs[Keys.LAST_SYNC_TS] ?: 0L
    }

    val lastSyncStatusFlow: Flow<String> = context.syncDataStore.data.map { prefs ->
        prefs[Keys.LAST_SYNC_STATUS] ?: "Chưa đồng bộ"
    }

    val geminiApiKeyFlow: Flow<String> = context.syncDataStore.data.map { prefs ->
        prefs[Keys.GEMINI_API_KEY] ?: ""
    }

    suspend fun getLastSyncTs(): Long = lastSyncTsFlow.first()

    suspend fun updateSyncState(lastSyncTs: Long, status: String) {
        context.syncDataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_TS] = lastSyncTs
            prefs[Keys.LAST_SYNC_STATUS] = status
        }
    }

    suspend fun setSyncStatus(status: String) {
        context.syncDataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_STATUS] = status
        }
    }

    suspend fun getGeminiApiKey(): String = geminiApiKeyFlow.first()

    suspend fun setGeminiApiKey(apiKey: String) {
        context.syncDataStore.edit { prefs ->
            prefs[Keys.GEMINI_API_KEY] = apiKey.trim()
        }
    }
}
