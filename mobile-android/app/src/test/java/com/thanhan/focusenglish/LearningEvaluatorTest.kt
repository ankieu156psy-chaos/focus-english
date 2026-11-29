package com.thanhan.focusenglish

import com.thanhan.focusenglish.data.DailyLearningStats
import com.thanhan.focusenglish.data.LearningEvaluator
import com.thanhan.focusenglish.data.SecureKeyStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningEvaluatorTest {

    @Test
    fun `computes consecutive streak, recall percentage, speech average, and 7-day trend`() {
        val stats = mapOf(
            "2026-11-27" to DailyLearningStats(
                dateKey = "2026-11-27",
                vocabReviewed = 10,
                vocabRemembered = 8,
                focusSeconds = 600,
                tasksCompleted = 1,
                updatedAt = 100L
            ),
            "2026-11-28" to DailyLearningStats(
                dateKey = "2026-11-28",
                vocabReviewed = 10,
                vocabRemembered = 9,
                speechAttempts = 2,
                speechScoreTotal = 180,
                focusSeconds = 900,
                tasksCompleted = 2,
                updatedAt = 200L
            ),
            "2026-11-29" to DailyLearningStats(
                dateKey = "2026-11-29",
                vocabReviewed = 5,
                vocabRemembered = 5,
                speechAttempts = 2,
                speechScoreTotal = 160,
                focusSeconds = 300,
                tasksCompleted = 1,
                newWordsImported = 5,
                updatedAt = 300L
            )
        )

        val summary = LearningEvaluator.evaluate(stats, todayKey = "2026-11-29")
        assertEquals(3, summary.currentStreakDays)
        assertEquals(3, summary.activeDaysLast7)
        assertEquals(30, summary.weeklyFocusMinutes)
        assertEquals(25, summary.weeklyVocabReviewed)
        assertEquals(4, summary.weeklyTasksCompleted)
        assertEquals(88, summary.weeklyRecallRatePercent)
        assertEquals(85, summary.weeklySpeechMatchPercent)
        assertEquals(7, summary.last7DaysTrend.size)
        assertEquals("29/11", summary.last7DaysTrend.last().shortLabel)
    }

    @Test
    fun `sanitizes and merges daily stats monotonically`() {
        val invalid = DailyLearningStats(dateKey = "not-a-date")
        assertNull(invalid.sanitizedForFirestoreOrNull())

        val local = DailyLearningStats(
            dateKey = "2026-11-29",
            vocabReviewed = 6,
            vocabRemembered = 4,
            focusSeconds = 300,
            updatedAt = 100L
        )
        val remote = DailyLearningStats(
            dateKey = "2026-11-29",
            vocabReviewed = 5,
            vocabRemembered = 5,
            focusSeconds = 600,
            tasksCompleted = 1,
            updatedAt = 200L
        )

        val merged = DailyLearningStats.mergeByLatestOrMax(local, remote)
        assertEquals(6, merged.vocabReviewed)
        assertEquals(5, merged.vocabRemembered)
        assertEquals(600, merged.focusSeconds)
        assertEquals(1, merged.tasksCompleted)
        assertEquals(200L, merged.updatedAt)
        assertTrue(merged.hasActivity())
    }

    @Test
    fun `masks api key safely without exposing middle secret`() {
        assertEquals("", SecureKeyStorage.maskApiKey("   "))
        assertEquals("••••••••", SecureKeyStorage.maskApiKey("short"))
        val masked = SecureKeyStorage.maskApiKey("AIzaSyD1234567890ABCD")
        assertTrue(masked.startsWith("AIza"))
        assertTrue(masked.endsWith("ABCD"))
        assertFalse(masked.contains("1234567890"))
    }
}
