package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore

class NotificationPreQuery(private val store: LedgerStore) {
    suspend fun captureSnapshot(
        input: RawNotificationInput,
        referenceTimeMillis: Long = input.postTime,
        priorityIds: Set<Long> = emptySet()
    ): NotificationContextSnapshot = store.runInTransaction {
        val text = "${input.title} ${input.body}"
        val window = recentExpenses(referenceTimeMillis)
        val recent = window.sortedByDescending { it.id in priorityIds }.take(15)
        val recentIds = recent.map { it.id }.toSet()
        val refunds = if (isRefundLike(text)) {
            val amounts = markedAmount.findAll(text).mapNotNull { m ->
                MoneyFormatters.parseMajorToMinor(m.groupValues[1].ifEmpty { m.groupValues[2] })
            }.toSet()
            refundExpenses(referenceTimeMillis)
                .filterNot { it.id in recentIds }
                .sortedByDescending { expense ->
                    val merchant = expense.merchant.isNotBlank() && text.contains(expense.merchant, ignoreCase = true)
                    (if (merchant) 2 else 0) + (if (expense.amountMinor in amounts) 1 else 0)
                }.take(15)
        } else emptyList()
        val expenses = recent + refunds
        val evidences = store.getEvidencesForExpenses(expenses.map { it.id })
        val candidates = expenses.mapIndexed { index, expense ->
            val sources = evidences[expense.id].orEmpty()
            CandidateBill("c${index + 1}", expense, sources.map { it.sourceAppName }.distinct(), sources.map { it.sourceAppPackage }.distinct())
        }
        val merchants = expenses.map { it.merchant }.filter(String::isNotBlank)
        val transfer = transferWords.any(text::contains)
        val fourDigitTokens = fourDigits.findAll(text).map { it.groupValues[1] }.toSet()
        val allMemories = store.getAllMemories()
        fun matchesAny(name: String, extraTerms: Collection<String> = emptyList()) = name.isNotBlank() && (
            text.contains(name, true) ||
                merchants.any { it.contains(name, true) || name.contains(it, true) } ||
                extraTerms.any { it.contains(name, true) || name.contains(it, true) }
            )
        val matchedAliases = allMemories.filter {
            it.type == MemoryType.MERCHANT_ALIAS && (matchesAny(it.matchKey) || matchesAny(it.valuePrimary))
        }
        val aliasCanonicals = matchedAliases.map { it.valuePrimary }.filter(String::isNotBlank)
        val memories = allMemories.filter { memory ->
            when (memory.type) {
                MemoryType.OWN_CARD_LAST4 -> transfer || memory.matchKey in fourDigitTokens
                MemoryType.MERCHANT_CATEGORY -> matchesAny(memory.matchKey, aliasCanonicals)
                MemoryType.MERCHANT_ALIAS -> memory in matchedAliases
            }
        }
        NotificationContextSnapshot(referenceTimeMillis, candidates.take(recent.size), candidates.drop(recent.size),
            window.map { it.id }.toSet(), memories)
    }

    internal suspend fun recentExpenses(reference: Long): List<Expense> =
        expensesInWindow(reference - RECENT_WINDOW, reference + RECENT_WINDOW, TransactionType.EXPENSE)

    // 按 occurredAt 倒序翻页，边界毫秒内的并列账单留到下一页一起处理。
    internal suspend fun refundExpenses(reference: Long): List<Expense> =
        expensesInWindow(reference - 30 * 86_400_000L, reference + CLOCK_DRIFT, TransactionType.EXPENSE)

    private suspend fun expensesInWindow(since: Long, until: Long, type: TransactionType?): List<Expense> = buildList {
        var end = until
        while (end >= since) {
            val page = store.searchRecentExpenses(since, end, transactionType = type, limit = PAGE_SIZE)
            if (page.size < PAGE_SIZE) {
                addAll(page)
                break
            }
            val boundary = page.last().occurredAt
            if (page.first().occurredAt == boundary) {
                // 现有查询无 ID 游标，同一毫秒填满整页时从存量账单中取齐这一组。
                addAll(store.getAllExpenses().filter { it.occurredAt == boundary && (type == null || it.transactionType == type) })
                end = boundary - 1
            } else {
                addAll(page.takeWhile { it.occurredAt > boundary })
                end = boundary
            }
        }
    }

    companion object {
        private const val PAGE_SIZE = 30
        internal const val RECENT_WINDOW = 150 * 60_000L
        private const val CLOCK_DRIFT = 3 * 60_000L
        private val transferWords = listOf("转账", "转入", "转出", "互转", "还款", "提现", "充值", "划转")
        private val fourDigits = Regex("""(?<!\d)(\d{4})(?!\d)""")
        private val markedAmount = Regex("""(?:[¥￥$€£]|人民币|CNY|USD|JPY|HKD|GBP|EUR)\s*(\d[\d,]*(?:\.\d+)?)|(\d[\d,]*(?:\.\d+)?)\s*(?:元|块)""", RegexOption.IGNORE_CASE)
        fun isRefundLike(text: String) = NotificationPreFilter.isRefund(text)
    }
}
