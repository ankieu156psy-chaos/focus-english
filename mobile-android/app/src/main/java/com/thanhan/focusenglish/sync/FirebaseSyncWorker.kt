package com.thanhan.focusenglish.sync

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.thanhan.focusenglish.data.CoreRepository
import com.thanhan.focusenglish.data.DeltaSyncPayload
import com.thanhan.focusenglish.data.FocusSessionSyncDto
import com.thanhan.focusenglish.data.SyncPreferences
import com.thanhan.focusenglish.data.TaskChunkSyncDto
import com.thanhan.focusenglish.data.VocabSyncDto
import com.thanhan.focusenglish.widget.FocusGlanceWidget
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

/**
 * Bidirectional Delta Sync worker optimized for Firebase Spark Plan (Free Tier).
 * - Only downloads Firestore documents where `updated_at > lastSyncTs`.
 * - Only pushes local records returned by `CoreEngine.getUnsyncedChanges(lastSyncTs)`.
 */
class FirebaseSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun doWork(): Result {
        if (FirebaseApp.getApps(applicationContext).isEmpty()) {
            SyncPreferences(applicationContext).setSyncStatus("Lỗi đồng bộ: Firebase chưa được cấu hình")
            return Result.failure()
        }

        val uid = FirebaseAuth.getInstance().currentUser?.uid
        val prefs = SyncPreferences(applicationContext)
        if (uid.isNullOrBlank()) {
            prefs.setSyncStatus("Chưa đăng nhập Firebase")
            return Result.success()
        }

        val coreRepo = CoreRepository.getInstance(applicationContext)
        val firestore = FirebaseFirestore.getInstance()
        val lastSyncTs = prefs.getLastSyncTs()

        return try {
            val localRawJson = coreRepo.getUnsyncedChanges(lastSyncTs).getOrThrow()
            val localPayload = json.decodeFromString<DeltaSyncPayload>(localRawJson)

            val remotePayload = pullRemoteDelta(firestore, uid, lastSyncTs)
            if (!remotePayload.isEmpty()) {
                val remoteJson = json.encodeToString(remotePayload)
                coreRepo.applyRemoteChanges(remoteJson).getOrThrow()
            }

            val payloadToPush = DeltaSyncConflictResolver.prepareFirestorePushPayload(
                local = localPayload,
                remote = remotePayload
            )
            if (!payloadToPush.isEmpty()) {
                pushLocalDelta(firestore, uid, payloadToPush)
            }

            val newLastSyncTs = maxOf(
                lastSyncTs,
                remotePayload.maxUpdatedAt(),
                payloadToPush.maxUpdatedAt()
            ).coerceAtLeast(0L)
            val summary = "Đồng bộ xong (↑${payloadToPush.totalCount()} / ↓${remotePayload.totalCount()})"
            prefs.updateSyncState(newLastSyncTs, summary)

            if (!remotePayload.isEmpty()) {
                FocusGlanceWidget().updateAll(applicationContext)
            }
            Result.success()
        } catch (e: Exception) {
            prefs.setSyncStatus("Lỗi đồng bộ: ${e.message ?: "Không xác định"}")
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    private suspend fun pullRemoteDelta(
        firestore: FirebaseFirestore,
        uid: String,
        lastSyncTs: Long
    ): DeltaSyncPayload {
        val userRef = firestore.collection("users").document(uid)

        val vocabDocs = userRef.collection("vocabs")
            .whereGreaterThan("updated_at", lastSyncTs)
            .get()
            .await()
            .documents
            .map { snapshot ->
                snapshot.toVocabDto()
                    ?: error("Tài liệu vocab không hợp lệ: ${snapshot.reference.path}")
            }

        val taskDocs = userRef.collection("tasks")
            .whereGreaterThan("updated_at", lastSyncTs)
            .get()
            .await()
            .documents
            .map { snapshot ->
                snapshot.toTaskDto()
                    ?: error("Tài liệu task không hợp lệ: ${snapshot.reference.path}")
            }

        val sessionDocs = userRef.collection("sessions")
            .whereGreaterThan("updated_at", lastSyncTs)
            .get()
            .await()
            .documents
            .map { snapshot ->
                snapshot.toSessionDto()
                    ?: error("Tài liệu session không hợp lệ: ${snapshot.reference.path}")
            }

        return DeltaSyncPayload(
            vocabs = vocabDocs,
            tasks = taskDocs,
            sessions = sessionDocs
        )
    }

    private suspend fun pushLocalDelta(
        firestore: FirebaseFirestore,
        uid: String,
        payload: DeltaSyncPayload
    ) {
        val userRef = firestore.collection("users").document(uid)
        val operations = buildList<Pair<DocumentReference, Map<String, Any>>> {
            payload.vocabs.forEach { item ->
                add(userRef.collection("vocabs").document(item.id) to item.toFirestoreMap())
            }
            payload.tasks.forEach { task ->
                add(userRef.collection("tasks").document(task.id) to task.toFirestoreMap())
            }
            payload.sessions.forEach { session ->
                add(userRef.collection("sessions").document(session.id) to session.toFirestoreMap())
            }
        }

        operations.chunked(FIRESTORE_BATCH_LIMIT).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { (docRef, data) ->
                batch.set(docRef, data)
            }
            batch.commit().await()
        }
    }

    private fun DocumentSnapshot.toVocabDto(): VocabSyncDto? {
        val docId = getString("id") ?: id
        val word = getString("word") ?: return null
        return VocabSyncDto(
            id = docId,
            word = word,
            phonetic = getString("phonetic") ?: "",
            meaning = getString("meaning") ?: "",
            example = getString("example") ?: "",
            nextReviewTs = getLong("next_review_ts") ?: 0L,
            intervalDays = (getLong("interval_days") ?: 1L).toInt(),
            updatedAt = getLong("updated_at") ?: 0L,
            isDeleted = getBoolean("is_deleted") ?: false
        ).sanitizedForFirestoreOrNull()
    }

    private fun DocumentSnapshot.toTaskDto(): TaskChunkSyncDto? {
        val docId = getString("id") ?: id
        val stepTitle = getString("step_title") ?: return null
        return TaskChunkSyncDto(
            id = docId,
            parentGoal = getString("parent_goal") ?: "",
            stepTitle = stepTitle,
            durationMinutes = (getLong("duration_minutes") ?: 5L).toInt(),
            isCompleted = getBoolean("is_completed") ?: false,
            updatedAt = getLong("updated_at") ?: 0L,
            isDeleted = getBoolean("is_deleted") ?: false
        ).sanitizedForFirestoreOrNull()
    }

    private fun DocumentSnapshot.toSessionDto(): FocusSessionSyncDto? {
        val docId = getString("id") ?: id
        val taskId = getString("task_id") ?: return null
        return FocusSessionSyncDto(
            id = docId,
            taskId = taskId,
            startTs = getLong("start_ts") ?: 0L,
            durationSeconds = (getLong("duration_seconds") ?: 0L).toInt(),
            completed = getBoolean("completed") ?: false,
            updatedAt = getLong("updated_at") ?: 0L
        ).sanitizedForFirestoreOrNull()
    }

    companion object {
        private const val FIRESTORE_BATCH_LIMIT = 450
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val PERIODIC_SYNC_NAME = "focus_english_periodic_delta_sync"
        private const val IMMEDIATE_SYNC_NAME = "focus_english_immediate_delta_sync"

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<FirebaseSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_SYNC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun enqueueNow(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<FirebaseSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_SYNC_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
