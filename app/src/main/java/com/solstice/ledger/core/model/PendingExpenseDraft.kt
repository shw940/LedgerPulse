package com.solstice.ledger.core.model

import androidx.compose.runtime.Immutable

/** 手动输入与识图共用的内存草稿，核对保存后才写入账本。 */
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
