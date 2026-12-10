package com.solstice.ledger.ui.detail

import androidx.compose.runtime.Immutable
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.TransactionType

/**
 * 「记一笔（第 1 步）→ 新建确认页（第 2 步）」之间流转的内存草稿模型（未写入数据库）。
 * 手动记账与识图记账统一通过本草稿进入确认页，点击「保存记录」后才真正落库。
 */
@Immutable
data class PendingExpenseDraft(
    val transactionType: TransactionType,
    val amountMinor: Long,
    val currency: String,
    val merchant: String = "",
    val categoryPrimary: String,
    val categorySecondary: String = "",
    val items: List<ExpenseItem> = emptyList(),
    val purchasePlatform: String = "",
    val paymentChannel: String = "",
    val fundingAccount: String = "",
    val orderNo: String = "",
    val note: String = "",
    val occurredAt: Long,
    val fromScreenshot: Boolean = false,
    val recognizerTag: String = ""
)
