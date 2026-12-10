package com.solstice.ledger.domain.matching

import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExpenseField
import com.solstice.ledger.domain.model.MergedExpensePayload
import com.solstice.ledger.domain.model.TransactionEvidence

/**
 * 账单字段合并守卫与重算器：
 * 1. 应用 AI 返回的 merged_expense 时，强制锁定 amountMinor / currency 不被篡改，
 *    且绝不覆盖用户手动修改过的 userLockedFields；
 * 2. 拆分凭证后，基于剩余凭证确定性重算原账单未锁定字段，保持账单干净准确。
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

    /**
     * 当某条凭证被拆出后，根据剩余凭证确定性重算未锁定字段。
     */
    fun recomputeFromEvidences(
        target: Expense,
        remainingEvidences: List<TransactionEvidence>,
        nowMillis: Long
    ): Expense {
        if (remainingEvidences.isEmpty()) return target.copy(updatedAt = nowMillis)

        val locked = target.userLockedFields
        val bestMerchant = remainingEvidences
            .map { it.merchant.trim() }
            .filter { it.isNotBlank() }
            .sortedByDescending { merchantSpecificityScore(it) }
            .firstOrNull()
            ?: "未知商户"

        val bestCategoryEvidence = remainingEvidences.firstOrNull {
            it.categoryPrimary.isNotBlank() && it.categoryPrimary != "其他"
        } ?: remainingEvidences.first()
        val (normPrimary, normSecondary) = CategoryTaxonomy.normalize(
            bestCategoryEvidence.categoryPrimary,
            bestCategoryEvidence.categorySecondary,
            type = target.transactionType
        )

        val bestItems = remainingEvidences
            .map { it.items }
            .filter { it.isNotEmpty() }
            .maxByOrNull { list -> list.size * 10 + list.count { it.unitPriceMinor != null } }
            .orEmpty()

        val bestPlatform = remainingEvidences
            .map { it.purchasePlatform.trim() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

        val bestChannel = remainingEvidences
            .map { it.paymentChannel.trim() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

        val bestAccount = remainingEvidences
            .map { it.fundingAccount.trim() }
            .filter { it.isNotBlank() }
            .sortedByDescending { paymentMethodSpecificityScore(it) }
            .firstOrNull()
            .orEmpty()

        val bestOrderNo = remainingEvidences
            .map { it.orderNo.trim() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

        val earliestTime = remainingEvidences.minOf { it.occurredAt }

        return target.copy(
            merchant = if (ExpenseField.MERCHANT in locked) target.merchant else bestMerchant,
            categoryPrimary = if (ExpenseField.CATEGORY in locked) target.categoryPrimary else normPrimary,
            categorySecondary = if (ExpenseField.CATEGORY in locked) target.categorySecondary else normSecondary,
            items = if (ExpenseField.ITEM_SUMMARY in locked) target.items else bestItems,
            purchasePlatform = if (ExpenseField.PURCHASE_PLATFORM in locked) target.purchasePlatform else bestPlatform,
            paymentChannel = if (ExpenseField.PAYMENT_CHANNEL in locked) target.paymentChannel else bestChannel,
            fundingAccount = if (ExpenseField.FUNDING_ACCOUNT in locked) target.fundingAccount else bestAccount,
            orderNo = if (ExpenseField.ORDER_NO in locked) target.orderNo else bestOrderNo,
            occurredAt = if (ExpenseField.OCCURRED_AT in locked) target.occurredAt else earliestTime,
            updatedAt = nowMillis,
            evidenceCount = remainingEvidences.size
        )
    }

    private fun paymentMethodSpecificityScore(method: String): Int {
        val m = method.trim()
        if (m.isBlank()) return 0
        if (m.contains("*")) return 4
        if (m.contains("银行") || m.contains("储蓄卡") || m.contains("信用卡")) return 3
        if (m == "微信支付" || m == "支付宝") return 1
        return 2
    }

    private fun merchantSpecificityScore(merchant: String): Int {
        val m = merchant.trim()
        if (m.isBlank() || m == "未知商户") return 0
        if (m == "财付通" || m == "微信支付" || m == "支付宝") return 1
        if (m.startsWith("财付通-") || m.startsWith("支付宝-")) return 2
        return 3 + m.length.coerceAtMost(10)
    }
}
