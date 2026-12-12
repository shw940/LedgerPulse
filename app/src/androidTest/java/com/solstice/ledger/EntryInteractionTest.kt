package com.solstice.ledger

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.solstice.ledger.core.design.AiModelConfigForm
import com.solstice.ledger.core.design.theme.LedgerExpressiveTheme
import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.store.FixedPlan
import com.solstice.ledger.core.store.FixedSchedule
import com.solstice.ledger.core.store.RepeatPeriod
import com.solstice.ledger.feature.home.FixedExpenseScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth

class EntryInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fixedExpensesOfferOneAddButtonWithOrWithoutPlans() {
        val now = LocalDateTime.of(2026, 12, 12, 9, 0)
        val schedule = mutableStateOf(FixedSchedule())
        var opened = 0
        compose.setContent {
            LedgerExpressiveTheme {
                FixedExpenseScreen(schedule.value, now, YearMonth.from(now),
                    onOverview = {}, onReview = {}, onEdit = {}, onAdd = { opened++ })
            }
        }

        compose.onNodeWithText("添加").assertDoesNotExist()
        compose.onNodeWithText("添加固定支出").performClick()
        compose.runOnIdle {
            assertEquals(1, opened)
            val plan = FixedPlan(1, "月卡", 3000, "CNY", "交通", "", now.toLocalDate().toEpochDay(), RepeatPeriod.MONTHLY)
            schedule.value = FixedSchedule(listOf(plan))
        }
        compose.onNodeWithText("添加固定支出").assertDoesNotExist()
        compose.onNodeWithText("添加").performClick()
        compose.runOnIdle { assertEquals(2, opened) }
    }

    @Test fun connectionFeedbackStaysInTheFormAndOnlyTheTestedModelCanBeSaved() {
        val notices = mutableListOf<String>()
        val settings = AiSettings(modelConfig = AiEndpointConfig(apiKey = "test", modelId = "demo"))
        var connected = false
        compose.setContent {
            LedgerExpressiveTheme {
                AiModelConfigForm(
                    settings, onUpdateSettings = {}, onFetchModels = { error("无需获取模型") },
                    onTestMultimodalConnection = {
                        if (connected) Result.success("通过") else Result.failure(IllegalStateException("连接失败"))
                    },
                    onNotice = { notices.add(it) }
                )
            }
        }

        compose.onNodeWithText("测试连接").performClick()
        compose.onNodeWithText("连接失败").assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(notices.isEmpty())
            connected = true
        }
        compose.onNodeWithText("测试连接").performClick()
        compose.onNodeWithText("保存").assertIsEnabled()
        compose.onNodeWithText("demo").performTextReplacement("other")
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.runOnIdle { assertTrue(notices.isEmpty()) }
    }
}
