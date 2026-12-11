package com.solstice.ledger

import com.solstice.ledger.core.ai.AgentChatResponse
import com.solstice.ledger.core.ai.DeepSeekToolChatClient
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ai.ToolCallRequest
import com.solstice.ledger.core.ledger.ExpenseManager
import com.solstice.ledger.core.ledger.ExpenseReminderScheduler
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.PipelineOutcome
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore
import com.solstice.ledger.core.store.MemoryLearner
import com.solstice.ledger.core.store.toDomain
import com.solstice.ledger.core.store.toEntity
import com.solstice.ledger.feature.autocapture.AgentToolSchemas
import com.solstice.ledger.feature.autocapture.DeepSeekAccountingAgent
import com.solstice.ledger.feature.autocapture.NotificationDeduplicator
import com.solstice.ledger.feature.autocapture.NotificationPreFilter
import com.solstice.ledger.feature.autocapture.TransactionPipeline
import com.solstice.ledger.service.SmsTransactionReceiver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekAgentAndMemoryTest {

    private class RecordingReminderScheduler : ExpenseReminderScheduler {
        val scheduled = mutableListOf<Pair<Long, Long>>()
        val immediate = mutableListOf<Triple<Long, String, String>>()
        val cancelled = mutableListOf<Long>()

        override fun scheduleReminder(expenseId: Long, delayMillis: Long) {
            scheduled.add(expenseId to delayMillis)
        }

        override fun cancelReminder(expenseId: Long) {
            cancelled.add(expenseId)
        }

        override fun notifyImmediateUpdate(expenseId: Long, title: String, detail: String) {
            immediate.add(Triple(expenseId, title, detail))
        }
    }

    private class ScriptedChatClient(
        private val script: (turnIndex: Int, messages: JSONArray, tools: JSONArray) -> AgentChatResponse
    ) : DeepSeekToolChatClient {
        var calls = 0
        val capturedSystems = mutableListOf<String>()
        val capturedTools = mutableListOf<String>()
        val capturedMessages = mutableListOf<JSONArray>()

        override suspend fun chatWithTools(messages: JSONArray, tools: JSONArray): AgentChatResponse {
            calls++
            capturedSystems.add(messages.getJSONObject(0).getString("content"))
            capturedTools.add(tools.toString())
            capturedMessages.add(JSONArray(messages.toString()))
            return script(calls, messages, tools)
        }
    }

    @Test
    fun `retried bank SMS reaches the agent as SMS and creates evidence with the discount intact`() = runBlocking {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val client = ScriptedChatClient { call, _, _ ->
            if (call == 1) throw RecognitionException("网络不可用")
            val arguments = """
                {"amount_minor":1500,"merchant":"咖啡店","category_primary":"餐饮","items":[
                    {"name":"咖啡","unit_price_minor":2000},
                    {"name":"优惠券","unit_price_minor":-500},
                    {"name":"赠品","unit_price_minor":0}]}
            """.trimIndent()
            AgentChatResponse("", listOf(ToolCallRequest("create", AgentToolSchemas.TOOL_CREATE_EXPENSE, arguments)))
        }
        val agent = DeepSeekAccountingAgent(client, store, { AiSettings() })
        val pipeline = TransactionPipeline(store, agent, { AiSettings() }, clock = { now })
        val input = RawNotificationInput(
            SmsTransactionReceiver.SMS_VIRTUAL_PACKAGE, "银行短信", "sms-1", now, "95555", "消费15.00元",
            sourceType = EvidenceSourceType.SMS
        )
        val failed = pipeline.processNotification(input) as PipelineOutcome.FailedQueued
        val queued = store.getFailedNotificationById(failed.failedItemId)!!
        assertEquals(EvidenceSourceType.SMS, queued.sourceType)
        assertEquals("SMS", queued.toEntity().sourceType)

        val created = pipeline.retryFailedNotification(failed.failedItemId) as PipelineOutcome.CreatedNew
        val retryMessage = client.capturedMessages.last().getJSONObject(1)
        assertEquals("SMS", JSONObject(retryMessage.getString("content")).getString("source_type"))
        val evidence = store.getEvidencesForExpense(created.expenseId).single()
        assertEquals(EvidenceSourceType.SMS, evidence.sourceType)
        val expected = listOf(ExpenseItem("咖啡", 1, 2000L), ExpenseItem("优惠券", 1, -500L), ExpenseItem("赠品"))
        assertEquals(expected, store.getExpenseById(created.expenseId)!!.items)
        assertEquals(expected, evidence.items)
        assertTrue(store.getAllFailedNotifications().isEmpty())
    }

    @Test
    fun `legacy failed SMS uses the virtual package only when the stored source is empty`() {
        val legacy = FailedNotificationItem(
            packageName = "system.sms", appName = "银行短信", notificationKey = "sms", postTime = 1L,
            title = "95555", body = "消费15元", eventFingerprint = "sms", errorMessage = "离线", failedAt = 1L
        ).toEntity().copy(sourceType = "")
        assertEquals(EvidenceSourceType.SMS, legacy.toDomain().sourceType)
        assertEquals(EvidenceSourceType.NOTIFICATION, legacy.copy(packageName = "com.android.mms").toDomain().sourceType)
        assertEquals(EvidenceSourceType.NOTIFICATION, legacy.copy(sourceType = "NOTIFICATION").toDomain().sourceType)
    }

    @Test
    fun `recent expense search fetches sources in one batch and keeps candidates without evidence`() = runBlocking {
        val backing = InMemoryLedgerStore()
        val batches = mutableListOf<List<Long>>()
        val store = object : LedgerStore by backing {
            override suspend fun getEvidencesForExpenses(expenseIds: List<Long>): Map<Long, List<TransactionEvidence>> {
                batches.add(expenseIds)
                return backing.getEvidencesForExpenses(expenseIds)
            }

            override suspend fun getEvidencesForExpense(expenseId: Long): List<TransactionEvidence> =
                error("搜索工具应批量读取候选凭证")
        }
        val now = 1_700_000_000_000L
        val expense = Expense(
            amountMinor = 1500, merchant = "咖啡店", categoryPrimary = "餐饮", categorySecondary = "",
            occurredAt = now, createdAt = now, updatedAt = now, matchWindowExpiresAt = now
        )
        val first = store.insertExpense(expense)
        val second = store.insertExpense(expense.copy(occurredAt = now - 1))
        val evidence = TransactionEvidence(
            expenseId = first, sourceType = EvidenceSourceType.NOTIFICATION, sourceAppPackage = "com.tencent.mm",
            sourceAppName = "微信", eventFingerprint = "wechat", amountMinor = 1500, occurredAt = now,
            receivedAt = now, matchStatus = EvidenceMatchStatus.MATCHED
        )
        store.insertEvidence(evidence)
        store.insertEvidence(evidence.copy(
            sourceType = EvidenceSourceType.SMS, sourceAppPackage = "system.sms", sourceAppName = "银行短信",
            eventFingerprint = "sms", receivedAt = now - 1
        ))
        val client = ScriptedChatClient { turn, _, _ ->
            val call = if (turn == 1) {
                ToolCallRequest("search", AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES, """{"window_hours":2}""")
            } else {
                ToolCallRequest("ignore", AgentToolSchemas.TOOL_IGNORE_EVENT, """{"reason":"测试查询结果"}""")
            }
            AgentChatResponse("", listOf(call))
        }
        DeepSeekAccountingAgent(client, store, { AiSettings() }).decide(
            RawNotificationInput("system.sms", "银行短信", "search", now, "95555", "消费15.00元")
        )

        assertEquals(listOf(listOf(first, second)), batches)
        val toolMessage = client.capturedMessages.last().getJSONObject(3)
        val candidates = JSONObject(toolMessage.getString("content")).getJSONArray("expenses")
        assertEquals(first, candidates.getJSONObject(0).getLong("id"))
        val sources = candidates.getJSONObject(0).getJSONArray("existing_source_packages")
        assertEquals(listOf("system.sms", "com.tencent.mm"), (0 until sources.length()).map { sources.getString(it) })
        assertEquals(second, candidates.getJSONObject(1).getLong("id"))
        assertEquals(0, candidates.getJSONObject(1).getJSONArray("existing_source_packages").length())
    }

    @Test
    fun `agent handles delayed SMS discount correction, respects amount lock, and keeps prefix cache static`() = runBlocking {
        val store = InMemoryLedgerStore()
        val reminders = RecordingReminderScheduler()
        var now = 1_700_000_000_000L

        // 先插入一笔 90 分钟前的商家订单（原价 ¥18.90）
        val origId = store.insertExpense(
            Expense(
                amountMinor = 1890,
                merchant = "瑞幸咖啡",
                categoryPrimary = "餐饮",
                categorySecondary = "饮品",
                purchasePlatform = "微信小程序",
                occurredAt = now,
                createdAt = now,
                updatedAt = now,
                matchWindowExpiresAt = now + 120_000L
            )
        )
        store.upsertMemory(MemoryType.OWN_CARD_LAST4, "1234", "招商银行储蓄卡 *1234", nowMillis = now)

        // 90 分钟后银行短信到达，实际立减扣款 ¥15.90
        now += 90 * 60 * 1000L
        val client = ScriptedChatClient { turn, messages, _ ->
            if (turn == 1) {
                // 第 1 轮并行调用查库与查记忆
                AgentChatResponse(
                    content = "",
                    toolCalls = listOf(
                        ToolCallRequest("c1", AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES, """{"window_hours": 2, "amount_min_minor": 1590, "amount_max_minor": 2400}"""),
                        ToolCallRequest("c2", AgentToolSchemas.TOOL_LOOKUP_MEMORY, """{"merchant_keywords": ["瑞幸"], "card_last4": "1234"}""")
                    )
                )
            } else {
                // 确认第 2 轮已收到两条 tool 返回结果（包含原单与名下银行卡记忆）
                val serialized = messages.toString()
                assertTrue(serialized.contains("瑞幸咖啡"))
                assertTrue(serialized.contains("招商银行储蓄卡 *1234"))
                AgentChatResponse(
                    content = "",
                    toolCalls = listOf(
                        ToolCallRequest(
                            "c3",
                            AgentToolSchemas.TOOL_MERGE_INTO_EXPENSE,
                            """{
                              "target_expense_id": $origId,
                              "payment_method": "招商银行储蓄卡 *1234",
                              "corrected_amount_minor": 1590,
                              "amount_correction_reason": "微信立减金优惠3元",
                              "reason": "90分钟内招行实扣短信匹配瑞幸咖啡订单"
                            }"""
                        )
                    )
                )
            }
        }

        val agent = DeepSeekAccountingAgent(client, store, { AiSettings() })
        val pipeline = TransactionPipeline(store, agent, { AiSettings() }, reminders, { now })

        val smsInput = RawNotificationInput(
            packageName = SmsTransactionReceiver.SMS_VIRTUAL_PACKAGE,
            appName = "银行短信",
            notificationKey = "sms|95555|$now",
            postTime = now,
            title = "95555",
            body = "您尾号1234储蓄卡快捷支付财付通-瑞幸消费人民币15.90元",
            sourceType = EvidenceSourceType.SMS
        )
        val outcome = pipeline.processNotification(smsInput)
        assertTrue(outcome is PipelineOutcome.MatchedExisting)

        val updated = store.getExpenseById(origId)!!
        assertEquals(1590L, updated.amountMinor)
        assertEquals("招商银行储蓄卡 *1234", updated.fundingAccount)
        assertTrue(updated.note.contains("微信立减金优惠3元"))
        assertEquals(1, reminders.immediate.size)
        // 验证跨轮次 system 与 tools 字节级一致（吃满 DeepSeek 磁盘前缀缓存）
        assertEquals(client.capturedSystems[0], client.capturedSystems[1])
        assertEquals(client.capturedTools[0], client.capturedTools[1])

        // 若用户锁定金额后再触发修正，护栏禁止篡改金额
        store.updateExpense(updated.copy(userLockedFields = setOf(ExpenseField.AMOUNT)))
        val lockClient = ScriptedChatClient { _, _, _ ->
            AgentChatResponse(
                content = "",
                toolCalls = listOf(
                    ToolCallRequest(
                        "c4",
                        AgentToolSchemas.TOOL_MERGE_INTO_EXPENSE,
                        """{"target_expense_id": $origId, "corrected_amount_minor": 1200, "reason": "尝试改金额"}"""
                    )
                )
            )
        }
        val lockPipeline = TransactionPipeline(
            store, DeepSeekAccountingAgent(lockClient, store, { AiSettings() }),
            { AiSettings() }, reminders, { now + 5_000L }
        )
        lockPipeline.processNotification(smsInput.copy(notificationKey = "sms|95555|2", body = "尾号1234扣款12.00元"))
        assertEquals(1590L, store.getExpenseById(origId)!!.amountMinor)
    }

    @Test
    fun `agent applies full and partial refunds, ignores internal transfer, and defers on max turns`() = runBlocking {
        val store = InMemoryLedgerStore()
        val reminders = RecordingReminderScheduler()
        val baseTime = 1_700_000_000_000L

        val orderA = store.insertExpense(
            Expense(
                amountMinor = 5900,
                merchant = "淘宝旗舰店",
                categoryPrimary = "购物",
                categorySecondary = "日用",
                occurredAt = baseTime,
                createdAt = baseTime,
                updatedAt = baseTime,
                matchWindowExpiresAt = baseTime + 120_000L
            )
        )
        val orderB = store.insertExpense(
            Expense(
                amountMinor = 5000,
                merchant = "美团外卖",
                categoryPrimary = "餐饮",
                categorySecondary = "外卖",
                occurredAt = baseTime,
                createdAt = baseTime,
                updatedAt = baseTime,
                matchWindowExpiresAt = baseTime + 120_000L
            )
        )

        // 1. 7 天后全额退款冲销 orderA
        val refundTime = baseTime + 7L * 24 * 3600 * 1000
        val fullRefundAgent = DeepSeekAccountingAgent(
            ScriptedChatClient { _, _, _ ->
                AgentChatResponse(
                    "",
                    listOf(
                        ToolCallRequest(
                            "r1",
                            AgentToolSchemas.TOOL_APPLY_REFUND,
                            """{"target_expense_id": $orderA, "refund_amount_minor": 5900, "merchant": "淘宝旗舰店", "reason": "7天内原路全额退款"}"""
                        )
                    )
                )
            },
            store,
            { AiSettings() }
        )
        val p1 = TransactionPipeline(store, fullRefundAgent, { AiSettings() }, reminders, { refundTime })
        val out1 = p1.processNotification(
            RawNotificationInput("com.taobao.taobao", "淘宝", "k1", refundTime, "退款成功", "您购买的商品已原路退回59.00元")
        )
        assertTrue(out1 is PipelineOutcome.RefundApplied && out1.isFullReversal)
        assertTrue(store.getExpenseById(orderA)!!.isRefunded)
        assertFalse(store.getAllExpenses().any { it.id == orderA })
        assertFalse(store.observeExpenses().first().any { it.id == orderA })
        assertTrue(store.observeExpense(orderA).first()!!.isRefunded)
        assertEquals(1, reminders.immediate.size)

        // 2. 部分退款扣减 orderB 净额（5000 - 1500 = 3500）
        val partialRefundAgent = DeepSeekAccountingAgent(
            ScriptedChatClient { _, _, _ ->
                AgentChatResponse(
                    "",
                    listOf(
                        ToolCallRequest(
                            "r2",
                            AgentToolSchemas.TOOL_APPLY_REFUND,
                            """{"target_expense_id": $orderB, "refund_amount_minor": 1500, "merchant": "美团外卖", "reason": "缺菜部分退款15元"}"""
                        )
                    )
                )
            },
            store,
            { AiSettings() }
        )
        val p2 = TransactionPipeline(store, partialRefundAgent, { AiSettings() }, reminders, { refundTime + 10_000L })
        val out2 = p2.processNotification(
            RawNotificationInput("com.sankuai.meituan", "美团", "k2", refundTime + 10_000L, "美团退款", "已退回15.00元至原支付账户")
        )
        assertTrue(out2 is PipelineOutcome.RefundApplied && !out2.isFullReversal)
        assertEquals(3500L, store.getExpenseById(orderB)!!.amountMinor)
        assertEquals(1500L, store.getExpenseById(orderB)!!.refundedAmountMinor)

        // 3. 内部转账 / 信用卡还款静默忽略
        val ignoreAgent = DeepSeekAccountingAgent(
            ScriptedChatClient { _, _, _ ->
                AgentChatResponse(
                    "",
                    listOf(
                        ToolCallRequest(
                            "i1",
                            AgentToolSchemas.TOOL_IGNORE_EVENT,
                            """{"reason_type": "CREDIT_CARD_REPAYMENT", "reason": "本人储蓄卡向本人招行信用卡还款"}"""
                        )
                    )
                )
            },
            store,
            { AiSettings() }
        )
        val p3 = TransactionPipeline(store, ignoreAgent, { AiSettings() }, reminders, { refundTime + 20_000L })
        val out3 = p3.processNotification(
            RawNotificationInput("cmb.pb", "招商银行", "k3", refundTime + 20_000L, "信用卡还款", "您向尾号5678信用卡还款2000.00元成功")
        )
        assertTrue(out3 is PipelineOutcome.IgnoredNonExpense)

        // 4. 超过 3 轮未调终结工具 -> 安全降级进待确认，不丢单
        val loopAgent = DeepSeekAccountingAgent(
            ScriptedChatClient { turn, _, _ ->
                AgentChatResponse(
                    "",
                    listOf(ToolCallRequest("loop_$turn", AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES, """{"window_hours": 2}"""))
                )
            },
            store,
            { AiSettings() },
            maxTurns = 3
        )
        val p4 = TransactionPipeline(store, loopAgent, { AiSettings() }, reminders, { refundTime + 30_000L })
        val out4 = p4.processNotification(
            RawNotificationInput("cmb.pb", "招商银行", "k4", refundTime + 30_000L, "扣款提醒", "您尾号1234储蓄卡消费88.00元")
        )
        assertTrue(out4 is PipelineOutcome.PendingReview)
    }

    @Test
    fun `pre-filter blocks OTP 100 percent locally and deduplicator merges dual-channel SMS`() = runBlocking {
        val settings = AiSettings(listenerEnabled = true, smsDirectListenEnabled = true)

        // 验证码 / 安全码 100% 本地拦截（哪怕含金额字样）
        val otp = RawNotificationInput(
            packageName = SmsTransactionReceiver.SMS_VIRTUAL_PACKAGE,
            appName = "银行短信",
            notificationKey = "sms|1",
            postTime = 1_700_000_000_000L,
            title = "95555",
            body = "您正在支付188.00元，验证码382910，切勿泄露给他人。",
            sourceType = EvidenceSourceType.SMS
        )
        assertFalse(NotificationPreFilter.evaluate(otp, settings).allowed)

        // 退款短信放行进入 Agent
        val refundSms = RawNotificationInput(
            packageName = SmsTransactionReceiver.SMS_VIRTUAL_PACKAGE,
            appName = "银行短信",
            notificationKey = "sms|2",
            postTime = 1_700_000_000_000L,
            title = "95555",
            body = "您尾号1234储蓄卡收到退款人民币59.00元，已原路退回。",
            sourceType = EvidenceSourceType.SMS
        )
        assertTrue(NotificationPreFilter.evaluate(refundSms, settings).allowed)

        // 双通道短信去重：同一条银行短信先到短信通知栏，2 秒后到原生 SMS 广播 -> 第 2 次直接去重
        val store = InMemoryLedgerStore()
        val dedup = NotificationDeduplicator(store)
        val t0 = 1_700_000_000_000L
        val smsBody = "【招商银行】您尾号1234储蓄卡快捷支付消费18.90元"

        val viaNotif = RawNotificationInput(
            packageName = "com.android.mms",
            appName = "短信",
            notificationKey = "0|com.android.mms|1",
            postTime = t0,
            title = "招商银行",
            body = smsBody,
            sourceType = EvidenceSourceType.NOTIFICATION
        )
        val viaBroadcast = RawNotificationInput(
            packageName = SmsTransactionReceiver.SMS_VIRTUAL_PACKAGE,
            appName = "银行短信",
            notificationKey = "sms|95555|${t0 + 1500}",
            postTime = t0 + 1500,
            title = "95555",
            body = smsBody,
            sourceType = EvidenceSourceType.SMS
        )

        assertFalse(dedup.checkAndRecord(viaNotif, t0).isDuplicateOrNoise)
        assertTrue(dedup.checkAndRecord(viaBroadcast, t0 + 2_000L).isDuplicateOrNoise)
    }

    @Test
    fun `memory learner silently captures merchant category, alias and own card last4`() = runBlocking {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val expId = store.insertExpense(
            Expense(
                amountMinor = 1890,
                merchant = "财付通-瑞幸",
                categoryPrimary = "其他",
                categorySecondary = "",
                occurredAt = now,
                createdAt = now,
                updatedAt = now,
                matchWindowExpiresAt = now + 120_000L
            )
        )
        val manager = ExpenseManager(store, TestExpenseAiAssist, clock = { now + 5_000L })
        manager.updateExpense(
            expenseId = expId,
            amountMinor = 1890,
            merchant = "瑞幸咖啡",
            categoryPrimary = "餐饮",
            categorySecondary = "饮品",
            items = emptyList(),
            purchasePlatform = "微信小程序",
            fundingAccount = "招商银行储蓄卡 *1234",
            orderNo = "",
            note = "",
            occurredAt = now
        )

        val mems = store.getAllMemories()
        assertTrue(mems.any { it.type == MemoryType.MERCHANT_CATEGORY && it.matchKey == "瑞幸咖啡" && it.valuePrimary == "餐饮" && it.valueSecondary == "饮品" })
        assertTrue(mems.any { it.type == MemoryType.MERCHANT_ALIAS && it.matchKey == "财付通-瑞幸" && it.valuePrimary == "瑞幸咖啡" })
        assertTrue(mems.any { it.type == MemoryType.OWN_CARD_LAST4 && it.matchKey == "1234" && it.valuePrimary == "招商银行储蓄卡 *1234" })
        assertEquals("8899", MemoryLearner.extractCardLast4("工商银行信用卡 8899"))
    }
}
