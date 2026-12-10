package com.solstice.ledger.domain.memory

import com.solstice.ledger.data.repository.LedgerStore
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.MemoryType

/**
 * 本地静默自学习记忆器（纯结构化偏好沉淀，绝不存原始通知/短信正文）：
 * - 用户手动改分类 -> 记住「商户 -> 一/二级分类偏好」；
 * - 用户手动合并账单/待确认合并 -> 记住「渠道别名 -> 规范商户名」；
 * - 用户填写或确认带 4 位尾号的银行卡/信用卡 -> 记住「尾号 -> 名下完整支付方式名」（辅助识别内部互转与补卡）。
 */
class MemoryLearner(
    private val store: LedgerStore,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    suspend fun learnFromExpenseEdit(before: Expense, after: Expense) {
        val now = clock()
        val merchant = after.merchant.trim()
        val categoryChanged = before.categoryPrimary != after.categoryPrimary ||
            before.categorySecondary != after.categorySecondary
        val merchantChanged = before.merchant.trim() != merchant

        if ((categoryChanged || merchantChanged) && isLearnableMerchant(merchant, after)) {
            store.upsertMemory(
                type = MemoryType.MERCHANT_CATEGORY,
                matchKey = merchant,
                valuePrimary = after.categoryPrimary,
                valueSecondary = after.categorySecondary,
                nowMillis = now
            )
        }

        // 若用户把泛化商户名（如「财付通-瑞幸」）改成正式品牌名（如「瑞幸咖啡」），记一条别名
        val oldMerchant = before.merchant.trim()
        if (merchantChanged &&
            oldMerchant.isNotBlank() &&
            isLearnableMerchant(merchant, after) &&
            oldMerchant != before.categoryPrimary &&
            oldMerchant != "未知商户"
        ) {
            store.upsertMemory(
                type = MemoryType.MERCHANT_ALIAS,
                matchKey = oldMerchant,
                valuePrimary = merchant,
                nowMillis = now
            )
        }

        learnCardLast4(after.paymentMethodDisplay(), now)
    }

    suspend fun learnFromMerge(
        canonicalExpense: Expense,
        aliasCandidates: List<String>,
        paymentMethod: String
    ) {
        val now = clock()
        val canonical = canonicalExpense.merchant.trim()
        if (isLearnableMerchant(canonical, canonicalExpense)) {
            aliasCandidates
                .map { it.trim() }
                .filter { it.isNotBlank() && it != canonical && it != "未知商户" && it != canonicalExpense.categoryPrimary }
                .distinct()
                .forEach { alias ->
                    store.upsertMemory(
                        type = MemoryType.MERCHANT_ALIAS,
                        matchKey = alias,
                        valuePrimary = canonical,
                        nowMillis = now
                    )
                }
        }
        learnCardLast4(paymentMethod, now)
        learnCardLast4(canonicalExpense.paymentMethodDisplay(), now)
    }

    private suspend fun learnCardLast4(paymentMethod: String, now: Long) {
        val clean = paymentMethod.trim()
        if (clean.isBlank()) return
        val last4 = extractCardLast4(clean) ?: return
        store.upsertMemory(
            type = MemoryType.OWN_CARD_LAST4,
            matchKey = last4,
            valuePrimary = clean,
            nowMillis = now
        )
    }

    private fun isLearnableMerchant(merchant: String, expense: Expense): Boolean {
        if (merchant.isBlank() || merchant == "未知商户") return false
        if (merchant == expense.categoryPrimary) return false
        if (merchant in CategoryTaxonomy.expenseCategories || merchant in CategoryTaxonomy.incomeCategories) return false
        if (merchant in GENERIC_CHANNELS) return false
        return true
    }

    companion object {
        private val GENERIC_CHANNELS = setOf("微信支付", "微信零钱", "支付宝", "支付宝余额", "财付通", "云闪付", "银行卡")
        private val CARD_LAST4_PATTERN = Regex("""(?:\*|尾号\s*)(\d{4})\b""")

        fun extractCardLast4(text: String): String? {
            CARD_LAST4_PATTERN.find(text)?.let { return it.groupValues[1] }
            val hasBankHint = text.contains("银行") || text.contains("卡")
            if (hasBankHint) {
                Regex("""(\d{4})""").findAll(text).lastOrNull()?.let { return it.groupValues[1] }
            }
            return null
        }
    }
}
