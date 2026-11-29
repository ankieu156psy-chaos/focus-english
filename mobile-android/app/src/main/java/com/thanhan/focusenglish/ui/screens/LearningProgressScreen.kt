package com.thanhan.focusenglish.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thanhan.focusenglish.data.DailyTrendPoint
import com.thanhan.focusenglish.data.LearningEvaluationSummary

@Composable
fun LearningProgressScreen(
    summary: LearningEvaluationSummary,
    dueVocabCount: Int,
    pendingTaskCount: Int,
    modifier: Modifier = Modifier
) {
    val today = summary.todayStats
    val todayMinutes = today.focusSeconds / 60

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocalFireDepartment,
                            contentDescription = "Chuỗi ngày học",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "${summary.levelLabel} · Chuỗi ${summary.currentStreakDays} ngày",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        text = summary.coachingMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "Còn $pendingTaskCount bước chờ & $dueVocabCount từ đến hạn ôn hôm nay.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                }
            }
        }

        item {
            Text(
                text = "Kết quả hôm nay (${today.dateKey})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "Tập trung",
                    value = "$todayMinutes phút",
                    sub = "${today.tasksCompleted} bước xong",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Ôn từ vựng",
                    value = "${today.vocabReviewed} lượt",
                    sub = today.recallRatePercent()?.let { "Nhớ $it%" } ?: "Chưa ôn",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "Khớp phát âm",
                    value = today.averageSpeechMatchPercent()?.let { "$it%" } ?: "—",
                    sub = "${today.speechAttempts} lần nói",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Từ mới nạp",
                    value = "${today.newWordsImported} từ",
                    sub = "Tối đa 1 doc/ngày",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Xu hướng 7 ngày gần nhất (${summary.activeDaysLast7}/7 ngày có học)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    WeeklyBarChart(points = summary.last7DaysTrend)

                    val recallBar = (summary.weeklyRecallRatePercent ?: 0) / 100f
                    Text(
                        text = "Tỷ lệ nhớ từ tuần (SM-2): " +
                            (summary.weeklyRecallRatePercent?.let { "$it%" } ?: "Chưa có dữ liệu"),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (summary.weeklyRecallRatePercent != null) {
                        LinearProgressIndicator(
                            progress = { recallBar.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    val speechBar = (summary.weeklySpeechMatchPercent ?: 0) / 100f
                    Text(
                        text = "Tỷ lệ khớp từ khi nói tuần: " +
                            (summary.weeklySpeechMatchPercent?.let { "$it%" } ?: "Chưa có dữ liệu"),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (summary.weeklySpeechMatchPercent != null) {
                        LinearProgressIndicator(
                            progress = { speechBar.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Text(
                        text = "Tổng 7 ngày: ${summary.weeklyFocusMinutes} phút · ${summary.weeklyTasksCompleted} bước · ${summary.weeklyVocabReviewed} lượt ôn.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun WeeklyBarChart(points: List<DailyTrendPoint>) {
    val maxScale = maxOf(10, points.maxOfOrNull { it.focusMinutes + it.vocabReviewed * 2 } ?: 10)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(110.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        points.forEach { point ->
            val score = point.focusMinutes + point.vocabReviewed * 2
            val fraction = (score.toFloat() / maxScale.toFloat()).coerceIn(0.06f, 1f)
            val barColor = if (point.hasActivity) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom
            ) {
                Text(
                    text = if (point.focusMinutes > 0) "${point.focusMinutes}p" else if (point.vocabReviewed > 0) "${point.vocabReviewed}t" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .width(18.dp)
                        .height((64.dp * fraction).coerceAtLeast(6.dp))
                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                        .background(barColor)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = point.shortLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
