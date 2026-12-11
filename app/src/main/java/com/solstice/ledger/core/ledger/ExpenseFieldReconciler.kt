package com.solstice.ledger.core.ledger

import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.MergedExpensePayload

/**
 * 应用 AI 合并结果，保留账单金额、币种及用户锁定的字段。
 */
object ExpenseFieldReconciler {

    fun applyAiMergedExpense(
        target: Expense,
        merged: MergedExpensePayload,
        nowMillis: Long
    ): Expense {
        val locked = target.userLockedFields
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            merged.categoryPrimary.ifBlank { target.categoryPrimary },
            merged.categorySecondary.ifBlank { target.categorySecondary },
            type = target.transactionType
        )

        return target.copy(
            // 强制守卫：禁止 AI 修改金额与币种
            amountMinor = target.amountMinor,
            currency = target.currency,
            merchant = if (ExpenseField.MERCHANT in locked) target.merchant
            else merged.merchant.trim().ifBlank { target.merchant },
            categoryPrimary = if (ExpenseField.CATEGORY in locked) target.categoryPrimary else normPrimary,
            categorySecondary = if (ExpenseField.CATEGORY in locked) target.categorySecondary else normSecondary,
            items = if (ExpenseField.ITEM_SUMMARY in locked) target.items
            else merged.items.ifEmpty { target.items },
            purchasePlatform = if (ExpenseField.PURCHASE_PLATFORM in locked) target.purchasePlatform
            else merged.purchasePlatform.trim().ifBlank { target.purchasePlatform },
            paymentChannel = if (ExpenseField.PAYMENT_CHANNEL in locked) target.paymentChannel
            else merged.paymentChannel.trim().ifBlank { target.paymentChannel },
            fundingAccount = if (ExpenseField.FUNDING_ACCOUNT in locked) target.fundingAccount
            else merged.fundingAccount.trim().ifBlank { target.fundingAccount },
            orderNo = if (ExpenseField.ORDER_NO in locked) target.orderNo
            else merged.orderNo.trim().ifBlank { target.orderNo },
            occurredAt = if (ExpenseField.OCCURRED_AT in locked) target.occurredAt
            else if (merged.occurredAt > 0L) minOf(target.occurredAt, merged.occurredAt) else target.occurredAt,
            updatedAt = nowMillis
        )
    }
}
