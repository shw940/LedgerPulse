package com.solstice.ledger.data.repository

import androidx.room.withTransaction
import com.solstice.ledger.data.db.LedgerDatabase
import com.solstice.ledger.data.db.NotificationDedupEntity
import com.solstice.ledger.data.db.toDomain
import com.solstice.ledger.data.db.toEntity
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.FailedNotificationItem
import com.solstice.ledger.domain.model.MemoryType
import com.solstice.ledger.domain.model.TransactionEvidence
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.model.UserMemory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * 面向领域层的存储抽象接口，便于 Room 持久化与纯 JVM 单元测试切换实现。
 */
interface LedgerStore {
    fun observeExpenses(): Flow<List<Expense>>
    fun observeExpense(id: Long): Flow<Expense?>
    fun observeEvidencesForExpense(expenseId: Long): Flow<List<TransactionEvidence>>
    fun observePendingEvidences(): Flow<List<TransactionEvidence>>
    fun observeFailedNotifications(): Flow<List<FailedNotificationItem>>

    suspend fun insertExpense(expense: Expense): Long
    suspend fun updateExpense(expense: Expense)
    suspend fun deleteExpense(id: Long)
    suspend fun insertBatch(records: List<Pair<Expense, TransactionEvidence>>): List<Long> {
        return records.map { (expense, evidence) ->
            val expenseId = insertExpense(expense)
            insertEvidence(evidence.copy(expenseId = expenseId))
            expenseId
        }
    }
    suspend fun getExpenseById(id: Long): Expense?
    suspend fun getExpensesByIds(ids: List<Long>): List<Expense>
    suspend fun getAllExpenses(): List<Expense>
    suspend fun findActiveWindowCandidates(currency: String, amountMinor: Long, nowMillis: Long): List<Expense>
    suspend fun findExpensesByOrderNo(orderNo: String): List<Expense>
    suspend fun searchRecentExpenses(
        sinceMillis: Long,
        untilMillis: Long,
        amountMin: Long? = null,
        amountMax: Long? = null,
        keyword: String = "",
        transactionType: TransactionType? = null,
        limit: Int = 15
    ): List<Expense> = emptyList()
    suspend fun markReminderHandled(expenseId: Long)

    suspend fun insertEvidence(evidence: TransactionEvidence): Long
    suspend fun updateEvidence(evidence: TransactionEvidence)
    suspend fun getEvidenceById(id: Long): TransactionEvidence?
    suspend fun getEvidencesForExpense(expenseId: Long): List<TransactionEvidence>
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

    // 本地自学习记忆库（带默认实现以保持单测替身平滑兼容）
    fun observeMemories(): Flow<List<UserMemory>> = flowOf(emptyList())
    suspend fun getAllMemories(): List<UserMemory> = emptyList()
    suspend fun upsertMemory(
        type: MemoryType,
        matchKey: String,
        valuePrimary: String,
        valueSecondary: String = "",
        nowMillis: Long = System.currentTimeMillis()
    ) {}
    suspend fun deleteMemory(id: Long) {}
    suspend fun clearAllMemories() {}
}

class RoomLedgerStore(private val db: LedgerDatabase) : LedgerStore {
    private val expenseDao = db.expenseDao()
    private val evidenceDao = db.evidenceDao()
    private val dedupDao = db.dedupDao()
    private val failedDao = db.failedNotificationDao()
    private val memoryDao = db.userMemoryDao()

    override fun observeExpenses(): Flow<List<Expense>> =
        expenseDao.observeAllWithCount().map { rows ->
            rows.map { it.expense.toDomain(evidenceCount = it.evidenceCount) }
        }

    override fun observeExpense(id: Long): Flow<Expense?> =
        expenseDao.observeByIdWithCount(id).map { row ->
            row?.expense?.toDomain(evidenceCount = row.evidenceCount)
        }

    override fun observeEvidencesForExpense(expenseId: Long): Flow<List<TransactionEvidence>> =
        evidenceDao.observeByExpenseId(expenseId).map { list -> list.map { it.toDomain() } }

    override fun observePendingEvidences(): Flow<List<TransactionEvidence>> =
        evidenceDao.observePendingReview().map { list -> list.map { it.toDomain() } }

    override fun observeFailedNotifications(): Flow<List<FailedNotificationItem>> =
        failedDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun insertExpense(expense: Expense): Long =
        expenseDao.insert(expense.toEntity())

    override suspend fun insertBatch(records: List<Pair<Expense, TransactionEvidence>>): List<Long> {
        if (records.isEmpty()) return emptyList()
        return db.withTransaction {
            records.map { (expense, evidence) ->
                val expenseId = expenseDao.insert(expense.toEntity())
                evidenceDao.insert(evidence.copy(expenseId = expenseId).toEntity())
                expenseId
            }
        }
    }

    override suspend fun updateExpense(expense: Expense) {
        expenseDao.update(expense.toEntity())
    }

    override suspend fun deleteExpense(id: Long) {
        evidenceDao.deleteByExpenseId(id)
        expenseDao.deleteById(id)
    }

    override suspend fun getExpenseById(id: Long): Expense? {
        val entity = expenseDao.getById(id) ?: return null
        val count = evidenceDao.getByExpenseId(id).size
        return entity.toDomain(evidenceCount = count)
    }

    override suspend fun getExpensesByIds(ids: List<Long>): List<Expense> {
        if (ids.isEmpty()) return emptyList()
        return expenseDao.getByIds(ids).map { entity ->
            val count = evidenceDao.getByExpenseId(entity.id).size
            entity.toDomain(evidenceCount = count)
        }
    }

    override suspend fun getAllExpenses(): List<Expense> =
        expenseDao.getAll().map { entity ->
            val count = evidenceDao.getByExpenseId(entity.id).size
            entity.toDomain(evidenceCount = count)
        }

    override suspend fun findActiveWindowCandidates(
        currency: String,
        amountMinor: Long,
        nowMillis: Long
    ): List<Expense> = expenseDao.findActiveWindowCandidates(currency, amountMinor, nowMillis).map { entity ->
        val count = evidenceDao.getByExpenseId(entity.id).size
        entity.toDomain(evidenceCount = count)
    }

    override suspend fun findExpensesByOrderNo(orderNo: String): List<Expense> {
        if (orderNo.isBlank()) return emptyList()
        return expenseDao.findByOrderNo(orderNo).map { entity ->
            val count = evidenceDao.getByExpenseId(entity.id).size
            entity.toDomain(evidenceCount = count)
        }
    }

    override suspend fun searchRecentExpenses(
        sinceMillis: Long,
        untilMillis: Long,
        amountMin: Long?,
        amountMax: Long?,
        keyword: String,
        transactionType: TransactionType?,
        limit: Int
    ): List<Expense> = expenseDao.searchRecent(
        sinceMillis = sinceMillis,
        untilMillis = untilMillis,
        amountMin = amountMin,
        amountMax = amountMax,
        keyword = keyword.trim(),
        transactionType = transactionType?.name,
        limit = limit.coerceIn(1, 30)
    ).map { entity ->
        val count = evidenceDao.getByExpenseId(entity.id).size
        entity.toDomain(evidenceCount = count)
    }

    override suspend fun markReminderHandled(expenseId: Long) {
        expenseDao.markReminderHandled(expenseId)
    }

    override suspend fun insertEvidence(evidence: TransactionEvidence): Long =
        evidenceDao.insert(evidence.toEntity())

    override suspend fun updateEvidence(evidence: TransactionEvidence) {
        evidenceDao.update(evidence.toEntity())
    }

    override suspend fun getEvidenceById(id: Long): TransactionEvidence? =
        evidenceDao.getById(id)?.toDomain()

    override suspend fun getEvidencesForExpense(expenseId: Long): List<TransactionEvidence> =
        evidenceDao.getByExpenseId(expenseId).map { it.toDomain() }

    override suspend fun reassignEvidences(sourceExpenseId: Long, targetExpenseId: Long) {
        evidenceDao.reassignExpense(sourceExpenseId, targetExpenseId)
    }

    override suspend fun deleteEvidencesForExpense(expenseId: Long) {
        evidenceDao.deleteByExpenseId(expenseId)
    }

    override suspend fun deleteEvidence(id: Long) {
        evidenceDao.deleteById(id)
    }

    override suspend fun hasDedupExactKey(exactKey: String): Boolean =
        dedupDao.countByExactKey(exactKey) > 0

    override suspend fun hasRecentDedupFingerprint(fingerprint: String, sinceMillis: Long): Boolean =
        dedupDao.countRecentByFingerprint(fingerprint, sinceMillis) > 0

    override suspend fun recordDedup(exactKey: String, fingerprint: String, receivedAt: Long) {
        dedupDao.insert(
            NotificationDedupEntity(
                exactKey = exactKey,
                contentFingerprint = fingerprint,
                receivedAt = receivedAt
            )
        )
    }

    override suspend fun pruneDedupOlderThan(olderThanMillis: Long) {
        dedupDao.pruneOlderThan(olderThanMillis)
    }

    override suspend fun insertFailedNotification(item: FailedNotificationItem): Long =
        failedDao.insert(item.toEntity())

    override suspend fun updateFailedNotification(item: FailedNotificationItem) {
        failedDao.update(item.toEntity())
    }

    override suspend fun getFailedNotificationById(id: Long): FailedNotificationItem? =
        failedDao.getById(id)?.toDomain()

    override suspend fun getAllFailedNotifications(): List<FailedNotificationItem> =
        failedDao.getAll().map { it.toDomain() }

    override suspend fun deleteFailedNotification(id: Long) {
        failedDao.deleteById(id)
    }

    override fun observeMemories(): Flow<List<UserMemory>> =
        memoryDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getAllMemories(): List<UserMemory> =
        memoryDao.getAll().map { it.toDomain() }

    override suspend fun upsertMemory(
        type: MemoryType,
        matchKey: String,
        valuePrimary: String,
        valueSecondary: String,
        nowMillis: Long
    ) {
        val cleanKey = matchKey.trim()
        val cleanPrimary = valuePrimary.trim()
        if (cleanKey.isBlank() || cleanPrimary.isBlank()) return
        val existing = memoryDao.findExact(type.name, cleanKey)
        if (existing != null) {
            memoryDao.upsert(
                existing.copy(
                    valuePrimary = cleanPrimary,
                    valueSecondary = valueSecondary.trim(),
                    hitCount = existing.hitCount + 1,
                    updatedAt = nowMillis
                )
            )
        } else {
            memoryDao.upsert(
                UserMemory(
                    type = type,
                    matchKey = cleanKey,
                    valuePrimary = cleanPrimary,
                    valueSecondary = valueSecondary.trim(),
                    hitCount = 1,
                    updatedAt = nowMillis
                ).toEntity()
            )
        }
    }

    override suspend fun deleteMemory(id: Long) {
        memoryDao.deleteById(id)
    }

    override suspend fun clearAllMemories() {
        memoryDao.deleteAll()
    }
}
