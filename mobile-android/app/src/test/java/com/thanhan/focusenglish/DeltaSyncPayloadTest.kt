package com.thanhan.focusenglish

import com.thanhan.focusenglish.data.DeltaSyncPayload
import com.thanhan.focusenglish.data.FirestoreSchemaConstraints
import com.thanhan.focusenglish.data.FocusSessionSyncDto
import com.thanhan.focusenglish.data.TaskChunkSyncDto
import com.thanhan.focusenglish.data.VocabSyncDto
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeltaSyncPayloadTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `decodes and encodes canonical SYNC_PROTOCOL delta sync json`() {
        val raw = """
            {
              "vocabs": [
                {
                  "id": "v1",
                  "word": "procrastinate",
                  "phonetic": "/prəˈkræstɪneɪt/",
                  "meaning": "trì hoãn",
                  "example": "Do not procrastinate today.",
                  "next_review_ts": 1700000000,
                  "interval_days": 1,
                  "updated_at": 1700000000,
                  "is_deleted": false
                }
              ],
              "tasks": [
                {
                  "id": "t1",
                  "parent_goal": "Write essay",
                  "step_title": "Draft 3 bullet points",
                  "duration_minutes": 5,
                  "is_completed": false,
                  "updated_at": 1700000100,
                  "is_deleted": false
                }
              ],
              "sessions": [
                {
                  "id": "s1",
                  "task_id": "t1",
                  "start_ts": 1700000200,
                  "duration_seconds": 300,
                  "completed": true,
                  "updated_at": 1700000500
                }
              ]
            }
        """.trimIndent()

        val payload = json.decodeFromString<DeltaSyncPayload>(raw)
        assertEquals(1, payload.vocabs.size)
        assertEquals("procrastinate", payload.vocabs.first().word)
        assertEquals(3, payload.totalCount())
        assertEquals(1700000500L, payload.maxUpdatedAt())
        assertFalse(payload.isEmpty())

        val encoded = json.encodeToString(payload)
        val roundTrip = json.decodeFromString<DeltaSyncPayload>(encoded)
        assertEquals(payload, roundTrip)
    }

    @Test
    fun `round trips empty payload and ignores unknown fields`() {
        val raw = """
            {
              "vocabs": [],
              "tasks": [],
              "sessions": [],
              "extra_server_field": "ignored"
            }
        """.trimIndent()

        val payload = json.decodeFromString<DeltaSyncPayload>(raw)
        assertTrue(payload.isEmpty())
        assertEquals(0, payload.totalCount())
        assertEquals(0L, payload.maxUpdatedAt())

        val encoded = json.encodeToString(payload)
        assertEquals(payload, json.decodeFromString<DeltaSyncPayload>(encoded))
    }

    @Test
    fun `round trips tombstones and applies default booleans when omitted`() {
        val raw = """
            {
              "vocabs": [
                {
                  "id": "v-del",
                  "word": "",
                  "phonetic": "",
                  "meaning": "",
                  "example": "",
                  "next_review_ts": 0,
                  "interval_days": 0,
                  "updated_at": 1700000900,
                  "is_deleted": true
                }
              ],
              "tasks": [
                {
                  "id": "t-defaults",
                  "parent_goal": "Learn IELTS",
                  "step_title": "Read 1 paragraph",
                  "duration_minutes": 10,
                  "updated_at": 1700000800
                }
              ],
              "sessions": [
                {
                  "id": "s-defaults",
                  "task_id": "t-defaults",
                  "start_ts": 1700000805,
                  "duration_seconds": 120,
                  "updated_at": 1700000925
                }
              ]
            }
        """.trimIndent()

        val payload = json.decodeFromString<DeltaSyncPayload>(raw)
        assertTrue(payload.vocabs.first().isDeleted)
        assertFalse(payload.tasks.first().isCompleted)
        assertFalse(payload.tasks.first().isDeleted)
        assertFalse(payload.sessions.first().completed)
        assertEquals(1700000925L, payload.maxUpdatedAt())

        val roundTrip = json.decodeFromString<DeltaSyncPayload>(json.encodeToString(payload))
        assertEquals(payload, roundTrip)
    }

    @Test
    fun `toFirestoreMap emits exact firestore rules field names`() {
        val vocabMap = VocabSyncDto(
            id = "v1",
            word = "focus",
            phonetic = "/ˈfəʊkəs/",
            meaning = "tập trung",
            example = "Stay focused.",
            nextReviewTs = 100L,
            intervalDays = 6,
            updatedAt = 200L,
            isDeleted = false
        ).toFirestoreMap()
        assertEquals(
            setOf("id", "word", "phonetic", "meaning", "example", "next_review_ts", "interval_days", "updated_at", "is_deleted"),
            vocabMap.keys
        )

        val taskMap = TaskChunkSyncDto(
            id = "t1",
            parentGoal = "Essay",
            stepTitle = "Outline",
            durationMinutes = 10,
            isCompleted = false,
            updatedAt = 200L,
            isDeleted = false
        ).toFirestoreMap()
        assertEquals(
            setOf("id", "parent_goal", "step_title", "duration_minutes", "is_completed", "updated_at", "is_deleted"),
            taskMap.keys
        )

        val sessionMap = FocusSessionSyncDto(
            id = "s1",
            taskId = "t1",
            startTs = 100L,
            durationSeconds = 600,
            completed = true,
            updatedAt = 200L
        ).toFirestoreMap()
        assertEquals(
            setOf("id", "task_id", "start_ts", "duration_seconds", "completed", "updated_at"),
            sessionMap.keys
        )
    }

    @Test
    fun `sanitizedForFirestore enforces firestore rules constraints`() {
        val dirty = DeltaSyncPayload(
            vocabs = listOf(
                VocabSyncDto(
                    id = "v-valid",
                    word = "x".repeat(250),
                    phonetic = "p".repeat(250),
                    meaning = "m".repeat(1200),
                    example = "e".repeat(2500),
                    nextReviewTs = -10L,
                    intervalDays = 40_000,
                    updatedAt = -5L,
                    isDeleted = false
                ),
                VocabSyncDto(
                    id = "v-empty-word",
                    word = "   ",
                    phonetic = "",
                    meaning = "meaning",
                    example = "",
                    nextReviewTs = 0L,
                    intervalDays = 1,
                    updatedAt = 10L,
                    isDeleted = false
                ),
                VocabSyncDto(
                    id = "v-deleted-empty",
                    word = "",
                    phonetic = "",
                    meaning = "",
                    example = "",
                    nextReviewTs = 0L,
                    intervalDays = -3,
                    updatedAt = 10L,
                    isDeleted = true
                ),
                VocabSyncDto(
                    id = "bad/id",
                    word = "test",
                    phonetic = "",
                    meaning = "test",
                    example = "",
                    nextReviewTs = 0L,
                    intervalDays = 1,
                    updatedAt = 10L,
                    isDeleted = false
                )
            ),
            tasks = listOf(
                TaskChunkSyncDto(
                    id = "t-clamped",
                    parentGoal = "g".repeat(600),
                    stepTitle = "s".repeat(600),
                    durationMinutes = 0,
                    isCompleted = false,
                    updatedAt = 100L,
                    isDeleted = false
                ),
                TaskChunkSyncDto(
                    id = "t-max",
                    parentGoal = "Goal",
                    stepTitle = "Step",
                    durationMinutes = 5000,
                    isCompleted = false,
                    updatedAt = 100L,
                    isDeleted = false
                ),
                TaskChunkSyncDto(
                    id = "t-blank-title",
                    parentGoal = "Goal",
                    stepTitle = "   ",
                    durationMinutes = 5,
                    isCompleted = false,
                    updatedAt = 100L,
                    isDeleted = false
                ),
                TaskChunkSyncDto(
                    id = "t-deleted",
                    parentGoal = "",
                    stepTitle = "",
                    durationMinutes = 5,
                    isCompleted = false,
                    updatedAt = 100L,
                    isDeleted = true
                )
            ),
            sessions = listOf(
                FocusSessionSyncDto(
                    id = "s-clamped",
                    taskId = "x".repeat(200),
                    startTs = -1L,
                    durationSeconds = 100_000,
                    completed = true,
                    updatedAt = -2L
                ),
                FocusSessionSyncDto(
                    id = "..",
                    taskId = "t1",
                    startTs = 10L,
                    durationSeconds = 30,
                    completed = false,
                    updatedAt = 20L
                )
            )
        )

        val clean = dirty.sanitizedForFirestore()
        assertEquals(listOf("v-valid", "v-deleted-empty"), clean.vocabs.map { it.id })
        val vValid = clean.vocabs.first()
        assertEquals(FirestoreSchemaConstraints.MAX_WORD_LENGTH, vValid.word.length)
        assertEquals(FirestoreSchemaConstraints.MAX_PHONETIC_LENGTH, vValid.phonetic.length)
        assertEquals(FirestoreSchemaConstraints.MAX_MEANING_LENGTH, vValid.meaning.length)
        assertEquals(FirestoreSchemaConstraints.MAX_EXAMPLE_LENGTH, vValid.example.length)
        assertEquals(0L, vValid.nextReviewTs)
        assertEquals(FirestoreSchemaConstraints.MAX_INTERVAL_DAYS, vValid.intervalDays)
        assertEquals(0L, vValid.updatedAt)
        assertEquals(0, clean.vocabs[1].intervalDays)

        assertEquals(listOf("t-clamped", "t-max", "t-deleted"), clean.tasks.map { it.id })
        assertEquals(FirestoreSchemaConstraints.MAX_GOAL_LENGTH, clean.tasks[0].parentGoal.length)
        assertEquals(FirestoreSchemaConstraints.MAX_STEP_TITLE_LENGTH, clean.tasks[0].stepTitle.length)
        assertEquals(FirestoreSchemaConstraints.MIN_DURATION_MINUTES, clean.tasks[0].durationMinutes)
        assertEquals(FirestoreSchemaConstraints.MAX_DURATION_MINUTES, clean.tasks[1].durationMinutes)

        assertEquals(listOf("s-clamped"), clean.sessions.map { it.id })
        assertEquals(FirestoreSchemaConstraints.MAX_ID_LENGTH, clean.sessions.first().taskId.length)
        assertEquals(0L, clean.sessions.first().startTs)
        assertEquals(FirestoreSchemaConstraints.MAX_DURATION_SECONDS, clean.sessions.first().durationSeconds)
        assertEquals(0L, clean.sessions.first().updatedAt)
    }
}
