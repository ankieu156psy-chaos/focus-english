package com.thanhan.focusenglish.sync

import com.thanhan.focusenglish.data.DeltaSyncPayload

/**
 * Pure LWW (Last-Write-Wins) conflict filtering and Firestore schema sanitization helpers.
 * Extracted from [FirebaseSyncWorker] so conflict resolution can be unit-tested on the JVM.
 */
object DeltaSyncConflictResolver {

    /**
     * Keeps local records that are absent from [remote] or strictly newer
     * (`local.updatedAt > remote.updatedAt`).
     *
     * Records with equal `updatedAt` are not pushed because `CoreEngine.applyRemoteChanges`
     * applies remote updates with `updated_at >= ...`, so both local SQLite and Firestore
     * converge on the remote state without redundant Spark Plan writes.
     */
    fun filterNewerLocalRecords(
        local: DeltaSyncPayload,
        remote: DeltaSyncPayload
    ): DeltaSyncPayload {
        val remoteVocabTs = maxTimestampById(remote.vocabs, { it.id }, { it.updatedAt })
        val remoteTaskTs = maxTimestampById(remote.tasks, { it.id }, { it.updatedAt })
        val remoteSessionTs = maxTimestampById(remote.sessions, { it.id }, { it.updatedAt })

        return DeltaSyncPayload(
            vocabs = keepLatestLocalWinners(local.vocabs, remoteVocabTs, { it.id }, { it.updatedAt }),
            tasks = keepLatestLocalWinners(local.tasks, remoteTaskTs, { it.id }, { it.updatedAt }),
            sessions = keepLatestLocalWinners(local.sessions, remoteSessionTs, { it.id }, { it.updatedAt })
        )
    }

    /**
     * Filters local winners against [remote] and enforces `firestore.rules` field bounds.
     */
    fun prepareFirestorePushPayload(
        local: DeltaSyncPayload,
        remote: DeltaSyncPayload
    ): DeltaSyncPayload = filterNewerLocalRecords(local, remote).sanitizedForFirestore()

    private inline fun <T> maxTimestampById(
        items: List<T>,
        crossinline idOf: (T) -> String,
        crossinline updatedAtOf: (T) -> Long
    ): Map<String, Long> = buildMap {
        for (item in items) {
            val id = idOf(item)
            val ts = updatedAtOf(item)
            val existing = this[id]
            if (existing == null || ts > existing) {
                put(id, ts)
            }
        }
    }

    private inline fun <T> keepLatestLocalWinners(
        localItems: List<T>,
        remoteTsById: Map<String, Long>,
        crossinline idOf: (T) -> String,
        crossinline updatedAtOf: (T) -> Long
    ): List<T> {
        val latestLocalById = LinkedHashMap<String, T>()
        for (item in localItems) {
            val id = idOf(item)
            val prev = latestLocalById[id]
            if (prev == null || updatedAtOf(item) >= updatedAtOf(prev)) {
                latestLocalById[id] = item
            }
        }
        return latestLocalById.values.filter { item ->
            val remoteTs = remoteTsById[idOf(item)]
            remoteTs == null || updatedAtOf(item) > remoteTs
        }
    }
}
