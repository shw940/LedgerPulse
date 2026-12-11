package com.solstice.ledger.core.ledger

import com.solstice.ledger.core.model.CardLast4Extractor
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.TransactionEvidence

object ExpenseFieldReconciler {
    private val categoryNames = (CategoryTaxonomy.expenseTree.entries + CategoryTaxonomy.incomeTree.entries)
        .flatMap { listOf(it.key) + it.value }.toSet()
    private val channels = setOf("财付通", "微信支付", "支付宝", "云闪付", "银联", "中国银联", "网联", "银行卡", "快捷支付", "网上支付")
    private val genericMerchants = channels + setOf("微信", "微信零钱", "支付宝余额", "银行短信", "短信", "招行", "建行", "工行", "农行", "中行", "交行", "邮储")
    private val platforms = setOf("美团", "淘宝", "天猫", "京东", "拼多多", "抖音", "微信小程序", "饿了么")
    private val wallets = setOf("微信零钱", "零钱通", "支付宝余额", "余额宝", "花呗", "白条", "储蓄卡", "信用卡", "现金")
    private const val AUTO_MERGE_TIME_WINDOW_MILLIS = 150 * 60_000L
    private const val MANUAL_MERGE_TIME_WINDOW_MILLIS = 86_400_000L

    private fun merchantScore(rawName: String): Int {
        val name = rawName.trim()
        return when {
            name.isBlank() || name == "未知商户" || name in categoryNames -> 0
            name in genericMerchants || name.endsWith("银行") -> 1
            name in platforms || name.substringBefore('-') in channels || name.substringBefore('-') in platforms -> 2
            else -> 3
        }
    }

    private fun paymentScore(method: String): Int = when {
        method.isBlank() -> 0
        CardLast4Extractor.extract(method) != null -> 4
        method in channels -> 1
        method in wallets -> 2
        method.contains("银行") || method.contains("卡") -> 3
        else -> 2
    }

    fun mergeEvidenceIntoExpense(target: Expense, evidence: TransactionEvidence, nowMillis: Long): Expense =
        mergeExpenseIntoExpense(
            target = target,
            incoming = target.copy(
                merchant = evidence.merchant, categoryPrimary = evidence.categoryPrimary, categorySecondary = evidence.categorySecondary,
                itemSummary = evidence.itemSummary, legacyItems = evidence.legacyItems,
                purchasePlatform = evidence.purchasePlatform, paymentChannel = evidence.paymentChannel,
                fundingAccount = evidence.fundingAccount, orderNo = evidence.orderNo, occurredAt = evidence.occurredAt, note = ""
            ),
            nowMillis = nowMillis,
            maxTimeRollbackMillis = AUTO_MERGE_TIME_WINDOW_MILLIS
        )

    fun mergeExpenseIntoExpense(
        target: Expense,
        incoming: Expense,
        nowMillis: Long,
        maxTimeRollbackMillis: Long = MANUAL_MERGE_TIME_WINDOW_MILLIS
    ): Expense {
        val locked = target.userLockedFields
        val currentCategory = target.categoryPrimary to target.categorySecondary
        val fallback = CategoryTaxonomy.normalize("", type = target.transactionType)
        val newCategory = CategoryTaxonomy.normalize(incoming.categoryPrimary, incoming.categorySecondary, target.transactionType)
        val category = when {
            ExpenseField.CATEGORY in locked || incoming.categoryPrimary.isBlank() && incoming.categorySecondary.isBlank() -> currentCategory
            CategoryTaxonomy.normalize(target.categoryPrimary, target.categorySecondary, target.transactionType) == fallback && newCategory != fallback -> newCategory
            target.categoryPrimary == newCategory.first && target.categorySecondary.isBlank() -> newCategory
            else -> currentCategory
        }
        val currentMethod = target.paymentMethodDisplay()
        val newMethod = incoming.paymentMethodDisplay().trim()
        val betterCard = paymentScore(newMethod) == 4 && newMethod.length > currentMethod.length &&
            CardLast4Extractor.extract(newMethod) == CardLast4Extractor.extract(currentMethod)
        val summaryLocked = ExpenseField.ITEM_SUMMARY in locked
        val legacyItems = when {
            summaryLocked || target.legacyItems.isEmpty() && target.itemSummary.isNotBlank() -> target.legacyItems
            incoming.legacyItems.size > target.legacyItems.size -> incoming.legacyItems
            incoming.legacyItems.size == target.legacyItems.size &&
                incoming.legacyItems.count { it.unitPriceMinor != null } > target.legacyItems.count { it.unitPriceMinor != null } -> incoming.legacyItems
            else -> target.legacyItems
        }
        val time = incoming.occurredAt
        val incomingMerchant = incoming.merchant.trim()
        return target.copy(
            merchant = if (ExpenseField.MERCHANT !in locked && merchantScore(incomingMerchant) > merchantScore(target.merchant))
                incomingMerchant else target.merchant,
            categoryPrimary = category.first, categorySecondary = category.second,
            itemSummary = when {
                summaryLocked -> target.itemSummary
                legacyItems.isNotEmpty() -> ""
                else -> target.itemSummary.ifBlank { incoming.itemSummary.trim() }
            },
            legacyItems = legacyItems,
            purchasePlatform = if (ExpenseField.PURCHASE_PLATFORM in locked) target.purchasePlatform else target.purchasePlatform.ifBlank { incoming.purchasePlatform },
            paymentChannel = if (ExpenseField.PAYMENT_CHANNEL in locked || ExpenseField.FUNDING_ACCOUNT in locked)
                target.paymentChannel else target.paymentChannel.ifBlank { incoming.paymentChannel },
            fundingAccount = if (ExpenseField.FUNDING_ACCOUNT !in locked && (paymentScore(newMethod) > paymentScore(currentMethod) || betterCard))
                newMethod else target.fundingAccount,
            orderNo = if (ExpenseField.ORDER_NO in locked) target.orderNo else target.orderNo.ifBlank { incoming.orderNo },
            note = if (ExpenseField.NOTE in locked) target.note else target.note.ifBlank { incoming.note },
            occurredAt = if (ExpenseField.OCCURRED_AT !in locked && time > 1_577_836_800_000L &&
                time < target.occurredAt && target.occurredAt - time <= maxTimeRollbackMillis) time else target.occurredAt,
            updatedAt = nowMillis
        )
    }
}
