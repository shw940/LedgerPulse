package com.solstice.ledger.core.model

import androidx.compose.runtime.Immutable

/** 快记与补充信息共用的内存草稿。识图结果必须在确认页保存。 */
@Immutable
data class PendingExpenseDraft(
    val transactionType: TransactionType,
    val amountMinor: Long,
    val currency: String,
    val merchant: String = "",
    val categoryPrimary: String,
    val categorySecondary: String = "",
    val itemSummary: String = "",
    val fundingAccount: String = "",
    val note: String = "",
    val occurredAt: Long,
    val fromScreenshot: Boolean = false,
    val recognizerTag: String = ""
)
