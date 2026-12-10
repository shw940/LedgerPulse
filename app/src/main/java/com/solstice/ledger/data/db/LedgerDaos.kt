package com.solstice.ledger.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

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

    @Query("SELECT * FROM expenses WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ExpenseEntity?

    @Query(
        """
        SELECT e.*, (SELECT COUNT(*) FROM transaction_evidences te WHERE te.expense_id = e.id) AS evidence_count
        FROM expenses e
        WHERE e.is_refunded = 0
        ORDER BY e.occurred_at DESC, e.id DESC
        """
    )
    fun observeAllWithCount(): Flow<List<ExpenseWithCountRow>>

    @Query(
        """
        SELECT e.*, (SELECT COUNT(*) FROM transaction_evidences te WHERE te.expense_id = e.id) AS evidence_count
        FROM expenses e
        WHERE e.id = :id
        LIMIT 1
        """
    )
    fun observeByIdWithCount(id: Long): Flow<ExpenseWithCountRow?>

    @Query("SELECT * FROM expenses WHERE is_refunded = 0 ORDER BY occurred_at DESC, id DESC")
    suspend fun getAll(): List<ExpenseEntity>

    /**
     * Agent 只读反查：按时间窗（2分钟 / 2小时 / 30天）、可选金额区间、关键词与收支类型检索未全额冲销账单
     */
    @Query(
        """
        SELECT * FROM expenses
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
    )
    suspend fun searchRecent(
        sinceMillis: Long,
        untilMillis: Long,
        amountMin: Long?,
        amountMax: Long?,
        keyword: String,
        transactionType: String?,
        limit: Int = 15
    ): List<ExpenseEntity>

    /**
     * 本地候选筛选 1：同币种 + 同金额 + 落在 2 分钟自动合并窗口内
     * 双向边界：match_window_expires_at >= referenceTime 且 created_at <= referenceTime + 120s
     * （兼容实时通知与断网几分钟后重试历史失败通知，不会误匹配未来账单）
     */
    @Query(
        """
        SELECT * FROM expenses
        WHERE is_refunded = 0
          AND currency = :currency
          AND amount_minor = :amountMinor
          AND match_window_expires_at >= :referenceTimeMillis
          AND created_at <= :referenceTimeMillis + 120000
        ORDER BY created_at DESC
        LIMIT 10
        """
    )
    suspend fun findActiveWindowCandidates(
        currency: String,
        amountMinor: Long,
        referenceTimeMillis: Long
    ): List<ExpenseEntity>

    /**
     * 本地候选筛选 2：可靠交易订单号精确匹配（不受 2 分钟窗口限制）
     */
    @Query(
        """
        SELECT DISTINCT e.* FROM expenses e
        LEFT JOIN transaction_evidences te ON te.expense_id = e.id
        WHERE (e.order_no = :orderNo AND e.order_no != '')
           OR (te.order_no = :orderNo AND te.order_no != '')
        ORDER BY e.created_at DESC
        LIMIT 5
        """
    )
    suspend fun findByOrderNo(orderNo: String): List<ExpenseEntity>

    @Query("SELECT * FROM expenses WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<ExpenseEntity>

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
