package com.solstice.ledger

import com.solstice.ledger.data.repository.LedgerStore
import com.solstice.ledger.domain.model.EvidenceMatchStatus
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.FailedNotificationItem
import com.solstice.ledger.domain.model.TransactionEvidence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.util.concurrent.atomic.AtomicLong

/**
 * 纯 JVM 内存版 LedgerStore，用于在单元测试中完整验证交易管线与账单管理逻辑。
 */
class InMemoryLedgerStore : LedgerStore {
    private val expenseSeq = AtomicLong(1L)
    private val evidenceSeq = AtomicLong(1L)
    private val failedSeq = AtomicLong(1L)

    private val expenses = linkedMapOf<Long, Expense>()
    private val evidences = linkedMapOf<Long, TransactionEvidence>()
    private val failedItems = linkedMapOf<Long, FailedNotificationItem>()
    private val dedupExact = mutableSetOf<String>()
    private val dedupFingerprints = mutableListOf<Pair<String, Long>>()

    private val expensesFlow = MutableStateFlow<List<Expense>>(emptyList())
    private val pendingFlow = MutableStateFlow<List<TransactionEvidence>>(emptyList())
    private val failedFlow = MutableStateFlow<List<FailedNotificationItem>>(emptyList())

    private fun emitAll() {
        expensesFlow.value = expenses.values
            .map { e -> e.copy(evidenceCount = evidences.values.count { it.expenseId == e.id }) }
            .sortedByDescending { it.occurredAt }
        pendingFlow.value = evidences.values
            .filter { it.matchStatus == EvidenceMatchStatus.PENDING_REVIEW }
            .sortedByDescending { it.receivedAt }
        failedFlow.value = failedItems.values.sortedByDescending { it.failedAt }
    }

    override fun observeExpenses(): Flow<List<Expense>> = expensesFlow
    override fun observeExpense(id: Long): Flow<Expense?> = expensesFlow.map { list -> list.firstOrNull { it.id == id } }
    override fun observeEvidencesForExpense(expenseId: Long): Flow<List<TransactionEvidence>> =
        expensesFlow.map { evidences.values.filter { it.expenseId == expenseId }.sortedBy { it.receivedAt } }

    override fun observePendingEvidences(): Flow<List<TransactionEvidence>> = pendingFlow
    override fun observeFailedNotifications(): Flow<List<FailedNotificationItem>> = failedFlow

    override suspend fun insertExpense(expense: Expense): Long {
        val id = expenseSeq.getAndIncrement()
        expenses[id] = expense.copy(id = id)
        emitAll()
        return id
    }

    override suspend fun updateExpense(expense: Expense) {
        expenses[expense.id] = expense
        emitAll()
    }

    override suspend fun deleteExpense(id: Long) {
        evidences.entries.removeIf { it.value.expenseId == id }
        expenses.remove(id)
        emitAll()
    }

    override suspend fun getExpenseById(id: Long): Expense? {
        val e = expenses[id] ?: return null
        return e.copy(evidenceCount = evidences.values.count { it.expenseId == id })
    }

    override suspend fun getExpensesByIds(ids: List<Long>): List<Expense> =
        ids.mapNotNull { getExpenseById(it) }

    override suspend fun getAllExpenses(): List<Expense> =
        expenses.values.map { it.copy(evidenceCount = evidences.values.count { ev -> ev.expenseId == it.id }) }

    override suspend fun findActiveWindowCandidates(
        currency: String,
        amountMinor: Long,
        nowMillis: Long
    ): List<Expense> = getAllExpenses()
        .filter {
            it.currency == currency &&
                it.amountMinor == amountMinor &&
                it.matchWindowExpiresAt >= nowMillis &&
                it.createdAt <= nowMillis + 120_000L
        }
        .sortedByDescending { it.createdAt }

    override suspend fun findExpensesByOrderNo(orderNo: String): List<Expense> {
        if (orderNo.isBlank()) return emptyList()
        val matchedIds = mutableSetOf<Long>()
        expenses.values.filter { it.orderNo == orderNo }.forEach { matchedIds.add(it.id) }
        evidences.values.filter { it.orderNo == orderNo && it.expenseId != null }.forEach { matchedIds.add(it.expenseId!!) }
        return matchedIds.mapNotNull { getExpenseById(it) }
    }

    override suspend fun markReminderHandled(expenseId: Long) {
        expenses[expenseId]?.let { expenses[expenseId] = it.copy(reminderHandled = true) }
        emitAll()
    }

    override suspend fun insertEvidence(evidence: TransactionEvidence): Long {
        val id = evidenceSeq.getAndIncrement()
        evidences[id] = evidence.copy(id = id)
        emitAll()
        return id
    }

    override suspend fun updateEvidence(evidence: TransactionEvidence) {
        evidences[evidence.id] = evidence
        emitAll()
    }

    override suspend fun getEvidenceById(id: Long): TransactionEvidence? = evidences[id]

    override suspend fun getEvidencesForExpense(expenseId: Long): List<TransactionEvidence> =
        evidences.values.filter { it.expenseId == expenseId }.sortedBy { it.receivedAt }

    override suspend fun reassignEvidences(sourceExpenseId: Long, targetExpenseId: Long) {
        evidences.values
            .filter { it.expenseId == sourceExpenseId }
            .forEach { ev ->
                evidences[ev.id] = ev.copy(expenseId = targetExpenseId, matchStatus = EvidenceMatchStatus.MATCHED)
            }
        emitAll()
    }

    override suspend fun deleteEvidencesForExpense(expenseId: Long) {
        evidences.entries.removeIf { it.value.expenseId == expenseId }
        emitAll()
    }

    override suspend fun deleteEvidence(id: Long) {
        evidences.remove(id)
        emitAll()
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
        emitAll()
        return id
    }

    override suspend fun updateFailedNotification(item: FailedNotificationItem) {
        failedItems[item.id] = item
        emitAll()
    }

    override suspend fun getFailedNotificationById(id: Long): FailedNotificationItem? = failedItems[id]

    override suspend fun getAllFailedNotifications(): List<FailedNotificationItem> = failedItems.values.toList()

    override suspend fun deleteFailedNotification(id: Long) {
        failedItems.remove(id)
        emitAll()
    }
}
