package com.thanhan.focusenglish.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Compact 1-document-per-day learning summary synced to `users/{uid}/daily_stats/{date_key}`
 * so analytics & evaluation remain ultra-lightweight on Firebase Spark Plan.
 */
@Serializable
data class DailyLearningStats(
    @SerialName("date_key") val dateKey: String,
    @SerialName("vocab_reviewed") val vocabReviewed: Int = 0,
    @SerialName("vocab_remembered") val vocabRemembered: Int = 0,
    @SerialName("speech_attempts") val speechAttempts: Int = 0,
    @SerialName("speech_score_total") val speechScoreTotal: Int = 0,
    @SerialName("focus_seconds") val focusSeconds: Int = 0,
    @SerialName("tasks_completed") val tasksCompleted: Int = 0,
    @SerialName("new_words_imported") val newWordsImported: Int = 0,
    @SerialName("updated_at") val updatedAt: Long = 0L
) {
    fun hasActivity(): Boolean =
        vocabReviewed > 0 ||
            speechAttempts > 0 ||
            focusSeconds > 0 ||
            tasksCompleted > 0 ||
            newWordsImported > 0

    fun recallRatePercent(): Int? =
        if (vocabReviewed > 0) ((vocabRemembered.toFloat() / vocabReviewed.toFloat()) * 100f).toInt().coerceIn(0, 100)
        else null

    fun averageSpeechMatchPercent(): Int? =
        if (speechAttempts > 0) (speechScoreTotal / speechAttempts).coerceIn(0, 100)
        else null

    fun sanitizedForFirestoreOrNull(): DailyLearningStats? {
        if (!DATE_KEY_REGEX.matches(dateKey)) return null
        val safeReviewed = vocabReviewed.coerceIn(0, 100_000)
        val safeRemembered = vocabRemembered.coerceIn(0, safeReviewed)
        return copy(
            vocabReviewed = safeReviewed,
            vocabRemembered = safeRemembered,
            speechAttempts = speechAttempts.coerceIn(0, 100_000),
            speechScoreTotal = speechScoreTotal.coerceIn(0, 10_000_000),
            focusSeconds = focusSeconds.coerceIn(0, 864_000),
            tasksCompleted = tasksCompleted.coerceIn(0, 10_000),
            newWordsImported = newWordsImported.coerceIn(0, 10_000),
            updatedAt = updatedAt.coerceAtLeast(0L)
        )
    }

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "date_key" to dateKey,
        "vocab_reviewed" to vocabReviewed,
        "vocab_remembered" to vocabRemembered,
        "speech_attempts" to speechAttempts,
        "speech_score_total" to speechScoreTotal,
        "focus_seconds" to focusSeconds,
        "tasks_completed" to tasksCompleted,
        "new_words_imported" to newWordsImported,
        "updated_at" to updatedAt
    )

    companion object {
        private val DATE_KEY_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        fun mergeByLatestOrMax(local: DailyLearningStats?, remote: DailyLearningStats): DailyLearningStats {
            val cleanRemote = remote.sanitizedForFirestoreOrNull() ?: return local ?: remote
            if (local == null) return cleanRemote
            val cleanLocal = local.sanitizedForFirestoreOrNull() ?: return cleanRemote
            return if (cleanRemote.updatedAt >= cleanLocal.updatedAt) {
                // Keep monotonic progress counts while respecting newer snapshot.
                cleanRemote.copy(
                    vocabReviewed = maxOf(cleanLocal.vocabReviewed, cleanRemote.vocabReviewed),
                    vocabRemembered = maxOf(cleanLocal.vocabRemembered, cleanRemote.vocabRemembered)
                        .coerceAtMost(maxOf(cleanLocal.vocabReviewed, cleanRemote.vocabReviewed)),
                    speechAttempts = maxOf(cleanLocal.speechAttempts, cleanRemote.speechAttempts),
                    speechScoreTotal = maxOf(cleanLocal.speechScoreTotal, cleanRemote.speechScoreTotal),
                    focusSeconds = maxOf(cleanLocal.focusSeconds, cleanRemote.focusSeconds),
                    tasksCompleted = maxOf(cleanLocal.tasksCompleted, cleanRemote.tasksCompleted),
                    newWordsImported = maxOf(cleanLocal.newWordsImported, cleanRemote.newWordsImported),
                    updatedAt = maxOf(cleanLocal.updatedAt, cleanRemote.updatedAt)
                )
            } else {
                cleanLocal
            }
        }
    }
}

data class DailyTrendPoint(
    val dateKey: String,
    val shortLabel: String,
    val focusMinutes: Int,
    val vocabReviewed: Int,
    val hasActivity: Boolean
)

data class LearningEvaluationSummary(
    val todayStats: DailyLearningStats,
    val currentStreakDays: Int,
    val activeDaysLast7: Int,
    val weeklyFocusMinutes: Int,
    val weeklyVocabReviewed: Int,
    val weeklyTasksCompleted: Int,
    val weeklyRecallRatePercent: Int?,
    val weeklySpeechMatchPercent: Int?,
    val levelLabel: String,
    val coachingMessage: String,
    val last7DaysTrend: List<DailyTrendPoint>
)

object LearningEvaluator {

    private val isoFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun evaluate(
        statsByDate: Map<String, DailyLearningStats>,
        todayKey: String
    ): LearningEvaluationSummary {
        val todayDate = runCatching { LocalDate.parse(todayKey, isoFormatter) }
            .getOrElse { LocalDate.now() }
        val todayStats = statsByDate[todayKey] ?: DailyLearningStats(dateKey = todayKey)

        // Streak counts consecutive active days up to today (or yesterday if today not started yet).
        var streak = 0
        var cursor = if (todayStats.hasActivity()) todayDate else todayDate.minusDays(1)
        while (true) {
            val key = cursor.format(isoFormatter)
            val entry = statsByDate[key]
            if (entry != null && entry.hasActivity()) {
                streak++
                cursor = cursor.minusDays(1)
            } else {
                break
            }
        }

        val last7Dates = (6 downTo 0).map { offset -> todayDate.minusDays(offset.toLong()) }
        val last7Stats = last7Dates.map { date ->
            val key = date.format(isoFormatter)
            key to (statsByDate[key] ?: DailyLearningStats(dateKey = key))
        }

        val trend = last7Dates.zip(last7Stats).map { (date, pair) ->
            val (key, item) = pair
            DailyTrendPoint(
                dateKey = key,
                shortLabel = "%02d/%02d".format(date.dayOfMonth, date.monthValue),
                focusMinutes = item.focusSeconds / 60,
                vocabReviewed = item.vocabReviewed,
                hasActivity = item.hasActivity()
            )
        }

        val activeDays7 = last7Stats.count { it.second.hasActivity() }
        val weeklyFocusSec = last7Stats.sumOf { it.second.focusSeconds }
        val weeklyReviewed = last7Stats.sumOf { it.second.vocabReviewed }
        val weeklyRemembered = last7Stats.sumOf { it.second.vocabRemembered }
        val weeklyTasks = last7Stats.sumOf { it.second.tasksCompleted }
        val weeklySpeechAttempts = last7Stats.sumOf { it.second.speechAttempts }
        val weeklySpeechTotal = last7Stats.sumOf { it.second.speechScoreTotal }

        val recallPercent = if (weeklyReviewed > 0) {
            ((weeklyRemembered.toFloat() / weeklyReviewed.toFloat()) * 100f).toInt().coerceIn(0, 100)
        } else null

        val speechPercent = if (weeklySpeechAttempts > 0) {
            (weeklySpeechTotal / weeklySpeechAttempts).coerceIn(0, 100)
        } else null

        val (levelLabel, message) = buildCoachingInsight(
            todayStats = todayStats,
            streak = streak,
            recallPercent = recallPercent,
            speechPercent = speechPercent,
            weeklyFocusMinutes = weeklyFocusSec / 60
        )

        return LearningEvaluationSummary(
            todayStats = todayStats,
            currentStreakDays = streak,
            activeDaysLast7 = activeDays7,
            weeklyFocusMinutes = weeklyFocusSec / 60,
            weeklyVocabReviewed = weeklyReviewed,
            weeklyTasksCompleted = weeklyTasks,
            weeklyRecallRatePercent = recallPercent,
            weeklySpeechMatchPercent = speechPercent,
            levelLabel = levelLabel,
            coachingMessage = message,
            last7DaysTrend = trend
        )
    }

    private fun buildCoachingInsight(
        todayStats: DailyLearningStats,
        streak: Int,
        recallPercent: Int?,
        speechPercent: Int?,
        weeklyFocusMinutes: Int
    ): Pair<String, String> {
        if (!todayStats.hasActivity() && weeklyFocusMinutes == 0) {
            return "Khởi động" to "Hãy bắt đầu bằng 1 bước nhỏ 5 phút hoặc nạp gói 5 từ mới hôm nay để tạo đà."
        }
        if (recallPercent != null && recallPercent < 60) {
            return "Cần củng cố trí nhớ" to "Tỷ lệ nhớ từ tuần này là $recallPercent%. Hãy ưu tiên ôn thẻ Quên/Khó và đọc to câu ví dụ trước khi nạp thêm từ mới."
        }
        if (speechPercent != null && speechPercent < 65) {
            return "Tăng cường luyện nói" to "Độ khớp từ khi nói đạt $speechPercent%. Thử bấm 'Chậm' để nghe nhịp điệu rồi nói lại từng cụm ngắn."
        }
        if (streak >= 5 && (recallPercent == null || recallPercent >= 80)) {
            return "Nhịp độ xuất sắc" to "Bạn đang giữ chuỗi $streak ngày liên tiếp với $weeklyFocusMinutes phút tập trung trong 7 ngày. Duy trì thói quen này nhé!"
        }
        if (todayStats.hasActivity()) {
            val mins = todayStats.focusSeconds / 60
            return "Đang giữ nhịp tốt" to "Hôm nay bạn đã hoàn thành ${todayStats.tasksCompleted} bước, ôn ${todayStats.vocabReviewed} lượt từ và tập trung $mins phút."
        }
        return "Duy trì chuỗi $streak ngày" to "Bạn đã có chuỗi $streak ngày học trước đó — chỉ cần 1 phiên 5 phút hôm nay để nối tiếp chuỗi."
    }
}
