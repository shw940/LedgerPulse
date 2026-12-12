package com.solstice.ledger.navigation

import android.net.Uri
import androidx.lifecycle.ViewModel
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.feature.home.RecordedExpenseEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.time.YearMonth
import java.time.LocalDate

class AppShellViewModel : ViewModel() {
    private val mutableDate = MutableStateFlow(LocalDate.now())
    val selectedDate: StateFlow<LocalDate> = mutableDate.asStateFlow()

    fun selectDate(date: LocalDate) {
        mutableDate.value = date
    }

    private val recordedChannel = Channel<RecordedExpenseEvent>(Channel.CONFLATED)
    val recordedEvents: Flow<RecordedExpenseEvent> = recordedChannel.receiveAsFlow()

    private val _sharedImageUris = MutableStateFlow<List<Uri>>(emptyList())
    val sharedImageUris: StateFlow<List<Uri>> = _sharedImageUris.asStateFlow()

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
        if (month.year !in 1..2100 || month == YearMonth.from(mutableDate.value)) return
        val today = LocalDate.now()
        selectDate(if (month == YearMonth.from(today)) today
            else month.atDay(minOf(mutableDate.value.dayOfMonth, month.lengthOfMonth())))
    }

    fun jumpToMonthOf(epochMillis: Long) {
        selectDate(LedgerTimeFormatters.toLocalDate(epochMillis))
    }

    fun emitRecorded(event: RecordedExpenseEvent) {
        jumpToMonthOf(event.occurredAt)
        recordedChannel.trySend(event)
    }
}
