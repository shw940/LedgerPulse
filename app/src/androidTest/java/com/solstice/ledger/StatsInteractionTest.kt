package com.solstice.ledger

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.solstice.ledger.core.design.theme.LedgerExpressiveTheme
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.feature.stats.ExpenseAnalytics
import com.solstice.ledger.feature.stats.StatsPeriodType
import com.solstice.ledger.feature.stats.StatsScreen
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class StatsInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now()
    private val month = YearMonth.from(today)
    private val changes = mutableListOf<YearMonth>()

    private fun show() {
        val time = System.currentTimeMillis()
        val bill = Expense(
            id = 1, merchant = "面馆", amountMinor = 3000, categoryPrimary = "餐饮", categorySecondary = "正餐",
            occurredAt = time, createdAt = time, updatedAt = time, matchWindowExpiresAt = time
        )
        val bills = listOf(bill, bill.copy(id = 2, merchant = "咖啡店", amountMinor = 1000, categorySecondary = "饮品"))
        compose.setContent {
            var selected by remember { mutableStateOf(month) }
            LedgerExpressiveTheme {
                StatsScreen(
                    selectedMonth = selected, onSelectMonth = { selected = it; changes.add(it) },
                    expenses = bills, onExpenseClick = {}, onAddExpense = {}, onOpenSettings = {}, settingsBadge = false
                )
            }
        }
    }

    @Test fun periodArrowsUseTheActivePeriodWithoutWritingTheSharedMonth() {
        show()
        compose.onNodeWithText("周").performClick()
        compose.onNodeWithContentDescription("上一周").performClick()
        val prior = ExpenseAnalytics.periodLabel(StatsPeriodType.WEEK, -1, today)
        compose.onNodeWithText(prior.substringBefore(" – "), substring = true).assertExists()
        compose.onNodeWithText("年").performClick()
        compose.onNodeWithContentDescription("上一年").performClick()
        compose.onNodeWithText("${today.year - 1}年").assertExists()
        compose.onNodeWithText("月").performClick()
        compose.onNodeWithContentDescription("上一月").performClick()
        compose.runOnIdle { assertEquals(listOf(month.minusMonths(1)), changes) }
    }

    @Test fun categoryKeepsChartInPlaceAndRestoresOverviewAfterFilteringAndChangingMonth() {
        show()
        val monthLabel = LedgerTimeFormatters.formatMonth(month)
        val chart = compose.onNodeWithContentDescription(monthLabel + "支出趋势")
        val bounds = chart.getUnclippedBoundsInRoot()
        compose.onNodeWithText("餐饮").performClick()
        assertEquals(bounds, chart.getUnclippedBoundsInRoot())
        compose.onNodeWithText("饮品 25.0%").performClick()
        compose.onNodeWithText("面馆").assertDoesNotExist()
        compose.onNodeWithText("咖啡店").assertExists()
        compose.onNodeWithContentDescription("上一月").performClick()
        compose.onNodeWithText(LedgerTimeFormatters.formatMonth(month.minusMonths(1))).assertExists()
        compose.onNodeWithContentDescription("返回统计页").performClick()
        compose.onNodeWithText(monthLabel).assertExists()
        compose.onNodeWithText("分类排行").assertExists()
        compose.runOnIdle { assertEquals(emptyList<YearMonth>(), changes) }
    }
}
