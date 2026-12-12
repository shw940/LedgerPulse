package com.solstice.ledger

import com.solstice.ledger.core.model.CategoryTaxonomy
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
import org.junit.Assert.assertNotNull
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
    fun `monthly and yearly analytics compute totals, delta, daily average, secondary breakdown and trend buckets`() {
        val today = LocalDate.of(2026, 12, 10)
        val expenses = listOf(
            // 本月 12月：共 5000 + 3000 + 2000 = 10000 分（¥100.00）
            expenseAt(1, LocalDate.of(2026, 12, 2), 5000, "美团", "餐饮", "外卖"),
            expenseAt(2, LocalDate.of(2026, 12, 2), 3000, "瑞幸咖啡", "餐饮", "饮品"),
            expenseAt(3, LocalDate.of(2026, 12, 9), 2000, "滴滴出行", "交通", "打车"),
            // 上月 11月：¥50.00 -> 本月环比 +100%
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
        assertEquals(5_000L, month.previousTotalMinor)
        assertNotNull(month.deltaPercent)
        assertEquals(100f, month.deltaPercent!!, 0.1f)
        // 12月10日已过 10 天，日均 = 10000 / 10 = 1000 分
        assertEquals(1_000L, month.dailyAverageMinor)
        assertEquals(3, month.expenseCount)
        assertEquals(2, month.activeDays)
        assertEquals(5_000L, month.maxExpense?.amountMinor)
        assertEquals("美团", month.maxExpense?.merchant)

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
    fun `annual report separates income and expense and calculator evaluates expressions accurately`() {
        val records = listOf(
            expenseAt(1, LocalDate.of(2026, 12, 2), 5000, "美团", "餐饮", ""),
            expenseAt(2, LocalDate.of(2026, 12, 5), 80_000, "发薪", "工资", "").copy(
                transactionType = TransactionType.INCOME
            ),
            expenseAt(3, LocalDate.of(2026, 11, 10), 12_000, "房东", "住房", "")
        )

        val report = ExpenseAnalytics.computeAnnualReport(records, year = 2026, currency = "CNY", zone = zone)
        assertEquals(80_000L, report.totalIncomeMinor)
        assertEquals(17_000L, report.totalExpenseMinor)
        assertEquals(63_000L, report.totalBalanceMinor)
        assertEquals(12, report.months.first().month)
        assertEquals(80_000L, report.months.first().incomeMinor)
        assertEquals(5_000L, report.months.first().expenseMinor)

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
    fun `search engine filters across items, merchant, notes, category, channel, account and sorts by amount`() {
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

        // 新摘要、旧 JSON 中的第二/三件商品、旧购买平台与旧支付通道均可检索。
        val byItem = ExpenseSearchEngine.search(
            expenses,
            ExpenseSearchFilter(query = "生椰拿铁"),
            currentMonth = currentMonth
        )
        assertEquals(listOf(1L), byItem.expenses.map { it.id })

        for (query in listOf("司康", "早餐券", "小程序")) {
            val found = ExpenseSearchEngine.search(expenses, ExpenseSearchFilter(query = query))
            assertEquals(listOf(3L), found.expenses.map { it.id })
        }
        val channelHits = ExpenseSearchEngine.search(expenses, ExpenseSearchFilter(query = "微信支付"))
        assertEquals(setOf(1L, 3L), channelHits.expenses.map { it.id }.toSet())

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

        // 按支付渠道 + 资金账户交叉筛选
        val byChannelAndAccount = ExpenseSearchEngine.search(
            expenses,
            ExpenseSearchFilter(paymentChannel = "微信支付", fundingAccount = "工商银行 *8899"),
            currentMonth = currentMonth
        )
        assertEquals(listOf(3L), byChannelAndAccount.expenses.map { it.id })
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
    fun `analytics computes merchants, channels, top bills, category delta and monthly calendar heatmap`() {
        val today = LocalDate.of(2026, 12, 10)
        val expenses = listOf(
            // 本月（12月，2026-12-01 是星期二 -> heatmapStartOffset = 1）
            expenseAt(1, LocalDate.of(2026, 12, 2), 1890, "瑞幸咖啡", "餐饮", "饮品", channel = "", account = "微信零钱"),
            expenseAt(2, LocalDate.of(2026, 12, 5), 2110, "瑞幸咖啡", "餐饮", "饮品", channel = "", account = "微信零钱"),
            expenseAt(3, LocalDate.of(2026, 12, 5), 6000, "山姆会员店", "购物", "超市", channel = "", account = "招商银行储蓄卡 *1234"),
            expenseAt(4, LocalDate.of(2026, 12, 9), 2000, "地铁", "交通", "地铁公交", channel = "", account = ""),
            // 上月（11月）餐饮 2000 -> 本月餐饮 4000，同分类环比 +100%
            expenseAt(5, LocalDate.of(2026, 11, 8), 2000, "瑞幸咖啡", "餐饮", "饮品", channel = "", account = "微信零钱")
        )

        val month = ExpenseAnalytics.compute(
            allExpenses = expenses,
            periodType = StatsPeriodType.MONTH,
            offset = 0,
            today = today,
            zone = zone
        )

        // 商户排行：山姆 6000 (1笔) > 瑞幸 4000 (2笔) > 地铁 2000 (1笔)
        assertEquals(3, month.merchants.size)
        assertEquals("山姆会员店", month.merchants[0].merchant)
        assertEquals("瑞幸咖啡", month.merchants[1].merchant)
        assertEquals(2, month.merchants[1].count)
        assertEquals(4000L, month.merchants[1].amountMinor)

        // 支付方式分布：招行储蓄卡 6000 > 微信零钱 4000 > 未标注方式 2000
        assertEquals(3, month.channels.size)
        assertEquals("招商银行储蓄卡 *1234", month.channels[0].channel)
        assertEquals("微信零钱", month.channels[1].channel)
        assertEquals("未标注方式", month.channels[2].channel)

        // 单笔大额排行 Top 10 按金额降序
        assertEquals(listOf(3L, 2L, 4L, 1L), month.topExpenses.map { it.id })

        // 同分类环比：餐饮 4000 vs 上月 2000 -> +100%
        val dining = month.categories.first { it.primary == "餐饮" }
        assertNotNull(dining.deltaPercent)
        assertEquals(100f, dining.deltaPercent!!, 0.1f)

        // 月度日历热力图：31 天、12月1日周二(offset=1)、已过10天中3天有消费 -> 0消费7天，12月11日起为未来日
        assertEquals(31, month.heatmapDays.size)
        assertEquals(1, month.heatmapStartOffset)
        assertEquals(7, month.zeroSpendDays)
        assertEquals(1f, month.heatmapDays[4].intensity, 0.01f) // 12月5日为峰值 8110
        assertFalse(month.heatmapDays[9].isFuture) // 12月10日
        assertTrue(month.heatmapDays[10].isFuture) // 12月11日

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
            assertEquals(expense, target.maxExpense)
            assertEquals(0, ExpenseAnalytics.latestPeriodOffset(records, period, TransactionType.INCOME, today, zone))
            assertNull(ExpenseAnalytics.latestPeriodOffset(listOf(income, future), period, TransactionType.EXPENSE, today, zone))
        }
    }

    @Test
    fun `daily average uses elapsed days for current period and full length for history, trend average matches it`() {
        val today = LocalDate.of(2026, 12, 10)
        val expenses = listOf(
            expenseAt(1, LocalDate.of(2026, 12, 3), 6_000, "美团", "餐饮", "外卖"),
            expenseAt(2, LocalDate.of(2026, 12, 9), 4_000, "地铁", "交通", "地铁公交"),
            expenseAt(3, LocalDate.of(2026, 11, 20), 9_000, "山姆", "购物", "超市"),
            expenseAt(4, LocalDate.of(2026, 3, 8), 3_000, "书店", "学习", "书籍")
        )

        // 本月：10000 ÷ 已过 10 天 = 1000，趋势均值线与摘要日均完全一致（不再是 ÷ 31）
        val current = ExpenseAnalytics.compute(expenses, StatsPeriodType.MONTH, 0, today = today, zone = zone)
        assertEquals(10, current.elapsedDays)
        assertEquals(1_000L, current.dailyAverageMinor)
        assertEquals(current.dailyAverageMinor, current.trendAverageMinor)
        assertTrue(current.isCurrentPeriod)

        // 历史月（11 月）：9000 ÷ 30 天 = 300
        val previous = ExpenseAnalytics.compute(expenses, StatsPeriodType.MONTH, -1, today = today, zone = zone)
        assertEquals(30, previous.elapsedDays)
        assertEquals(300L, previous.dailyAverageMinor)
        assertEquals(previous.dailyAverageMinor, previous.trendAverageMinor)
        assertFalse(previous.isCurrentPeriod)
        assertEquals("2026年11月", ExpenseAnalytics.periodLabel(StatsPeriodType.MONTH, -1, today = today, zone = zone))

        // 本周（12/7 周一 – 12/13）：12/9 的 4000 ÷ 已过 4 天 = 1000
        val week = ExpenseAnalytics.compute(expenses, StatsPeriodType.WEEK, 0, today = today, zone = zone)
        assertEquals(4, week.elapsedDays)
        assertEquals(1_000L, week.dailyAverageMinor)
        assertEquals(week.dailyAverageMinor, week.trendAverageMinor)

        // 年视图：日均 = 22000 ÷ 已过 344 天；趋势按月分桶，均值线为月均 = 22000 ÷ 12
        val year = ExpenseAnalytics.compute(expenses, StatsPeriodType.YEAR, 0, today = today, zone = zone)
        assertEquals(344, year.elapsedDays)
        assertEquals(22_000L / 344L, year.dailyAverageMinor)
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
    fun monthSwitchUsesComparableDaysAndIsolatesFutureEntriesAndCurrency() {
        val today = LocalDate.of(2026, 12, 10)
        val records = listOf(
            expenseAt(1, today, 3000, "咖啡店", "餐饮", ""),
            expenseAt(2, today.plusDays(1), 900, "咖啡店", "餐饮", ""),
            expenseAt(3, today.minusMonths(1), 2500, "咖啡店", "餐饮", ""),
            expenseAt(4, today.minusMonths(1).plusDays(1), 10000, "咖啡店", "餐饮", ""),
            expenseAt(5, today.minusYears(1), 4000, "咖啡店", "餐饮", ""),
            expenseAt(6, today.minusYears(1), 600, "车站", "交通", ""),
            expenseAt(7, today.minusYears(1), 200, "咖啡店", "餐饮", "", currency = "USD"),
            expenseAt(8, today.minusYears(1), 300, "咖啡店", "餐饮", "").copy(isRefunded = true)
        )
        fun summary(year: Boolean) = ExpenseAnalytics.compute(records, StatsPeriodType.MONTH, 0,
            today = today, zone = zone, compareLastYear = year)
        val month = summary(false)
        assertEquals(3900L, month.totalMinor)
        assertEquals(3000L, month.comparableTotalMinor)
        assertEquals(500L, month.deltaMinor)
        assertEquals(20f, month.deltaPercent!!, 0.01f)
        assertEquals(10, month.previousTrend.size)
        assertEquals(2500L, month.previousTrend.last().amountMinor)
        val year = summary(true)
        assertEquals(4600L, year.previousTotalMinor)
        assertEquals(-1600L, year.deltaMinor)
        assertEquals(600L, year.previousOnlyCategories["交通"])
        assertEquals(-25f, year.categories.single().deltaPercent!!, 0.01f)
        assertEquals(4600L, year.previousTrend.sumOf { it.amountMinor })
    }

    @Test
    fun comparableRangesRespectShortMonthsLeapDaysAndFullHistoricalMonths() {
        val march = LocalDate.of(2024, 3, 31)
        val feb = expenseAt(1, LocalDate.of(2024, 2, 29), 1000, "车站", "交通", "")
        val jan = expenseAt(2, LocalDate.of(2024, 1, 31), 2000, "车站", "交通", "")
        val records = listOf(feb, jan)
        val current = ExpenseAnalytics.compute(records, StatsPeriodType.MONTH, 0, today = march, zone = zone)
        assertEquals(29, current.previousTrend.size)
        assertEquals(1000L, current.previousTotalMinor)
        val history = ExpenseAnalytics.compute(records, StatsPeriodType.MONTH, -1, today = march, zone = zone)
        assertEquals(31, history.previousTrend.size)
        assertEquals(2000L, history.previousTotalMinor)
        val leap = LocalDate.of(2024, 2, 29)
        val prior = listOf(expenseAt(3, leap.minusYears(1), 600, "车站", "交通", ""),
            expenseAt(4, LocalDate.of(2023, 3, 1), 400, "车站", "交通", ""))
        val year = ExpenseAnalytics.compute(prior + feb, StatsPeriodType.YEAR, 0, today = leap, zone = zone)
        assertEquals(600L, year.previousTotalMinor)
        assertEquals(2, year.previousTrend.size)
        assertEquals(400L, year.deltaMinor)
    }

    @Test
    fun newYearWeekIncomeComparesMondayThroughTodayOnly() {
        val today = LocalDate.of(2026, 1, 1)
        val incomes = listOf(0L, -3L, -7L, -6L, -10L).map {
            expenseAt(it + 20, today.plusDays(it), 500, "公司", "工资", "").copy(transactionType = TransactionType.INCOME)
        }
        val week = ExpenseAnalytics.compute(incomes, StatsPeriodType.WEEK, 0, transactionType = TransactionType.INCOME,
            today = today, zone = zone)
        assertEquals(1000L, week.totalMinor)
        assertEquals(1000L, week.previousTotalMinor)
        assertEquals(4, week.previousTrend.size)
        assertEquals(0L, week.deltaMinor)
        val none = ExpenseAnalytics.compute(incomes, StatsPeriodType.WEEK, 0, today = today, zone = zone)
        assertTrue(none.previousTrend.isEmpty())
        assertNull(none.deltaPercent)
    }
}
