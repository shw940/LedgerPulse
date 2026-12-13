package com.solstice.ledger

import com.solstice.ledger.core.model.BudgetCategory
import com.solstice.ledger.core.store.BudgetBook
import com.solstice.ledger.core.store.BudgetRule
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class BudgetBookTest {
    private val jan = YearMonth.of(2027, 1)
    private val feb = jan.plusMonths(1)
    private val mar = feb.plusMonths(1)
    private val original = BudgetRule(jan.minusMonths(1), "CNY", null, 300000, false)
    private val food = BudgetCategory("餐饮")
    private val delivery = BudgetCategory("餐饮", "外卖")

    @Test fun thePlannedExceptionSurvivesAChangeToAnEarlierMonthAndReload() {
        val changes = BudgetBook().update(original)
            .update(original.copy(month = feb, amount = 500000, onlyMonth = true))
            .update(original.copy(month = jan, amount = 350000))
        val saved = BudgetBook.decode(changes.encode())
        assertEquals(listOf(300000L, 350000L, 500000L, 350000L),
            listOf(original.month, jan, feb, mar).map { saved.limits(it, "CNY").total })
        assertEquals(350000L, saved.inherit(feb, "CNY", null).limits(feb, "CNY").total)
        val replaced = saved.update(original.copy(month = feb, amount = 400000))
        assertFalse(replaced.hasOverride(feb, "CNY", null))
        assertEquals(400000L, replaced.limits(mar, "CNY").total)
    }

    @Test fun clearingAnAllowanceIsDifferentFromInheritingIt() {
        val book = BudgetBook().update(original).update(original.copy(month = jan, amount = 420000))
            .update(original.copy(month = jan, amount = 0, onlyMonth = true))
        assertNull(book.limits(jan, "CNY").total)
        assertEquals(420000L, book.limits(feb, "CNY").total)
        assertEquals(420000L, book.inherit(jan, "CNY", null).limits(jan, "CNY").total)
        val cleared = book.update(original.copy(month = feb, amount = 0))
        assertNull(BudgetBook.decode(cleared.encode()).limits(mar, "CNY").total)
    }

    @Test fun currencyAndParentAndChildLimitsAreIndependent() {
        val book = BudgetBook().update(original)
            .update(original.copy(category = food, amount = 120000))
            .update(original.copy(category = delivery, amount = 40000))
            .update(original.copy(category = delivery, amount = 5000, currency = "USD"))
            .update(original.copy(month = feb, category = food, amount = 0))
        val saved = BudgetBook.decode(book.encode())
        assertEquals(mapOf(food to 120000L, delivery to 40000L), saved.limits(jan, "CNY").categories)
        assertEquals(mapOf(delivery to 40000L), saved.limits(mar, "CNY").categories)
        assertEquals(mapOf(delivery to 5000L), saved.limits(mar, "USD").categories)
        assertNull(saved.limits(mar, "USD").total)
    }
}
