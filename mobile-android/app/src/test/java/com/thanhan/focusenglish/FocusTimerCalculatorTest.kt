package com.thanhan.focusenglish

import com.thanhan.focusenglish.ui.FocusTimerCalculator
import com.thanhan.focusenglish.ui.PersistedTimerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusTimerCalculatorTest {

    private fun baseTimer(
        initialSeconds: Int = 300,
        accumulatedElapsedSeconds: Int = 0,
        runningSinceEpochMs: Long? = 1_000_000L,
        isRunning: Boolean = true
    ) = PersistedTimerState(
        taskId = "t1",
        parentGoal = "IELTS",
        stepTitle = "Review 5 words",
        durationMinutes = initialSeconds / 60,
        initialSeconds = initialSeconds,
        startedEpochTs = 1_700_000_000L,
        accumulatedElapsedSeconds = accumulatedElapsedSeconds,
        runningSinceEpochMs = runningSinceEpochMs,
        isRunning = isRunning
    )

    @Test
    fun `computes elapsed and remaining across pause and resume`() {
        val started = baseTimer(initialSeconds = 300, runningSinceEpochMs = 10_000L, isRunning = true)

        val tick1 = FocusTimerCalculator.compute(started, nowEpochMs = 70_000L)
        assertEquals(60, tick1.elapsedSeconds)
        assertEquals(240, tick1.remainingSeconds)
        assertFalse(tick1.isCompleted)

        val paused = FocusTimerCalculator.pause(started, nowEpochMs = 70_000L)
        assertFalse(paused.isRunning)
        assertNull(paused.runningSinceEpochMs)
        assertEquals(60, paused.accumulatedElapsedSeconds)

        // Advancing wall clock while paused must not change elapsed time.
        val whilePaused = FocusTimerCalculator.compute(paused, nowEpochMs = 200_000L)
        assertEquals(60, whilePaused.elapsedSeconds)
        assertEquals(240, whilePaused.remainingSeconds)

        val resumed = FocusTimerCalculator.resume(paused, nowEpochMs = 200_000L)
        val afterResume = FocusTimerCalculator.compute(resumed, nowEpochMs = 230_000L)
        assertEquals(90, afterResume.elapsedSeconds)
        assertEquals(210, afterResume.remainingSeconds)
        assertFalse(afterResume.isCompleted)
    }

    @Test
    fun `detects completion after background expiration and guards negative clock jumps`() {
        val started = baseTimer(initialSeconds = 300, runningSinceEpochMs = 50_000L, isRunning = true)

        // Clock jumped backward -> clamps delta to 0.
        val backward = FocusTimerCalculator.compute(started, nowEpochMs = 10_000L)
        assertEquals(0, backward.elapsedSeconds)
        assertEquals(300, backward.remainingSeconds)
        assertFalse(backward.isCompleted)

        // App killed and reopened 10 minutes later -> clamps at 300s and marks completed.
        val expired = FocusTimerCalculator.compute(started, nowEpochMs = 650_000L)
        assertEquals(300, expired.elapsedSeconds)
        assertEquals(0, expired.remainingSeconds)
        assertTrue(expired.isCompleted)
    }
}
