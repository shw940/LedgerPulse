package com.solstice.ledger.core.store

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

private const val EXPENSES_WITH_COUNT = """
    SELECT e.*, (SELECT COUNT(*) FROM transaction_evidences te WHERE te.expense_id = e.id) AS evidence_count
    FROM expenses e
"""
private const val ALL_WITH_COUNT = EXPENSES_WITH_COUNT + " WHERE e.is_refunded = 0 ORDER BY e.occurred_at DESC, e.id DESC"
private const val BY_ID_WITH_COUNT = EXPENSES_WITH_COUNT + " WHERE e.id = :id LIMIT 1"
private const val RECENT_FILTER = """
    WHERE is_refunded = 0
      AND occurred_at >= :sinceMillis
      AND occurred_at <= :untilMillis
      AND (:amountMin IS NULL OR amount_minor >= :amountMin)
      AND (:amountMax IS NULL OR amount_minor <= :amountMax)
      AND (:transactionType IS NULL OR transaction_type = :transactionType)
      AND (
          :keyword = ''
          OR merchant LIKE '%' || :keyword || '%'
          OR purchase_platform LIKE '%' || :keyword || '%'
          OR funding_account LIKE '%' || :keyword || '%'
          OR item_summary LIKE '%' || :keyword || '%'
          OR note LIKE '%' || :keyword || '%'
          OR order_no LIKE '%' || :keyword || '%'
      )
    ORDER BY occurred_at DESC, id DESC
    LIMIT :limit
"""

data class ExpenseWithCountRow(
    @Embedded val expense: ExpenseEntity,
    @ColumnInfo(name = "evidence_count") val evidenceCount: Int
)

@Dao
interface ExpenseDao {
    @Insert
    suspend fun insert(entity: ExpenseEntity): Long

    @Update
    suspend fun update(entity: ExpenseEntity)

    @Query("DELETE FROM expenses WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query(ALL_WITH_COUNT)
    fun observeAllWithCount(): Flow<List<ExpenseWithCountRow>>

    @Query(BY_ID_WITH_COUNT)
    fun observeByIdWithCount(id: Long): Flow<ExpenseWithCountRow?>

    @Query(BY_ID_WITH_COUNT)
    suspend fun getByIdWithCount(id: Long): ExpenseWithCountRow?

    @Query(ALL_WITH_COUNT)
    suspend fun getAllWithCount(): List<ExpenseWithCountRow>

    @Query(EXPENSES_WITH_COUNT + " WHERE e.id IN (:ids)")
    suspend fun getByIdsWithCount(ids: List<Long>): List<ExpenseWithCountRow>

    /**
     * Agent 只读反查：按时间窗、可选金额区间、关键词与收支类型检索未全额冲销账单。
     */
    @Query(EXPENSES_WITH_COUNT + RECENT_FILTER)
    suspend fun searchRecentWithCount(
        sinceMillis: Long,
        untilMillis: Long,
        amountMin: Long?,
        amountMax: Long?,
        keyword: String,
        transactionType: String?,
        limit: Int = 15
    ): List<ExpenseWithCountRow>

    @Query("UPDATE expenses SET reminder_handled = 1 WHERE id = :id")
    suspend fun markReminderHandled(id: Long)
}

@Dao
interface TransactionEvidenceDao {
    @Insert
    suspend fun insert(entity: TransactionEvidenceEntity): Long

    @Update
    suspend fun update(entity: TransactionEvidenceEntity)

    @Query("SELECT * FROM transaction_evidences WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEvidenceEntity?

    @Query("SELECT * FROM transaction_evidences WHERE expense_id = :expenseId ORDER BY received_at ASC, id ASC")
    suspend fun getByExpenseId(expenseId: Long): List<TransactionEvidenceEntity>

    @Query("SELECT * FROM transaction_evidences WHERE expense_id IN (:expenseIds) ORDER BY received_at ASC, id ASC")
    suspend fun getByExpenseIds(expenseIds: List<Long>): List<TransactionEvidenceEntity>

    @Query("SELECT * FROM transaction_evidences WHERE expense_id = :expenseId ORDER BY received_at ASC, id ASC")
    fun observeByExpenseId(expenseId: Long): Flow<List<TransactionEvidenceEntity>>

    @Query("SELECT * FROM transaction_evidences WHERE match_status = 'PENDING_REVIEW' ORDER BY received_at DESC, id DESC")
    fun observePendingReview(): Flow<List<TransactionEvidenceEntity>>

    @Query("SELECT * FROM transaction_evidences WHERE match_status = 'PENDING_REVIEW' ORDER BY received_at DESC, id DESC")
    suspend fun getPendingReview(): List<TransactionEvidenceEntity>

    @Query("UPDATE transaction_evidences SET expense_id = :targetExpenseId, match_status = 'MATCHED' WHERE expense_id = :sourceExpenseId")
    suspend fun reassignExpense(sourceExpenseId: Long, targetExpenseId: Long)

    @Query("DELETE FROM transaction_evidences WHERE expense_id = :expenseId")
    suspend fun deleteByExpenseId(expenseId: Long)

    @Query("DELETE FROM transaction_evidences WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface NotificationDedupDao {
    @Query("SELECT COUNT(*) FROM notification_dedup_logs WHERE exact_key = :exactKey")
    suspend fun countByExactKey(exactKey: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM notification_dedup_logs
        WHERE content_fingerprint = :fingerprint
          AND received_at >= :sinceMillis
        """
    )
    suspend fun countRecentByFingerprint(fingerprint: String, sinceMillis: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: NotificationDedupEntity): Long

    @Query("DELETE FROM notification_dedup_logs WHERE received_at < :olderThanMillis")
    suspend fun pruneOlderThan(olderThanMillis: Long)
}

@Dao
interface FailedNotificationDao {
    @Insert
    suspend fun insert(entity: FailedNotificationEntity): Long

    @Update
    suspend fun update(entity: FailedNotificationEntity)

    @Query("SELECT * FROM failed_notifications ORDER BY failed_at DESC, id DESC")
    fun observeAll(): Flow<List<FailedNotificationEntity>>

    @Query("SELECT * FROM failed_notifications ORDER BY failed_at ASC, id ASC")
    suspend fun getAll(): List<FailedNotificationEntity>

    @Query("SELECT * FROM failed_notifications WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): FailedNotificationEntity?

    @Query("DELETE FROM failed_notifications WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM failed_notifications")
    suspend fun deleteAll()
}

@Dao
interface UserMemoryDao {
    @Query("SELECT * FROM user_memories ORDER BY updated_at DESC, hit_count DESC")
    fun observeAll(): Flow<List<UserMemoryEntity>>

    @Query("SELECT * FROM user_memories ORDER BY updated_at DESC, hit_count DESC")
    suspend fun getAll(): List<UserMemoryEntity>

    @Query("SELECT * FROM user_memories WHERE memory_type = :type AND match_key = :matchKey LIMIT 1")
    suspend fun findExact(type: String, matchKey: String): UserMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserMemoryEntity): Long

    @Query("DELETE FROM user_memories WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM user_memories")
    suspend fun deleteAll()
}
