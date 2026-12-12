package com.solstice.ledger.core.store

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.model.UserMemory

@Entity(
    tableName = "expenses",
    indices = [
        Index(value = ["occurred_at"]),
        Index(value = ["currency", "amount_minor", "match_window_expires_at"]),
        Index(value = ["order_no"])
    ]
)
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "transaction_type", defaultValue = "'EXPENSE'") val transactionType: String = TransactionType.EXPENSE.name,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "currency") val currency: String,
    @ColumnInfo(name = "merchant") val merchant: String,
    @ColumnInfo(name = "category_primary") val categoryPrimary: String,
    @ColumnInfo(name = "category_secondary") val categorySecondary: String,
    @ColumnInfo(name = "item_summary") val itemSummary: String,
    @ColumnInfo(name = "purchase_platform", defaultValue = "''") val purchasePlatform: String = "",
    @ColumnInfo(name = "payment_channel") val paymentChannel: String,
    @ColumnInfo(name = "funding_account") val fundingAccount: String,
    @ColumnInfo(name = "order_no") val orderNo: String,
    @ColumnInfo(name = "note") val note: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "match_window_expires_at") val matchWindowExpiresAt: Long,
    @ColumnInfo(name = "reminder_handled") val reminderHandled: Boolean,
    @ColumnInfo(name = "edited_by_user") val editedByUser: Boolean,
    @ColumnInfo(name = "user_locked_fields") val userLockedFieldsCsv: String,
    @ColumnInfo(name = "is_refunded", defaultValue = "0") val isRefunded: Boolean = false,
    @ColumnInfo(name = "refunded_amount_minor", defaultValue = "0") val refundedAmountMinor: Long = 0L
)

@Entity(
    tableName = "transaction_evidences",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["expense_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["expense_id"]),
        Index(value = ["match_status"]),
        Index(value = ["order_no"]),
        Index(value = ["event_fingerprint"])
    ]
)
data class TransactionEvidenceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "expense_id") val expenseId: Long?,
    @ColumnInfo(name = "transaction_type", defaultValue = "'EXPENSE'") val transactionType: String = TransactionType.EXPENSE.name,
    @ColumnInfo(name = "source_type") val sourceType: String,
    @ColumnInfo(name = "source_app_package") val sourceAppPackage: String,
    @ColumnInfo(name = "source_app_name") val sourceAppName: String,
    @ColumnInfo(name = "event_fingerprint") val eventFingerprint: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "currency") val currency: String,
    @ColumnInfo(name = "merchant") val merchant: String,
    @ColumnInfo(name = "category_primary") val categoryPrimary: String,
    @ColumnInfo(name = "category_secondary") val categorySecondary: String,
    @ColumnInfo(name = "item_summary") val itemSummary: String,
    @ColumnInfo(name = "purchase_platform", defaultValue = "''") val purchasePlatform: String = "",
    @ColumnInfo(name = "payment_channel") val paymentChannel: String,
    @ColumnInfo(name = "funding_account") val fundingAccount: String,
    @ColumnInfo(name = "order_no") val orderNo: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    @ColumnInfo(name = "match_status") val matchStatus: String,
    @ColumnInfo(name = "candidate_expense_ids") val candidateExpenseIdsCsv: String,
    @ColumnInfo(name = "ai_reason") val aiReason: String,
    @ColumnInfo(name = "recognizer_tag") val recognizerTag: String,
    @ColumnInfo(name = "verified_original_minor") val verifiedOriginalMinor: Long? = null,
    @ColumnInfo(name = "time_reliable", defaultValue = "0") val timeReliable: Boolean = false
)

/**
 * 通知去重指纹表（仅存哈希与元数据，绝不存通知正文）
 */
@Entity(
    tableName = "notification_dedup_logs",
    indices = [
        Index(value = ["exact_key"], unique = true),
        Index(value = ["content_fingerprint", "received_at"])
    ]
)
data class NotificationDedupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "exact_key") val exactKey: String,
    @ColumnInfo(name = "content_fingerprint") val contentFingerprint: String,
    @ColumnInfo(name = "received_at") val receivedAt: Long
)

/**
 * AI 调用失败暂存重试队列：
 * 仅用于断网/超时/接口报错时临时保存，用户重新上传处理成功后立即物理删除！
 */
@Entity(
    tableName = "failed_notifications",
    indices = [Index(value = ["failed_at"])]
)
data class FailedNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "package_name") val packageName: String,
    @ColumnInfo(name = "app_name") val appName: String,
    @ColumnInfo(name = "notification_key") val notificationKey: String,
    @ColumnInfo(name = "post_time") val postTime: Long,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "body") val body: String,
    @ColumnInfo(name = "event_fingerprint") val eventFingerprint: String,
    @ColumnInfo(name = "error_message") val errorMessage: String,
    @ColumnInfo(name = "failed_at") val failedAt: Long,
    @ColumnInfo(name = "retry_count") val retryCount: Int,
    @ColumnInfo(name = "source_type", defaultValue = "''") val sourceType: String = ""
)

/**
 * 本地静默自学习记忆表（仅存结构化偏好，绝不保存原始通知/短信正文）
 */
@Entity(
    tableName = "user_memories",
    indices = [
        Index(value = ["memory_type", "match_key"], unique = true)
    ]
)
data class UserMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "memory_type") val memoryType: String,
    @ColumnInfo(name = "match_key") val matchKey: String,
    @ColumnInfo(name = "value_primary") val valuePrimary: String,
    @ColumnInfo(name = "value_secondary", defaultValue = "''") val valueSecondary: String = "",
    @ColumnInfo(name = "hit_count", defaultValue = "1") val hitCount: Int = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

fun ExpenseEntity.toDomain(evidenceCount: Int = 1): Expense {
    val decoded = ExpenseItemCodec.decodeColumn(itemSummary)
    return Expense(
        id = id,
        transactionType = TransactionType.fromName(transactionType),
        amountMinor = amountMinor,
        currency = currency,
        merchant = merchant,
        categoryPrimary = categoryPrimary,
        categorySecondary = categorySecondary,
        itemSummary = decoded.summary,
        legacyItems = decoded.legacyItems,
        purchasePlatform = purchasePlatform,
        paymentChannel = paymentChannel,
        fundingAccount = fundingAccount,
        orderNo = orderNo,
        note = note,
        occurredAt = occurredAt,
        createdAt = createdAt,
        updatedAt = updatedAt,
        matchWindowExpiresAt = matchWindowExpiresAt,
        reminderHandled = reminderHandled,
        editedByUser = editedByUser,
        userLockedFields = userLockedFieldsCsv
            .split(",")
            .mapNotNull { ExpenseField.fromKey(it.trim()) }
            .toSet(),
        isRefunded = isRefunded,
        refundedAmountMinor = refundedAmountMinor,
        evidenceCount = evidenceCount
    )
}

fun Expense.toEntity(): ExpenseEntity = ExpenseEntity(
    id = id,
    transactionType = transactionType.name,
    amountMinor = amountMinor,
    currency = currency,
    merchant = merchant,
    categoryPrimary = categoryPrimary,
    categorySecondary = categorySecondary,
    itemSummary = ExpenseItemCodec.encodeColumn(itemSummary, legacyItems),
    purchasePlatform = purchasePlatform,
    paymentChannel = paymentChannel,
    fundingAccount = fundingAccount,
    orderNo = orderNo,
    note = note,
    occurredAt = occurredAt,
    createdAt = createdAt,
    updatedAt = updatedAt,
    matchWindowExpiresAt = matchWindowExpiresAt,
    reminderHandled = reminderHandled,
    editedByUser = editedByUser,
    userLockedFieldsCsv = userLockedFields.joinToString(",") { it.key },
    isRefunded = isRefunded,
    refundedAmountMinor = refundedAmountMinor
)

fun TransactionEvidenceEntity.toDomain(): TransactionEvidence {
    val decoded = ExpenseItemCodec.decodeColumn(itemSummary)
    return TransactionEvidence(
        id = id,
        expenseId = expenseId,
        transactionType = TransactionType.fromName(transactionType),
        sourceType = runCatching { EvidenceSourceType.valueOf(sourceType) }.getOrDefault(EvidenceSourceType.NOTIFICATION),
        sourceAppPackage = sourceAppPackage,
        sourceAppName = sourceAppName,
        eventFingerprint = eventFingerprint,
        amountMinor = amountMinor,
        currency = currency,
        merchant = merchant,
        categoryPrimary = categoryPrimary,
        categorySecondary = categorySecondary,
        itemSummary = decoded.summary,
        legacyItems = decoded.legacyItems,
        purchasePlatform = purchasePlatform,
        paymentChannel = paymentChannel,
        fundingAccount = fundingAccount,
        orderNo = orderNo,
        occurredAt = occurredAt,
        receivedAt = receivedAt,
        matchStatus = runCatching { EvidenceMatchStatus.valueOf(matchStatus) }.getOrDefault(EvidenceMatchStatus.CREATED_NEW),
        candidateExpenseIds = candidateExpenseIdsCsv
            .split(",")
            .mapNotNull { it.trim().toLongOrNull() },
        aiReason = aiReason,
        recognizerTag = recognizerTag,
        verifiedOriginalMinor = verifiedOriginalMinor,
        timeReliable = timeReliable
    )
}

fun TransactionEvidence.toEntity(): TransactionEvidenceEntity = TransactionEvidenceEntity(
    id = id,
    expenseId = expenseId,
    transactionType = transactionType.name,
    sourceType = sourceType.name,
    sourceAppPackage = sourceAppPackage,
    sourceAppName = sourceAppName,
    eventFingerprint = eventFingerprint,
    amountMinor = amountMinor,
    currency = currency,
    merchant = merchant,
    categoryPrimary = categoryPrimary,
    categorySecondary = categorySecondary,
    itemSummary = ExpenseItemCodec.encodeColumn(itemSummary, legacyItems),
    purchasePlatform = purchasePlatform,
    paymentChannel = paymentChannel,
    fundingAccount = fundingAccount,
    orderNo = orderNo,
    occurredAt = occurredAt,
    receivedAt = receivedAt,
    matchStatus = matchStatus.name,
    candidateExpenseIdsCsv = candidateExpenseIds.joinToString(","),
    aiReason = aiReason,
    recognizerTag = recognizerTag,
    verifiedOriginalMinor = verifiedOriginalMinor,
    timeReliable = timeReliable
)

fun FailedNotificationEntity.toDomain(): FailedNotificationItem = FailedNotificationItem(
    id = id,
    packageName = packageName,
    appName = appName,
    notificationKey = notificationKey,
    postTime = postTime,
    title = title,
    body = body,
    eventFingerprint = eventFingerprint,
    errorMessage = errorMessage,
    failedAt = failedAt,
    retryCount = retryCount,
    sourceType = if (sourceType.isEmpty() && packageName == "system.sms") {
        EvidenceSourceType.SMS
    } else {
        EvidenceSourceType.entries.firstOrNull { it.name == sourceType } ?: EvidenceSourceType.NOTIFICATION
    }
)

fun FailedNotificationItem.toEntity(): FailedNotificationEntity = FailedNotificationEntity(
    id = id,
    packageName = packageName,
    appName = appName,
    notificationKey = notificationKey,
    postTime = postTime,
    title = title,
    body = body,
    eventFingerprint = eventFingerprint,
    errorMessage = errorMessage,
    failedAt = failedAt,
    retryCount = retryCount,
    sourceType = sourceType.name
)

fun UserMemoryEntity.toDomain(): UserMemory = UserMemory(
    id = id,
    type = MemoryType.fromName(memoryType),
    matchKey = matchKey,
    valuePrimary = valuePrimary,
    valueSecondary = valueSecondary,
    hitCount = hitCount,
    updatedAt = updatedAt
)

fun UserMemory.toEntity(): UserMemoryEntity = UserMemoryEntity(
    id = id,
    memoryType = type.name,
    matchKey = matchKey,
    valuePrimary = valuePrimary,
    valueSecondary = valueSecondary,
    hitCount = hitCount,
    updatedAt = updatedAt
)
