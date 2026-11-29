package com.thanhan.focusenglish.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.thanhan.focusenglish.data.CoreRepository
import com.thanhan.focusenglish.data.FirestoreSchemaConstraints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import uniffi.core.TaskChunk
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID

/**
 * Coordinates Android TextToSpeech, SpeechRecognizer (en-US pronunciation practice),
 * and optional Gemini REST API goal chunking with an offline deterministic fallback.
 */
class SpeechAndGoalAssistant(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null

    private val json = Json { ignoreUnknownKeys = true }

    fun initTts(onReady: (Boolean) -> Unit = {}) {
        if (tts != null) {
            onReady(ttsReady)
            return
        }
        tts = TextToSpeech(appContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS &&
                (tts?.setLanguage(Locale.US) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE
            onReady(ttsReady)
        }
    }

    fun speak(text: String, slow: Boolean = false) {
        if (!ttsReady || text.isBlank()) return
        tts?.setSpeechRate(if (slow) 0.72f else 1.0f)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    fun startPronunciationCheck(
        targetPhrase: String,
        onListening: (Boolean) -> Unit,
        onResult: (recognizedText: String, matchPercent: Int) -> Unit,
        onError: (String) -> Unit
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            onError("Thiết bị chưa hỗ trợ SpeechRecognizer (cần Google Speech Services).")
            return
        }

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = onListening(true)
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = onListening(false)

                override fun onError(error: Int) {
                    onListening(false)
                    val reason = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "Không nghe rõ câu nói, thử lại nhé."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Hết thời gian chờ giọng nói."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Chưa cấp quyền Microphone."
                        else -> "Lỗi nhận diện giọng nói (mã $error)."
                    }
                    onError(reason)
                }

                override fun onResults(results: Bundle?) {
                    onListening(false)
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull().orEmpty()
                    val score = calculatePronunciationMatch(targetPhrase, best)
                    onResult(best, score)
                }

                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speechRecognizer?.startListening(intent)
    }

    fun stopListening() {
        speechRecognizer?.stopListening()
    }

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    suspend fun breakdownGoalIntoChunks(
        goal: String,
        geminiApiKey: String
    ): Pair<List<TaskChunk>, String?> = withContext(Dispatchers.IO) {
        val cleanGoal = goal.trim().take(FirestoreSchemaConstraints.MAX_GOAL_LENGTH)
        if (cleanGoal.isEmpty()) {
            return@withContext emptyList<TaskChunk>() to null
        }
        val now = CoreRepository.currentEpochSeconds().coerceAtLeast(0L)

        if (geminiApiKey.isNotBlank()) {
            val aiResult = runCatching { requestGeminiChunks(cleanGoal, geminiApiKey, now) }
            val chunks = aiResult.getOrNull()
            if (!chunks.isNullOrEmpty()) {
                return@withContext chunks to null
            }
            val fallback = buildDeterministicChunks(cleanGoal, now)
            val err = aiResult.exceptionOrNull()?.message ?: "Không thể gọi Gemini API"
            return@withContext fallback to "Dùng chia bước offline ($err)"
        }

        return@withContext buildDeterministicChunks(cleanGoal, now) to null
    }

    private fun requestGeminiChunks(goal: String, apiKey: String, now: Long): List<TaskChunk> {
        val endpoint = URL(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${apiKey.trim()}"
        )
        val prompt = """
            Break down this goal into 3 to 5 tiny, concrete anti-procrastination steps in Vietnamese.
            Each step must take 5 to 15 minutes.
            Return ONLY a JSON array of objects with fields:
            "step_title" (string) and "duration_minutes" (integer between 5 and 15).
            Goal: $goal
        """.trimIndent()

        val requestJson = """
            {
              "contents": [{"parts": [{"text": ${jsonStringLiteral(prompt)}}]}],
              "generationConfig": {
                "responseMimeType": "application/json",
                "temperature": 0.4
              }
            }
        """.trimIndent()

        val conn = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }

        val (status, body) = try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(requestJson)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }

        if (status !in 200..299) {
            error("HTTP $status")
        }

        val root = json.parseToJsonElement(body).jsonObject
        val text = root["candidates"]
            ?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("content")
            ?.jsonObject?.get("parts")
            ?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("text")
            ?.jsonPrimitive?.content
            .orEmpty()

        val generated = json.decodeFromString<List<GeminiStepDto>>(text)
        return generated.mapIndexedNotNull { idx, step ->
            val titleBody = step.stepTitle.trim()
            if (titleBody.isEmpty()) return@mapIndexedNotNull null
            TaskChunk(
                id = UUID.randomUUID().toString(),
                parentGoal = goal,
                stepTitle = "${idx + 1}. $titleBody".take(FirestoreSchemaConstraints.MAX_STEP_TITLE_LENGTH),
                durationMinutes = step.durationMinutes.coerceIn(5, 25),
                isCompleted = false,
                updatedAt = now,
                isDeleted = false
            )
        }
    }

    private fun buildDeterministicChunks(goal: String, now: Long): List<TaskChunk> {
        val steps = listOf(
            "1. Mở tài liệu & xác định 1 đầu việc nhỏ nhất cho \"$goal\"" to 5,
            "2. Hoàn thành bản nháp / phần đầu tiên (không chỉnh sửa vội)" to 10,
            "3. Kiểm tra nhanh kết quả & chốt bước tiếp theo" to 5
        )
        return steps.map { (title, minutes) ->
            TaskChunk(
                id = UUID.randomUUID().toString(),
                parentGoal = goal,
                stepTitle = title.take(FirestoreSchemaConstraints.MAX_STEP_TITLE_LENGTH),
                durationMinutes = minutes,
                isCompleted = false,
                updatedAt = now,
                isDeleted = false
            )
        }
    }

    private fun jsonStringLiteral(value: String): String =
        "\"" + value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "") + "\""

    @Serializable
    private data class GeminiStepDto(
        @kotlinx.serialization.SerialName("step_title") val stepTitle: String,
        @kotlinx.serialization.SerialName("duration_minutes") val durationMinutes: Int = 5
    )

    companion object {
        fun calculatePronunciationMatch(expected: String, spoken: String): Int {
            val expectedTokens = tokenize(expected)
            val spokenTokens = tokenize(spoken)
            if (expectedTokens.isEmpty() || spokenTokens.isEmpty()) return 0

            val spokenSet = spokenTokens.toMutableList()
            var hits = 0
            for (token in expectedTokens) {
                val idx = spokenSet.indexOf(token)
                if (idx >= 0) {
                    hits++
                    spokenSet.removeAt(idx)
                }
            }
            return ((hits.toFloat() / expectedTokens.size.toFloat()) * 100f).toInt().coerceIn(0, 100)
        }

        private fun tokenize(input: String): List<String> =
            input.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
    }
}
