package com.solstice.ledger.ui.home

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** 手动记一笔保存成功后回流到明细首页的事件。 */
data class RecordedExpenseEvent(
    val expenseId: Long,
    /** Snackbar 文案中的金额，如「−¥18.90」/「+¥200.00」 */
    val amountText: String,
    /** 账单发生时间：首页据此切到该月份，确保新账单可见 */
    val occurredAt: Long
)

/** 批量导入保存成功后回流到明细首页的事件。 */
data class BatchImportedEvent(
    val importedCount: Int,
    val latestOccurredAt: Long?
)

/**
 * 进程内一次性 UI 事件通道（ADD / BATCH_IMPORT 路由 → HOME 路由）。
 * 使用缓冲 Channel：首页回到组合前发出的事件不会丢，被收集一次后即消费。
 */
object LedgerUiEvents {
    private val recordedChannel = Channel<RecordedExpenseEvent>(Channel.CONFLATED)
    private val batchImportedChannel = Channel<BatchImportedEvent>(Channel.CONFLATED)

    val recorded: Flow<RecordedExpenseEvent> = recordedChannel.receiveAsFlow()
    val batchImported: Flow<BatchImportedEvent> = batchImportedChannel.receiveAsFlow()

    fun emitRecorded(event: RecordedExpenseEvent) {
        recordedChannel.trySend(event)
    }

    fun emitBatchImported(event: BatchImportedEvent) {
        batchImportedChannel.trySend(event)
    }
}
