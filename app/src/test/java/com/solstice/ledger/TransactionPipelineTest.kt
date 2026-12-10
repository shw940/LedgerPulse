package com.solstice.ledger

import com.solstice.ledger.domain.capture.AppCatalog
import com.solstice.ledger.domain.management.ExpenseManager
import com.solstice.ledger.domain.matching.ExpenseReminderScheduler
import com.solstice.ledger.domain.matching.PipelineOutcome
import com.solstice.ledger.domain.matching.TransactionPipeline
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.model.CandidateExpenseContext
import com.solstice.ledger.domain.model.EvidenceMatchStatus
import com.solstice.ledger.domain.model.EvidenceSourceType
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExpenseField
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.ExpenseItemCodec
import com.solstice.ledger.domain.model.ExtractedTransaction
import com.solstice.ledger.domain.model.MatchDecision
import com.solstice.ledger.domain.model.MergedExpensePayload
import com.solstice.ledger.domain.model.RawNotificationInput
import com.solstice.ledger.domain.model.TransactionEvidence
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.recognition.RecognitionException
import com.solstice.ledger.domain.recognition.TransactionRecognizer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionPipelineTest {

    private class RecordingReminderScheduler : ExpenseReminderScheduler {
        val scheduled = mutableListOf<Pair<Long, Long>>()
        val cancelled = mutableListOf<Long>()

        override fun scheduleReminder(expenseId: Long, delayMillis: Long) {
            scheduled.add(expenseId to delayMillis)
        }

        override fun cancelReminder(expenseId: Long) {
            cancelled.add(expenseId)
        }
    }

    private fun defaultSettings() = AiSettings(
        listenerEnabled = true
    )

    @Test
    fun `luckin wechat cmb concurrent notifications merge into single enriched expense with 3 evidences`() = runTest {
        val store = InMemoryLedgerStore()
        val reminder = RecordingReminderScheduler()
        var now = 1_700_000_000_000L

        // 给提取加轻微随机延迟模拟真实网络并发，验证并行提取 + Mutex 串行落库零竞态
        val delegate = FakeTransactionRecognizer()
        val delayedRecognizer = object : TransactionRecognizer by delegate {
            override suspend fun extractFromNotification(input: RawNotificationInput): ExtractedTransaction {
                delay(if (input.packageName == "com.lucky.luckyclient") 10L else 30L)
                return delegate.extractFromNotification(input)
            }
        }

        val pipeline = TransactionPipeline(
            store = store,
            recognizer = delayedRecognizer,
            settingsProvider = { defaultSettings() },
            reminderScheduler = reminder,
            clock = { now }
        )

        val n1 = RawNotificationInput(
            packageName = "com.lucky.luckyclient",
            appName = "瑞幸咖啡",
            notificationKey = "k1",
            postTime = now,
            title = "瑞幸咖啡",
            body = "生椰拿铁订单支付成功，实付18.90元"
        )
        val n2 = RawNotificationInput(
            packageName = "com.tencent.mm",
            appName = "微信",
            notificationKey = "k2",
            postTime = now + 1_000L,
            title = "微信支付",
            body = "向瑞幸咖啡付款18.90元"
        )
        val n3 = RawNotificationInput(
            packageName = "cmb.pb",
            appName = "招商银行",
            notificationKey = "k3",
            postTime = now + 4_000L,
            title = "招商银行",
            body = "您尾号1234的储蓄卡在财付通-瑞幸消费18.90元"
        )

        val results = listOf(
            async { pipeline.processNotification(n1) },
            async { pipeline.processNotification(n2) },
            async { pipeline.processNotification(n3) }
        ).awaitAll()

        assertEquals(1, results.count { it is PipelineOutcome.CreatedNew })
        assertEquals(2, results.count { it is PipelineOutcome.MatchedExisting })

        val expenses = store.getAllExpenses()
        assertEquals(1, expenses.size)
        val exp = expenses.first()
        assertEquals(1890L, exp.amountMinor)
        assertEquals("瑞幸咖啡", exp.merchant)
        assertEquals("餐饮", exp.categoryPrimary)
        assertEquals("", exp.categorySecondary)
        assertEquals(listOf(ExpenseItem("生椰拿铁", 1, 1890L)), exp.items)
        assertEquals("微信支付", exp.paymentChannel)
        assertEquals("招商银行 *1234", exp.fundingAccount)
        assertEquals(3, exp.evidenceCount)

        // 合并后才调度提醒（在真实 AndroidReminderScheduler 中按 expenseId 去重仅发 1 次）
        assertTrue(reminder.scheduled.isNotEmpty())
        assertTrue(reminder.scheduled.all { it.first == exp.id })
        assertTrue(reminder.scheduled.all { it.second <= 120_000L })
    }

    @Test
    fun `single unmerged expense does not schedule merge reminder`() = runTest {
        val store = InMemoryLedgerStore()
        val reminder = RecordingReminderScheduler()
        val now = 1_700_000_000_000L
        val pipeline = TransactionPipeline(
            store = store,
            recognizer = FakeTransactionRecognizer(),
            settingsProvider = { defaultSettings() },
            reminderScheduler = reminder,
            clock = { now }
        )

        val res = pipeline.processNotification(
            RawNotificationInput("com.sankuai.meituan", "美团", "single_1", now, "美团", "向美团付款34.88元")
        )
        assertTrue(res is PipelineOutcome.CreatedNew)
        // 未发生合并时绝不调度提醒
        assertEquals(0, reminder.scheduled.size)
    }

    @Test
    fun `two minute window blocks auto match after expiry while strong orderNo still matches`() = runTest {
        val store = InMemoryLedgerStore()
        var now = 1_700_000_000_000L
        val pipeline = TransactionPipeline(
            store = store,
            recognizer = FakeTransactionRecognizer(),
            settingsProvider = { defaultSettings() },
            clock = { now }
        )

        val r1 = pipeline.processNotification(
            RawNotificationInput(
                packageName = "com.lucky.luckyclient",
                appName = "瑞幸咖啡",
                notificationKey = "w1",
                postTime = now,
                title = "瑞幸咖啡",
                body = "生椰拿铁订单支付成功，实付18.90元，订单号ORD20261209001"
            )
        )
        assertTrue(r1 is PipelineOutcome.CreatedNew)

        // 超过 2 分钟（121 秒后），无订单号通知不再允许自动 MATCH -> 新建账单
        now += 121_000L
        val r2 = pipeline.processNotification(
            RawNotificationInput(
                packageName = "com.tencent.mm",
                appName = "微信",
                notificationKey = "w2",
                postTime = now,
                title = "微信支付",
                body = "向瑞幸咖啡付款18.90元"
            )
        )
        assertTrue(r2 is PipelineOutcome.CreatedNew)
        assertEquals(2, store.getAllExpenses().size)

        // 超过 2 分钟但带相同可靠订单号 -> 仍可精确关联第一笔账单
        now += 60_000L
        val r3 = pipeline.processNotification(
            RawNotificationInput(
                packageName = "cmb.pb",
                appName = "招商银行",
                notificationKey = "w3",
                postTime = now,
                title = "招商银行",
                body = "尾号1234储蓄卡消费18.90元，订单号ORD20261209001"
            )
        )
        assertTrue(r3 is PipelineOutcome.MatchedExisting)
        assertEquals((r1 as PipelineOutcome.CreatedNew).expenseId, (r3 as PipelineOutcome.MatchedExisting).expenseId)
    }

    @Test
    fun `local guard blocks AI from mutating amount currency or user locked fields and cancels reminder on edit`() = runTest {
        val store = InMemoryLedgerStore()
        val reminder = RecordingReminderScheduler()
        var now = 1_700_000_000_000L

        val baseDelegate = FakeTransactionRecognizer()
        val aggressiveAi = object : TransactionRecognizer by baseDelegate {
            override suspend fun decideMatch(
                newEvidence: TransactionEvidence,
                candidates: List<CandidateExpenseContext>
            ): MatchDecision {
                val target = candidates.first().expense
                // 模拟 AI 试图覆盖用户修改过的商户名，但正常补充支付渠道
                return MatchDecision.Match(
                    targetExpenseId = target.id,
                    mergedExpense = MergedExpensePayload(
                        merchant = "AI强行改名",
                        categoryPrimary = "购物",
                        categorySecondary = "日用",
                        items = listOf(ExpenseItem("拿铁", 1, 1890L)),
                        paymentChannel = "微信支付",
                        fundingAccount = "招商银行 *1234",
                        orderNo = "ORD999",
                        occurredAt = target.occurredAt
                    ),
                    reason = "测试守卫"
                )
            }
        }

        val pipeline = TransactionPipeline(
            store = store,
            recognizer = aggressiveAi,
            settingsProvider = { defaultSettings() },
            reminderScheduler = reminder,
            clock = { now }
        )
        val manager = ExpenseManager(store, aggressiveAi, reminder, clock = { now })

        val r1 = pipeline.processNotification(
            RawNotificationInput(
                packageName = "com.lucky.luckyclient",
                appName = "瑞幸咖啡",
                notificationKey = "g1",
                postTime = now,
                title = "瑞幸咖啡",
                body = "生椰拿铁订单支付成功，实付18.90元"
            )
        ) as PipelineOutcome.CreatedNew

        // 用户在 10 秒后手动修改了商户名与备注 -> 自动锁定 MERCHANT & NOTE，并静默取消 2 分钟提醒
        now += 10_000L
        val edited = manager.updateExpense(
            expenseId = r1.expenseId,
            amountMinor = 1890L,
            merchant = "请同事喝瑞幸",
            categoryPrimary = "餐饮",
            categorySecondary = "饮品",
            items = listOf(ExpenseItem("生椰拿铁", 1, 1890L)),
            paymentChannel = "",
            fundingAccount = "",
            orderNo = "",
            note = "报销项",
            occurredAt = 1_700_000_000_000L
        )
        assertNotNull(edited)
        assertTrue(ExpenseField.MERCHANT in edited!!.userLockedFields)
        assertTrue(reminder.cancelled.contains(r1.expenseId))

        // 随后微信通知到达触发 MATCH -> 锁定商户名绝不被覆盖，未锁定支付渠道/资金账户正常补全
        now += 5_000L
        val r2 = pipeline.processNotification(
            RawNotificationInput(
                packageName = "com.tencent.mm",
                appName = "微信",
                notificationKey = "g2",
                postTime = now,
                title = "微信支付",
                body = "向瑞幸咖啡付款18.90元"
            )
        )
        assertTrue(r2 is PipelineOutcome.MatchedExisting)
        val finalExp = store.getExpenseById(r1.expenseId)!!
        assertEquals(1890L, finalExp.amountMinor)
        assertEquals("CNY", finalExp.currency)
        assertEquals("请同事喝瑞幸", finalExp.merchant)
        assertEquals("报销项", finalExp.note)
        assertEquals("微信支付", finalExp.paymentChannel)
        assertEquals("招商银行 *1234", finalExp.fundingAccount)
    }

    @Test
    fun `same source consecutive purchases and different merchants stay separate while ambiguous bank debit becomes UNCERTAIN`() = runTest {
        val store = InMemoryLedgerStore()
        var now = 1_700_000_000_000L
        val pipeline = TransactionPipeline(
            store = store,
            recognizer = FakeTransactionRecognizer(),
            settingsProvider = { defaultSettings() },
            clock = { now }
        )
        val manager = ExpenseManager(store, FakeTransactionRecognizer(), clock = { now })

        // 场景二：微信 45 秒内连续两笔相同金额瑞幸 -> 2 笔独立账单（且去重器不能误杀 45 秒后通知）
        val s2a = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "k_dup1", now, "微信支付", "向瑞幸咖啡付款18.90元")
        )
        now += 45_000L
        val s2b = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "k_dup2", now, "微信支付", "向瑞幸咖啡付款18.90元")
        )
        assertTrue(s2a is PipelineOutcome.CreatedNew)
        assertTrue(s2b is PipelineOutcome.CreatedNew)
        assertEquals(2, store.getAllExpenses().size)

        // 场景三：同金额但商户不同（支付宝 · 麦当劳 18.90） -> 独立新账单
        now += 5_000L
        val s3 = pipeline.processNotification(
            RawNotificationInput("com.eg.android.AlipayGphone", "支付宝", "k_mcd", now, "支付宝", "向麦当劳付款18.90元")
        )
        assertTrue(s3 is PipelineOutcome.CreatedNew)
        assertEquals(3, store.getAllExpenses().size)

        // UNCERTAIN：工行纯金额扣款无商户无渠道指向 -> 存入待确认箱（expenseId == null，不计入总账单数）
        now += 4_000L
        val unc = pipeline.processNotification(
            RawNotificationInput("com.icbc", "中国工商银行", "k_icbc", now, "动账提醒", "您尾号8899的储蓄卡消费18.90元")
        )
        assertTrue(unc is PipelineOutcome.PendingReview)
        val pendingEv = store.getEvidenceById((unc as PipelineOutcome.PendingReview).evidenceId)!!
        assertNull(pendingEv.expenseId)
        assertEquals(EvidenceMatchStatus.PENDING_REVIEW, pendingEv.matchStatus)
        assertEquals(3, store.getAllExpenses().size)

        // 用户在待确认箱点击合并到第一笔瑞幸账单
        val firstId = (s2a as PipelineOutcome.CreatedNew).expenseId
        val merged = manager.resolvePendingMerge(pendingEv.id, firstId)
        assertNotNull(merged)
        assertEquals("中国工商银行 *8899", merged!!.fundingAccount)
        assertEquals(2, store.getEvidencesForExpense(firstId).size)
    }

    @Test
    fun `ai failure queues notification for manual retry and purges raw text once succeeded`() = runTest {
        val store = InMemoryLedgerStore()
        var now = 1_700_000_000_000L
        var networkDown = true

        val delegate = FakeTransactionRecognizer()
        val flakyRecognizer = object : TransactionRecognizer by delegate {
            override suspend fun extractFromNotification(input: RawNotificationInput): ExtractedTransaction {
                if (networkDown) throw RecognitionException("网络不可用")
                return delegate.extractFromNotification(input)
            }
        }

        val pipeline = TransactionPipeline(
            store = store,
            recognizer = flakyRecognizer,
            settingsProvider = { defaultSettings() },
            clock = { now }
        )

        // 断网期间收到通知 -> 进入 failed_notifications 队列
        val failedOutcome = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "k_net", now, "微信支付", "向美团付款25.00元")
        )
        assertTrue(failedOutcome is PipelineOutcome.FailedQueued)
        assertEquals(1, store.getAllFailedNotifications().size)
        assertEquals(0, store.getAllExpenses().size)

        // 恢复网络，用户点击重新上传 -> 入账成功且暂存原文被物理删除
        networkDown = false
        val failedId = (failedOutcome as PipelineOutcome.FailedQueued).failedItemId
        val retryOutcome = pipeline.retryFailedNotification(failedId)
        assertTrue(retryOutcome is PipelineOutcome.CreatedNew)
        assertEquals(0, store.getAllFailedNotifications().size)
        assertEquals(1, store.getAllExpenses().size)
        assertEquals("美团", store.getAllExpenses().first().merchant)
    }

    @Test
    fun `retrying failed notification 5 minutes later still matches bill from its original postTime`() = runTest {
        val store = InMemoryLedgerStore()
        var now = 1_700_000_000_000L
        var failWechat = true

        val delegate = FakeTransactionRecognizer()
        val flaky = object : TransactionRecognizer by delegate {
            override suspend fun extractFromNotification(input: RawNotificationInput): ExtractedTransaction {
                if (failWechat && input.packageName == "com.tencent.mm") {
                    throw RecognitionException("电梯断网")
                }
                return delegate.extractFromNotification(input)
            }
        }

        val pipeline = TransactionPipeline(
            store = store,
            recognizer = flaky,
            settingsProvider = { defaultSettings() },
            clock = { now }
        )

        // 12:30:01 瑞幸通知正常入账
        val r1 = pipeline.processNotification(
            RawNotificationInput("com.lucky.luckyclient", "瑞幸咖啡", "rt1", now, "瑞幸咖啡", "生椰拿铁订单支付成功，实付18.90元")
        ) as PipelineOutcome.CreatedNew

        // 12:30:03 微信通知到达但断网失败入队
        now += 2_000L
        val failed = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "rt2", now, "微信支付", "向瑞幸咖啡付款18.90元")
        ) as PipelineOutcome.FailedQueued

        // 5 分钟后（12:35:03）恢复网络点重试 -> 仍按原 postTime 匹配到 12:30:01 账单合并
        now += 300_000L
        failWechat = false
        val retried = pipeline.retryFailedNotification(failed.failedItemId)
        assertTrue(retried is PipelineOutcome.MatchedExisting)
        assertEquals(r1.expenseId, (retried as PipelineOutcome.MatchedExisting).expenseId)
        assertEquals(1, store.getAllExpenses().size)
        assertEquals("微信支付", store.getExpenseById(r1.expenseId)!!.paymentChannel)
    }

    @Test
    fun `active screenshot skips MATCH and creates standalone expense directly`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val pipeline = TransactionPipeline(
            store = store,
            recognizer = FakeTransactionRecognizer(),
            settingsProvider = { defaultSettings() },
            clock = { now }
        )

        pipeline.processNotification(
            RawNotificationInput("com.lucky.luckyclient", "瑞幸咖啡", "sc1", now, "瑞幸咖啡", "生椰拿铁订单支付成功，实付18.90元")
        )
        assertEquals(1, store.getAllExpenses().size)

        // 主动截图同样是瑞幸 18.90 -> 按约定直接新建独立账单，不触发 MATCH
        val screenshotExpenseId = pipeline.commitScreenshotExpense(
            amountMinor = 1890L,
            currency = "CNY",
            merchant = "瑞幸咖啡",
            categoryPrimary = "餐饮",
            categorySecondary = "饮品",
            items = listOf(
                ExpenseItem("双人烧烤套餐", 1, 6800L),
                ExpenseItem("冰可乐", 2, 400L)
            ),
            paymentChannel = "微信支付",
            fundingAccount = "",
            orderNo = "",
            note = "",
            occurredAt = now + 5_000L
        )
        assertEquals(2, store.getAllExpenses().size)
        val screenshotEv = store.getEvidencesForExpense(screenshotExpenseId).single()
        assertEquals(EvidenceSourceType.SCREENSHOT, screenshotEv.sourceType)
        assertEquals(2, screenshotEv.items.size)
        assertEquals(6800L, screenshotEv.items[0].unitPriceMinor)
        assertEquals(2, screenshotEv.items[1].quantity)
    }

    @Test
    fun `expense item codec round trips arrays, supports combo item and stays backward compatible with legacy strings`() {
        val items = listOf(
            ExpenseItem(name = "招牌双人套餐（含主食+小吃+饮品）", quantity = 1, unitPriceMinor = 3488L),
            ExpenseItem(name = "加料卤蛋", quantity = 2, unitPriceMinor = 200L),
            ExpenseItem(name = "打包袋", quantity = 1, unitPriceMinor = null)
        )
        val json = ExpenseItemCodec.toJson(items)
        val decoded = ExpenseItemCodec.fromJson(json)
        assertEquals(items, decoded)
        assertEquals("招牌双人套餐（含主食+小吃+饮品） 等4件", ExpenseItemCodec.formatCompactSummary(decoded))

        // 兼容旧版单字符串数据库字段
        val legacy = ExpenseItemCodec.fromJson("生椰拿铁")
        assertEquals(listOf(ExpenseItem("生椰拿铁", 1, null)), legacy)
        assertEquals("生椰拿铁", ExpenseItemCodec.formatCompactSummary(legacy))
    }

    @Test
    fun `split evidence recomputes original expense and manual merge consolidates two expenses`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val recognizer = FakeTransactionRecognizer()
        val pipeline = TransactionPipeline(
            store = store,
            recognizer = recognizer,
            settingsProvider = { defaultSettings() },
            clock = { now }
        )
        val manager = ExpenseManager(store, recognizer, clock = { now })

        val r1 = pipeline.processNotification(
            RawNotificationInput("com.lucky.luckyclient", "瑞幸咖啡", "sp1", now, "瑞幸咖啡", "生椰拿铁订单支付成功，实付18.90元")
        ) as PipelineOutcome.CreatedNew
        val r2 = pipeline.processNotification(
            RawNotificationInput("cmb.pb", "招商银行", "sp2", now + 2_000L, "招商银行", "您尾号1234的储蓄卡在财付通-瑞幸消费18.90元")
        ) as PipelineOutcome.MatchedExisting

        assertEquals("招商银行 *1234", store.getExpenseById(r1.expenseId)!!.fundingAccount)

        // 拆分出招行凭证 -> 原账单重算不再保留招行尾号，同时产生新账单
        val splitNewId = manager.splitEvidenceToNewExpense(r2.evidenceId)
        assertNotNull(splitNewId)
        assertEquals(2, store.getAllExpenses().size)
        assertEquals("", store.getExpenseById(r1.expenseId)!!.fundingAccount)
        assertEquals("招商银行 *1234", store.getExpenseById(splitNewId!!)!!.fundingAccount)

        // 手动合并兜底 -> 把拆出的账单再合回原账单
        val remerged = manager.mergeTwoExpenses(sourceExpenseId = splitNewId, targetExpenseId = r1.expenseId)
        assertNotNull(remerged)
        assertEquals(1, store.getAllExpenses().size)
        assertEquals("招商银行 *1234", remerged!!.fundingAccount)
        assertEquals(2, store.getEvidencesForExpense(r1.expenseId).size)
    }

    @Test
    fun `dedup and prefilter block noise and income while accepting any app matching keywords`() = runTest {
        val store = InMemoryLedgerStore()
        val settings = defaultSettings()
        val now = 1_700_000_000_000L
        val pipeline = TransactionPipeline(
            store = store,
            recognizer = FakeTransactionRecognizer(),
            settingsProvider = { settings },
            clock = { now }
        )

        // 1. 群组摘要通知被去重拦截
        val group = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "g_sum", now, "微信", "付款18.90元", isGroupSummary = true)
        )
        assertTrue(group is PipelineOutcome.Deduplicated)

        // 2. 精确重复重推被拦截
        val ok = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "exact_1", now, "微信支付", "向肯德基付款35.00元")
        )
        val exactDup = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "exact_1", now, "微信支付", "向肯德基付款35.00元")
        )
        assertTrue(ok is PipelineOutcome.CreatedNew)
        assertTrue(exactDup is PipelineOutcome.Deduplicated)

        // 3. 收入/收款通知支持自动识别为 INCOME，且不与同金额支出误合并
        val income = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "inc_1", now, "微信支付", "微信支付收款到账100.00元")
        )
        assertTrue(income is PipelineOutcome.CreatedNew)
        val incomeRecord = store.getExpenseById((income as PipelineOutcome.CreatedNew).expenseId)
        assertNotNull(incomeRecord)
        assertEquals(TransactionType.INCOME, incomeRecord!!.transactionType)

        // 同金额 100.00 元支出不会与上面 100.00 元收入误合并
        val sameAmountExpense = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "exp_100", now + 2_000L, "微信支付", "向美团付款100.00元")
        )
        assertTrue(sameAmountExpense is PipelineOutcome.CreatedNew)

        // 自己转账等非有效收支被忽略
        val ignoredSelf = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "self_1", now, "银行通知", "卡间自己转账支出200.00元")
        )
        assertTrue(ignoredSelf is PipelineOutcome.IgnoredNonExpense)

        // 4. 验证码与无交易关键词通知被过滤
        val otp = pipeline.processNotification(
            RawNotificationInput("com.android.mms", "短信", "otp_1", now, "银行短信", "您的付款验证码为123456，金额15.00元")
        )
        assertTrue(otp is PipelineOutcome.FilteredOut)

        // 5. 默认全应用关键词模式：任意未收录小众 App 命中金额与交易词直接放行
        val nicheInput = RawNotificationInput("com.example.bakery", "社区面包店", "bk_1", now, "支付成功", "法棍消费15.00元")
        val allowed = pipeline.processNotification(nicheInput)
        assertTrue(allowed is PipelineOutcome.CreatedNew)
    }
}
