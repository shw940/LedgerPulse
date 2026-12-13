package com.solstice.ledger

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.platform.app.InstrumentationRegistry
import com.solstice.ledger.core.design.AiModelConfigForm
import com.solstice.ledger.core.design.theme.LedgerExpressiveTheme
import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.AppUpdateUiState
import com.solstice.ledger.core.store.FixedDecision
import com.solstice.ledger.core.store.FixedPlan
import com.solstice.ledger.core.store.FixedSchedule
import com.solstice.ledger.core.store.RepeatPeriod
import com.solstice.ledger.feature.entry.CaptureDraftViewModel
import com.solstice.ledger.feature.entry.CaptureEntryUiState
import com.solstice.ledger.feature.entry.EntryScreen
import com.solstice.ledger.feature.home.CalendarDay
import com.solstice.ledger.feature.home.FixedMark
import com.solstice.ledger.feature.home.FixedExpenseScreen
import com.solstice.ledger.feature.home.MonthCalendar
import com.solstice.ledger.feature.settings.SettingsHomeScreen
import com.solstice.ledger.navigation.LedgerBottomBar
import com.solstice.ledger.navigation.Routes
import com.solstice.ledger.service.PermissionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth

class EntryInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bottomNavigationKeepsOneCenteredAddButtonAndTheSettingsBadge() {
        val route = mutableStateOf(Routes.HOME)
        var added = 0
        compose.setContent {
            LedgerExpressiveTheme {
                LedgerBottomBar(route.value, true, { route.value = it }, { added++ })
            }
        }
        compose.onNodeWithText("记一笔").assertDoesNotExist()
        compose.onNodeWithText("设置").assert(
            SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "有待处理事项"))
        val add = compose.onNodeWithContentDescription("记一笔")
        val center = compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x
        assertEquals(center, add.fetchSemanticsNode().boundsInRoot.center.x, 2f)
        for (label in listOf("统计", "预算", "设置", "明细")) {
            compose.onNodeWithText(label).performClick().assertIsSelected()
        }
        add.performClick()
        compose.runOnIdle { assertEquals(1, added) }
    }

    @Test fun fixedIntervalCanBeEditedAndInvalidValuesBlockSaving() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vm = CaptureDraftViewModel.factory(context) { error("不需要识图") }
            .create(CaptureDraftViewModel::class.java, CreationExtras.Empty)
        val start = LocalDateTime.of(2026, 12, 1, 9, 0).toLocalDate()
        val plan = FixedPlan(1, "月卡", 3000, "CNY", "交通", "", start.toEpochDay(), RepeatPeriod.WEEKLY,
            startMinute = 540, interval = 2)
        vm.start(CaptureEntryUiState.edit(plan))
        var saved: FixedPlan? = null
        compose.setContent {
            LedgerExpressiveTheme {
                EntryScreen(vm, false, emptyList(), {}, {}, {}, { saved = it }, {})
            }
        }
        val interval = compose.onNodeWithContentDescription("重复间隔")
        interval.assertTextEquals("2")
        compose.onNodeWithText("周").assertIsSelected()
        val save = compose.onNodeWithText("保存")
        for (value in listOf("", "0", "2147483648")) {
            interval.performTextReplacement(value)
            save.assertIsNotEnabled()
        }
        interval.performTextReplacement("3")
        compose.onNodeWithText("月").performClick().assertIsSelected()
        save.assertIsEnabled().performClick()
        compose.runOnIdle {
            val edited = requireNotNull(saved)
            assertEquals(start, edited.start())
            assertEquals("每 3 个月 09:00", edited.scheduleLabel())
        }
    }

    @Test fun fixedExpensesLeaveCreationToBottomNavigation() {
        val now = LocalDateTime.of(2026, 12, 12, 9, 0)
        val schedule = mutableStateOf(FixedSchedule())
        compose.setContent {
            LedgerExpressiveTheme {
                FixedExpenseScreen(schedule.value, now, YearMonth.from(now),
                    expenses = emptyList(), onMonthChange = {}, onReview = {}, onEdit = {}, onBack = {},
                    onExpenseClick = {}, onRestore = {})
            }
        }

        compose.onNodeWithText("月安排", substring = true).assertDoesNotExist()
        compose.onNodeWithText("月度安排").assertDoesNotExist()
        compose.onNodeWithText("添加").assertDoesNotExist()
        compose.onNodeWithText("添加定期支出").assertDoesNotExist()
        compose.runOnIdle {
            val plan = FixedPlan(1, "月卡", 3000, "CNY", "交通", "", now.toLocalDate().toEpochDay(), RepeatPeriod.MONTHLY)
            schedule.value = FixedSchedule(listOf(plan))
        }
        compose.onNodeWithText("添加定期支出").assertDoesNotExist()
        compose.onNodeWithText("添加").assertDoesNotExist()
        compose.onNodeWithText("全部计划").performClick()
        compose.onNodeWithText("编辑").assertIsDisplayed()
        compose.onNodeWithText("添加").assertDoesNotExist()
    }

    @Test fun calendarLegendDoesNotOpenAPanelAndDatesRemainSelectable() {
        val today = LocalDateTime.of(2026, 12, 13, 9, 0).toLocalDate()
        val due = today.minusDays(1)
        val selected = mutableStateOf(today)
        val days = mapOf(
            due to CalendarDay(4, true, FixedMark.DUE),
            today to CalendarDay(2, true, FixedMark.POSTED),
            today.plusDays(1) to CalendarDay(fixed = FixedMark.UPCOMING)
        )
        compose.setContent {
            LedgerExpressiveTheme {
                MonthCalendar(selected.value, today, days) { selected.value = it }
            }
        }
        compose.onNodeWithText("定期支出").assertHasNoClickAction()
        compose.onNodeWithText("支出少").assertHasNoClickAction()
        compose.onNodeWithText("有账单").assertDoesNotExist()
        compose.onNodeWithContentDescription("12月14日，定期支出未到期").assertIsDisplayed()
        val paid = compose.onNodeWithContentDescription("12月13日，今天，有账单，支出热度2级，定期支出已入账")
        paid.assertIsSelected()
        compose.onNodeWithContentDescription("12月12日，有账单，支出热度4级，定期支出待确认")
            .performClick().assertIsSelected()
        paid.assertIsNotSelected()
        compose.onNodeWithText("今天").performClick()
        compose.runOnIdle { assertEquals(today, selected.value) }
    }

    @Test fun fixedMonthAndPlanManagementAreSeparate() {
        val now = LocalDateTime.of(2026, 12, 13, 9, 0)
        val month = mutableStateOf(YearMonth.from(now))
        val start = now.toLocalDate().minusDays(1).toEpochDay()
        val plan = FixedPlan(1, "房租", 200000, "CNY", "居家", "房租", start, RepeatPeriod.MONTHLY)
        val skipped = FixedDecision(1, start, null)
        val schedule = mutableStateOf(FixedSchedule(listOf(plan), listOf(skipped)))
        var reviewed: Long? = null
        var edited: FixedPlan? = null
        compose.setContent {
            LedgerExpressiveTheme {
                FixedExpenseScreen(schedule.value, now, month.value, emptyList(), onMonthChange = { month.value = it },
                    onReview = { reviewed = it.date.toEpochDay() }, onEdit = { edited = it }, onBack = {},
                    onExpenseClick = {}, onRestore = {
                        assertEquals(skipped, it)
                        schedule.value = FixedSchedule(listOf(plan))
                    })
            }
        }
        compose.onNodeWithText("已跳过").assertIsDisplayed()
        compose.onNodeWithText("恢复").performClick()
        compose.onNodeWithText("待确认").assertIsDisplayed()
        compose.onNodeWithText("核对").performClick()
        compose.runOnIdle { assertEquals(start, reviewed) }
        compose.onNodeWithContentDescription("下一月").performClick()
        compose.onNodeWithText("2027年1月").assertIsDisplayed()
        compose.onNodeWithText("未到期").assertIsDisplayed()
        compose.onNodeWithText("全部计划").performClick()
        compose.onNodeWithText("编辑").performClick()
        compose.runOnIdle { assertEquals(plan, edited) }
        compose.onNodeWithText("月度安排").performClick()
        compose.onNodeWithText("2027年1月").assertIsDisplayed()
    }

    @Test fun settingsKeepsCaptureOptionsWithoutASecondFixedExpenseEntry() {
        var opened = false
        compose.setContent {
            LedgerExpressiveTheme {
                SettingsHomeScreen(
                    settings = AiSettings(), permissionStatus = PermissionStatus(notificationListenerGranted = true),
                    memoryCount = 0, updateState = AppUpdateUiState.Idle, badgeRelease = null,
                    onOpenPermissionSheet = {}, onOpenAutoCapture = { opened = true }, onOpenMonitoredApps = {},
                    onOpenAiModel = {}, onOpenMemory = {}, onOpenAppearance = {}, onOpenAbout = {}
                )
            }
        }
        compose.onNodeWithText("定期支出").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        compose.onNodeWithText("自动记账").performClick()
        compose.runOnIdle { assertTrue(opened) }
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
