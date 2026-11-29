package com.thanhan.focusenglish.ui

import android.app.Application
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.thanhan.focusenglish.ai.SpeechAndGoalAssistant
import com.thanhan.focusenglish.data.CoreRepository
import com.thanhan.focusenglish.data.FirestoreSchemaConstraints
import com.thanhan.focusenglish.data.SyncPreferences
import com.thanhan.focusenglish.sync.FirebaseSyncWorker
import com.thanhan.focusenglish.widget.FocusGlanceWidget
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import uniffi.core.FocusSession
import uniffi.core.TaskChunk
import uniffi.core.VocabItem
import java.util.UUID

data class FocusUiState(
    val pendingTasks: List<TaskChunk> = emptyList(),
    val dueVocabs: List<VocabItem> = emptyList(),
    val activeFocusTask: TaskChunk? = null,
    val remainingSeconds: Int = 0,
    val initialFocusSeconds: Int = 0,
    val isTimerRunning: Boolean = false,
    val isChunkingBusy: Boolean = false,
    val isListeningSpeech: Boolean = false,
    val ttsReady: Boolean = false,
    val lastSpokenText: String = "",
    val pronunciationScore: Int? = null,
    val firebaseAvailable: Boolean = false,
    val userEmail: String? = null,
    val userUid: String? = null,
    val lastSyncTs: Long = 0L,
    val syncStatus: String = "Chưa đồng bộ",
    val geminiApiKey: String = "",
    val bannerMessage: String? = null
)

class FocusViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val coreRepo = CoreRepository.getInstance(appContext)
    private val syncPrefs = SyncPreferences(appContext)
    private val assistant = SpeechAndGoalAssistant(appContext)

    private val _uiState = MutableStateFlow(FocusUiState())
    val uiState: StateFlow<FocusUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    private var focusStartTs: Long = 0L

    init {
        assistant.initTts { ready ->
            _uiState.update { it.copy(ttsReady = ready) }
        }
        observePreferences()
        refreshFirebaseUser()
        refreshCoreData()
    }

    private fun observePreferences() {
        viewModelScope.launch {
            syncPrefs.lastSyncTsFlow.collect { ts ->
                _uiState.update { it.copy(lastSyncTs = ts) }
            }
        }
        viewModelScope.launch {
            syncPrefs.lastSyncStatusFlow.collect { status ->
                _uiState.update { it.copy(syncStatus = status) }
            }
        }
        viewModelScope.launch {
            syncPrefs.geminiApiKeyFlow.collect { key ->
                _uiState.update { it.copy(geminiApiKey = key) }
            }
        }
    }

    fun refreshFirebaseUser() {
        val available = FirebaseApp.getApps(appContext).isNotEmpty()
        val user = if (available) FirebaseAuth.getInstance().currentUser else null
        _uiState.update {
            it.copy(
                firebaseAvailable = available,
                userEmail = user?.email,
                userUid = user?.uid
            )
        }
    }

    fun refreshCoreData() {
        viewModelScope.launch {
            val now = CoreRepository.currentEpochSeconds()
            val tasksRes = coreRepo.getPendingTasks(limit = 50)
            val vocabsRes = coreRepo.getDueVocabs(currentTs = now, limit = 20)

            val firstError = tasksRes.exceptionOrNull()?.message ?: vocabsRes.exceptionOrNull()?.message
            _uiState.update { state ->
                state.copy(
                    pendingTasks = tasksRes.getOrElse { state.pendingTasks },
                    dueVocabs = vocabsRes.getOrElse { state.dueVocabs },
                    bannerMessage = firstError ?: state.bannerMessage
                )
            }
        }
    }

    fun breakdownGoal(goal: String) {
        if (goal.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isChunkingBusy = true, bannerMessage = null) }
            val (chunks, info) = assistant.breakdownGoalIntoChunks(goal, _uiState.value.geminiApiKey)
            val saveRes = if (chunks.isNotEmpty()) {
                coreRepo.upsertTaskChunks(chunks)
            } else {
                Result.success(Unit)
            }
            _uiState.update {
                it.copy(
                    isChunkingBusy = false,
                    bannerMessage = saveRes.exceptionOrNull()?.message ?: info
                )
            }
            refreshCoreData()
            refreshWidgetAndSync()
        }
    }

    fun addManualChunk(goal: String, stepTitle: String, durationMinutes: Int) {
        val cleanStep = stepTitle.trim().take(FirestoreSchemaConstraints.MAX_STEP_TITLE_LENGTH)
        if (cleanStep.isEmpty()) return
        viewModelScope.launch {
            val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
            val cleanGoal = goal.trim()
                .ifBlank { "Mục tiêu cá nhân" }
                .take(FirestoreSchemaConstraints.MAX_GOAL_LENGTH)
            val chunk = TaskChunk(
                id = UUID.randomUUID().toString(),
                parentGoal = cleanGoal,
                stepTitle = cleanStep,
                durationMinutes = durationMinutes.coerceIn(
                    FirestoreSchemaConstraints.MIN_DURATION_MINUTES,
                    FirestoreSchemaConstraints.MAX_DURATION_MINUTES
                ),
                isCompleted = false,
                updatedAt = now,
                isDeleted = false
            )
            val res = coreRepo.upsertTaskChunks(listOf(chunk))
            if (res.isFailure) {
                _uiState.update { it.copy(bannerMessage = res.exceptionOrNull()?.message) }
            }
            refreshCoreData()
            refreshWidgetAndSync()
        }
    }

    fun completeTask(taskId: String) {
        if (_uiState.value.activeFocusTask?.id == taskId) {
            stopAndLogFocusSession(completed = true)
            return
        }
        viewModelScope.launch {
            val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
            val res = coreRepo.completeTaskChunk(taskId, now)
            if (res.isFailure) {
                _uiState.update { it.copy(bannerMessage = res.exceptionOrNull()?.message) }
            }
            refreshCoreData()
            refreshWidgetAndSync()
        }
    }

    fun startFocusForTask(task: TaskChunk) {
        timerJob?.cancel()
        val clampedMinutes = task.durationMinutes.coerceIn(
            FirestoreSchemaConstraints.MIN_DURATION_MINUTES,
            FirestoreSchemaConstraints.MAX_DURATION_MINUTES
        )
        val totalSeconds = clampedMinutes * 60
        focusStartTs = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
        _uiState.update {
            it.copy(
                activeFocusTask = task,
                initialFocusSeconds = totalSeconds,
                remainingSeconds = totalSeconds,
                isTimerRunning = true
            )
        }
        launchTimerLoop()
    }

    fun toggleFocusTimer() {
        val state = _uiState.value
        if (state.activeFocusTask == null) return
        if (state.isTimerRunning) {
            timerJob?.cancel()
            _uiState.update { it.copy(isTimerRunning = false) }
        } else {
            _uiState.update { it.copy(isTimerRunning = true) }
            launchTimerLoop()
        }
    }

    fun stopAndLogFocusSession(completed: Boolean) {
        timerJob?.cancel()
        val state = _uiState.value
        val activeTask = state.activeFocusTask ?: return
        val capturedStartTs = focusStartTs
        focusStartTs = 0L
        val elapsedSeconds = (state.initialFocusSeconds - state.remainingSeconds)
            .coerceIn(
                FirestoreSchemaConstraints.MIN_DURATION_SECONDS,
                FirestoreSchemaConstraints.MAX_DURATION_SECONDS
            )

        _uiState.update {
            it.copy(
                activeFocusTask = null,
                remainingSeconds = 0,
                initialFocusSeconds = 0,
                isTimerRunning = false
            )
        }

        if (elapsedSeconds > 0 || completed) {
            viewModelScope.launch {
                val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
                val session = FocusSession(
                    id = UUID.randomUUID().toString(),
                    taskId = activeTask.id.take(FirestoreSchemaConstraints.MAX_ID_LENGTH),
                    startTs = (if (capturedStartTs > 0L) capturedStartTs else now).coerceAtLeast(0L),
                    durationSeconds = elapsedSeconds,
                    completed = completed,
                    updatedAt = now
                )
                val logRes = coreRepo.logFocusSession(session)
                val completeRes = if (completed) {
                    coreRepo.completeTaskChunk(activeTask.id, now)
                } else {
                    Result.success(Unit)
                }
                val err = logRes.exceptionOrNull()?.message ?: completeRes.exceptionOrNull()?.message
                if (err != null) {
                    _uiState.update { it.copy(bannerMessage = err) }
                }
                refreshCoreData()
                refreshWidgetAndSync()
            }
        }
    }

    private fun launchTimerLoop() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (_uiState.value.isTimerRunning && _uiState.value.remainingSeconds > 0) {
                delay(1_000L)
                val current = _uiState.value
                if (!current.isTimerRunning || current.activeFocusTask == null) break
                val next = (current.remainingSeconds - 1).coerceAtLeast(0)
                _uiState.update { it.copy(remainingSeconds = next) }
                if (next == 0) {
                    stopAndLogFocusSession(completed = true)
                    break
                }
            }
        }
    }

    fun addVocab(word: String, phonetic: String, meaning: String, example: String) {
        val cleanWord = word.trim().take(FirestoreSchemaConstraints.MAX_WORD_LENGTH)
        val cleanMeaning = meaning.trim().take(FirestoreSchemaConstraints.MAX_MEANING_LENGTH)
        if (cleanWord.isEmpty() || cleanMeaning.isEmpty()) return
        viewModelScope.launch {
            val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
            val item = VocabItem(
                id = UUID.randomUUID().toString(),
                word = cleanWord,
                phonetic = phonetic.trim().take(FirestoreSchemaConstraints.MAX_PHONETIC_LENGTH),
                meaning = cleanMeaning,
                example = example.trim().take(FirestoreSchemaConstraints.MAX_EXAMPLE_LENGTH),
                nextReviewTs = now,
                intervalDays = 1,
                updatedAt = now,
                isDeleted = false
            )
            val res = coreRepo.upsertVocab(item)
            if (res.isFailure) {
                _uiState.update { it.copy(bannerMessage = res.exceptionOrNull()?.message) }
            }
            refreshCoreData()
            refreshWidgetAndSync()
        }
    }

    fun reviewVocab(id: String, quality: Int) {
        viewModelScope.launch {
            val now = CoreRepository.currentEpochSeconds()
            val res = coreRepo.reviewVocab(id, quality, now)
            if (res.isFailure) {
                _uiState.update { it.copy(bannerMessage = res.exceptionOrNull()?.message) }
            } else {
                _uiState.update { it.copy(lastSpokenText = "", pronunciationScore = null) }
            }
            refreshCoreData()
            refreshWidgetAndSync()
        }
    }

    fun speakText(text: String, slow: Boolean = false) {
        assistant.speak(text, slow)
    }

    fun startPronunciationPractice(targetPhrase: String) {
        _uiState.update { it.copy(lastSpokenText = "", pronunciationScore = null, bannerMessage = null) }
        assistant.startPronunciationCheck(
            targetPhrase = targetPhrase,
            onListening = { listening ->
                _uiState.update { it.copy(isListeningSpeech = listening) }
            },
            onResult = { recognized, score ->
                _uiState.update {
                    it.copy(
                        lastSpokenText = recognized,
                        pronunciationScore = score
                    )
                }
            },
            onError = { msg ->
                _uiState.update { it.copy(bannerMessage = msg) }
            }
        )
    }

    fun signIn(email: String, password: String) {
        if (!_uiState.value.firebaseAvailable) {
            _uiState.update { it.copy(bannerMessage = "Chưa có google-services.json trong mobile-android/app/.") }
            return
        }
        viewModelScope.launch {
            try {
                FirebaseAuth.getInstance().signInWithEmailAndPassword(email.trim(), password).await()
                refreshFirebaseUser()
                triggerDeltaSyncNow()
            } catch (e: Exception) {
                _uiState.update { it.copy(bannerMessage = "Đăng nhập thất bại: ${e.message}") }
            }
        }
    }

    fun signUp(email: String, password: String) {
        if (!_uiState.value.firebaseAvailable) {
            _uiState.update { it.copy(bannerMessage = "Chưa có google-services.json trong mobile-android/app/.") }
            return
        }
        viewModelScope.launch {
            try {
                FirebaseAuth.getInstance().createUserWithEmailAndPassword(email.trim(), password).await()
                refreshFirebaseUser()
                triggerDeltaSyncNow()
            } catch (e: Exception) {
                _uiState.update { it.copy(bannerMessage = "Đăng ký thất bại: ${e.message}") }
            }
        }
    }

    fun signOut() {
        if (_uiState.value.firebaseAvailable) {
            FirebaseAuth.getInstance().signOut()
            refreshFirebaseUser()
        }
    }

    fun saveGeminiApiKey(key: String) {
        viewModelScope.launch {
            syncPrefs.setGeminiApiKey(key)
            _uiState.update { it.copy(bannerMessage = "Đã lưu Gemini API Key cục bộ.") }
        }
    }

    fun triggerDeltaSyncNow() {
        if (_uiState.value.firebaseAvailable) {
            FirebaseSyncWorker.enqueueNow(appContext)
        } else {
            _uiState.update { it.copy(bannerMessage = "Chưa cấu hình google-services.json để đồng bộ Firebase.") }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    private suspend fun refreshWidgetAndSync() {
        FocusGlanceWidget().updateAll(appContext)
        if (_uiState.value.firebaseAvailable && _uiState.value.userUid != null) {
            FirebaseSyncWorker.enqueueNow(appContext)
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
        assistant.release()
    }
}
