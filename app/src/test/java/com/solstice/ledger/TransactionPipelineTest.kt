package com.solstice.ledger

import com.solstice.ledger.core.ai.AgentChatResponse
import com.solstice.ledger.core.ai.DeepSeekToolChatClient
import com.solstice.ledger.core.ai.ExpenseAiAssist
import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ai.ToolCallRequest
import com.solstice.ledger.core.ledger.ExpenseManager
import com.solstice.ledger.core.ledger.ExpenseReminderScheduler
import com.solstice.ledger.core.ledger.NoOpReminderScheduler
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.MergedExpensePayload
import com.solstice.ledger.core.model.PipelineOutcome
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore
import com.solstice.ledger.core.store.toDomain
import com.solstice.ledger.core.store.toEntity
import com.solstice.ledger.feature.autocapture.AgentToolSchemas
import com.solstice.ledger.feature.autocapture.DeepSeekAccountingAgent
import com.solstice.ledger.feature.autocapture.TransactionPipeline
import com.solstice.ledger.service.SmsTransactionReceiver
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

internal object TestExpenseAiAssist : ExpenseAiAssist {
    override suspend fun extractFromScreenshots(images: List<ImagePayload>) = error("测试直接提交截图草稿")

    override suspend fun mergeIntoExpense(
        target: Expense,
        targetEvidences: List<TransactionEvidence>,
        incomingEvidences: List<TransactionEvidence>
    ): MergedExpensePayload = MergedExpensePayload(
        merchant = target.merchant,
        categoryPrimary = target.categoryPrimary,
        categorySecondary = target.categorySecondary,
        items = target.items,
        purchasePlatform = target.purchasePlatform,
        paymentChannel = target.paymentChannel,
        fundingAccount = incomingEvidences.first().fundingAccount,
        orderNo = target.orderNo,
        occurredAt = target.occurredAt
    )
}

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

    private fun pipeline(
        store: LedgerStore,
        clock: () -> Long,
        reminders: ExpenseReminderScheduler = NoOpReminderScheduler,
        reply: suspend (JSONArray) -> AgentChatResponse
    ): TransactionPipeline {
        val client = object : DeepSeekToolChatClient {
            override suspend fun chatWithTools(messages: JSONArray, tools: JSONArray): AgentChatResponse = reply(messages)
        }
        return TransactionPipeline(
            store = store,
            agent = DeepSeekAccountingAgent(client, store, ::defaultSettings),
            settingsProvider = ::defaultSettings,
            reminderScheduler = reminders,
            clock = clock
        )
    }

    private fun tool(name: String, arguments: String = "{}") =
        AgentChatResponse("", listOf(ToolCallRequest(name, name, arguments)))

    private fun createExpense(amountMinor: Long, merchant: String) =
        tool(AgentToolSchemas.TOOL_CREATE_EXPENSE, """{"amount_minor":$amountMinor,"merchant":"$merchant","category_primary":"餐饮"}""")

    private fun userMessage(messages: JSONArray) = JSONObject(messages.getJSONObject(1).getString("content"))

    private fun searchResult(messages: JSONArray): JSONArray =
        JSONObject(messages.getJSONObject(messages.length() - 1).getString("content")).getJSONArray("expenses")

    @Test
    fun `luckin wechat cmb concurrent notifications merge into single enriched expense with 3 evidences`() = runTest {
        val store = InMemoryLedgerStore()
        val reminder = RecordingReminderScheduler()
        val now = 1_700_000_000_000L
        val candidateCounts = mutableListOf<Int>()
        val pipeline = pipeline(store, { now }, reminder) { messages ->
            if (messages.length() == 2) {
                delay(10)
                tool(AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES,
                    """{"amount_min_minor":1890,"amount_max_minor":1890,"keyword":"瑞幸","transaction_type":"EXPENSE"}""")
            } else {
                val candidates = searchResult(messages)
                candidateCounts.add(candidates.length())
                when (val source = userMessage(messages).getString("package_name")) {
                    "com.lucky.luckyclient" -> tool(AgentToolSchemas.TOOL_CREATE_EXPENSE, """
                        {"amount_minor":1890,"merchant":"瑞幸咖啡","category_primary":"餐饮",
                         "items":[{"name":"生椰拿铁","unit_price_minor":1890}]}
                    """.trimIndent())
                    "com.tencent.mm", "cmb.pb" -> {
                        val target = candidates.getJSONObject(0)
                        val sources = target.getJSONArray("existing_source_packages")
                        assertEquals("com.lucky.luckyclient", sources.getString(0))
                        val paymentMethod = if (source == "com.tencent.mm") {
                            "微信支付"
                        } else {
                            assertEquals("com.tencent.mm", sources.getString(1))
                            "招商银行 *1234"
                        }
                        tool(AgentToolSchemas.TOOL_MERGE_INTO_EXPENSE,
                            """{"target_expense_id":${target.getLong("id")},"payment_method":"$paymentMethod"}""")
                    }
                    else -> error("意外通知来源 $source")
                }
            }
        }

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
        assertEquals("招商银行 *1234", exp.fundingAccount)
        assertEquals(3, exp.evidenceCount)
        assertEquals(listOf(0, 1, 1), candidateCounts)
        val evidences = store.getEvidencesForExpense(exp.id).associateBy { it.sourceAppPackage }
        assertEquals(setOf(n1.packageName, n2.packageName, n3.packageName), evidences.keys)
        assertEquals("微信支付", evidences.getValue(n2.packageName).fundingAccount)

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
        val pipeline = pipeline(store, { now }, reminder) { createExpense(3488L, "美团") }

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
        val pipeline = pipeline(store, { now }) { messages ->
            val body = userMessage(messages).getString("body")
            if (messages.length() == 2) {
                when {
                    "支付成功" in body -> tool(AgentToolSchemas.TOOL_CREATE_EXPENSE,
                        """{"amount_minor":1890,"merchant":"瑞幸咖啡","order_no":"ORD20261209001"}""")
                    "ORD20261209001" in body -> tool(AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES,
                        """{"window_hours":2,"keyword":"ORD20261209001"}""")
                    else -> tool(AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES, """{"window_hours":0.0333333333}""")
                }
            } else {
                val candidates = searchResult(messages)
                if ("ORD20261209001" in body) {
                    assertEquals(1, candidates.length())
                    val id = candidates.getJSONObject(0).getLong("id")
                    tool(AgentToolSchemas.TOOL_MERGE_INTO_EXPENSE, """{"target_expense_id":$id}""")
                } else {
                    assertEquals(0, candidates.length())
                    createExpense(1890L, "瑞幸咖啡")
                }
            }
        }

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

        val pipeline = pipeline(store, { now }, reminder) { messages ->
            if (userMessage(messages).getString("package_name") == "com.lucky.luckyclient") {
                createExpense(1890L, "瑞幸咖啡")
            } else {
                val targetId = store.getAllExpenses().single().id
                tool(AgentToolSchemas.TOOL_MERGE_INTO_EXPENSE, """
                    {"target_expense_id":$targetId,"corrected_amount_minor":1000,"currency":"USD",
                     "merchant":"AI强行改名","category_primary":"交通","category_secondary":"打车",
                     "payment_method":"招商银行 *1234","note_append":"AI备注"}
                """.trimIndent())
            }
        }
        val manager = ExpenseManager(store, TestExpenseAiAssist, reminder, clock = { now })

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

        // 用户修改金额、商户、分类与备注，并取消合并提醒。
        now += 10_000L
        val edited = manager.updateExpense(
            expenseId = r1.expenseId,
            amountMinor = 1790L,
            merchant = "请同事喝瑞幸",
            categoryPrimary = "购物",
            categorySecondary = "日用",
            items = listOf(ExpenseItem("生椰拿铁", 1, 1890L)),
            paymentChannel = "",
            fundingAccount = "",
            orderNo = "",
            note = "报销项",
            occurredAt = 1_700_000_000_000L
        )
        assertNotNull(edited)
        assertTrue(edited!!.userLockedFields.containsAll(
            setOf(ExpenseField.AMOUNT, ExpenseField.MERCHANT, ExpenseField.CATEGORY, ExpenseField.NOTE)
        ))
        assertTrue(reminder.cancelled.contains(r1.expenseId))

        // 随后微信通知触发合并，用户锁定字段保留，资金账户得到补全。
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
        assertEquals(1790L, finalExp.amountMinor)
        assertEquals("CNY", finalExp.currency)
        assertEquals("请同事喝瑞幸", finalExp.merchant)
        assertEquals("报销项", finalExp.note)
        assertEquals("购物", finalExp.categoryPrimary)
        assertEquals("日用", finalExp.categorySecondary)
        assertEquals("招商银行 *1234", finalExp.fundingAccount)
    }

    @Test
    fun `same source consecutive purchases and different merchants stay separate while ambiguous bank debit becomes UNCERTAIN`() = runTest {
        val store = InMemoryLedgerStore()
        var now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) { messages ->
            when (val source = userMessage(messages).getString("package_name")) {
                "com.tencent.mm" -> createExpense(1890L, "瑞幸咖啡")
                "com.eg.android.AlipayGphone" -> createExpense(1890L, "麦当劳")
                "com.icbc" -> if (messages.length() == 2) {
                    tool(AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES, """{"keyword":"瑞幸"}""")
                } else {
                    assertEquals(2, searchResult(messages).length())
                    tool(AgentToolSchemas.TOOL_DEFER_TO_USER,
                        """{"suggested_amount_minor":1890,"payment_method":"中国工商银行 *8899"}""")
                }
                else -> error("意外通知来源 $source")
            }
        }
        val manager = ExpenseManager(store, TestExpenseAiAssist, clock = { now })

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
        val now = 1_700_000_000_000L
        var networkDown = true
        val pipeline = pipeline(store, { now }) {
            if (networkDown) throw RecognitionException("网络不可用")
            delay(10)
            createExpense(2500L, "美团")
        }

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
        val outcomes = List(2) { async { pipeline.retryFailedNotification(failedId) } }.awaitAll()
        assertEquals(1, outcomes.count { it is PipelineOutcome.CreatedNew })
        assertEquals(1, outcomes.count { it is PipelineOutcome.FilteredOut })
        assertEquals(0, store.getAllFailedNotifications().size)
        val expense = store.getAllExpenses().single()
        assertEquals("美团", expense.merchant)
        assertEquals(1, expense.evidenceCount)
    }

    @Test
    fun `retry persists SMS source for current and legacy failed rows`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        var networkDown = true
        val pipeline = pipeline(store, { now }) { messages ->
            assertEquals("SMS", userMessage(messages).getString("source_type"))
            if (networkDown) throw RecognitionException("网络不可用")
            createExpense(1500L, "咖啡店")
        }
        val failed = pipeline.processNotification(
            RawNotificationInput(
                SmsTransactionReceiver.SMS_VIRTUAL_PACKAGE, "银行短信", "sms-current", now,
                "95555", "消费15.00元", sourceType = EvidenceSourceType.SMS
            )
        ) as PipelineOutcome.FailedQueued
        val current = store.getFailedNotificationById(failed.failedItemId)!!
        assertEquals("SMS", current.toEntity().sourceType)
        val legacy = current.toEntity().copy(
            id = 0L, notificationKey = "sms-legacy", eventFingerprint = "sms-legacy", sourceType = ""
        ).toDomain()
        val legacyId = store.insertFailedNotification(legacy)

        networkDown = false
        for (failedId in listOf(failed.failedItemId, legacyId)) {
            val created = pipeline.retryFailedNotification(failedId) as PipelineOutcome.CreatedNew
            assertEquals(EvidenceSourceType.SMS, store.getEvidenceById(created.evidenceId)?.sourceType)
            assertNull(store.getFailedNotificationById(failedId))
        }
        assertTrue(store.getAllFailedNotifications().isEmpty())
    }

    @Test
    fun `retry rolls back the expense and evidence when removing the queue item fails`() = runTest {
        val backing = InMemoryLedgerStore()
        val failure = IllegalStateException("清理失败项时写库失败")
        var evidenceId = 0L
        val store = object : LedgerStore by backing {
            override suspend fun insertEvidence(evidence: TransactionEvidence): Long =
                backing.insertEvidence(evidence).also { evidenceId = it }

            override suspend fun deleteFailedNotification(id: Long) {
                backing.deleteFailedNotification(id)
                backing.upsertMemory(MemoryType.MERCHANT_CATEGORY, "美团", "餐饮")
                throw failure
            }
        }
        val now = 1_700_000_000_000L
        val failedId = store.insertFailedNotification(FailedNotificationItem(
            packageName = "com.tencent.mm", appName = "微信", notificationKey = "retry", postTime = now,
            title = "微信支付", body = "向美团付款25.00元", eventFingerprint = "retry",
            errorMessage = "离线", failedAt = now
        ))
        val pipeline = pipeline(store, { now }) { createExpense(2500L, "美团") }

        assertSame(failure, runCatching { pipeline.retryFailedNotification(failedId) }.exceptionOrNull())
        assertTrue(store.getAllExpenses().isEmpty())
        assertTrue(evidenceId > 0)
        assertNull(store.getEvidenceById(evidenceId))
        assertTrue(store.getAllMemories().isEmpty())
        assertTrue(store.observeMemories().first().isEmpty())
        assertEquals(failedId, store.getAllFailedNotifications().single().id)
    }

    @Test
    fun `retrying failed notification 5 minutes later still matches bill from its original postTime`() = runTest {
        val store = InMemoryLedgerStore()
        var now = 1_700_000_000_000L
        var failWechat = true

        val pipeline = pipeline(store, { now }) { messages ->
            val input = userMessage(messages)
            if (input.getString("package_name") == "com.lucky.luckyclient") {
                createExpense(1890L, "瑞幸咖啡")
            } else {
                if (failWechat) throw RecognitionException("电梯断网")
                assertEquals(LedgerTimeFormatters.formatFullDateTime(now - 300_000L), input.getString("event_time"))
                if (messages.length() == 2) {
                    tool(AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES, """{"window_hours":0.0333333333}""")
                } else {
                    val id = searchResult(messages).getJSONObject(0).getLong("id")
                    tool(AgentToolSchemas.TOOL_MERGE_INTO_EXPENSE,
                        """{"target_expense_id":$id,"payment_method":"微信支付"}""")
                }
            }
        }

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
        assertEquals("微信支付", store.getExpenseById(r1.expenseId)!!.fundingAccount)
    }

    @Test
    fun `active screenshot skips MATCH and creates standalone expense directly`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) { createExpense(1890L, "瑞幸咖啡") }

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
            ExpenseItem(name = "打包袋", quantity = 1, unitPriceMinor = null),
            ExpenseItem(name = "优惠券", quantity = 1, unitPriceMinor = -500L)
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
    fun `agent screenshot and note-only edit preserve the discount and clear zero prices`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) {
            tool(AgentToolSchemas.TOOL_CREATE_EXPENSE, """
                {"amount_minor":1500,"merchant":"咖啡店","category_primary":"餐饮","items":[
                 {"name":"咖啡","unit_price_minor":2000},{"name":"优惠券","unit_price_minor":-500},
                 {"name":"赠品","unit_price_minor":0}]}
            """.trimIndent())
        }
        val manager = ExpenseManager(store, TestExpenseAiAssist)
        val created = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "discount", now, "微信支付", "向咖啡店付款15.00元")
        ) as PipelineOutcome.CreatedNew
        val agentExpense = store.getExpenseById(created.expenseId)!!
        val id = pipeline.commitScreenshotExpense(
            amountMinor = 1500, currency = "CNY", merchant = "咖啡店", categoryPrimary = "餐饮",
            items = listOf(ExpenseItem("咖啡", 1, 2000L), ExpenseItem(" 优惠券 ", 0, -500L),
                ExpenseItem("赠品", 1, 0L), ExpenseItem("  ", 1, 200L)),
            occurredAt = 1_700_000_000_000L
        )
        val expected = listOf(ExpenseItem("咖啡", 1, 2000L), ExpenseItem("优惠券", 1, -500L), ExpenseItem("赠品"))
        val expense = store.getExpenseById(id)!!
        assertEquals(expected, agentExpense.items)
        assertEquals(expected, store.getEvidenceById(created.evidenceId)!!.items)
        assertEquals(expected, expense.items)
        assertEquals(expected, store.getEvidencesForExpense(id).single().items)

        manager.updateExpense(
            expenseId = id, amountMinor = expense.amountMinor, merchant = expense.merchant,
            categoryPrimary = expense.categoryPrimary, categorySecondary = expense.categorySecondary,
            items = expense.items, fundingAccount = expense.fundingAccount, orderNo = expense.orderNo,
            note = "出差早餐", occurredAt = expense.occurredAt
        )
        val edited = store.getExpenseById(id)!!
        assertEquals("出差早餐", edited.note)
        assertEquals(expected, edited.items)
        assertEquals(setOf(ExpenseField.NOTE), edited.userLockedFields)
    }

    @Test
    fun `pending create merge and ignore consume each evidence only once`() = runTest {
        val store = InMemoryLedgerStore()
        val aiAssist = object : ExpenseAiAssist by TestExpenseAiAssist {
            override suspend fun mergeIntoExpense(
                target: Expense,
                targetEvidences: List<TransactionEvidence>,
                incomingEvidences: List<TransactionEvidence>
            ): MergedExpensePayload {
                delay(10)
                return TestExpenseAiAssist.mergeIntoExpense(target, targetEvidences, incomingEvidences)
            }
        }
        val now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) {
            tool(AgentToolSchemas.TOOL_DEFER_TO_USER,
                """{"suggested_amount_minor":1890,"merchant":"咖啡店","category_primary":"餐饮"}""")
        }
        val manager = ExpenseManager(store, aiAssist, clock = { now })
        suspend fun enqueue(key: String, postTime: Long, body: String): Long {
            val input = RawNotificationInput("com.tencent.mm", "微信", key, postTime, "微信支付", body)
            return (pipeline.processNotification(input) as PipelineOutcome.PendingReview).evidenceId
        }
        val createId = enqueue("pending-create", now, "咖啡店付款18.90元")
        val mergeId = enqueue("pending-merge", now + 1000L, "咖啡店消费18.90元")
        val ignoredId = enqueue("pending-ignore", now + 2000L, "咖啡店扣款18.90元")
        assertEquals(setOf(createId, mergeId, ignoredId), store.observePendingEvidences().first().map { it.id }.toSet())

        val target = List(2) { async { manager.resolvePendingCreateNew(createId) } }
            .awaitAll().filterNotNull().single()
        assertNull(manager.resolvePendingCreateNew(createId))
        assertEquals(target, store.getAllExpenses().single().id)

        val results = List(2) { async { manager.resolvePendingMerge(mergeId, target) } }.awaitAll()
        assertEquals(target, results.filterNotNull().single().id)
        assertNull(manager.resolvePendingMerge(mergeId, target))
        manager.resolvePendingIgnore(mergeId)
        val merged = store.getEvidenceById(mergeId)!!
        assertEquals(EvidenceMatchStatus.MATCHED, merged.matchStatus)
        assertEquals(target, merged.expenseId)
        assertEquals(2, store.getAllExpenses().single().evidenceCount)

        List(2) { async { manager.resolvePendingIgnore(ignoredId) } }.awaitAll()
        val ignored = store.getEvidenceById(ignoredId)!!
        assertEquals(EvidenceMatchStatus.IGNORED, ignored.matchStatus)
        assertNull(ignored.expenseId)
        assertTrue(store.observePendingEvidences().first().isEmpty())
    }

    @Test
    fun `manual merge moves all evidence to the target and deletes the source`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) { messages ->
            if (userMessage(messages).getString("package_name") == "com.lucky.luckyclient") {
                createExpense(1890L, "瑞幸咖啡")
            } else {
                tool(AgentToolSchemas.TOOL_CREATE_EXPENSE,
                    """{"amount_minor":1890,"merchant":"瑞幸咖啡","payment_method":"招商银行 *1234"}""")
            }
        }
        val manager = ExpenseManager(store, TestExpenseAiAssist, clock = { now })

        val target = pipeline.processNotification(
            RawNotificationInput("com.lucky.luckyclient", "瑞幸咖啡", "merge1", now, "瑞幸咖啡", "生椰拿铁订单支付成功，实付18.90元")
        ) as PipelineOutcome.CreatedNew
        val source = pipeline.processNotification(
            RawNotificationInput("cmb.pb", "招商银行", "merge2", now + 2_000L, "招商银行", "您尾号1234的储蓄卡在财付通-瑞幸消费18.90元")
        ) as PipelineOutcome.CreatedNew

        val merged = manager.mergeTwoExpenses(sourceExpenseId = source.expenseId, targetExpenseId = target.expenseId)
        assertEquals(target.expenseId, merged?.id)
        assertEquals(target.expenseId, store.getAllExpenses().single().id)
        assertNull(store.getExpenseById(source.expenseId))
        assertEquals("招商银行 *1234", merged?.fundingAccount)
        assertEquals(setOf(target.evidenceId, source.evidenceId),
            store.getEvidencesForExpense(target.expenseId).map { it.id }.toSet())
        assertEquals(EvidenceMatchStatus.MATCHED, store.getEvidenceById(source.evidenceId)?.matchStatus)
    }

    @Test
    fun `dedup and prefilter block noise and income while accepting any app matching keywords`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) { messages ->
            when (val body = userMessage(messages).getString("body")) {
                "向肯德基付款35.00元" -> createExpense(3500L, "肯德基")
                "微信支付收款到账100.00元" -> tool(AgentToolSchemas.TOOL_CREATE_EXPENSE,
                    """{"amount_minor":10000,"merchant":"微信","transaction_type":"INCOME"}""")
                "向美团付款100.00元" -> createExpense(10000L, "美团")
                "卡间自己转账支出200.00元" -> tool(AgentToolSchemas.TOOL_IGNORE_EVENT)
                "法棍消费15.00元" -> createExpense(1500L, "社区面包店")
                else -> error("意外的通知原文 $body")
            }
        }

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
