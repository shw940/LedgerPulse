package com.solstice.ledger

import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.TransactionType.EXPENSE
import com.solstice.ledger.core.model.TransactionType.INCOME
import com.solstice.ledger.feature.entry.QuickCategory
import com.solstice.ledger.feature.entry.quickCategories
import com.solstice.ledger.feature.entry.togglePin
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickCategoriesTest {
    private val meal = QuickCategory("餐饮", "正餐")
    private val taxi = QuickCategory("交通", "打车")
    private val salary = QuickCategory("工资", "奖金")

    private fun bill(item: QuickCategory, time: Long) = Expense(
        amountMinor = 2000, merchant = "示例", categoryPrimary = item.primary, categorySecondary = item.secondary,
        occurredAt = time, createdAt = time, updatedAt = time, matchWindowExpiresAt = time
    )

    @Test fun noHistoryHasFourDistinctShortcutsPerType() {
        assertEquals(listOf("正餐", "外卖", "地铁公交", "超市"),
            quickCategories(EXPENSE, emptyList(), emptyList()).map { it.label })
        assertEquals(4, quickCategories(INCOME, emptyList(), emptyList()).distinct().size)
    }

    @Test fun priorityIsPinThenFrequencyThenLatestWithNoDuplicates() {
        val hotel = QuickCategory("旅行", "酒店住宿")
        val history = listOf(bill(taxi, 2), bill(meal, 4), bill(hotel, 5), bill(taxi, 1))
        assertEquals(listOf(taxi, hotel, meal), quickCategories(EXPENSE, history, emptyList()).take(3))
        val pins = togglePin(EXPENSE, meal, emptyList())
        assertEquals(listOf(meal, taxi, hotel), quickCategories(EXPENSE, history, pins).take(3))
        assertEquals(emptyList<String>(), togglePin(EXPENSE, meal, pins))
    }

    @Test fun pinsAreIndependentAndOldestIsReplacedWhenFull() {
        var pins = togglePin(INCOME, salary, emptyList())
        val items = listOf(meal, taxi, QuickCategory("娱乐"), QuickCategory("购物"), QuickCategory("医疗"))
        items.forEach { pins = togglePin(EXPENSE, it, pins) }
        assertEquals(items.reversed().take(4), quickCategories(EXPENSE, emptyList(), pins))
        assertEquals(salary, quickCategories(INCOME, emptyList(), pins).first())
    }

    @Test fun ignoresRefundedCrossTypeObsoleteAndMalformedCategories() {
        val history = listOf(bill(taxi, 5).copy(isRefunded = true), bill(salary, 3).copy(transactionType = INCOME),
            bill(QuickCategory("交通", "旧分类"), 2), bill(QuickCategory("失效"), 4))
        val badPins = listOf("EXPENSE/失效/", "INCOME/工资/奖金", "", "EXPENSE/餐饮/失效")
        assertEquals(quickCategories(EXPENSE, emptyList(), emptyList()), quickCategories(EXPENSE, history, badPins))
    }
}
