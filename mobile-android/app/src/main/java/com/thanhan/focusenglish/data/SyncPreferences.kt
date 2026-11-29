package com.thanhan.focusenglish.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.thanhan.focusenglish.ui.PersistedTimerState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.syncDataStore: DataStore<Preferences> by preferencesDataStore(name = "focus_english_prefs")

/**
 * Persists delta sync cursors, crash-safe focus timer snapshot, cached daily packs,
 * and daily learning stats locally in DataStore while delegating Gemini API key storage
 * to Android Keystore-backed [SecureKeyStorage].
 */
class SyncPreferences(private val context: Context) {

    private val appContext = context.applicationContext
    private val secureKeys by lazy { SecureKeyStorage(appContext) }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val LAST_SYNC_TS = longPreferencesKey("last_sync_ts")
        val LAST_SYNC_STATUS = stringPreferencesKey("last_sync_status")
        val LEGACY_GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val ACTIVE_TIMER_JSON = stringPreferencesKey("active_timer_json")
        val DAILY_STATS_JSON = stringPreferencesKey("daily_stats_json")
        val CACHED_DAILY_PACK_JSON = stringPreferencesKey("cached_daily_pack_json")
        val IMPORTED_DAILY_WORD_IDS = stringSetPreferencesKey("imported_daily_word_ids")
    }

    val lastSyncTsFlow: Flow<Long> = appContext.syncDataStore.data.map { prefs ->
        prefs[Keys.LAST_SYNC_TS] ?: 0L
    }

    val lastSyncStatusFlow: Flow<String> = appContext.syncDataStore.data.map { prefs ->
        prefs[Keys.LAST_SYNC_STATUS] ?: "Chưa đồng bộ"
    }

    val dailyStatsFlow: Flow<Map<String, DailyLearningStats>> = appContext.syncDataStore.data.map { prefs ->
        decodeDailyStats(prefs[Keys.DAILY_STATS_JSON])
    }

    val importedDailyWordIdsFlow: Flow<Set<String>> = appContext.syncDataStore.data.map { prefs ->
        prefs[Keys.IMPORTED_DAILY_WORD_IDS] ?: emptySet()
    }

    suspend fun getLastSyncTs(): Long = lastSyncTsFlow.first()

    suspend fun updateSyncState(lastSyncTs: Long, status: String) {
        appContext.syncDataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_TS] = lastSyncTs
            prefs[Keys.LAST_SYNC_STATUS] = status
        }
    }

    suspend fun setSyncStatus(status: String) {
        appContext.syncDataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_STATUS] = status
        }
    }

    suspend fun getGeminiApiKey(): String {
        migrateLegacyPlaintextKeyIfPresent()
        return secureKeys.getGeminiApiKey()
    }

    suspend fun hasGeminiApiKey(): Boolean = getGeminiApiKey().isNotBlank()

    suspend fun getMaskedGeminiApiKey(): String {
        migrateLegacyPlaintextKeyIfPresent()
        return secureKeys.getMaskedGeminiApiKey()
    }

    suspend fun setGeminiApiKey(apiKey: String) {
        secureKeys.saveGeminiApiKey(apiKey)
        appContext.syncDataStore.edit { prefs ->
            prefs.remove(Keys.LEGACY_GEMINI_API_KEY)
        }
    }

    suspend fun clearGeminiApiKey() {
        secureKeys.clearGeminiApiKey()
        appContext.syncDataStore.edit { prefs ->
            prefs.remove(Keys.LEGACY_GEMINI_API_KEY)
        }
    }

    private suspend fun migrateLegacyPlaintextKeyIfPresent() {
        val prefs = appContext.syncDataStore.data.first()
        val legacyKey = prefs[Keys.LEGACY_GEMINI_API_KEY]
        if (!legacyKey.isNullOrBlank()) {
            if (secureKeys.getGeminiApiKey().isBlank()) {
                secureKeys.saveGeminiApiKey(legacyKey)
            }
            appContext.syncDataStore.edit { mutable ->
                mutable.remove(Keys.LEGACY_GEMINI_API_KEY)
            }
        }
    }

    suspend fun saveTimerState(state: PersistedTimerState) {
        val encoded = json.encodeToString(state)
        appContext.syncDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_TIMER_JSON] = encoded
        }
    }

    suspend fun getTimerState(): PersistedTimerState? {
        val raw = appContext.syncDataStore.data.first()[Keys.ACTIVE_TIMER_JSON] ?: return null
        return runCatching { json.decodeFromString<PersistedTimerState>(raw) }.getOrNull()
    }

    suspend fun clearTimerState() {
        appContext.syncDataStore.edit { prefs ->
            prefs.remove(Keys.ACTIVE_TIMER_JSON)
        }
    }

    suspend fun getCachedDailyPack(dateKey: String): DailyWordPack? {
        val raw = appContext.syncDataStore.data.first()[Keys.CACHED_DAILY_PACK_JSON] ?: return null
        val pack = runCatching { json.decodeFromString<DailyWordPack>(raw) }.getOrNull() ?: return null
        return if (pack.dateKey == dateKey) pack else null
    }

    suspend fun cacheDailyPack(pack: DailyWordPack) {
        val encoded = json.encodeToString(pack)
        appContext.syncDataStore.edit { prefs ->
            prefs[Keys.CACHED_DAILY_PACK_JSON] = encoded
        }
    }

    suspend fun markDailyWordsImported(vocabIds: Collection<String>) {
        if (vocabIds.isEmpty()) return
        appContext.syncDataStore.edit { prefs ->
            val current = prefs[Keys.IMPORTED_DAILY_WORD_IDS] ?: emptySet()
            prefs[Keys.IMPORTED_DAILY_WORD_IDS] = (current + vocabIds).takeLastSet(200)
        }
    }

    suspend fun getDailyStatsMap(): Map<String, DailyLearningStats> = dailyStatsFlow.first()

    suspend fun recordVocabReview(dateKey: String, remembered: Boolean, nowEpochSeconds: Long) {
        mutateTodayStats(dateKey, nowEpochSeconds) { current ->
            current.copy(
                vocabReviewed = current.vocabReviewed + 1,
                vocabRemembered = current.vocabRemembered + if (remembered) 1 else 0
            )
        }
    }

    suspend fun recordSpeechAttempt(dateKey: String, scorePercent: Int, nowEpochSeconds: Long) {
        val safeScore = scorePercent.coerceIn(0, 100)
        mutateTodayStats(dateKey, nowEpochSeconds) { current ->
            current.copy(
                speechAttempts = current.speechAttempts + 1,
                speechScoreTotal = current.speechScoreTotal + safeScore
            )
        }
    }

    suspend fun recordFocusSession(
        dateKey: String,
        durationSeconds: Int,
        taskCompleted: Boolean,
        nowEpochSeconds: Long
    ) {
        val safeSeconds = durationSeconds.coerceIn(0, 86_400)
        mutateTodayStats(dateKey, nowEpochSeconds) { current ->
            current.copy(
                focusSeconds = (current.focusSeconds + safeSeconds).coerceAtMost(864_000),
                tasksCompleted = current.tasksCompleted + if (taskCompleted) 1 else 0
            )
        }
    }

    suspend fun recordTaskCompleted(dateKey: String, nowEpochSeconds: Long) {
        mutateTodayStats(dateKey, nowEpochSeconds) { current ->
            current.copy(tasksCompleted = current.tasksCompleted + 1)
        }
    }

    suspend fun recordNewWordsImported(dateKey: String, count: Int, nowEpochSeconds: Long) {
        if (count <= 0) return
        mutateTodayStats(dateKey, nowEpochSeconds) { current ->
            current.copy(newWordsImported = current.newWordsImported + count)
        }
    }

    suspend fun mergeRemoteDailyStats(remoteList: List<DailyLearningStats>) {
        if (remoteList.isEmpty()) return
        appContext.syncDataStore.edit { prefs ->
            val map = decodeDailyStats(prefs[Keys.DAILY_STATS_JSON]).toMutableMap()
            for (remote in remoteList) {
                val merged = DailyLearningStats.mergeByLatestOrMax(map[remote.dateKey], remote)
                map[merged.dateKey] = merged
            }
            prefs[Keys.DAILY_STATS_JSON] = encodePrunedDailyStats(map)
        }
    }

    private suspend fun mutateTodayStats(
        dateKey: String,
        nowEpochSeconds: Long,
        transform: (DailyLearningStats) -> DailyLearningStats
    ) {
        appContext.syncDataStore.edit { prefs ->
            val map = decodeDailyStats(prefs[Keys.DAILY_STATS_JSON]).toMutableMap()
            val existing = map[dateKey] ?: DailyLearningStats(dateKey = dateKey)
            val updated = transform(existing).copy(
                dateKey = dateKey,
                updatedAt = maxOf(existing.updatedAt + 1L, nowEpochSeconds.coerceAtLeast(0L))
            ).sanitizedForFirestoreOrNull() ?: return@edit
            map[dateKey] = updated
            prefs[Keys.DAILY_STATS_JSON] = encodePrunedDailyStats(map)
        }
    }

    private fun decodeDailyStats(raw: String?): Map<String, DailyLearningStats> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, DailyLearningStats>>(raw)
        }.getOrDefault(emptyMap())
    }

    private fun encodePrunedDailyStats(map: Map<String, DailyLearningStats>): String {
        val pruned = map.entries
            .sortedByDescending { it.key }
            .take(MAX_STORED_DAYS)
            .associate { it.key to it.value }
        return json.encodeToString(pruned)
    }

    private fun Set<String>.takeLastSet(limit: Int): Set<String> =
        if (size <= limit) this else toList().takeLast(limit).toSet()

    companion object {
        private const val MAX_STORED_DAYS = 90
    }
}
