package com.thanhan.focusenglish.ui

import kotlinx.serialization.Serializable

/**
 * Snapshot of an active or paused focus timer persisted across process death and backgrounding.
 */
@Serializable
data class PersistedTimerState(
    val taskId: String,
    val parentGoal: String,
    val stepTitle: String,
    val durationMinutes: Int,
    val initialSeconds: Int,
    val startedEpochTs: Long,
    val accumulatedElapsedSeconds: Int,
    val runningSinceEpochMs: Long?,
    val isRunning: Boolean
)

data class ComputedTimerTick(
    val elapsedSeconds: Int,
    val remainingSeconds: Int,
    val isCompleted: Boolean
)

/**
 * Pure monotonic-delta timer arithmetic shared by [FocusViewModel] and JVM unit tests.
 */
object FocusTimerCalculator {

    fun compute(state: PersistedTimerState, nowEpochMs: Long): ComputedTimerTick {
        val runningDeltaSeconds = if (state.isRunning && state.runningSinceEpochMs != null) {
            ((nowEpochMs - state.runningSinceEpochMs) / 1_000L)
                .coerceAtLeast(0L)
                .coerceAtMost(86_400L)
                .toInt()
        } else {
            0
        }
        val totalElapsed = (state.accumulatedElapsedSeconds + runningDeltaSeconds)
            .coerceIn(0, state.initialSeconds.coerceAtLeast(0))
        val remaining = (state.initialSeconds - totalElapsed).coerceAtLeast(0)
        return ComputedTimerTick(
            elapsedSeconds = totalElapsed,
            remainingSeconds = remaining,
            isCompleted = remaining == 0 && state.initialSeconds > 0
        )
    }

    fun pause(state: PersistedTimerState, nowEpochMs: Long): PersistedTimerState {
        if (!state.isRunning) return state
        val tick = compute(state, nowEpochMs)
        return state.copy(
            accumulatedElapsedSeconds = tick.elapsedSeconds,
            runningSinceEpochMs = null,
            isRunning = false
        )
    }

    fun resume(state: PersistedTimerState, nowEpochMs: Long): PersistedTimerState {
        if (state.isRunning) return state
        return state.copy(
            runningSinceEpochMs = nowEpochMs,
            isRunning = true
        )
    }
}
