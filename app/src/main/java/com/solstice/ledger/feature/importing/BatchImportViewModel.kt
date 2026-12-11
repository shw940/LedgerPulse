package com.solstice.ledger.feature.importing

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

internal enum class BatchImportStage {
    SELECT_SOURCE,
    PROCESSING,
    REVIEW
}

internal data class BatchImportUiState(
    val stage: BatchImportStage = BatchImportStage.SELECT_SOURCE,
    val selectedSources: List<SelectedImportSource> = emptyList(),
    val progress: BatchImportProgress = BatchImportProgress(
        completedChunks = 0,
        totalChunks = 0,
        validCount = 0,
        skippedCount = 0,
        failedCount = 0,
        currentLabel = "正在读取文件..."
    ),
    val items: List<BatchImportItem> = emptyList(),
    val failedChunks: List<FailedBatchChunk> = emptyList(),
    val expandSkipped: Boolean = false,
    val editingItem: BatchImportItem? = null,
    val isCommitting: Boolean = false,
    val isStopping: Boolean = false
)

internal sealed interface BatchImportUiEvent {
    data class Notice(val message: String) : BatchImportUiEvent
    data class Committed(val result: BatchCommitResult) : BatchImportUiEvent
}

internal class BatchImportViewModel private constructor(
    private val appContext: Context,
    private val engine: BatchImportEngine
) : ViewModel() {
    private val _uiState = MutableStateFlow(BatchImportUiState())
    val uiState: StateFlow<BatchImportUiState> = _uiState.asStateFlow()

    private val eventChannel = Channel<BatchImportUiEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    private var activeJob: Job? = null
    private val stopRequested = AtomicBoolean(false)

    fun appendUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val inspected = inspectUris(uris)
            _uiState.update { state ->
                val existingUris = state.selectedSources.mapTo(hashSetOf()) { it.uri }
                state.copy(
                    selectedSources = state.selectedSources + inspected.filterNot { it.uri in existingUris }
                )
            }
        }
    }

    fun handleIncomingFiles(uris: List<Uri>, modelConfigured: Boolean) {
        viewModelScope.launch {
            val inspected = inspectUris(uris)
            _uiState.update { it.copy(selectedSources = inspected) }
            if (modelConfigured && inspected.isNotEmpty()) {
                startExtraction(true)
            }
        }
    }

    private suspend fun inspectUris(uris: List<Uri>): List<SelectedImportSource> =
        withContext(Dispatchers.IO) {
            uris.distinct().map { uri -> BatchSourcePreprocessor.inspectUri(appContext, uri) }
        }

    fun removeSource(uri: Uri) {
        _uiState.update { state ->
            state.copy(selectedSources = state.selectedSources.filterNot { it.uri == uri })
        }
    }

    fun clearSources() {
        _uiState.update { it.copy(selectedSources = emptyList()) }
    }

    fun startExtraction(modelConfigured: Boolean) {
        val sources = _uiState.value.selectedSources
        if (sources.isEmpty()) return
        if (!modelConfigured) {
            viewModelScope.launch { sendNotice("请先在设置中配置并测试多模态 AI 模型") }
            return
        }

        cancelActiveWork()
        stopRequested.set(false)
        _uiState.update {
            it.copy(
                stage = BatchImportStage.PROCESSING,
                items = emptyList(),
                failedChunks = emptyList(),
                expandSkipped = false,
                editingItem = null,
                isStopping = false,
                progress = BatchImportProgress(
                    completedChunks = 0,
                    totalChunks = 0,
                    validCount = 0,
                    skippedCount = 0,
                    failedCount = 0,
                    currentLabel = "正在解析文件与切分批次..."
                )
            )
        }

        activeJob = viewModelScope.launch {
            try {
                val prep = BatchSourcePreprocessor.preprocessAll(appContext, sources)
                if (stopRequested.get()) {
                    _uiState.update { it.copy(stage = BatchImportStage.SELECT_SOURCE, isStopping = false) }
                    sendNotice("已停止识别")
                    return@launch
                }
                val warning = prep.skippedFileWarnings.firstOrNull()
                if (prep.chunks.isEmpty()) {
                    _uiState.update { it.copy(stage = BatchImportStage.SELECT_SOURCE, isStopping = false) }
                    sendNotice(warning ?: "未在所选内容中解析到可识别的记录")
                    return@launch
                }
                if (warning != null) sendNotice(warning)

                updateProgress(
                    BatchImportProgress(
                        completedChunks = 0,
                        totalChunks = prep.chunks.size,
                        validCount = 0,
                        skippedCount = 0,
                        failedCount = 0,
                        currentLabel = prep.chunks.first().label
                    )
                )

                val summary = withContext(Dispatchers.IO) {
                    engine.runChunks(
                        chunks = prep.chunks,
                        isStopRequested = stopRequested::get,
                        onProgress = ::updateProgress
                    )
                }
                reviewSummary(summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(stage = BatchImportStage.SELECT_SOURCE, isStopping = false) }
                sendNotice("解析失败：${e.message ?: "请检查文件格式"}")
            }
        }
    }

    fun requestStop() {
        stopRequested.set(true)
        _uiState.update { it.copy(isStopping = true) }
    }

    fun retryFailed() {
        val state = _uiState.value
        val toRetry = state.failedChunks
        val currentItems = state.items
        if (toRetry.isEmpty()) return

        cancelActiveWork()
        stopRequested.set(false)
        _uiState.update {
            it.copy(
                stage = BatchImportStage.PROCESSING,
                isStopping = false,
                progress = BatchImportProgress(
                    completedChunks = 0,
                    totalChunks = toRetry.size,
                    validCount = currentItems.count { item -> item.status == BatchCandidateStatus.VALID },
                    skippedCount = currentItems.count { item -> item.status == BatchCandidateStatus.SKIPPED },
                    failedCount = 0,
                    currentLabel = toRetry.first().chunk.label
                )
            )
        }

        activeJob = viewModelScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    engine.retryFailedChunks(
                        failedChunks = toRetry,
                        currentItems = currentItems,
                        isStopRequested = stopRequested::get,
                        onProgress = ::updateProgress
                    )
                }
                reviewSummary(summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(stage = BatchImportStage.REVIEW, isStopping = false) }
                sendNotice("重试失败：${e.message ?: "请稍后再试"}")
            }
        }
    }

    private fun updateProgress(progress: BatchImportProgress) {
        _uiState.update { it.copy(progress = progress) }
    }

    private suspend fun reviewSummary(summary: BatchRunSummary) {
        if (summary.cancelled && summary.items.isEmpty() && summary.failedChunks.isEmpty()) {
            _uiState.update {
                it.copy(
                    stage = BatchImportStage.SELECT_SOURCE,
                    items = emptyList(),
                    failedChunks = emptyList(),
                    isStopping = false
                )
            }
            sendNotice("已停止识别")
            return
        }
        _uiState.update {
            it.copy(
                stage = BatchImportStage.REVIEW,
                items = summary.items,
                failedChunks = summary.failedChunks,
                isStopping = false
            )
        }
        if (summary.cancelled) {
            sendNotice("已停止识别，保留已完成批次的 ${summary.items.size} 条记录")
        }
    }

    fun toggleExpandSkipped() {
        _uiState.update { it.copy(expandSkipped = !it.expandSkipped) }
    }

    fun toggleSelectAll(selectAll: Boolean) {
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.status == BatchCandidateStatus.VALID) item.copy(selected = selectAll) else item
                }
            )
        }
    }

    fun toggleItem(uid: String) {
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.uid == uid) item.copy(selected = !item.selected) else item
                }
            )
        }
    }

    fun openEditItem(item: BatchImportItem) {
        _uiState.update { it.copy(editingItem = item) }
    }

    fun dismissEditItem() {
        _uiState.update { it.copy(editingItem = null) }
    }

    fun saveEditedItem(updated: BatchImportItem) {
        _uiState.update { state ->
            state.copy(
                items = state.items.map { if (it.uid == updated.uid) updated else it },
                editingItem = null
            )
        }
    }

    fun resetToSelectSource() {
        _uiState.update {
            it.copy(
                stage = BatchImportStage.SELECT_SOURCE,
                items = emptyList(),
                failedChunks = emptyList(),
                expandSkipped = false,
                editingItem = null
            )
        }
    }

    fun commitSelected() {
        val state = _uiState.value
        if (state.isCommitting) return
        _uiState.update { it.copy(isCommitting = true) }

        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { engine.commitSelected(state.items) }
                if (result.importedCount > 0) {
                    eventChannel.send(BatchImportUiEvent.Committed(result))
                } else {
                    sendNotice("请至少勾选 1 条有效记录")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sendNotice("导入失败：${e.message ?: "请重试"}")
            } finally {
                _uiState.update { it.copy(isCommitting = false) }
            }
        }
    }

    fun cancelActiveWork() {
        activeJob?.cancel()
        activeJob = null
    }

    private suspend fun sendNotice(message: String) {
        eventChannel.send(BatchImportUiEvent.Notice(message))
    }

    companion object {
        fun factory(appContext: Context, engine: BatchImportEngine): ViewModelProvider.Factory {
            val applicationContext = appContext.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    BatchImportViewModel(applicationContext, engine) as T
            }
        }
    }
}
