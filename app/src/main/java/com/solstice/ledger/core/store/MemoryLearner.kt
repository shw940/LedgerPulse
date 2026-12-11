package com.solstice.ledger.core.store

import com.solstice.ledger.core.model.CardLast4Extractor
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MemoryType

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
            isLearnableMerchant(merchant, after) &&
            isLearnableAlias(oldMerchant, canonical = merchant, expense = before)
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
                .filter { isLearnableAlias(it, canonical = canonical, expense = canonicalExpense) }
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
        if (isGenericOrBarePlatform(merchant)) return false
        return true
    }

    private fun isLearnableAlias(alias: String, canonical: String, expense: Expense): Boolean {
        if (alias.isBlank() || alias == canonical || alias == "未知商户") return false
        if (alias == expense.categoryPrimary) return false
        if (alias in CategoryTaxonomy.expenseCategories || alias in CategoryTaxonomy.incomeCategories) return false
        if (isGenericOrBarePlatform(alias)) return false
        return true
    }

    private fun isGenericOrBarePlatform(name: String): Boolean =
        name in GENERIC_CHANNELS || name in BARE_PLATFORMS || name.endsWith("银行")

    companion object {
        private val GENERIC_CHANNELS = setOf(
            "微信", "微信支付", "微信零钱", "支付宝", "支付宝余额", "财付通", "云闪付", "银联",
            "中国银联", "网联", "银行卡", "快捷支付", "网上支付", "银行短信", "短信",
            "招行", "建行", "工行", "农行", "中行", "交行", "邮储"
        )
        private val BARE_PLATFORMS = setOf("美团", "淘宝", "天猫", "京东", "拼多多", "抖音", "微信小程序", "饿了么")

        fun extractCardLast4(text: String): String? = CardLast4Extractor.extract(text)
    }
}
