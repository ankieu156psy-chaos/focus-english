package com.thanhan.focusenglish.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Field bounds enforced by `firestore.rules` (Firebase Spark Plan).
 */
object FirestoreSchemaConstraints {
    const val MAX_ID_LENGTH = 128
    const val MAX_WORD_LENGTH = 200
    const val MAX_PHONETIC_LENGTH = 200
    const val MAX_MEANING_LENGTH = 1000
    const val MAX_EXAMPLE_LENGTH = 2000
    const val MIN_INTERVAL_DAYS = 0
    const val MAX_INTERVAL_DAYS = 36500
    const val MAX_GOAL_LENGTH = 500
    const val MAX_STEP_TITLE_LENGTH = 500
    const val MIN_DURATION_MINUTES = 1
    const val MAX_DURATION_MINUTES = 1440
    const val MIN_DURATION_SECONDS = 0
    const val MAX_DURATION_SECONDS = 86400

    fun isValidDocumentId(id: String): Boolean =
        id.isNotBlank() &&
            id.length <= MAX_ID_LENGTH &&
            '/' !in id &&
            id != "." &&
            id != ".."
}

/**
 * Canonical Delta Sync payload matching Section 1 of SYNC_PROTOCOL.md.
 */
@Serializable
data class DeltaSyncPayload(
    val vocabs: List<VocabSyncDto> = emptyList(),
    val tasks: List<TaskChunkSyncDto> = emptyList(),
    val sessions: List<FocusSessionSyncDto> = emptyList()
) {
    fun isEmpty(): Boolean = vocabs.isEmpty() && tasks.isEmpty() && sessions.isEmpty()

    fun totalCount(): Int = vocabs.size + tasks.size + sessions.size

    fun maxUpdatedAt(): Long {
        val maxVocab = vocabs.maxOfOrNull { it.updatedAt } ?: 0L
        val maxTask = tasks.maxOfOrNull { it.updatedAt } ?: 0L
        val maxSession = sessions.maxOfOrNull { it.updatedAt } ?: 0L
        return maxOf(maxVocab, maxTask, maxSession)
    }

    /**
     * Filters and normalizes records so every document pushed to Firestore satisfies `firestore.rules`.
     */
    fun sanitizedForFirestore(): DeltaSyncPayload = DeltaSyncPayload(
        vocabs = vocabs.mapNotNull { it.sanitizedForFirestoreOrNull() },
        tasks = tasks.mapNotNull { it.sanitizedForFirestoreOrNull() },
        sessions = sessions.mapNotNull { it.sanitizedForFirestoreOrNull() }
    )
}

@Serializable
data class VocabSyncDto(
    val id: String,
    val word: String,
    val phonetic: String,
    val meaning: String,
    val example: String,
    @SerialName("next_review_ts") val nextReviewTs: Long,
    @SerialName("interval_days") val intervalDays: Int,
    @SerialName("updated_at") val updatedAt: Long,
    @SerialName("is_deleted") val isDeleted: Boolean = false
) {
    fun sanitizedForFirestoreOrNull(): VocabSyncDto? {
        if (!FirestoreSchemaConstraints.isValidDocumentId(id)) return null
        val safeWord = word.trim().take(FirestoreSchemaConstraints.MAX_WORD_LENGTH)
        if (!isDeleted && safeWord.isEmpty()) return null
        return copy(
            word = safeWord,
            phonetic = phonetic.trim().take(FirestoreSchemaConstraints.MAX_PHONETIC_LENGTH),
            meaning = meaning.trim().take(FirestoreSchemaConstraints.MAX_MEANING_LENGTH),
            example = example.trim().take(FirestoreSchemaConstraints.MAX_EXAMPLE_LENGTH),
            nextReviewTs = nextReviewTs.coerceAtLeast(0L),
            intervalDays = intervalDays.coerceIn(
                FirestoreSchemaConstraints.MIN_INTERVAL_DAYS,
                FirestoreSchemaConstraints.MAX_INTERVAL_DAYS
            ),
            updatedAt = updatedAt.coerceAtLeast(0L)
        )
    }

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "id" to id,
        "word" to word,
        "phonetic" to phonetic,
        "meaning" to meaning,
        "example" to example,
        "next_review_ts" to nextReviewTs,
        "interval_days" to intervalDays,
        "updated_at" to updatedAt,
        "is_deleted" to isDeleted
    )
}

@Serializable
data class TaskChunkSyncDto(
    val id: String,
    @SerialName("parent_goal") val parentGoal: String,
    @SerialName("step_title") val stepTitle: String,
    @SerialName("duration_minutes") val durationMinutes: Int,
    @SerialName("is_completed") val isCompleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: Long,
    @SerialName("is_deleted") val isDeleted: Boolean = false
) {
    fun sanitizedForFirestoreOrNull(): TaskChunkSyncDto? {
        if (!FirestoreSchemaConstraints.isValidDocumentId(id)) return null
        val safeGoal = parentGoal.trim().take(FirestoreSchemaConstraints.MAX_GOAL_LENGTH)
        val safeTitle = stepTitle.trim().take(FirestoreSchemaConstraints.MAX_STEP_TITLE_LENGTH)
        if (!isDeleted && (safeGoal.isEmpty() || safeTitle.isEmpty())) return null
        return copy(
            parentGoal = safeGoal,
            stepTitle = safeTitle,
            durationMinutes = durationMinutes.coerceIn(
                FirestoreSchemaConstraints.MIN_DURATION_MINUTES,
                FirestoreSchemaConstraints.MAX_DURATION_MINUTES
            ),
            updatedAt = updatedAt.coerceAtLeast(0L)
        )
    }

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "id" to id,
        "parent_goal" to parentGoal,
        "step_title" to stepTitle,
        "duration_minutes" to durationMinutes,
        "is_completed" to isCompleted,
        "updated_at" to updatedAt,
        "is_deleted" to isDeleted
    )
}

@Serializable
data class FocusSessionSyncDto(
    val id: String,
    @SerialName("task_id") val taskId: String,
    @SerialName("start_ts") val startTs: Long,
    @SerialName("duration_seconds") val durationSeconds: Int,
    val completed: Boolean = false,
    @SerialName("updated_at") val updatedAt: Long
) {
    fun sanitizedForFirestoreOrNull(): FocusSessionSyncDto? {
        if (!FirestoreSchemaConstraints.isValidDocumentId(id)) return null
        return copy(
            taskId = taskId.trim().take(FirestoreSchemaConstraints.MAX_ID_LENGTH),
            startTs = startTs.coerceAtLeast(0L),
            durationSeconds = durationSeconds.coerceIn(
                FirestoreSchemaConstraints.MIN_DURATION_SECONDS,
                FirestoreSchemaConstraints.MAX_DURATION_SECONDS
            ),
            updatedAt = updatedAt.coerceAtLeast(0L)
        )
    }

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "id" to id,
        "task_id" to taskId,
        "start_ts" to startTs,
        "duration_seconds" to durationSeconds,
        "completed" to completed,
        "updated_at" to updatedAt
    )
}
