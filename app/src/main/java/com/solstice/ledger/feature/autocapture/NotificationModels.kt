package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.ai.TxExtract
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.UserMemory

data class CandidateBill(
    val ref: String,
    val expense: Expense,
    val sourceAppNames: List<String>,
    val sourcePackages: List<String>
)

data class NotificationContextSnapshot(
    val referenceTimeMillis: Long,
    val recentCandidates: List<CandidateBill>,
    val refundCandidates: List<CandidateBill>,
    val seenExpenseIds: Set<Long>,
    val relevantMemories: List<UserMemory>
) {
    val refToExpenseId = (recentCandidates + refundCandidates).associate { it.ref to it.expense.id }
}

sealed interface NotificationAction {
    val reason: String

    data class Create(val extracted: TxExtract, override val reason: String) : NotificationAction
    data class Merge(
        val targetExpenseId: Long, val extracted: TxExtract, val isDiscountSettlement: Boolean,
        val discountNote: String, override val reason: String
    ) : NotificationAction
    data class Refund(val targetExpenseId: Long?, val extracted: TxExtract, override val reason: String) : NotificationAction
    data class Ignore(val reasonType: String, override val reason: String) : NotificationAction
    data class Defer(val candidateExpenseIds: List<Long>, val extracted: TxExtract, override val reason: String) : NotificationAction
}

data class NotificationDecisionResult(
    val action: NotificationAction,
    val recognizerTag: String,
    val rawExtract: TxExtract?
)
