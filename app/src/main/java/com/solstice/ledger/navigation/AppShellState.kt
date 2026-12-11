package com.solstice.ledger.navigation

import android.net.Uri
import androidx.lifecycle.ViewModel
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.feature.home.BatchImportedEvent
import com.solstice.ledger.feature.home.RecordedExpenseEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.time.YearMonth

class AppShellViewModel : ViewModel() {
    private val mutableMonth = MutableStateFlow(YearMonth.now())
    val selectedMonth: StateFlow<YearMonth> = mutableMonth.asStateFlow()

    private val recordedChannel = Channel<RecordedExpenseEvent>(Channel.CONFLATED)
    private val batchImportedChannel = Channel<BatchImportedEvent>(Channel.CONFLATED)
    val recordedEvents: Flow<RecordedExpenseEvent> = recordedChannel.receiveAsFlow()
    val batchImportedEvents: Flow<BatchImportedEvent> = batchImportedChannel.receiveAsFlow()

    private val _sharedImageUris = MutableStateFlow<List<Uri>>(emptyList())
    val sharedImageUris: StateFlow<List<Uri>> = _sharedImageUris.asStateFlow()

    private val _sharedImportFileUris = MutableStateFlow<List<Uri>>(emptyList())
    val sharedImportFileUris: StateFlow<List<Uri>> = _sharedImportFileUris.asStateFlow()

    private val _deepLinkExpenseId = MutableStateFlow<Long?>(null)
    val deepLinkExpenseId: StateFlow<Long?> = _deepLinkExpenseId.asStateFlow()

    private val _openScreenshotCapture = MutableStateFlow(false)
    val openScreenshotCapture: StateFlow<Boolean> = _openScreenshotCapture.asStateFlow()

    private val _openUpdateFromNotification = MutableStateFlow<Pair<Boolean, String?>>(false to null)
    val openUpdateFromNotification: StateFlow<Pair<Boolean, String?>> = _openUpdateFromNotification.asStateFlow()

    fun setSharedImageUris(uris: List<Uri>) {
        _sharedImageUris.value = uris
    }

    fun clearSharedImageUris() {
        _sharedImageUris.value = emptyList()
    }

    fun setSharedImportFileUris(uris: List<Uri>) {
        _sharedImportFileUris.value = uris
    }

    fun clearSharedImportFileUris() {
        _sharedImportFileUris.value = emptyList()
    }

    fun setDeepLinkExpenseId(expenseId: Long?) {
        _deepLinkExpenseId.value = expenseId
    }

    fun setOpenScreenshotCapture(open: Boolean) {
        _openScreenshotCapture.value = open
    }

    fun setOpenUpdateFromNotification(open: Boolean, apkPath: String?) {
        _openUpdateFromNotification.value = open to apkPath
    }

    fun selectMonth(month: YearMonth) {
        if (month != mutableMonth.value) {
            mutableMonth.value = month.coerceAtMost(YearMonth.now())
        }
    }

    fun jumpToMonthOf(epochMillis: Long) {
        mutableMonth.value = YearMonth.from(LedgerTimeFormatters.toLocalDate(epochMillis))
    }

    fun emitRecorded(event: RecordedExpenseEvent) {
        jumpToMonthOf(event.occurredAt)
        recordedChannel.trySend(event)
    }

    fun emitBatchImported(event: BatchImportedEvent) {
        event.latestOccurredAt?.let(::jumpToMonthOf)
        batchImportedChannel.trySend(event)
    }
}
