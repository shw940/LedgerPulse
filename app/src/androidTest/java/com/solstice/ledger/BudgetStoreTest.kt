package com.solstice.ledger

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.solstice.ledger.core.model.BudgetCategory
import com.solstice.ledger.core.store.BudgetRule
import com.solstice.ledger.core.store.BudgetStore
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class BudgetStoreTest {
    @Test fun oldBudgetIsImportedOnceAndClearingItKeepsOtherLimits() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("budget_migration_test", Context.MODE_PRIVATE)
        prefs.edit().clear().putLong("monthly_budget_minor", 300000).apply()
        val month = YearMonth.of(2026, 12)
        val key = BudgetCategory("数码", "软件订阅")
        val store = BudgetStore(prefs)
        assertEquals(300000L, store.book.value.limits(month, "CNY").total)
        store.edit { it.update(BudgetRule(month, "USD", key, 15000, false)) }
        store.edit { it.update(BudgetRule(month, "CNY", null, 0, false)) }
        val reopened = BudgetStore(prefs).book.value
        assertNull(reopened.limits(month, "CNY").total)
        assertEquals(300000L, reopened.limits(month.minusMonths(1), "CNY").total)
        assertEquals(15000L, reopened.limits(month.plusMonths(1), "USD").categories[key])
    }
}
