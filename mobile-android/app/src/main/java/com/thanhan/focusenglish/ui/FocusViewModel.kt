package com.thanhan.focusenglish.ui

import android.app.Application
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.thanhan.focusenglish.ai.SpeechAndGoalAssistant
import com.thanhan.focusenglish.data.CoreRepository
import com.thanhan.focusenglish.data.DailyWordPack
import com.thanhan.focusenglish.data.DailyWordPacks
import com.thanhan.focusenglish.data.DailyWordSeed
import com.thanhan.focusenglish.data.FirestoreSchemaConstraints
import com.thanhan.focusenglish.data.LearningEvaluationSummary
import com.thanhan.focusenglish.data.LearningEvaluator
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
    val hasGeminiApiKey: Boolean = false,
    val maskedGeminiApiKey: String = "",
    val todayDailyPack: DailyWordPack = DailyWordPacks.offlinePackForDate(DailyWordPacks.todayDateKey()),
    val importedDailyWordIds: Set<String> = emptySet(),
    val learningEvaluation: LearningEvaluationSummary = LearningEvaluator.evaluate(
        emptyMap(),
        DailyWordPacks.todayDateKey()
    ),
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
    private var activePersistedTimer: PersistedTimerState? = null

    init {
        assistant.initTts { ready ->
            _uiState.update { it.copy(ttsReady = ready) }
        }
        observePreferences()
        refreshFirebaseUser()
        restorePersistedTimer()
        loadTodayDailyPack(forceRefreshRemote = false)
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
            syncPrefs.dailyStatsFlow.collect { statsMap ->
                val summary = LearningEvaluator.evaluate(statsMap, DailyWordPacks.todayDateKey())
                _uiState.update { it.copy(learningEvaluation = summary) }
            }
        }
        viewModelScope.launch {
            syncPrefs.importedDailyWordIdsFlow.collect { ids ->
                _uiState.update { it.copy(importedDailyWordIds = ids) }
            }
        }
        viewModelScope.launch {
            refreshGeminiKeyStatus()
        }
    }

    private suspend fun refreshGeminiKeyStatus() {
        val masked = syncPrefs.getMaskedGeminiApiKey()
        _uiState.update {
            it.copy(
                hasGeminiApiKey = masked.isNotBlank(),
                maskedGeminiApiKey = masked
            )
        }
    }

    private fun restorePersistedTimer() {
        viewModelScope.launch {
            val saved = syncPrefs.getTimerState() ?: return@launch
            val nowMs = System.currentTimeMillis()
            val tick = FocusTimerCalculator.compute(saved, nowMs)
            val restoredTask = TaskChunk(
                id = saved.taskId,
                parentGoal = saved.parentGoal,
                stepTitle = saved.stepTitle,
                durationMinutes = saved.durationMinutes,
                isCompleted = false,
                updatedAt = saved.startedEpochTs,
                isDeleted = false
            )

            if (tick.isCompleted) {
                val pausedFinished = FocusTimerCalculator.pause(saved, nowMs)
                activePersistedTimer = pausedFinished
                syncPrefs.saveTimerState(pausedFinished)
                _uiState.update {
                    it.copy(
                        activeFocusTask = restoredTask,
                        initialFocusSeconds = saved.initialSeconds,
                        remainingSeconds = 0,
                        isTimerRunning = false,
                        bannerMessage = "Phiên tập trung \"${saved.stepTitle}\" đã hết giờ khi chạy nền — bấm Xong để ghi nhận."
                    )
                }
            } else {
                activePersistedTimer = saved
                _uiState.update {
                    it.copy(
                        activeFocusTask = restoredTask,
                        initialFocusSeconds = saved.initialSeconds,
                        remainingSeconds = tick.remainingSeconds,
                        isTimerRunning = saved.isRunning,
                        bannerMessage = "Đã khôi phục phiên tập trung: ${saved.stepTitle}"
                    )
                }
                if (saved.isRunning) {
                    launchTimerLoop()
                }
            }
        }
    }

    fun loadTodayDailyPack(forceRefreshRemote: Boolean = false) {
        viewModelScope.launch {
            val todayKey = DailyWordPacks.todayDateKey()
            val pack = FirebaseSyncWorker.loadDailyPackCachedOrRemote(
                context = appContext,
                prefs = syncPrefs,
                dateKey = todayKey,
                forceRefreshRemote = forceRefreshRemote
            )
            _uiState.update { it.copy(todayDailyPack = pack) }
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
            val vocabsRes = coreRepo.getDueVocabs(currentTs = now, limit = 50)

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
            val apiKey = syncPrefs.getGeminiApiKey()
            val (chunks, info) = assistant.breakdownGoalIntoChunks(goal, apiKey)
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
            } else {
                syncPrefs.recordTaskCompleted(DailyWordPacks.todayDateKey(), now)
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
        val nowSec = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
        val nowMs = System.currentTimeMillis()

        val persisted = PersistedTimerState(
            taskId = task.id,
            parentGoal = task.parentGoal,
            stepTitle = task.stepTitle,
            durationMinutes = clampedMinutes,
            initialSeconds = totalSeconds,
            startedEpochTs = nowSec,
            accumulatedElapsedSeconds = 0,
            runningSinceEpochMs = nowMs,
            isRunning = true
        )
        activePersistedTimer = persisted

        _uiState.update {
            it.copy(
                activeFocusTask = task,
                initialFocusSeconds = totalSeconds,
                remainingSeconds = totalSeconds,
                isTimerRunning = true
            )
        }
        viewModelScope.launch {
            syncPrefs.saveTimerState(persisted)
        }
        launchTimerLoop()
    }

    fun toggleFocusTimer() {
        val state = _uiState.value
        val activeTask = state.activeFocusTask ?: return
        val currentPersisted = activePersistedTimer ?: PersistedTimerState(
            taskId = activeTask.id,
            parentGoal = activeTask.parentGoal,
            stepTitle = activeTask.stepTitle,
            durationMinutes = activeTask.durationMinutes,
            initialSeconds = state.initialFocusSeconds,
            startedEpochTs = CoreRepository.currentEpochSeconds().coerceAtLeast(0L),
            accumulatedElapsedSeconds = (state.initialFocusSeconds - state.remainingSeconds).coerceAtLeast(0),
            runningSinceEpochMs = if (state.isTimerRunning) System.currentTimeMillis() else null,
            isRunning = state.isTimerRunning
        )
        val nowMs = System.currentTimeMillis()

        if (currentPersisted.isRunning) {
            timerJob?.cancel()
            val paused = FocusTimerCalculator.pause(currentPersisted, nowMs)
            val tick = FocusTimerCalculator.compute(paused, nowMs)
            activePersistedTimer = paused
            _uiState.update {
                it.copy(
                    isTimerRunning = false,
                    remainingSeconds = tick.remainingSeconds
                )
            }
            viewModelScope.launch {
                syncPrefs.saveTimerState(paused)
            }
        } else {
            val resumed = FocusTimerCalculator.resume(currentPersisted, nowMs)
            val tick = FocusTimerCalculator.compute(resumed, nowMs)
            activePersistedTimer = resumed
            _uiState.update {
                it.copy(
                    isTimerRunning = true,
                    remainingSeconds = tick.remainingSeconds
                )
            }
            viewModelScope.launch {
                syncPrefs.saveTimerState(resumed)
            }
            launchTimerLoop()
        }
    }

    fun stopAndLogFocusSession(completed: Boolean) {
        timerJob?.cancel()
        val state = _uiState.value
        val activeTask = state.activeFocusTask ?: return
        val nowMs = System.currentTimeMillis()
        val snapshot = activePersistedTimer
        activePersistedTimer = null

        val capturedStartTs = snapshot?.startedEpochTs ?: 0L
        val rawElapsed = if (snapshot != null) {
            FocusTimerCalculator.compute(snapshot, nowMs).elapsedSeconds
        } else {
            state.initialFocusSeconds - state.remainingSeconds
        }
        val elapsedSeconds = rawElapsed.coerceIn(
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

        viewModelScope.launch {
            syncPrefs.clearTimerState()
            if (elapsedSeconds > 0 || completed) {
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
                if (logRes.isSuccess) {
                    syncPrefs.recordFocusSession(
                        dateKey = DailyWordPacks.todayDateKey(),
                        durationSeconds = elapsedSeconds,
                        taskCompleted = completed && completeRes.isSuccess,
                        nowEpochSeconds = now
                    )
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
            while (_uiState.value.isTimerRunning && _uiState.value.activeFocusTask != null) {
                delay(1_000L)
                val current = _uiState.value
                val snapshot = activePersistedTimer ?: break
                if (!current.isTimerRunning || current.activeFocusTask == null) break
                val tick = FocusTimerCalculator.compute(snapshot, System.currentTimeMillis())
                _uiState.update { it.copy(remainingSeconds = tick.remainingSeconds) }
                if (tick.isCompleted) {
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
            } else {
                syncPrefs.recordNewWordsImported(DailyWordPacks.todayDateKey(), 1, now)
            }
            refreshCoreData()
            refreshWidgetAndSync()
        }
    }

    fun importDailyWord(seed: DailyWordSeed, pack: DailyWordPack = _uiState.value.todayDailyPack) {
        val vocabId = DailyWordPacks.buildVocabId(pack.dateKey, seed.slug)
        val alreadyExists = vocabId in _uiState.value.importedDailyWordIds ||
            _uiState.value.dueVocabs.any { it.id == vocabId || it.word.equals(seed.word, ignoreCase = true) }
        if (alreadyExists) return

        viewModelScope.launch {
            val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
            val item = VocabItem(
                id = vocabId,
                word = seed.word.trim().take(FirestoreSchemaConstraints.MAX_WORD_LENGTH),
                phonetic = seed.phonetic.trim().take(FirestoreSchemaConstraints.MAX_PHONETIC_LENGTH),
                meaning = seed.meaning.trim().take(FirestoreSchemaConstraints.MAX_MEANING_LENGTH),
                example = seed.example.trim().take(FirestoreSchemaConstraints.MAX_EXAMPLE_LENGTH),
                nextReviewTs = now,
                intervalDays = 1,
                updatedAt = now,
                isDeleted = false
            )
            val res = coreRepo.upsertVocab(item)
            if (res.isSuccess) {
                syncPrefs.markDailyWordsImported(listOf(vocabId))
                syncPrefs.recordNewWordsImported(DailyWordPacks.todayDateKey(), 1, now)
                _uiState.update { it.copy(bannerMessage = "Đã nạp từ \"${seed.word}\" vào bộ ôn tập.") }
                refreshCoreData()
                refreshWidgetAndSync()
            } else {
                _uiState.update { it.copy(bannerMessage = res.exceptionOrNull()?.message) }
            }
        }
    }

    fun importAllDailyWords(pack: DailyWordPack = _uiState.value.todayDailyPack) {
        val alreadyImported = _uiState.value.importedDailyWordIds
        val existingWords = _uiState.value.dueVocabs.map { it.word.lowercase() }.toSet()
        val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
        val pendingItems = DailyWordPacks.toVocabItems(pack, now)
            .filter { item ->
                item.id !in alreadyImported && item.word.lowercase() !in existingWords
            }
        if (pendingItems.isEmpty()) {
            _uiState.update { it.copy(bannerMessage = "Các từ trong gói này đã có sẵn trong bộ ôn tập.") }
            return
        }

        viewModelScope.launch {
            val importedIds = mutableListOf<String>()
            var firstError: String? = null
            for (item in pendingItems) {
                val res = coreRepo.upsertVocab(item)
                if (res.isSuccess) {
                    importedIds.add(item.id)
                } else if (firstError == null) {
                    firstError = res.exceptionOrNull()?.message
                }
            }
            if (importedIds.isNotEmpty()) {
                syncPrefs.markDailyWordsImported(importedIds)
                syncPrefs.recordNewWordsImported(DailyWordPacks.todayDateKey(), importedIds.size, now)
                refreshCoreData()
                refreshWidgetAndSync()
            }
            _uiState.update {
                it.copy(
                    bannerMessage = firstError ?: "Đã nạp ${importedIds.size} từ mới vào SRS."
                )
            }
        }
    }

    fun reviewVocab(id: String, quality: Int) {
        viewModelScope.launch {
            val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
            val res = coreRepo.reviewVocab(id, quality, now)
            if (res.isFailure) {
                _uiState.update { it.copy(bannerMessage = res.exceptionOrNull()?.message) }
            } else {
                syncPrefs.recordVocabReview(
                    dateKey = DailyWordPacks.todayDateKey(),
                    remembered = quality >= 4,
                    nowEpochSeconds = now
                )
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
                viewModelScope.launch {
                    val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)
                    syncPrefs.recordSpeechAttempt(DailyWordPacks.todayDateKey(), score, now)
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
                loadTodayDailyPack(forceRefreshRemote = true)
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
                loadTodayDailyPack(forceRefreshRemote = true)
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
        if (key.isBlank()) {
            _uiState.update { it.copy(bannerMessage = "Vui lòng nhập Gemini API Key trước khi lưu.") }
            return
        }
        viewModelScope.launch {
            syncPrefs.setGeminiApiKey(key)
            refreshGeminiKeyStatus()
            _uiState.update { it.copy(bannerMessage = "Đã mã hóa và lưu Gemini API Key bằng Android Keystore.") }
        }
    }

    fun clearGeminiApiKey() {
        viewModelScope.launch {
            syncPrefs.clearGeminiApiKey()
            refreshGeminiKeyStatus()
            _uiState.update { it.copy(bannerMessage = "Đã xóa Gemini API Key khỏi thiết bị.") }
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
