package com.thanhan.focusenglish

import com.thanhan.focusenglish.data.DeltaSyncPayload
import com.thanhan.focusenglish.data.FocusSessionSyncDto
import com.thanhan.focusenglish.data.TaskChunkSyncDto
import com.thanhan.focusenglish.data.VocabSyncDto
import com.thanhan.focusenglish.sync.DeltaSyncConflictResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeltaSyncConflictResolverTest {

    private fun vocab(id: String, word: String, updatedAt: Long, isDeleted: Boolean = false) = VocabSyncDto(
        id = id,
        word = word,
        phonetic = "",
        meaning = "meaning-$word",
        example = "",
        nextReviewTs = 1000L,
        intervalDays = 1,
        updatedAt = updatedAt,
        isDeleted = isDeleted
    )

    private fun task(id: String, title: String, updatedAt: Long, durationMinutes: Int = 5) = TaskChunkSyncDto(
        id = id,
        parentGoal = "Goal",
        stepTitle = title,
        durationMinutes = durationMinutes,
        isCompleted = false,
        updatedAt = updatedAt,
        isDeleted = false
    )

    private fun session(id: String, updatedAt: Long, durationSeconds: Int = 300) = FocusSessionSyncDto(
        id = id,
        taskId = "t1",
        startTs = 100L,
        durationSeconds = durationSeconds,
        completed = true,
        updatedAt = updatedAt
    )

    @Test
    fun `keeps local-only and strictly newer local records across all collections`() {
        val local = DeltaSyncPayload(
            vocabs = listOf(
                vocab("v-local-only", "alpha", 100L),
                vocab("v-local-newer", "beta-new", 250L),
                vocab("v-remote-newer", "gamma-old", 150L),
                vocab("v-tie", "delta-tie", 300L)
            ),
            tasks = listOf(
                task("t-local-only", "Step A", 110L),
                task("t-local-newer", "Step B2", 400L),
                task("t-tie", "Step Tie", 500L)
            ),
            sessions = listOf(
                session("s-local-newer", 600L),
                session("s-remote-newer", 200L)
            )
        )

        val remote = DeltaSyncPayload(
            vocabs = listOf(
                vocab("v-local-newer", "beta-old", 200L),
                vocab("v-remote-newer", "gamma-new", 220L),
                vocab("v-tie", "delta-remote", 300L),
                vocab("v-remote-only", "epsilon", 999L)
            ),
            tasks = listOf(
                task("t-local-newer", "Step B1", 350L),
                task("t-tie", "Step Remote Tie", 500L)
            ),
            sessions = listOf(
                session("s-local-newer", 550L),
                session("s-remote-newer", 250L)
            )
        )

        val toPush = DeltaSyncConflictResolver.filterNewerLocalRecords(local, remote)

        assertEquals(listOf("v-local-only", "v-local-newer"), toPush.vocabs.map { it.id })
        assertEquals(listOf("t-local-only", "t-local-newer"), toPush.tasks.map { it.id })
        assertEquals(listOf("s-local-newer"), toPush.sessions.map { it.id })
    }

    @Test
    fun `deduplicates duplicate local and remote entries by max timestamp`() {
        val local = DeltaSyncPayload(
            vocabs = listOf(
                vocab("v1", "older-local", 100L),
                vocab("v1", "newer-local", 250L),
                vocab("v2", "stale-local", 150L),
                vocab("v2", "mid-local", 200L)
            )
        )
        val remote = DeltaSyncPayload(
            vocabs = listOf(
                vocab("v1", "remote-mid", 200L),
                vocab("v2", "remote-early", 100L),
                vocab("v2", "remote-latest", 300L)
            )
        )

        val toPush = DeltaSyncConflictResolver.filterNewerLocalRecords(local, remote)

        assertEquals(1, toPush.vocabs.size)
        assertEquals("v1", toPush.vocabs.first().id)
        assertEquals("newer-local", toPush.vocabs.first().word)
    }

    @Test
    fun `returns empty payload when remote has equal or newer timestamps for all local items`() {
        val local = DeltaSyncPayload(
            vocabs = listOf(vocab("v1", "tie", 100L)),
            tasks = listOf(task("t1", "older", 90L)),
            sessions = listOf(session("s1", 50L))
        )
        val remote = DeltaSyncPayload(
            vocabs = listOf(vocab("v1", "tie", 100L)),
            tasks = listOf(task("t1", "newer", 120L)),
            sessions = listOf(session("s1", 50L))
        )

        val toPush = DeltaSyncConflictResolver.filterNewerLocalRecords(local, remote)
        assertTrue(toPush.isEmpty())
    }

    @Test
    fun `prepareFirestorePushPayload filters conflicts and sanitizes invalid bounds`() {
        val local = DeltaSyncPayload(
            vocabs = listOf(
                vocab("v-bad", "   ", 500L, isDeleted = false),
                vocab("v-tombstone", "", 500L, isDeleted = true)
            ),
            tasks = listOf(
                task("t-clamp", "Valid step", 500L, durationMinutes = 9999)
            ),
            sessions = listOf(
                session("s-clamp", 500L, durationSeconds = 99999)
            )
        )

        val ready = DeltaSyncConflictResolver.prepareFirestorePushPayload(local, DeltaSyncPayload())

        assertEquals(listOf("v-tombstone"), ready.vocabs.map { it.id })
        assertEquals(1440, ready.tasks.first().durationMinutes)
        assertEquals(86400, ready.sessions.first().durationSeconds)
    }
}
