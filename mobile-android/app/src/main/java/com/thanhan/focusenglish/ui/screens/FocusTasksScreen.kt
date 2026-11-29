package com.thanhan.focusenglish.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thanhan.focusenglish.ui.FocusUiState
import uniffi.core.TaskChunk

@Composable
fun FocusTasksScreen(
    state: FocusUiState,
    onBreakdownGoal: (String) -> Unit,
    onAddManualChunk: (goal: String, stepTitle: String, minutes: Int) -> Unit,
    onStartFocus: (TaskChunk) -> Unit,
    onToggleTimer: () -> Unit,
    onStopAndLogSession: (completed: Boolean) -> Unit,
    onCompleteTask: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var goalInput by remember { mutableStateOf("") }
    var manualStepInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            FocusTimerCard(
                state = state,
                onToggleTimer = onToggleTimer,
                onCompleteActive = { onStopAndLogSession(true) },
                onStopActive = { onStopAndLogSession(false) }
            )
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
                        text = "Bẻ nhỏ mục tiêu chống trì hoãn",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = goalInput,
                        onValueChange = { goalInput = it },
                        label = { Text("Mục tiêu lớn (VD: Học 10 từ IELTS & viết 1 đoạn)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Button(
                        onClick = {
                            onBreakdownGoal(goalInput)
                            goalInput = ""
                        },
                        enabled = goalInput.isNotBlank() && !state.isChunkingBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (state.isChunkingBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.height(18.dp).width(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Chia nhỏ thành bước 5–15 phút")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = manualStepInput,
                            onValueChange = { manualStepInput = it },
                            label = { Text("Hoặc tự thêm 1 bước 5p") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        FilledTonalButton(
                            onClick = {
                                onAddManualChunk(goalInput, manualStepInput, 5)
                                manualStepInput = ""
                            },
                            enabled = manualStepInput.isNotBlank()
                        ) {
                            Text("Thêm")
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Các bước đang chờ (${state.pendingTasks.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (state.pendingTasks.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Chưa có bước nhỏ nào. Nhập một mục tiêu ở trên để bắt đầu ngay trong 5 phút.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(state.pendingTasks, key = { it.id }) { task ->
                TaskChunkRow(
                    task = task,
                    isActive = state.activeFocusTask?.id == task.id,
                    onStartFocus = { onStartFocus(task) },
                    onComplete = { onCompleteTask(task.id) }
                )
            }
        }
    }
}

@Composable
private fun FocusTimerCard(
    state: FocusUiState,
    onToggleTimer: () -> Unit,
    onCompleteActive: () -> Unit,
    onStopActive: () -> Unit
) {
    val activeTask = state.activeFocusTask
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Focus Timer",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            if (activeTask == null) {
                Text(
                    text = "Chọn nút Tập trung ở một bước bên dưới để bắt đầu đếm giờ.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            } else {
                Text(
                    text = activeTask.stepTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                val minutes = state.remainingSeconds / 60
                val seconds = state.remainingSeconds % 60
                Text(
                    text = "%02d:%02d".format(minutes, seconds),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                val progress = if (state.initialFocusSeconds > 0) {
                    1f - (state.remainingSeconds.toFloat() / state.initialFocusSeconds.toFloat())
                } else 0f
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(onClick = onToggleTimer, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = if (state.isTimerRunning) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (state.isTimerRunning) "Tạm dừng" else "Tiếp tục")
                    }
                    FilledTonalButton(onClick = onCompleteActive) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Xong")
                    }
                    OutlinedButton(onClick = onStopActive) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskChunkRow(
    task: TaskChunk,
    isActive: Boolean,
    onStartFocus: () -> Unit,
    onComplete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "${task.parentGoal} • ${task.durationMinutes} phút",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = task.stepTitle,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onStartFocus) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Tập trung")
                }
                OutlinedButton(onClick = onComplete) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Hoàn thành")
                }
            }
        }
    }
}
