package com.thanhan.focusenglish.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.core.CoreEngine
import uniffi.core.CoreException
import uniffi.core.FocusSession
import uniffi.core.TaskChunk
import uniffi.core.VocabItem
import java.io.File

/**
 * Thread-safe repository wrapping the UniFFI Rust CoreEngine (`libcore.so`).
 * All database and sync payload calls adhere strictly to Section 1 of SYNC_PROTOCOL.md.
 */
class CoreRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dbPath: String = File(appContext.filesDir, "focus_english.db").absolutePath

    private val engine: CoreEngine by lazy {
        CoreEngine(dbPath)
    }

    suspend fun upsertVocab(item: VocabItem): Result<Unit> = runCoreCall {
        engine.upsertVocab(item)
    }

    suspend fun getDueVocabs(
        currentTs: Long = currentEpochSeconds(),
        limit: Int = 20
    ): Result<List<VocabItem>> = runCoreCall {
        engine.getDueVocabs(currentTs.coerceAtLeast(0L), limit.coerceAtLeast(1).toUInt())
    }

    suspend fun reviewVocab(
        id: String,
        quality: Int,
        currentTs: Long = currentEpochSeconds()
    ): Result<VocabItem> = runCoreCall {
        val clampedQuality = quality.coerceIn(0, 5).toUByte()
        engine.reviewVocab(id, clampedQuality, currentTs.coerceAtLeast(0L))
    }

    suspend fun upsertTaskChunks(chunks: List<TaskChunk>): Result<Unit> = runCoreCall {
        engine.upsertTaskChunks(chunks)
    }

    suspend fun getPendingTasks(limit: Int = 50): Result<List<TaskChunk>> = runCoreCall {
        engine.getPendingTasks(limit.coerceAtLeast(1).toUInt())
    }

    suspend fun completeTaskChunk(
        id: String,
        currentTs: Long = currentEpochSeconds()
    ): Result<Unit> = runCoreCall {
        engine.completeTaskChunk(id, currentTs.coerceAtLeast(0L))
    }

    suspend fun logFocusSession(session: FocusSession): Result<Unit> = runCoreCall {
        engine.logFocusSession(session)
    }

    suspend fun getUnsyncedChanges(lastSyncTs: Long): Result<String> = runCoreCall {
        engine.getUnsyncedChanges(lastSyncTs)
    }

    suspend fun applyRemoteChanges(jsonPayload: String): Result<Unit> = runCoreCall {
        engine.applyRemoteChanges(jsonPayload)
    }

    private suspend inline fun <T> runCoreCall(crossinline block: () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(block())
            } catch (e: CoreException) {
                Result.failure(CoreRepositoryException(formatCoreError(e), e))
            } catch (e: UnsatisfiedLinkError) {
                Result.failure(
                    CoreRepositoryException(
                        "Chưa tìm thấy thư viện native libcore.so (chạy scripts/build-android.sh).",
                        e
                    )
                )
            } catch (e: Throwable) {
                Result.failure(e)
            }
        }

    private fun formatCoreError(error: CoreException): String = when (error) {
        is CoreException.DbException -> "Lỗi cơ sở dữ liệu Core: ${error.msg}"
        is CoreException.JsonException -> "Lỗi JSON Delta Sync: ${error.msg}"
        is CoreException.NotFound -> "Không tìm thấy bản ghi id=${error.id}"
    }

    companion object {
        @Volatile
        private var instance: CoreRepository? = null

        fun getInstance(context: Context): CoreRepository =
            instance ?: synchronized(this) {
                instance ?: CoreRepository(context).also { instance = it }
            }

        fun currentEpochSeconds(): Long = System.currentTimeMillis() / 1000L
    }
}

class CoreRepositoryException(message: String, cause: Throwable? = null) : Exception(message, cause)
