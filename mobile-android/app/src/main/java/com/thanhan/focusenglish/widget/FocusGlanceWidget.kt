package com.thanhan.focusenglish.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.Button
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.thanhan.focusenglish.MainActivity
import com.thanhan.focusenglish.data.CoreRepository
import com.thanhan.focusenglish.sync.FirebaseSyncWorker
import uniffi.core.TaskChunk
import uniffi.core.VocabItem

class FocusGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FocusGlanceWidget()
}

/**
 * Home Screen Widget powered by Jetpack Glance.
 * Displays 1 due vocabulary card and 1 anti-procrastination task chunk with a "Hoàn thành" action.
 */
class FocusGlanceWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = CoreRepository.getInstance(context)
        val now = CoreRepository.currentEpochSeconds()

        val dueVocab = repo.getDueVocabs(currentTs = now, limit = 1)
            .getOrNull()
            ?.firstOrNull()
        val nextTask = repo.getPendingTasks(limit = 1)
            .getOrNull()
            ?.firstOrNull()

        provideContent {
            GlanceTheme {
                WidgetContent(vocab = dueVocab, task = nextTask)
            }
        }
    }

    @Composable
    private fun WidgetContent(vocab: VocabItem?, task: TaskChunk?) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(GlanceTheme.colors.surface)
                .padding(12.dp)
                .clickable(actionStartActivity<MainActivity>()),
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = "FocusEnglish",
                style = TextStyle(
                    color = GlanceTheme.colors.primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            )
            Spacer(modifier = GlanceModifier.height(6.dp))

            // Micro-learning vocab card
            if (vocab != null) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = "${vocab.word} ${vocab.phonetic}".trim(),
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        Text(
                            text = vocab.meaning,
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurfaceVariant,
                                fontSize = 12.sp
                            ),
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Button(
                        text = "Đã nhớ",
                        onClick = actionRunCallback<ReviewVocabAction>(
                            actionParametersOf(PARAM_ITEM_ID to vocab.id)
                        )
                    )
                }
            } else {
                Text(
                    text = "Từ vựng: Không có từ đến hạn ôn.",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                )
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            // Anti-procrastination task chunk row
            if (task != null) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = "Bước nhỏ (${task.durationMinutes}p)",
                            style = TextStyle(
                                color = GlanceTheme.colors.secondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                        Text(
                            text = task.stepTitle,
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Button(
                        text = "Hoàn thành",
                        onClick = actionRunCallback<CompleteTaskAction>(
                            actionParametersOf(PARAM_ITEM_ID to task.id)
                        )
                    )
                }
            } else {
                Text(
                    text = "Nhiệm vụ: Mở app để bẻ nhỏ mục tiêu mới.",
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                )
            }
        }
    }

    companion object {
        val PARAM_ITEM_ID = ActionParameters.Key<String>("item_id")
    }
}

class CompleteTaskAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val taskId = parameters[FocusGlanceWidget.PARAM_ITEM_ID] ?: return
        val repo = CoreRepository.getInstance(context)
        repo.completeTaskChunk(taskId, CoreRepository.currentEpochSeconds().coerceAtLeast(0L))
        FocusGlanceWidget().updateAll(context)
        enqueueSyncIfSignedIn(context)
    }
}

class ReviewVocabAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val vocabId = parameters[FocusGlanceWidget.PARAM_ITEM_ID] ?: return
        val repo = CoreRepository.getInstance(context)
        repo.reviewVocab(vocabId, quality = 4, currentTs = CoreRepository.currentEpochSeconds().coerceAtLeast(0L))
        FocusGlanceWidget().updateAll(context)
        enqueueSyncIfSignedIn(context)
    }
}

private fun enqueueSyncIfSignedIn(context: Context) {
    if (FirebaseApp.getApps(context).isNotEmpty() && FirebaseAuth.getInstance().currentUser != null) {
        FirebaseSyncWorker.enqueueNow(context)
    }
}
