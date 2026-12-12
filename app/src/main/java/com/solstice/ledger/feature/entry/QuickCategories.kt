package com.solstice.ledger.feature.entry

import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.TransactionType

internal data class QuickCategory(val primary: String, val secondary: String = "") {
    val label get() = secondary.ifBlank { primary }
    fun key(type: TransactionType) = "${type.name}/$primary/$secondary"
}

private const val SLOT_COUNT = 4

private fun defaultShortcuts(type: TransactionType) = when (type) {
    TransactionType.EXPENSE -> listOf(
        QuickCategory("餐饮", "正餐"), QuickCategory("餐饮", "外卖"),
        QuickCategory("交通", "地铁公交"), QuickCategory("购物", "超市")
    )
    TransactionType.INCOME -> listOf(
        QuickCategory("工资", "月薪"), QuickCategory("工资", "奖金"),
        QuickCategory("兼职"), QuickCategory("理财", "存款利息")
    )
}

internal fun quickCategories(type: TransactionType, expenses: List<Expense>, pins: List<String>): List<QuickCategory> {
    val primaries = CategoryTaxonomy.categoriesFor(type)
    fun valid(item: QuickCategory) = item.primary in primaries &&
        (item.secondary.isEmpty() || item.secondary in CategoryTaxonomy.subcategoriesFor(item.primary, type))
    val pinned = pins.mapNotNull {
        val parts = it.split('/')
        if (parts.size == 3 && parts[0] == type.name) QuickCategory(parts[1], parts[2]) else null
    }.filter(::valid)
    // 同频时按最近发生时间排序。仅使用本机账本的分类，不记录金额和商户。
    val counts = mutableMapOf<QuickCategory, Int>()
    val recent = mutableMapOf<QuickCategory, Long>()
    for (bill in expenses) {
        if (bill.transactionType != type || bill.isRefunded) continue
        val item = QuickCategory(bill.categoryPrimary, bill.categorySecondary)
        if (!valid(item)) continue
        counts[item] = (counts[item] ?: 0) + 1
        recent[item] = maxOf(recent[item] ?: Long.MIN_VALUE, bill.occurredAt)
    }
    val frequent = counts.keys.sortedWith(compareByDescending<QuickCategory> { counts[it] }.thenByDescending { recent[it] })
    return (pinned + frequent + defaultShortcuts(type)).distinct().take(SLOT_COUNT)
}

internal fun togglePin(type: TransactionType, category: QuickCategory, pins: List<String>): List<String> {
    val key = category.key(type)
    if (key in pins) return pins - key
    val (same, other) = pins.partition { it.startsWith("${type.name}/") }
    return other + key + same.take(SLOT_COUNT - 1)
}
