package com.solstice.ledger

import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.model.UserMemory
import com.solstice.ledger.core.store.LedgerStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import java.util.regex.Pattern

// 测试替身共享串行提交和回滚逻辑，观察者只在提交后收到更新。
internal class InMemoryTransactions(
    private val captureRollback: () -> List<() -> Unit>,
    private val publish: () -> Unit
) {
    private val mutex = Mutex()

    suspend fun <T> run(block: suspend () -> T): T = mutex.withLock {
        val rollback = captureRollback()
        try {
            block()
        } catch (failure: Throwable) {
            rollback.forEach { it() }
            throw failure
        } finally {
            publish()
        }
    }

    fun changed() {
        if (!mutex.isLocked) publish()
    }
}

internal fun <K, V> MutableMap<K, V>.captureRollback(): () -> Unit {
    val saved = toMap()
    return {
        clear()
        putAll(saved)
    }
}

internal fun <T> MutableCollection<T>.captureRollback(): () -> Unit {
    val saved = toList()
    return {
        clear()
        addAll(saved)
    }
}

internal fun Collection<TransactionEvidence>.groupForExpenses(expenseIds: List<Long>): Map<Long, List<TransactionEvidence>> {
    val ids = expenseIds.toSet()
    return filter { it.expenseId in ids }
        .sortedWith(compareBy({ it.receivedAt }, { it.id }))
        .groupBy { checkNotNull(it.expenseId) }
}

/**
 * 纯 JVM 内存版 LedgerStore，用于在单元测试中完整验证交易管线与账单管理逻辑。
 */
class InMemoryLedgerStore : LedgerStore {
    private val expenseSeq = AtomicLong(1L)
    private val evidenceSeq = AtomicLong(1L)
    private val failedSeq = AtomicLong(1L)
    private val memorySeq = AtomicLong(1L)

    private val expenses = linkedMapOf<Long, Expense>()
    private val evidences = linkedMapOf<Long, TransactionEvidence>()
    private val failedItems = linkedMapOf<Long, FailedNotificationItem>()
    private val memories = linkedMapOf<Long, UserMemory>()
    private val dedupExact = mutableSetOf<String>()
    private val dedupFingerprints = mutableListOf<Pair<String, Long>>()

    private val expensesFlow = MutableStateFlow<List<Expense>>(emptyList())
    private val evidencesFlow = MutableStateFlow<List<TransactionEvidence>>(emptyList())
    private val pendingFlow = MutableStateFlow<List<TransactionEvidence>>(emptyList())
    private val failedFlow = MutableStateFlow<List<FailedNotificationItem>>(emptyList())
    private val memoriesFlow = MutableStateFlow<List<UserMemory>>(emptyList())

    private val transactions = InMemoryTransactions(
        captureRollback = {
            listOf(
                expenses.captureRollback(), evidences.captureRollback(), failedItems.captureRollback(),
                dedupExact.captureRollback(), dedupFingerprints.captureRollback(), memories.captureRollback()
            )
        },
        publish = ::emitAll
    )

    override suspend fun <T> runInTransaction(block: suspend () -> T): T = transactions.run(block)

    private fun emitAll() {
        expensesFlow.value = expenses.values.map { it.withEvidenceCount() }
            .sortedWith(compareByDescending<Expense> { it.occurredAt }.thenByDescending { it.id })
        evidencesFlow.value = evidences.values.sortedWith(compareBy({ it.receivedAt }, { it.id }))
        pendingFlow.value = evidences.values
            .filter { it.matchStatus == EvidenceMatchStatus.PENDING_REVIEW }
            .sortedByDescending { it.receivedAt }
        failedFlow.value = failedItems.values.sortedByDescending { it.failedAt }
        memoriesFlow.value = sortedMemories()
    }

    override fun observeExpenses(): Flow<List<Expense>> = expensesFlow.map { list -> list.filterNot { it.isRefunded } }
    override fun observeExpense(id: Long): Flow<Expense?> = expensesFlow.map { list -> list.firstOrNull { it.id == id } }
    override fun observeEvidencesForExpense(expenseId: Long): Flow<List<TransactionEvidence>> =
        evidencesFlow.map { list -> list.filter { it.expenseId == expenseId } }

    override fun observePendingEvidences(): Flow<List<TransactionEvidence>> = pendingFlow
    override fun observeFailedNotifications(): Flow<List<FailedNotificationItem>> = failedFlow

    override suspend fun insertExpense(expense: Expense): Long {
        val id = expenseSeq.getAndIncrement()
        expenses[id] = expense.copy(id = id)
        transactions.changed()
        return id
    }

    override suspend fun insertBatch(records: List<Pair<Expense, TransactionEvidence>>): List<Long> =
        runInTransaction {
            records.map { (expense, evidence) ->
                val expenseId = insertExpense(expense)
                insertEvidence(evidence.copy(expenseId = expenseId))
                expenseId
            }
        }

    override suspend fun updateExpense(expense: Expense) {
        expenses[expense.id] = expense
        transactions.changed()
    }

    override suspend fun deleteExpense(id: Long) {
        evidences.entries.removeIf { it.value.expenseId == id }
        expenses.remove(id)
        transactions.changed()
    }

    private fun Expense.withEvidenceCount(): Expense =
        copy(evidenceCount = evidences.values.count { it.expenseId == id })

    override suspend fun getExpenseById(id: Long): Expense? = expenses[id]?.withEvidenceCount()

    override suspend fun getExpensesByIds(ids: List<Long>): List<Expense> =
        ids.mapNotNull { getExpenseById(it) }

    override suspend fun getAllExpenses(): List<Expense> =
        expenses.values.filterNot { it.isRefunded }.map { it.withEvidenceCount() }
            .sortedWith(compareByDescending<Expense> { it.occurredAt }.thenByDescending { it.id })

    override suspend fun searchRecentExpenses(
        sinceMillis: Long,
        untilMillis: Long,
        amountMin: Long?,
        amountMax: Long?,
        keyword: String,
        transactionType: TransactionType?,
        limit: Int
    ): List<Expense> {
        // SQLite LIKE treats % and _ as wildcards and folds case for ASCII only.
        val pattern = keyword.trim().takeIf { it.isNotEmpty() }?.let { term ->
            val regex = Regex("[^%_]+|[%_]").findAll(term).joinToString("") { part ->
                when (part.value) {
                    "%" -> ".*"
                    "_" -> "."
                    else -> Pattern.quote(part.value)
                }
            }
            Pattern.compile(regex, Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
        }
        return getAllExpenses().filter { expense ->
            expense.occurredAt in sinceMillis..untilMillis &&
                (amountMin == null || expense.amountMinor >= amountMin) &&
                (amountMax == null || expense.amountMinor <= amountMax) &&
                (transactionType == null || expense.transactionType == transactionType) &&
                (pattern == null || listOf(
                    expense.merchant, expense.purchasePlatform, expense.fundingAccount,
                    ExpenseItemCodec.encodeColumn(expense.itemSummary, expense.legacyItems), expense.note, expense.orderNo
                ).any { pattern.matcher(it).find() })
        }.take(limit.coerceIn(1, 30))
    }

    override suspend fun markReminderHandled(expenseId: Long) {
        expenses[expenseId]?.let { expenses[expenseId] = it.copy(reminderHandled = true) }
        transactions.changed()
    }

    override suspend fun insertEvidence(evidence: TransactionEvidence): Long {
        val id = evidenceSeq.getAndIncrement()
        evidences[id] = evidence.copy(id = id)
        transactions.changed()
        return id
    }

    override suspend fun updateEvidence(evidence: TransactionEvidence) {
        evidences[evidence.id] = evidence
        transactions.changed()
    }

    override suspend fun getEvidenceById(id: Long): TransactionEvidence? = evidences[id]

    override suspend fun getEvidencesForExpense(expenseId: Long): List<TransactionEvidence> =
        evidences.values.filter { it.expenseId == expenseId }.sortedBy { it.receivedAt }

    override suspend fun getEvidencesForExpenses(expenseIds: List<Long>): Map<Long, List<TransactionEvidence>> =
        evidences.values.groupForExpenses(expenseIds)

    override suspend fun reassignEvidences(sourceExpenseId: Long, targetExpenseId: Long) {
        evidences.values
            .filter { it.expenseId == sourceExpenseId }
            .forEach { ev ->
                evidences[ev.id] = ev.copy(expenseId = targetExpenseId, matchStatus = EvidenceMatchStatus.MATCHED)
            }
        transactions.changed()
    }

    override suspend fun deleteEvidencesForExpense(expenseId: Long) {
        evidences.entries.removeIf { it.value.expenseId == expenseId }
        transactions.changed()
    }

    override suspend fun deleteEvidence(id: Long) {
        evidences.remove(id)
        transactions.changed()
    }

    override suspend fun hasDedupExactKey(exactKey: String): Boolean = dedupExact.contains(exactKey)

    override suspend fun hasRecentDedupFingerprint(fingerprint: String, sinceMillis: Long): Boolean =
        dedupFingerprints.any { it.first == fingerprint && it.second >= sinceMillis }

    override suspend fun recordDedup(exactKey: String, fingerprint: String, receivedAt: Long) {
        dedupExact.add(exactKey)
        dedupFingerprints.add(fingerprint to receivedAt)
    }

    override suspend fun pruneDedupOlderThan(olderThanMillis: Long) {
        dedupFingerprints.removeAll { it.second < olderThanMillis }
    }

    override suspend fun insertFailedNotification(item: FailedNotificationItem): Long {
        val id = failedSeq.getAndIncrement()
        failedItems[id] = item.copy(id = id)
        transactions.changed()
        return id
    }

    override suspend fun updateFailedNotification(item: FailedNotificationItem) {
        failedItems[item.id] = item
        transactions.changed()
    }

    override suspend fun getFailedNotificationById(id: Long): FailedNotificationItem? = failedItems[id]

    override suspend fun getAllFailedNotifications(): List<FailedNotificationItem> = failedItems.values.toList()

    override suspend fun deleteFailedNotification(id: Long) {
        failedItems.remove(id)
        transactions.changed()
    }

    private fun sortedMemories(): List<UserMemory> =
        memories.values.sortedWith(compareByDescending<UserMemory> { it.updatedAt }.thenByDescending { it.hitCount })

    override fun observeMemories(): Flow<List<UserMemory>> = memoriesFlow

    override suspend fun getAllMemories(): List<UserMemory> = sortedMemories()

    override suspend fun upsertMemory(
        type: MemoryType,
        matchKey: String,
        valuePrimary: String,
        valueSecondary: String,
        nowMillis: Long
    ) {
        val key = matchKey.trim()
        val primary = valuePrimary.trim()
        if (key.isBlank() || primary.isBlank()) return
        val existing = memories.values.firstOrNull { it.type == type && it.matchKey == key }
        val id = existing?.id ?: memorySeq.getAndIncrement()
        memories[id] = UserMemory(
            id = id,
            type = type,
            matchKey = key,
            valuePrimary = primary,
            valueSecondary = valueSecondary.trim(),
            hitCount = (existing?.hitCount ?: 0) + 1,
            updatedAt = nowMillis
        )
        transactions.changed()
    }

    override suspend fun deleteMemory(id: Long) {
        memories.remove(id)
        transactions.changed()
    }

    override suspend fun clearAllMemories() {
        memories.clear()
        transactions.changed()
    }
}
