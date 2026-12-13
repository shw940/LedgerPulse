package com.solstice.ledger.core.store

import android.content.SharedPreferences
import com.solstice.ledger.core.model.BudgetCategory
import com.solstice.ledger.core.model.BudgetLimits
import com.solstice.ledger.core.model.budgetCurrency
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.YearMonth

// 零表示用户明确清除额度。没有记录才沿用之前的设置。
internal data class BudgetRule(
    val month: YearMonth,
    val currency: String,
    val category: BudgetCategory?,
    val amount: Long,
    val onlyMonth: Boolean
) {
    init { require(amount >= 0) }
}

internal class BudgetBook(private val rules: List<BudgetRule> = emptyList()) {
    val currencies = rules.mapTo(mutableSetOf()) { it.currency }

    fun limits(month: YearMonth, currency: String): BudgetLimits {
        val code = currency.budgetCurrency()
        val active = mutableMapOf<BudgetCategory?, BudgetRule>()
        for (rule in rules) {
            if (rule.currency != code || rule.month > month || (rule.onlyMonth && rule.month != month)) continue
            val previous = active[rule.category]
            if (previous == null || rule.onlyMonth || rule.month > previous.month) active[rule.category] = rule
        }
        val total = active[null]?.amount?.takeIf { it > 0 }
        val categories = buildMap {
            active.forEach { (key, rule) -> if (key != null && rule.amount > 0) put(key, rule.amount) }
        }
        return BudgetLimits(total, categories)
    }

    fun hasOverride(month: YearMonth, currency: String, category: BudgetCategory?) =
        rules.any { it.onlyMonth && it.month == month && it.currency == currency && it.category == category }

    fun update(change: BudgetRule): BudgetBook {
        // 修改长期额度会取代同月例外，保留其他月份的单独设置。
        val kept = rules.filterNot {
            it.month == change.month && it.currency == change.currency && it.category == change.category &&
                (!change.onlyMonth || it.onlyMonth)
        }
        return BudgetBook(kept + change)
    }

    fun inherit(month: YearMonth, currency: String, category: BudgetCategory?) = BudgetBook(
        rules.filterNot { it.onlyMonth && it.month == month && it.currency == currency && it.category == category }
    )

    fun encode(): String = JSONArray().apply {
        for (rule in rules) put(JSONObject().apply {
            put("month", rule.month.toString())
            put("currency", rule.currency)
            put("primary", rule.category?.primary)
            put("secondary", rule.category?.secondary)
            put("amount", rule.amount)
            put("onlyMonth", rule.onlyMonth)
        })
    }.toString()

    companion object {
        fun decode(raw: String): BudgetBook {
            val rows = JSONArray(raw)
            return BudgetBook(List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val category = if (row.has("primary")) BudgetCategory(
                    row.getString("primary"), row.getString("secondary")
                ) else null
                BudgetRule(YearMonth.parse(row.getString("month")), row.getString("currency"),
                    category, row.getLong("amount"), row.getBoolean("onlyMonth"))
            })
        }
    }
}

internal class BudgetStore(private val prefs: SharedPreferences) {
    private val current = MutableStateFlow(load())
    val book = current.asStateFlow()

    private fun load(): BudgetBook {
        prefs.getString(RULES, null)?.let { return BudgetBook.decode(it) }
        val legacy = prefs.getLong(LEGACY, 0L)
        if (legacy <= 0) return BudgetBook()
        val migrated = BudgetBook(listOf(BudgetRule(YearMonth.of(1, 1), "CNY", null, legacy, false)))
        prefs.edit().putString(RULES, migrated.encode()).remove(LEGACY).apply()
        return migrated
    }

    @Synchronized
    fun edit(transform: (BudgetBook) -> BudgetBook) {
        val next = transform(current.value)
        prefs.edit().putString(RULES, next.encode()).apply()
        current.value = next
    }

    private companion object {
        const val LEGACY = "monthly_budget_minor"
        const val RULES = "budget_rules_v1"
    }
}
