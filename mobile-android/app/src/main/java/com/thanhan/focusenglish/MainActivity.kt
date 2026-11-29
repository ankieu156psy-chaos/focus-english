package com.thanhan.focusenglish

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thanhan.focusenglish.ui.FocusViewModel
import com.thanhan.focusenglish.ui.screens.EnglishSpeechScreen
import com.thanhan.focusenglish.ui.screens.FocusTasksScreen
import com.thanhan.focusenglish.ui.screens.LearningProgressScreen
import com.thanhan.focusenglish.ui.screens.SyncAccountScreen
import com.thanhan.focusenglish.ui.theme.FocusEnglishTheme

class MainActivity : ComponentActivity() {

    private val viewModel: FocusViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FocusEnglishTheme {
                FocusEnglishRoot(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun FocusEnglishRoot(viewModel: FocusViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = "Tập trung") },
                    label = { Text("Tập trung") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.RecordVoiceOver, contentDescription = "Tiếng Anh") },
                    label = { Text("Tiếng Anh") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Assessment, contentDescription = "Kết quả") },
                    label = { Text("Kết quả") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.CloudSync, contentDescription = "Đồng bộ") },
                    label = { Text("Đồng bộ") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            state.bannerMessage?.let { message ->
                Snackbar(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    action = {
                        TextButton(onClick = viewModel::dismissBanner) {
                            Text("Đóng", color = MaterialTheme.colorScheme.inversePrimary)
                        }
                    }
                ) {
                    Text(message)
                }
            }

            when (selectedTab) {
                0 -> FocusTasksScreen(
                    state = state,
                    onBreakdownGoal = viewModel::breakdownGoal,
                    onAddManualChunk = viewModel::addManualChunk,
                    onStartFocus = viewModel::startFocusForTask,
                    onToggleTimer = viewModel::toggleFocusTimer,
                    onStopAndLogSession = viewModel::stopAndLogFocusSession,
                    onCompleteTask = viewModel::completeTask,
                    modifier = Modifier.weight(1f)
                )

                1 -> EnglishSpeechScreen(
                    state = state,
                    onSpeak = viewModel::speakText,
                    onPracticeSpeech = viewModel::startPronunciationPractice,
                    onReviewVocab = viewModel::reviewVocab,
                    onAddVocab = viewModel::addVocab,
                    onImportDailyWord = { seed, pack -> viewModel.importDailyWord(seed, pack) },
                    onImportAllDailyWords = { pack -> viewModel.importAllDailyWords(pack) },
                    modifier = Modifier.weight(1f)
                )

                2 -> LearningProgressScreen(
                    summary = state.learningEvaluation,
                    dueVocabCount = state.dueVocabs.size,
                    pendingTaskCount = state.pendingTasks.size,
                    modifier = Modifier.weight(1f)
                )

                else -> SyncAccountScreen(
                    state = state,
                    onSignIn = viewModel::signIn,
                    onSignUp = viewModel::signUp,
                    onSignOut = viewModel::signOut,
                    onSyncNow = viewModel::triggerDeltaSyncNow,
                    onSaveGeminiKey = viewModel::saveGeminiApiKey,
                    onClearGeminiKey = viewModel::clearGeminiApiKey,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
