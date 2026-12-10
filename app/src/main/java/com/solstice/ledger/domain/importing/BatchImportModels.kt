package com.solstice.ledger.domain.importing

import androidx.compose.runtime.Immutable
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.recognition.ImagePayload

/**
 * 本地预处理产出的单个 AI 识别批次（文本行切片或图像/PDF页切片）。
 */
sealed interface BatchChunk {
    val index: Int
    val sourceName: String
    val label: String

    data class TextChunk(
        override val index: Int,
        override val sourceName: String,
        val headerHint: String,
        val rowsText: String,
        val rowCount: Int,
        val partIndex: Int,
        val partTotal: Int
    ) : BatchChunk {
        override val label: String
            get() = if (partTotal > 1) "$sourceName（第 $partIndex/$partTotal 段）" else sourceName
    }

    data class ImageChunk(
        override val index: Int,
        override val sourceName: String,
        val pageOrSliceLabel: String,
        val image: ImagePayload
    ) : BatchChunk {
        override val label: String
            get() = if (pageOrSliceLabel.isBlank()) sourceName else "$sourceName · $pageOrSliceLabel"
    }
}

/**
 * AI 对单条候选流水的分类判定：
 * - VALID：有效支出 / 收入 / 退款（退款按收入·退款入账）
 * - SKIPPED：内部转账、零钱提现充值、信用卡还款、已关闭未付款等非真实收支
 */
enum class BatchCandidateStatus {
    VALID,
    SKIPPED
}

/**
 * 单批 AI 提取出的结构化候选条目。
 */
data class RawBatchRecord(
    val status: BatchCandidateStatus = BatchCandidateStatus.VALID,
    val skipReason: String = "",
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val amountMinor: Long = 0L,
    val currency: String = "CNY",
    val merchant: String = "",
    val categoryPrimary: String = "",
    val categorySecondary: String = "",
    val items: List<ExpenseItem> = emptyList(),
    val purchasePlatform: String = "",
    val paymentMethod: String = "",
    val orderNo: String = "",
    val occurredAt: Long = 0L,
    val note: String = ""
)

/**
 * 单次批量 AI 请求的结果封装。
 */
data class BatchExtractionResult(
    val records: List<RawBatchRecord>,
    val recognizerTag: String = ""
)

/**
 * 预处理阶段产生的一条待审核账单草稿（不可变，供 Compose 列表高效刷新）。
 */
@Immutable
data class BatchImportItem(
    val uid: String,
    val transactionType: TransactionType,
    val amountMinor: Long,
    val currency: String,
    val merchant: String,
    val categoryPrimary: String,
    val categorySecondary: String,
    val items: List<ExpenseItem> = emptyList(),
    val purchasePlatform: String = "",
    val fundingAccount: String = "",
    val orderNo: String = "",
    val note: String = "",
    val occurredAt: Long,
    val sourceLabel: String = "",
    val recognizerTag: String = "",
    val status: BatchCandidateStatus = BatchCandidateStatus.VALID,
    val skipReason: String = "",
    val isPossibleDuplicate: Boolean = false,
    val duplicateHint: String = "",
    val selected: Boolean = true
)

/**
 * 记录识别失败的批次，支持用户点击「重试失败批次」只重跑失败分片。
 */
data class FailedBatchChunk(
    val chunk: BatchChunk,
    val errorMessage: String
)

/**
 * 分批识别实时进度快照。
 */
data class BatchImportProgress(
    val completedChunks: Int,
    val totalChunks: Int,
    val validCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val currentLabel: String
)

/**
 * 分批识别阶段汇总结果。
 */
data class BatchRunSummary(
    val items: List<BatchImportItem>,
    val failedChunks: List<FailedBatchChunk>,
    val cancelled: Boolean = false
)

/**
 * 最终原子入库汇总结果。
 */
data class BatchCommitResult(
    val importedCount: Int,
    val latestOccurredAt: Long?
)
