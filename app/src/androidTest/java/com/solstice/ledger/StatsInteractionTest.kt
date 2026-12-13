package com.solstice.ledger

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.solstice.ledger.core.design.theme.LedgerExpressiveTheme
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.feature.stats.ExpenseAnalytics
import com.solstice.ledger.feature.stats.StatsPeriodType
import com.solstice.ledger.feature.stats.StatsScreen
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class StatsInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now()
    private val month = YearMonth.from(today)
    private val changes = mutableListOf<YearMonth>()

    private fun show(empty: Boolean = false) {
        val time = System.currentTimeMillis()
        val bill = Expense(
            id = 1, merchant = "面馆", amountMinor = 3000, categoryPrimary = "餐饮", categorySecondary = "正餐",
            occurredAt = time, createdAt = time, updatedAt = time, matchWindowExpiresAt = time
        )
        val bills = listOf(bill, bill.copy(id = 2, merchant = "咖啡店", amountMinor = 1000, categorySecondary = "饮品"))
        compose.setContent {
            var selected by remember { mutableStateOf(month) }
            var type by remember { mutableStateOf(TransactionType.EXPENSE) }
            LedgerExpressiveTheme {
                StatsScreen(
                    selectedMonth = selected, onSelectMonth = { selected = it; changes.add(it) },
                    expenses = if (empty) emptyList() else bills, onExpenseClick = {},
                    type = type, onTypeChange = { type = it }
                )
            }
        }
    }

    @Test fun emptyPeriodsKeepTheChartAndLeaveEntryToTheBottomBar() {
        show(empty = true)
        compose.onNodeWithContentDescription("设置").assertDoesNotExist()
        for (type in listOf("支出", "收入")) {
            if (type == "收入") {
                compose.onNodeWithText("支出").performClick()
                compose.onNodeWithText("收入").performClick()
            }
            for (period in listOf("周", "月", "年")) {
                compose.onNodeWithText(period).performClick()
                compose.onNodeWithContentDescription("${type}趋势", substring = true)
                    .assertIsDisplayed().assertHasNoClickAction()
                compose.onNodeWithText("0 笔", substring = true).assertIsDisplayed()
                assertTickLayout(period)
                compose.onNodeWithText("记一笔").assertDoesNotExist()
            }
        }
    }

    private fun assertTickLayout(period: String) {
        val chart = compose.onNodeWithContentDescription("趋势", substring = true).fetchSemanticsNode().boundsInRoot
        val labels = when (period) {
            "周" -> "一二三四五六日".map { it.toString() }
            "月" -> (1..month.lengthOfMonth()).map { "${it}日" }
            else -> (1..12).map { "${it}月" }
        }
        val nodes = compose.onAllNodes(SemanticsMatcher("日期刻度") { node ->
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text in labels }
        }, useUnmergedTree = true)
        val ticks = nodes.fetchSemanticsNodes().filterIndexed { i, _ -> nodes[i].isDisplayed() }
            .sortedBy { it.boundsInRoot.left }
        assertTrue("至少显示首尾刻度", ticks.size >= 2)
        assertEquals(labels.first(), ticks.first().config[SemanticsProperties.Text].first().text)
        assertEquals(labels.last(), ticks.last().config[SemanticsProperties.Text].first().text)
        for (tick in ticks) {
            val box = tick.boundsInRoot
            assertTrue("日期刻度超出图表", box.left >= chart.left && box.right <= chart.right)
        }
        ticks.zipWithNext().forEach { (left, right) ->
            assertTrue("日期刻度重叠", left.boundsInRoot.right <= right.boundsInRoot.left)
        }
    }

    @Test fun emptyCategoryPeriodsKeepTheSameChartBounds() {
        show()
        compose.onNodeWithText("餐饮").performClick()
        val chart = compose.onNodeWithContentDescription("支出趋势", substring = true)
        val bounds = chart.getUnclippedBoundsInRoot()
        for (period in listOf("周", "月", "年")) {
            compose.onNodeWithText(period).performClick()
            compose.onNodeWithContentDescription("上一$period").performClick()
            compose.onNodeWithText("该${period}暂无餐饮支出").assertIsDisplayed()
            chart.assertIsDisplayed().assertHasNoClickAction()
            assertEquals(bounds, chart.getUnclippedBoundsInRoot())
            compose.onNodeWithContentDescription("下一$period").performClick()
            chart.assertIsDisplayed().assertHasClickAction()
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
