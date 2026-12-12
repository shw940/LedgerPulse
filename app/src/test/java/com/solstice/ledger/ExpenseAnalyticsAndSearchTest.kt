package com.solstice.ledger

import com.solstice.ledger.core.design.expenseRowSubtitle
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.toDomain
import com.solstice.ledger.core.store.toEntity
import com.solstice.ledger.feature.entry.LedgerCalculator
import com.solstice.ledger.feature.search.ExpenseSearchEngine
import com.solstice.ledger.feature.search.ExpenseSearchFilter
import com.solstice.ledger.feature.search.ExpenseSortOrder
import com.solstice.ledger.feature.stats.ExpenseAnalytics
import com.solstice.ledger.feature.stats.StatsPeriodType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class ExpenseAnalyticsAndSearchTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun expenseAt(
        id: Long,
        date: LocalDate,
        amountMinor: Long,
        merchant: String,
        primary: String,
        secondary: String,
        itemSummary: String = "",
        channel: String = "微信支付",
        account: String = "招商银行 *1234",
        currency: String = "CNY",
        note: String = ""
    ): Expense {
        val ts = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        return Expense(
            id = id,
            amountMinor = amountMinor,
            currency = currency,
            merchant = merchant,
            categoryPrimary = primary,
            categorySecondary = secondary,
            itemSummary = itemSummary,
            paymentChannel = channel,
            fundingAccount = account,
            note = note,
            occurredAt = ts,
            createdAt = ts,
            updatedAt = ts,
            matchWindowExpiresAt = ts + 120_000L
        )
    }

    @Test
    fun `monthly and yearly analytics compute totals, daily average, secondary breakdown and trend buckets`() {
        val today = LocalDate.of(2026, 12, 10)
        val expenses = listOf(
            // 本月 12月：共 5000 + 3000 + 2000 = 10000 分（¥100.00）
            expenseAt(1, LocalDate.of(2026, 12, 2), 5000, "美团", "餐饮", "外卖"),
            expenseAt(2, LocalDate.of(2026, 12, 2), 3000, "瑞幸咖啡", "餐饮", "饮品"),
            expenseAt(3, LocalDate.of(2026, 12, 9), 2000, "滴滴出行", "交通", "打车"),
            // 上月 11月：¥50.00
            expenseAt(4, LocalDate.of(2026, 11, 5), 5000, "超市", "购物", "日用"),
            // 外币隔离：USD 10.00 不应混入 CNY 总额
            expenseAt(5, LocalDate.of(2026, 12, 5), 1000, "App Store", "娱乐", "影音会员", currency = "USD")
        )

        val month = ExpenseAnalytics.compute(
            allExpenses = expenses,
            periodType = StatsPeriodType.MONTH,
            offset = 0,
            preferredCurrency = "CNY",
            today = today,
            zone = zone
        )

        assertEquals("2026年12月", month.periodLabel)
        assertEquals("CNY", month.currency)
        assertEquals(listOf("CNY", "USD"), month.availableCurrencies)
        assertEquals(10_000L, month.totalMinor)
        // 12月10日已过 10 天，日均 = 10000 / 10 = 1000 分
        assertEquals(1_000L, month.trendAverageMinor)
        assertEquals(3, month.expenseCount)
        // 分类占比：餐饮 80%、交通 20%，餐饮下二级分类 外卖 5000 / 饮品 3000
        assertEquals(2, month.categories.size)
        assertEquals("餐饮", month.categories[0].primary)
        assertEquals(8_000L, month.categories[0].amountMinor)
        assertEquals(2, month.categories[0].secondaries.size)
        assertEquals("外卖", month.categories[0].secondaries[0].secondary)
        assertEquals("饮品", month.categories[0].secondaries[1].secondary)

        // 月趋势共 31 天，第 2 天（index 1）金额为 8000
        assertEquals(31, month.trendBuckets.size)
        assertEquals(8_000L, month.trendBuckets[1].amountMinor)
        assertEquals(2, month.trendBuckets[1].expenses.size)

        // 年度趋势共 12 个月，11月 5000，12月 10000
        val year = ExpenseAnalytics.compute(
            allExpenses = expenses,
            periodType = StatsPeriodType.YEAR,
            offset = 0,
            preferredCurrency = "CNY",
            today = today,
            zone = zone
        )
        assertEquals(12, year.trendBuckets.size)
        assertEquals(5_000L, year.trendBuckets[10].amountMinor)
        assertEquals(10_000L, year.trendBuckets[11].amountMinor)
    }

    @Test
    fun `analytics separates income and expense and calculator evaluates expressions accurately`() {
        val records = listOf(
            expenseAt(1, LocalDate.of(2026, 12, 2), 5000, "美团", "餐饮", ""),
            expenseAt(2, LocalDate.of(2026, 12, 5), 80_000, "发薪", "工资", "").copy(
                transactionType = TransactionType.INCOME
            ),
            expenseAt(3, LocalDate.of(2026, 11, 10), 12_000, "房东", "住房", "")
        )

        val incomeStats = ExpenseAnalytics.compute(
            allExpenses = records,
            periodType = StatsPeriodType.MONTH,
            offset = 0,
            transactionType = TransactionType.INCOME,
            today = LocalDate.of(2026, 12, 10),
            zone = zone
        )
        assertEquals(80_000L, incomeStats.totalMinor)
        assertEquals("工资", incomeStats.categories.first().primary)

        assertEquals(3000L, LedgerCalculator.evaluateToMinor("18.9+12.5-1.4"))
        assertTrue(LedgerCalculator.hasPendingOperator("18.9+12"))
        assertFalse(LedgerCalculator.hasPendingOperator("18.90"))
        assertEquals("12.34", LedgerCalculator.appendDigit("12.34", '5'))
        assertEquals("18-", LedgerCalculator.appendOperator("18+", '-'))
        assertNull(LedgerCalculator.evaluateToMinor("10-20"))
    }

    @Test
    fun `search matches visible fields and legacy products but excludes payment and hidden summary`() {
        val currentMonth = YearMonth.of(2026, 12)
        val expenses = listOf(
            expenseAt(
                1, LocalDate.of(2026, 12, 9), 1890, "瑞幸咖啡", "餐饮", "饮品",
                itemSummary = "生椰拿铁",
                channel = "微信支付", account = "招商银行 *1234"
            ),
            expenseAt(
                2, LocalDate.of(2026, 12, 8), 3488, "美团", "餐饮", "外卖",
                itemSummary = "招牌双人套餐",
                channel = "支付宝", account = "花呗", note = "加班晚餐"
            ),
            expenseAt(
                3, LocalDate.of(2026, 11, 20), 6500, "星巴克", "餐饮", "饮品",
                channel = "微信支付", account = "工商银行 *8899"
            ).toEntity().copy(
                itemSummary = """[{"name":"冰美式","quantity":2,"unit_price_minor":3250},{"name":"司康"},{"name":"早餐券","unit_price_minor":-500}]""",
                purchasePlatform = "小程序"
            ).toDomain()
        )

        for (query in listOf("生椰拿铁", "招牌双人套餐", "微信支付", "支付宝", "花呗", "8899")) {
            assertTrue(query, ExpenseSearchEngine.search(expenses, ExpenseSearchFilter(query = query)).expenses.isEmpty())
        }
        for (query in listOf("瑞幸", "瑞幸咖啡")) {
            val found = ExpenseSearchEngine.search(expenses, ExpenseSearchFilter(query = query))
            assertEquals(listOf(1L), found.expenses.map { it.id })
        }
        assertEquals(listOf(1L, 3L), ExpenseSearchEngine.search(expenses, ExpenseSearchFilter(query = "饮品"))
            .expenses.map { it.id })
        for (query in listOf("司康", "早餐券", "小程序")) {
            val found = ExpenseSearchEngine.search(expenses, ExpenseSearchFilter(query = query))
            assertEquals(listOf(3L), found.expenses.map { it.id })
        }
        // 按备注搜索
        val byNote = ExpenseSearchEngine.search(
            expenses,
            ExpenseSearchFilter(query = "加班"),
            currentMonth = currentMonth
        )
        assertEquals(listOf(2L), byNote.expenses.map { it.id })

        // 仅本月 + 金额降序
        val monthDesc = ExpenseSearchEngine.search(
            expenses,
            ExpenseSearchFilter(onlyCurrentMonth = true, sortOrder = ExpenseSortOrder.AMOUNT_DESC),
            currentMonth = currentMonth
        )
        assertEquals(listOf(2L, 1L), monthDesc.expenses.map { it.id })
        assertEquals(mapOf("CNY" to 5378L), monthDesc.expenseTotalByCurrency)
        assertTrue(monthDesc.incomeTotalByCurrency.isEmpty())

        val bill = expenses.first()
        assertEquals(LedgerTimeFormatters.formatTime(bill.occurredAt), expenseRowSubtitle(bill))
        assertEquals(LedgerTimeFormatters.formatDateTime(bill.occurredAt), expenseRowSubtitle(bill, withDate = true))
    }

    @Test
    fun `search totals separate income and expenses by currency with all transaction types selected`() {
        val date = LocalDate.of(2026, 12, 9)
        val expenses = listOf(
            expenseAt(1, date, 1_200L, "商店", "购物", ""),
            expenseAt(2, date, 800L, "商店", "购物", ""),
            expenseAt(3, date, 500L, "书店", "学习", "", currency = "USD"),
            expenseAt(4, date, 20_000L, "公司", "工资", "").copy(transactionType = TransactionType.INCOME),
            expenseAt(5, date, 4_500L, "银行", "理财", "", currency = "USD").copy(transactionType = TransactionType.INCOME)
        )

        val result = ExpenseSearchEngine.search(expenses, ExpenseSearchFilter())

        assertEquals(5, result.expenses.size)
        assertEquals(mapOf("CNY" to 2_000L, "USD" to 500L), result.expenseTotalByCurrency)
        assertEquals(mapOf("CNY" to 20_000L, "USD" to 4_500L), result.incomeTotalByCurrency)
    }

    @Test
    fun `legacy and hierarchical categories remain compatible`() {
        // 一/二级分类规范化与旧版扁平分类平滑兼容（无「其他」一级桶）
        assertFalse("其他" in CategoryTaxonomy.expenseCategories)
        assertFalse("其他" in CategoryTaxonomy.incomeCategories)
        assertEquals("餐饮" to "饮品", CategoryTaxonomy.normalize("餐饮", "饮品", TransactionType.EXPENSE))
        assertEquals("餐饮" to "", CategoryTaxonomy.normalize("餐饮", "", TransactionType.EXPENSE))
        assertEquals("餐饮" to "买菜", CategoryTaxonomy.normalize("蔬菜", "", TransactionType.EXPENSE))
        assertEquals("居家" to "房租", CategoryTaxonomy.normalize("住房", "", TransactionType.EXPENSE))
        assertEquals("通讯" to "话费流量", CategoryTaxonomy.normalize("宽带话费", "", TransactionType.EXPENSE))
        assertEquals("金融" to "手续费", CategoryTaxonomy.normalize("手续费", "", TransactionType.EXPENSE))
        assertEquals("工资" to "奖金", CategoryTaxonomy.normalize("工资", "奖金", TransactionType.INCOME))
        assertEquals("闲置" to "二手出售", CategoryTaxonomy.normalize("二手闲置", "", TransactionType.INCOME))
    }

    @Test
    fun `week navigation distinguishes past years and both years of a New Year week`() {
        val today = LocalDate.of(2026, 1, 1)
        val newYearWeek = ExpenseAnalytics.compute(emptyList(), StatsPeriodType.WEEK, 0, today = today, zone = zone)
        assertEquals("2025/12/29 – 2026/1/4", newYearWeek.periodLabel)
        assertEquals(newYearWeek.periodLabel, ExpenseAnalytics.periodLabel(StatsPeriodType.WEEK, 0, today, zone))
        assertEquals("2025/12/22 – 12/28", ExpenseAnalytics.periodLabel(StatsPeriodType.WEEK, -1, today, zone))
        assertEquals("2025年12月", ExpenseAnalytics.periodLabel(StatsPeriodType.MONTH, -1, today, zone))
        assertEquals("2025年", ExpenseAnalytics.periodLabel(StatsPeriodType.YEAR, -1, today, zone))
    }

    @Test
    fun `latest period shortcut matches type and local calendar boundaries and skips future dates`() {
        val today = LocalDate.of(2026, 1, 5) // 周一
        val expense = expenseAt(1, LocalDate.of(2025, 12, 31), 1000, "车站", "交通", "", currency = "USD")
        val income = expenseAt(2, today, 5000, "公司", "工资", "").copy(
            transactionType = TransactionType.INCOME,
            occurredAt = today.atStartOfDay(zone).toInstant().toEpochMilli()
        )
        val future = expense.copy(id = 3, occurredAt = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        val older = expense.copy(id = 4, occurredAt = today.minusYears(2).atStartOfDay(zone).toInstant().toEpochMilli())
        val records = listOf(income, future, expense, older)
        StatsPeriodType.entries.forEach { period ->
            val offset = ExpenseAnalytics.latestPeriodOffset(records, period, TransactionType.EXPENSE, today, zone)
            assertEquals(-1, offset)
            val target = ExpenseAnalytics.compute(records, period, requireNotNull(offset), today = today, zone = zone)
            assertEquals(expense, target.categories.single().expenses.single())
            assertEquals(0, ExpenseAnalytics.latestPeriodOffset(records, period, TransactionType.INCOME, today, zone))
            assertNull(ExpenseAnalytics.latestPeriodOffset(listOf(income, future), period, TransactionType.EXPENSE, today, zone))
        }
    }

    @Test
    fun `trend averages use elapsed days or months and complete historical periods`() {
        val today = LocalDate.of(2026, 12, 10)
        val expenses = listOf(
            expenseAt(1, LocalDate.of(2026, 12, 3), 6_000, "美团", "餐饮", "外卖"),
            expenseAt(2, LocalDate.of(2026, 12, 9), 4_000, "地铁", "交通", "地铁公交"),
            expenseAt(3, LocalDate.of(2026, 11, 20), 9_000, "山姆", "购物", "超市"),
            expenseAt(4, LocalDate.of(2026, 3, 8), 3_000, "书店", "学习", "书籍")
        )

        // 本月：10000 ÷ 已过 10 天 = 1000
        val current = ExpenseAnalytics.compute(expenses, StatsPeriodType.MONTH, 0, today = today, zone = zone)
        assertEquals(10, current.elapsedDays)
        assertEquals(1_000L, current.trendAverageMinor)
        assertTrue(current.isCurrentPeriod)

        // 历史月（11 月）：9000 ÷ 30 天 = 300
        val previous = ExpenseAnalytics.compute(expenses, StatsPeriodType.MONTH, -1, today = today, zone = zone)
        assertEquals(30, previous.elapsedDays)
        assertEquals(300L, previous.trendAverageMinor)
        assertFalse(previous.isCurrentPeriod)
        assertEquals("2026年11月", ExpenseAnalytics.periodLabel(StatsPeriodType.MONTH, -1, today = today, zone = zone))

        // 本周（12/7 周一 – 12/13）：12/9 的 4000 ÷ 已过 4 天 = 1000
        val week = ExpenseAnalytics.compute(expenses, StatsPeriodType.WEEK, 0, today = today, zone = zone)
        assertEquals(4, week.elapsedDays)
        assertEquals(1_000L, week.trendAverageMinor)

        // 年视图：趋势按月分桶，月均 = 22000 ÷ 12
        val year = ExpenseAnalytics.compute(expenses, StatsPeriodType.YEAR, 0, today = today, zone = zone)
        assertEquals(344, year.elapsedDays)
        assertEquals(22_000L / 12L, year.trendAverageMinor)

        // 年中（6/15）查看当年：月均分母为已过 6 个月
        val midYear = ExpenseAnalytics.compute(
            allExpenses = listOf(expenses.last()),
            periodType = StatsPeriodType.YEAR,
            offset = 0,
            today = LocalDate.of(2026, 6, 15),
            zone = zone
        )
        assertEquals(3_000L, midYear.totalMinor)
        assertEquals(500L, midYear.trendAverageMinor)

        // 周视图默认锚定在所选月内（当月则本周，历史月为该月最后一个完整自然周）
        assertEquals(0, ExpenseAnalytics.defaultWeekOffsetForMonth(YearMonth.of(2026, 12), today = today))
        val novWeekOffset = ExpenseAnalytics.defaultWeekOffsetForMonth(YearMonth.of(2026, 11), today = today)
        assertEquals(-2, novWeekOffset)
        assertEquals("11/23 – 11/29", ExpenseAnalytics.periodLabel(StatsPeriodType.WEEK, novWeekOffset, today = today, zone = zone))
    }

    @Test
    fun categoryShareAndTrendStayFixedWhileFilteringOrSortingBills() {
        val today = LocalDate.of(2026, 12, 12)
        val lunch = expenseAt(1, today, 8500, "南街小馆", "餐饮", "正餐")
        val dinner = expenseAt(2, today, 5200, "热汤面馆", "餐饮", "外卖")
            .copy(occurredAt = lunch.occurredAt + 3600000)
        val records = listOf(
            lunch, dinner, lunch.copy(id = 3, categoryPrimary = "购物"),
            lunch.copy(id = 4, currency = "USD"), lunch.copy(id = 5, isRefunded = true),
            lunch.copy(id = 6, transactionType = TransactionType.INCOME)
        )
        val summary = ExpenseAnalytics.compute(
            records, StatsPeriodType.MONTH, 0, primary = "餐饮", today = today, zone = zone
        )
        val dining = summary.categories.single()
        assertEquals(13700L, summary.totalMinor)
        assertEquals(1142L, summary.trendAverageMinor)
        assertEquals(2, summary.expenseCount)
        assertEquals(13700L, summary.trendBuckets[11].amountMinor)
        assertEquals(1, summary.trendBuckets.count { it.amountMinor > 0 })
        assertEquals(listOf("正餐", "外卖"), dining.secondaries.map { it.secondary })
        assertEquals(52f / 137, dining.secondaries.last().percentage, .0001f)
        assertEquals(listOf(lunch, dinner), dining.bills(null, byTime = false))
        assertEquals(listOf(dinner, lunch), dining.bills(null, byTime = true))
        assertEquals(listOf(dinner), dining.bills("外卖", byTime = false))
        assertEquals(13700L, dining.amountMinor)
    }

    @Test
    fun categoryDoesNotSwitchCurrencyWhenBrowsingHistory() {
        val today = LocalDate.of(2026, 12, 12)
        val records = listOf(
            expenseAt(1, today.minusMonths(1), 5200, "西餐", "餐饮", "", currency = "USD"),
            expenseAt(2, today.minusMonths(1), 1800, "车票", "交通", "")
        )
        val summary = ExpenseAnalytics.compute(
            records, StatsPeriodType.MONTH, -1, primary = "餐饮", today = today, zone = zone
        )
        assertEquals("CNY", summary.currency)
        assertEquals(0, summary.expenseCount)
        assertTrue(summary.categories.isEmpty())
        assertTrue(summary.trendBuckets.all { it.expenses.isEmpty() })
        val dollars = ExpenseAnalytics.compute(
            records, StatsPeriodType.MONTH, -1, "USD", primary = "餐饮", today = today, zone = zone
        )
        assertEquals(5200L, dollars.totalMinor)
        assertEquals(30, dollars.trendBuckets.size)
    }

    @Test
    fun emptySubcategoriesAndEditedRefundedBillsRegroupWithoutLoss() {
        val today = LocalDate.of(2026, 12, 12)
        val base = expenseAt(1, today, 4500, "面馆", "餐饮", "")
        val partial = base.copy(id = 2, categorySecondary = "  ", amountMinor = 3000, refundedAmountMinor = 1500)
        val drink = base.copy(id = 3, categorySecondary = "饮品", amountMinor = 1200)
        fun group(vararg records: Expense) = ExpenseAnalytics.compute(
            records.toList(), StatsPeriodType.WEEK, 0, primary = "餐饮", today = today, zone = zone
        ).categories.single()
        val all = group(base, partial, drink)
        assertEquals(8700L, all.amountMinor)
        assertEquals(2, all.bills("未分类", false).size)
        assertEquals(7500L, all.secondaries.first().amountMinor)
        val edited = group(base.copy(categoryPrimary = "购物"), partial.copy(isRefunded = true), drink)
        assertEquals(listOf(drink), edited.bills(null, false))
        assertEquals(1f, edited.secondaries.single().percentage, .0001f)
    }

    @Test
    fun leapDaysAndCrossYearWeeksKeepOnlyTheirOwnDates() {
        val today = LocalDate.of(2024, 3, 31)
        val feb = expenseAt(1, LocalDate.of(2024, 2, 29), 2900, "商店", "购物", "")
        val history = ExpenseAnalytics.compute(listOf(feb), StatsPeriodType.MONTH, -1, today = today, zone = zone)
        assertEquals(29, history.trendBuckets.size)
        assertEquals(100L, history.trendAverageMinor)
        assertEquals(2900L, history.trendBuckets.last().amountMinor)
        val jan = LocalDate.of(2026, 1, 1)
        val records = listOf(-4L, -3L, 0L).map { day ->
            expenseAt(day + 5, jan.plusDays(day), 900, "公司", "工资", "")
                .copy(transactionType = TransactionType.INCOME)
        }
        val week = ExpenseAnalytics.compute(
            records, StatsPeriodType.WEEK, 0, transactionType = TransactionType.INCOME,
            today = jan, zone = zone, primary = "工资"
        )
        assertEquals(1800L, week.totalMinor)
        assertEquals(450L, week.trendAverageMinor)
        assertEquals(900L, week.trendBuckets.first().amountMinor)
        assertEquals(900L, week.trendBuckets[3].amountMinor)
    }
}
