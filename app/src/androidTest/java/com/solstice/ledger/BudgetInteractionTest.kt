package com.solstice.ledger

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.LedgerExpressiveTheme
import com.solstice.ledger.core.model.*
import com.solstice.ledger.core.store.*
import com.solstice.ledger.feature.budget.BudgetScreen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class BudgetInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val now = LocalDateTime.of(2026, 12, 13, 10, 0)
    private var month by mutableStateOf(YearMonth.from(now))
    private var currency by mutableStateOf("CNY")
    private var book by mutableStateOf(BudgetBook())
    private var schedule by mutableStateOf(FixedSchedule())
    private var expenses by mutableStateOf(emptyList<Expense>())
    private var reviewed: DueExpense? = null

    private fun show() {
        compose.setContent {
            LedgerExpressiveTheme {
                BudgetScreen(book, expenses, schedule, now, month, currency,
                    onMonth = { month = it }, onCurrency = { currency = it },
                    onChange = { book = it(book) }, onReview = { reviewed = it })
            }
        }
    }

    @Test fun narrowScreenKeepsAmountsOnOneLineWithLargeText() {
        val limits = BudgetBook().update(BudgetRule(month, currency, null, 300000, false))
        compose.setContent {
            val density = Density(LocalDensity.current.density, 1.55f)
            CompositionLocalProvider(LocalDensity provides density) {
                LedgerExpressiveTheme {
                    Box(Modifier.width(320.dp)) {
                        BudgetScreen(limits, emptyList(), FixedSchedule(), now, month, currency, {}, {}, {}, {})
                    }
                }
            }
        }
        for (label in listOf("本月可支配", "¥3000.00")) {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            assertEquals(label, 1, layout.lineCount)
            assertFalse(label, layout.isLineEllipsized(0))
            // 段落可以按父容器宽度测量，检查实际文字行是否落在最终分配的区域内。
            assertTrue(label, layout.getLineLeft(0) >= 0 && layout.getLineRight(0) <= layout.size.width)
            assertTrue(label, layout.getLineBottom(0) <= layout.size.height)
        }
    }

    @Test fun temporaryBudgetDoesNotChangeTheNextMonth() {
        book = book.update(BudgetRule(month, currency, null, 300000, false))
        show()
        compose.onNodeWithContentDescription("下一月").performClick()
        compose.onNodeWithText("预计可支配").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("5000")
        compose.onNodeWithText("仅2027年1月").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("¥5000.00").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一月").performClick()
        compose.onNodeWithText("¥3000.00").assertIsDisplayed()
        compose.onNodeWithText("本月").performClick()
        compose.onNodeWithText("2026年12月").assertIsDisplayed()
        compose.onNodeWithContentDescription("上一月").performClick()
        compose.onNodeWithText("添加分类").assertDoesNotExist()
    }

    @Test fun foreignCategoryCanBeAddedWithoutATotalOrBills() {
        val plan = FixedPlan(1, "订阅", 10000, "USD", "数码", "软件订阅",
            now.toLocalDate().toEpochDay(), RepeatPeriod.MONTHLY)
        schedule = FixedSchedule(listOf(plan))
        show()
        compose.onNodeWithContentDescription("切换币种").performClick()
        compose.onNodeWithText("美元").performClick()
        compose.onNodeWithText("设置月预算").assertExists()
        compose.onNodeWithText("添加分类").performClick()
        compose.onNodeWithText("数码").performClick()
        compose.onNodeWithText("软件订阅").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("150")
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("剩余 \$50.00").assertIsDisplayed()
        compose.onNodeWithText("每日可用", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            assertNull(book.limits(month, "USD").total)
            assertTrue(book.limits(month, "CNY").categories.isEmpty())
        }
    }

    @Test fun manualLinkReleasesReservationAndSeparatesActualFromProjectedExcess() {
        val day = now.toLocalDate()
        val plan = FixedPlan(1, "房租", 66000, currency, "居家", "房租", day.toEpochDay(), RepeatPeriod.MONTHLY)
        val instant = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val rent = Expense(1, amountMinor = 66000, merchant = "公寓", categoryPrimary = "居家",
            categorySecondary = "房租", occurredAt = instant, createdAt = instant, updatedAt = instant,
            matchWindowExpiresAt = instant)
        val other = rent.copy(id = 2, amountMinor = 178000)
        book = book.update(BudgetRule(month, currency, null, 300000, false))
        schedule = FixedSchedule(listOf(plan))
        expenses = listOf(rent, other)
        show()
        compose.onNodeWithText("预计超支").assertIsDisplayed()
        compose.onNodeWithText("有同额账单待核对").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(DueExpense(plan, day), reviewed)
            schedule = FixedSchedule(listOf(plan), listOf(FixedDecision(1, plan.startDay, rent.id)))
        }
        compose.onNodeWithText("本月可支配").assertIsDisplayed()
        compose.onNodeWithText("有同额账单待核对").assertDoesNotExist()
        compose.runOnIdle { expenses = listOf(rent, other.copy(amountMinor = 244000)) }
        compose.onNodeWithText("已超支").assertIsDisplayed()
    }
}
