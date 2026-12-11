package com.solstice.ledger.feature.importing

import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.store.LedgerStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * 批量导入分批编排与入库引擎：
 * - 顺序执行各批次避免触发 API 并发限流，实时上报进度；
 * - 响应协程取消，用户请求停止时在批次边界返回已处理结果；
 * - 单批网络/格式异常不中断全局，记录至 failedChunks 支持一键重试失败批次；
 * - 提交时原子写入 Room（Expense + TransactionEvidence(BATCH_IMPORT)），不触发 2 分钟自动合并窗口。
 */
class BatchImportEngine(
    private val store: LedgerStore,
    private val extractor: BatchTransactionExtractor,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val uidCounter = AtomicLong(1L)

    suspend fun runChunks(
        chunks: List<BatchChunk>,
        existingItems: List<BatchImportItem> = emptyList(),
        existingExpensesOverride: List<Expense>? = null,
        onProgress: (BatchImportProgress) -> Unit = {}
    ): BatchRunSummary = runChunks(
        chunks = chunks,
        existingItems = existingItems,
        existingExpensesOverride = existingExpensesOverride,
        isStopRequested = { false },
        onProgress = onProgress
    )

    suspend fun runChunks(
        chunks: List<BatchChunk>,
        existingItems: List<BatchImportItem> = emptyList(),
        existingExpensesOverride: List<Expense>? = null,
        isStopRequested: () -> Boolean = { false },
        onPartialSummary: ((BatchRunSummary) -> Unit)? = null,
        onProgress: (BatchImportProgress) -> Unit = {}
    ): BatchRunSummary {
        val coroutineContext = currentCoroutineContext()
        coroutineContext.ensureActive()
        AppLogger.i("BatchImport", "开始批量识别 分片数=${chunks.size}")
        if (chunks.isEmpty()) {
            return BatchRunSummary(items = existingItems, failedChunks = emptyList(), cancelled = isStopRequested())
                .also(::logSummary)
        }

        val existingExpenses = existingExpensesOverride ?: store.getAllExpenses()
        val accumulated = ArrayList<BatchImportItem>(existingItems)
        val failed = ArrayList<FailedBatchChunk>()
        var completed = 0

        fun emitProgress(label: String) {
            onProgress(
                BatchImportProgress(
                    completedChunks = completed,
                    totalChunks = chunks.size,
                    validCount = accumulated.count { it.status == BatchCandidateStatus.VALID },
                    skippedCount = accumulated.count { it.status == BatchCandidateStatus.SKIPPED },
                    failedCount = failed.size,
                    currentLabel = label
                )
            )
        }

        fun buildSummary(cancelled: Boolean): BatchRunSummary {
            val deduplicated = BatchDuplicateDetector.deduplicateWithinBatch(accumulated.toList())
            return BatchRunSummary(
                items = BatchDuplicateDetector.markDuplicatesAgainstExisting(deduplicated, existingExpenses),
                failedChunks = failed.toList(),
                cancelled = cancelled
            )
        }

        var cancelled = false
        for (chunk in chunks) {
            coroutineContext.ensureActive()
            if (isStopRequested()) {
                cancelled = true
                break
            }

            emitProgress(chunk.label)
            try {
                val extracted = when (chunk) {
                    is BatchChunk.TextChunk -> extractor.extractBatchFromTextChunk(
                        chunkText = chunk.rowsText,
                        headerHint = chunk.headerHint,
                        sourceLabel = chunk.label
                    )
                    is BatchChunk.ImageChunk -> extractor.extractBatchFromImages(
                        images = listOf(chunk.image),
                        sourceLabel = chunk.label
                    )
                }

                val mapped = extracted.records.mapNotNull { raw ->
                    toDraftItem(raw = raw, sourceLabel = chunk.label, recognizerTag = extracted.recognizerTag)
                }
                accumulated.addAll(mapped)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                AppLogger.w("BatchImport", "分片 ${completed + 1}/${chunks.size} 识别失败：${e.javaClass.simpleName}")
                failed.add(
                    FailedBatchChunk(
                        chunk = chunk,
                        errorMessage = e.message?.take(120) ?: "识别失败"
                    )
                )
            }

            coroutineContext.ensureActive()
            completed++
            emitProgress(chunk.label)
            onPartialSummary?.invoke(buildSummary(cancelled = false))
            if (isStopRequested()) {
                cancelled = true
                break
            }
        }

        coroutineContext.ensureActive()
        return buildSummary(cancelled).also(::logSummary)
    }

    private fun logSummary(summary: BatchRunSummary) {
        val valid = summary.items.count { it.status == BatchCandidateStatus.VALID }
        AppLogger.i("BatchImport", "识别结束 有效=$valid 跳过=${summary.items.size - valid} " +
            "失败分片=${summary.failedChunks.size} 已取消=${summary.cancelled}")
    }

    suspend fun retryFailedChunks(
        failedChunks: List<FailedBatchChunk>,
        currentItems: List<BatchImportItem>,
        existingExpensesOverride: List<Expense>? = null,
        onProgress: (BatchImportProgress) -> Unit = {}
    ): BatchRunSummary = retryFailedChunks(
        failedChunks = failedChunks,
        currentItems = currentItems,
        existingExpensesOverride = existingExpensesOverride,
        isStopRequested = { false },
        onProgress = onProgress
    )

    suspend fun retryFailedChunks(
        failedChunks: List<FailedBatchChunk>,
        currentItems: List<BatchImportItem>,
        existingExpensesOverride: List<Expense>? = null,
        isStopRequested: () -> Boolean = { false },
        onProgress: (BatchImportProgress) -> Unit = {}
    ): BatchRunSummary {
        var completed = 0
        val summary = runChunks(
            chunks = failedChunks.map { it.chunk },
            existingItems = currentItems,
            existingExpensesOverride = existingExpensesOverride,
            isStopRequested = isStopRequested,
            onProgress = { progress ->
                completed = progress.completedChunks
                onProgress(progress)
            }
        )
        return if (summary.cancelled) {
            summary.copy(failedChunks = summary.failedChunks + failedChunks.drop(completed))
        } else {
            summary
        }
    }

    suspend fun commitSelected(items: List<BatchImportItem>): BatchCommitResult {
        val toCommit = items.filter { it.selected && it.amountMinor > 0L }
        if (toCommit.isEmpty()) {
            AppLogger.i("BatchImport", "入库完成 笔数=0")
            return BatchCommitResult(importedCount = 0, latestOccurredAt = null)
        }

        val now = clock()
        val pairs = toCommit.map { item ->
            val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
                item.categoryPrimary,
                item.categorySecondary,
                type = item.transactionType
            )
            val resolvedMerchant = item.merchant.trim().ifBlank {
                normSecondary.ifBlank { normPrimary }
            }
            val cleanCurrency = item.currency.trim().ifBlank { "CNY" }.uppercase(Locale.ROOT)
            val expense = Expense(
                transactionType = item.transactionType,
                amountMinor = item.amountMinor,
                currency = cleanCurrency,
                merchant = resolvedMerchant,
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                itemSummary = item.itemSummary.trim(),
                fundingAccount = item.fundingAccount.trim(),
                orderNo = item.orderNo.trim(),
                note = item.note.trim(),
                occurredAt = item.occurredAt,
                createdAt = now,
                updatedAt = now,
                // 批量导入的历史账单无需进入 2 分钟实时通知合并窗口，也不发汇总提醒
                matchWindowExpiresAt = now,
                reminderHandled = true,
                editedByUser = false,
                evidenceCount = 1
            )
            val evidence = TransactionEvidence(
                expenseId = null,
                transactionType = item.transactionType,
                sourceType = EvidenceSourceType.BATCH_IMPORT,
                sourceAppPackage = "com.solstice.ledger",
                sourceAppName = item.sourceLabel.ifBlank { "批量导入" },
                eventFingerprint = "batch_${item.uid}_$now",
                amountMinor = item.amountMinor,
                currency = cleanCurrency,
                merchant = resolvedMerchant,
                categoryPrimary = normPrimary,
                categorySecondary = normSecondary,
                itemSummary = item.itemSummary.trim(),
                fundingAccount = item.fundingAccount.trim(),
                orderNo = item.orderNo.trim(),
                occurredAt = item.occurredAt,
                receivedAt = now,
                matchStatus = EvidenceMatchStatus.CREATED_NEW,
                aiReason = "AI 批量导入",
                recognizerTag = item.recognizerTag.ifBlank { "batch-ai" }
            )
            expense to evidence
        }

        store.insertBatch(pairs)
        AppLogger.i("BatchImport", "入库完成 笔数=${pairs.size}")
        val latest = toCommit.maxOfOrNull { it.occurredAt }
        return BatchCommitResult(
            importedCount = pairs.size,
            latestOccurredAt = latest
        )
    }

    private fun toDraftItem(
        raw: RawBatchRecord,
        sourceLabel: String,
        recognizerTag: String
    ): BatchImportItem? {
        if (raw.amountMinor <= 0L) return null
        val (normP, normS) = CategoryTaxonomy.normalize(
            raw.categoryPrimary,
            raw.categorySecondary,
            type = raw.transactionType
        )
        val isSkipped = raw.status == BatchCandidateStatus.SKIPPED
        return BatchImportItem(
            uid = "bi_${uidCounter.getAndIncrement()}",
            transactionType = raw.transactionType,
            amountMinor = raw.amountMinor,
            currency = raw.currency.ifBlank { "CNY" }.uppercase(Locale.ROOT),
            merchant = raw.merchant.trim(),
            categoryPrimary = normP,
            categorySecondary = normS,
            itemSummary = raw.itemSummary.trim(),
            fundingAccount = raw.paymentMethod.trim(),
            orderNo = raw.orderNo.trim(),
            note = raw.note.trim(),
            occurredAt = raw.occurredAt.takeIf { it > 0L } ?: clock(),
            sourceLabel = sourceLabel,
            recognizerTag = recognizerTag,
            status = raw.status,
            skipReason = raw.skipReason.trim(),
            isPossibleDuplicate = false,
            duplicateHint = "",
            selected = !isSkipped
        )
    }
}
