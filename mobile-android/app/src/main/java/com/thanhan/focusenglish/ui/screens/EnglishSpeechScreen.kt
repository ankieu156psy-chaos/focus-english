package com.thanhan.focusenglish.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.thanhan.focusenglish.data.DailyWordPack
import com.thanhan.focusenglish.data.DailyWordPacks
import com.thanhan.focusenglish.data.DailyWordSeed
import com.thanhan.focusenglish.ui.FocusUiState
import uniffi.core.VocabItem

@Composable
fun EnglishSpeechScreen(
    state: FocusUiState,
    onSpeak: (text: String, slow: Boolean) -> Unit,
    onPracticeSpeech: (targetPhrase: String) -> Unit,
    onReviewVocab: (id: String, quality: Int) -> Unit,
    onAddVocab: (word: String, phonetic: String, meaning: String, example: String) -> Unit,
    onImportDailyWord: (DailyWordSeed, DailyWordPack) -> Unit,
    onImportAllDailyWords: (DailyWordPack) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingSpeechPhrase by remember { mutableStateOf<String?>(null) }
    var showMicSettingsDialog by remember { mutableStateOf(false) }
    var cardIndex by remember { mutableIntStateOf(0) }
    var recallBlindMode by remember { mutableStateOf(false) }
    var revealCurrentCard by remember { mutableStateOf(false) }
    var browsedTopicIdx by remember { mutableIntStateOf(-1) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val phrase = pendingSpeechPhrase
        pendingSpeechPhrase = null
        if (granted && !phrase.isNullOrBlank()) {
            onPracticeSpeech(phrase)
        } else if (!granted) {
            showMicSettingsDialog = true
        }
    }

    fun launchSpeechWithPermission(phrase: String) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            onPracticeSpeech(phrase)
        } else {
            pendingSpeechPhrase = phrase
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val safeIndex = if (state.dueVocabs.isEmpty()) 0 else cardIndex.coerceIn(0, state.dueVocabs.lastIndex)
    val currentVocab = state.dueVocabs.getOrNull(safeIndex)
    val topicPacks = remember { DailyWordPacks.allTopicPacks() }
    val activePack = if (browsedTopicIdx in topicPacks.indices) topicPacks[browsedTopicIdx] else state.todayDailyPack

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Micro-learning & Phát âm (${state.dueVocabs.size} từ đến hạn)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(onClick = { showAddDialog = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Thêm từ vựng")
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Thêm từ")
                }
            }
        }

        item {
            if (currentVocab == null) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Bạn đã ôn hết từ vựng đến hạn hôm nay! Hãy bấm \"Thêm từ\" để nạp thẻ mới.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                VocabPracticeCard(
                    vocab = currentVocab,
                    cardPosition = safeIndex + 1,
                    totalDue = state.dueVocabs.size,
                    showMeaning = !recallBlindMode || revealCurrentCard,
                    recallBlindMode = recallBlindMode,
                    isListening = state.isListeningSpeech,
                    ttsReady = state.ttsReady,
                    lastSpokenText = state.lastSpokenText,
                    pronunciationScore = state.pronunciationScore,
                    onToggleRecallMode = {
                        recallBlindMode = !recallBlindMode
                        revealCurrentCard = !recallBlindMode
                    },
                    onRevealMeaning = { revealCurrentCard = true },
                    onPrevCard = {
                        if (state.dueVocabs.size > 1) {
                            cardIndex = (safeIndex + state.dueVocabs.size - 1) % state.dueVocabs.size
                            revealCurrentCard = false
                        }
                    },
                    onNextCard = {
                        if (state.dueVocabs.size > 1) {
                            cardIndex = (safeIndex + 1) % state.dueVocabs.size
                            revealCurrentCard = false
                        }
                    },
                    onSpeakWord = { onSpeak(currentVocab.word, false) },
                    onSpeakNormal = {
                        val phrase = currentVocab.example.ifBlank { currentVocab.word }
                        onSpeak(phrase, false)
                    },
                    onSpeakSlow = {
                        val phrase = currentVocab.example.ifBlank { currentVocab.word }
                        onSpeak(phrase, true)
                    },
                    onPracticeSpeech = {
                        val phrase = currentVocab.example.ifBlank { currentVocab.word }
                        launchSpeechWithPermission(phrase)
                    },
                    onReview = { quality ->
                        revealCurrentCard = false
                        onReviewVocab(currentVocab.id, quality)
                    }
                )
            }
        }

        item {
            DailyWordPackCard(
                pack = activePack,
                isTodayPack = browsedTopicIdx !in topicPacks.indices,
                state = state,
                onSpeak = onSpeak,
                onPrevTopic = {
                    browsedTopicIdx = if (browsedTopicIdx <= 0) topicPacks.lastIndex else browsedTopicIdx - 1
                },
                onNextTopic = {
                    browsedTopicIdx = if (browsedTopicIdx !in topicPacks.indices) 0 else (browsedTopicIdx + 1) % topicPacks.size
                },
                onResetToday = { browsedTopicIdx = -1 },
                onImportWord = { seed -> onImportDailyWord(seed, activePack) },
                onImportAll = { onImportAllDailyWords(activePack) }
            )
        }
    }

    if (showMicSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showMicSettingsDialog = false },
            title = { Text("Cần quyền Microphone") },
            text = { Text("Để luyện nói, hãy cho phép FocusEnglish dùng microphone trong Cài đặt ứng dụng.") },
            confirmButton = {
                Button(onClick = {
                    showMicSettingsDialog = false
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    })
                }) { Text("Mở Cài đặt") }
            },
            dismissButton = { TextButton(onClick = { showMicSettingsDialog = false }) { Text("Để sau") } }
        )
    }

    if (showAddDialog) {
        AddVocabDialog(
            onDismiss = { showAddDialog = false },
            onSave = { word, phonetic, meaning, example ->
                onAddVocab(word, phonetic, meaning, example)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun VocabPracticeCard(
    vocab: VocabItem,
    cardPosition: Int,
    totalDue: Int,
    showMeaning: Boolean,
    recallBlindMode: Boolean,
    isListening: Boolean,
    ttsReady: Boolean,
    lastSpokenText: String,
    pronunciationScore: Int?,
    onToggleRecallMode: () -> Unit,
    onRevealMeaning: () -> Unit,
    onPrevCard: () -> Unit,
    onNextCard: () -> Unit,
    onSpeakWord: () -> Unit,
    onSpeakNormal: () -> Unit,
    onSpeakSlow: () -> Unit,
    onPracticeSpeech: () -> Unit,
    onReview: (Int) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Thẻ $cardPosition/$totalDue · Chu kỳ ${vocab.intervalDays} ngày",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onToggleRecallMode) {
                    Text(if (recallBlindMode) "Hiện sẵn nghĩa" else "Ẩn nghĩa (tự nhớ)")
                }
            }
            if (totalDue > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPrevCard, modifier = Modifier.weight(1f)) {
                        Text("< Thẻ trước")
                    }
                    OutlinedButton(onClick = onNextCard, modifier = Modifier.weight(1f)) {
                        Text("Thẻ sau >")
                    }
                }
            }

            Text(
                text = vocab.word,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            if (vocab.phonetic.isNotBlank()) {
                Text(
                    text = vocab.phonetic,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (showMeaning) {
                Text(
                    text = vocab.meaning,
                    style = MaterialTheme.typography.titleMedium
                )
                if (vocab.example.isNotBlank()) {
                    Text(
                        text = "Ví dụ: ${vocab.example}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                FilledTonalButton(onClick = onRevealMeaning) {
                    Text("Hiện nghĩa & câu ví dụ")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onSpeakWord, enabled = ttsReady) {
                    Text("Nghe từ")
                }
                FilledTonalButton(onClick = onSpeakNormal, enabled = ttsReady) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Nghe câu mẫu")
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Nghe câu")
                }
                OutlinedButton(onClick = onSpeakSlow, enabled = ttsReady) {
                    Icon(Icons.Default.SlowMotionVideo, contentDescription = "Nghe chậm")
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Chậm")
                }
            }

            Button(
                onClick = onPracticeSpeech,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Mic, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (isListening) "Đang nghe..." else "Luyện nói (SpeechRecognizer)")
            }

            if (pronunciationScore != null) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Độ khớp từ (SpeechRecognizer): $pronunciationScore%",
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Bạn đã nói: \"$lastSpokenText\"",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Text(
                text = "Đánh giá mức nhớ (SM-2):",
                style = MaterialTheme.typography.labelLarge
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(onClick = { onReview(1) }, modifier = Modifier.weight(1f)) {
                    Text("Quên")
                }
                OutlinedButton(onClick = { onReview(3) }, modifier = Modifier.weight(1f)) {
                    Text("Khó")
                }
                FilledTonalButton(onClick = { onReview(4) }, modifier = Modifier.weight(1f)) {
                    Text("Tốt")
                }
                Button(onClick = { onReview(5) }, modifier = Modifier.weight(1f)) {
                    Text("Dễ")
                }
            }
        }
    }
}

@Composable
private fun AddVocabDialog(
    onDismiss: () -> Unit,
    onSave: (word: String, phonetic: String, meaning: String, example: String) -> Unit
) {
    var word by remember { mutableStateOf("") }
    var phonetic by remember { mutableStateOf("") }
    var meaning by remember { mutableStateOf("") }
    var example by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Thêm từ vựng mới") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = word,
                    onValueChange = { word = it },
                    label = { Text("Từ / Cụm từ tiếng Anh*") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = phonetic,
                    onValueChange = { phonetic = it },
                    label = { Text("Phiên âm (VD: /ˈfəʊkəs/)") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = meaning,
                    onValueChange = { meaning = it },
                    label = { Text("Nghĩa tiếng Việt*") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = example,
                    onValueChange = { example = it },
                    label = { Text("Câu ví dụ luyện nói") }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(word, phonetic, meaning, example) },
                enabled = word.isNotBlank() && meaning.isNotBlank()
            ) {
                Text("Lưu")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}

@Composable
private fun DailyWordPackCard(
    pack: DailyWordPack,
    isTodayPack: Boolean,
    state: FocusUiState,
    onSpeak: (text: String, slow: Boolean) -> Unit,
    onPrevTopic: () -> Unit,
    onNextTopic: () -> Unit,
    onResetToday: () -> Unit,
    onImportWord: (DailyWordSeed) -> Unit,
    onImportAll: () -> Unit
) {
    val existingWords = remember(state.dueVocabs) {
        state.dueVocabs.map { it.word.lowercase() }.toSet()
    }
    val remainingCount = pack.words.count { seed ->
        val id = DailyWordPacks.buildVocabId(pack.dateKey, seed.slug)
        id !in state.importedDailyWordIds && seed.word.lowercase() !in existingWords
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTodayPack) "Từ mới hôm nay (${pack.dateKey})" else "Kho 14 chủ đề",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${pack.theme} · ${pack.source}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(onClick = onPrevTopic, modifier = Modifier.weight(1f)) {
                    Text("< Chủ đề")
                }
                if (!isTodayPack) {
                    FilledTonalButton(onClick = onResetToday) {
                        Text("Hôm nay")
                    }
                }
                OutlinedButton(onClick = onNextTopic, modifier = Modifier.weight(1f)) {
                    Text("Chủ đề >")
                }
            }

            Button(
                onClick = onImportAll,
                enabled = remainingCount > 0,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (remainingCount > 0) {
                        "Nạp cả gói ($remainingCount từ mới)"
                    } else {
                        "Đã nạp đủ gói này"
                    }
                )
            }

            pack.words.forEach { seed ->
                val vocabId = DailyWordPacks.buildVocabId(pack.dateKey, seed.slug)
                val isImported = vocabId in state.importedDailyWordIds || seed.word.lowercase() in existingWords
                Surface(
                    shape = MaterialTheme.shapes.small,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${seed.word} ${seed.phonetic}".trim(),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = seed.meaning,
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (seed.example.isNotBlank()) {
                                Text(
                                    text = seed.example,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                onClick = { onSpeak(seed.example.ifBlank { seed.word }, false) },
                                enabled = state.ttsReady
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Nghe từ ${seed.word}"
                                )
                            }
                            FilledTonalButton(
                                onClick = { onImportWord(seed) },
                                enabled = !isImported
                            ) {
                                Text(if (isImported) "Đã nạp" else "Nạp")
                            }
                        }
                    }
                }
            }
        }
    }
}
