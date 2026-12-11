package com.solstice.ledger.core.store

import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.model.UserMemory
import kotlinx.coroutines.flow.Flow

/**
 * 面向领域层的存储抽象接口，便于 Room 持久化与纯 JVM 单元测试切换实现。
 */
interface LedgerStore {
    suspend fun <T> runInTransaction(block: suspend () -> T): T

    fun observeExpenses(): Flow<List<Expense>>
    fun observeExpense(id: Long): Flow<Expense?>
    fun observeEvidencesForExpense(expenseId: Long): Flow<List<TransactionEvidence>>
    fun observePendingEvidences(): Flow<List<TransactionEvidence>>
    fun observeFailedNotifications(): Flow<List<FailedNotificationItem>>

    suspend fun insertExpense(expense: Expense): Long
    suspend fun updateExpense(expense: Expense)
    suspend fun deleteExpense(id: Long)
    suspend fun insertBatch(records: List<Pair<Expense, TransactionEvidence>>): List<Long>
    suspend fun getExpenseById(id: Long): Expense?
    suspend fun getExpensesByIds(ids: List<Long>): List<Expense>
    suspend fun getAllExpenses(): List<Expense>
    suspend fun searchRecentExpenses(
        sinceMillis: Long,
        untilMillis: Long,
        amountMin: Long? = null,
        amountMax: Long? = null,
        keyword: String = "",
        transactionType: TransactionType? = null,
        limit: Int = 15
    ): List<Expense>
    suspend fun markReminderHandled(expenseId: Long)

    suspend fun insertEvidence(evidence: TransactionEvidence): Long
    suspend fun updateEvidence(evidence: TransactionEvidence)
    suspend fun getEvidenceById(id: Long): TransactionEvidence?
    suspend fun getEvidencesForExpense(expenseId: Long): List<TransactionEvidence>
    suspend fun getEvidencesForExpenses(expenseIds: List<Long>): Map<Long, List<TransactionEvidence>>
    suspend fun reassignEvidences(sourceExpenseId: Long, targetExpenseId: Long)
    suspend fun deleteEvidencesForExpense(expenseId: Long)
    suspend fun deleteEvidence(id: Long)

    suspend fun hasDedupExactKey(exactKey: String): Boolean
    suspend fun hasRecentDedupFingerprint(fingerprint: String, sinceMillis: Long): Boolean
    suspend fun recordDedup(exactKey: String, fingerprint: String, receivedAt: Long)
    suspend fun pruneDedupOlderThan(olderThanMillis: Long)

    suspend fun insertFailedNotification(item: FailedNotificationItem): Long
    suspend fun updateFailedNotification(item: FailedNotificationItem)
    suspend fun getFailedNotificationById(id: Long): FailedNotificationItem?
    suspend fun getAllFailedNotifications(): List<FailedNotificationItem>
    suspend fun deleteFailedNotification(id: Long)

    // 本地自学习记忆库
    fun observeMemories(): Flow<List<UserMemory>>
    suspend fun getAllMemories(): List<UserMemory>
    suspend fun upsertMemory(
        type: MemoryType,
        matchKey: String,
        valuePrimary: String,
        valueSecondary: String = "",
        nowMillis: Long = System.currentTimeMillis()
    )
    suspend fun deleteMemory(id: Long)
    suspend fun clearAllMemories()
}
