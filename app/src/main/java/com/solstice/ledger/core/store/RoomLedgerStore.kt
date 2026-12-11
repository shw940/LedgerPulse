package com.solstice.ledger.core.store

import androidx.room.withTransaction
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.model.UserMemory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private fun ExpenseWithCountRow.toDomain(): Expense = expense.toDomain(evidenceCount)

class RoomLedgerStore(private val db: LedgerDatabase) : LedgerStore {
    private val expenseDao = db.expenseDao()
    private val evidenceDao = db.evidenceDao()
    private val dedupDao = db.dedupDao()
    private val failedDao = db.failedNotificationDao()
    private val memoryDao = db.userMemoryDao()

    override suspend fun <T> runInTransaction(block: suspend () -> T): T = db.withTransaction { block() }

    override fun observeExpenses(): Flow<List<Expense>> =
        expenseDao.observeAllWithCount().map { rows ->
            rows.map { it.toDomain() }
        }

    override fun observeExpense(id: Long): Flow<Expense?> =
        expenseDao.observeByIdWithCount(id).map { row ->
            row?.toDomain()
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

    override suspend fun deleteExpense(id: Long) = db.withTransaction {
        evidenceDao.deleteByExpenseId(id)
        expenseDao.deleteById(id)
    }

    override suspend fun getExpenseById(id: Long): Expense? =
        expenseDao.getByIdWithCount(id)?.toDomain()

    override suspend fun getExpensesByIds(ids: List<Long>): List<Expense> {
        if (ids.isEmpty()) return emptyList()
        return expenseDao.getByIdsWithCount(ids).map { it.toDomain() }
    }

    override suspend fun getAllExpenses(): List<Expense> =
        expenseDao.getAllWithCount().map { it.toDomain() }

    override suspend fun searchRecentExpenses(
        sinceMillis: Long,
        untilMillis: Long,
        amountMin: Long?,
        amountMax: Long?,
        keyword: String,
        transactionType: TransactionType?,
        limit: Int
    ): List<Expense> = expenseDao.searchRecentWithCount(
        sinceMillis = sinceMillis,
        untilMillis = untilMillis,
        amountMin = amountMin,
        amountMax = amountMax,
        keyword = keyword.trim(),
        transactionType = transactionType?.name,
        limit = limit.coerceIn(1, 30)
    ).map { it.toDomain() }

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

    override suspend fun getEvidencesForExpenses(expenseIds: List<Long>): Map<Long, List<TransactionEvidence>> {
        if (expenseIds.isEmpty()) return emptyMap()
        return evidenceDao.getByExpenseIds(expenseIds).groupBy({ checkNotNull(it.expenseId) }, { it.toDomain() })
    }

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
