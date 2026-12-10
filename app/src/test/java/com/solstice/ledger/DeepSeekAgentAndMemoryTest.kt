package com.solstice.ledger

import com.solstice.ledger.data.repository.LedgerStore
import com.solstice.ledger.domain.agent.AgentChatResponse
import com.solstice.ledger.domain.agent.AgentToolSchemas
import com.solstice.ledger.domain.agent.DeepSeekAccountingAgent
import com.solstice.ledger.domain.agent.DeepSeekToolChatClient
import com.solstice.ledger.domain.agent.ToolCallRequest
import com.solstice.ledger.domain.capture.NotificationDeduplicator
import com.solstice.ledger.domain.capture.NotificationPreFilter
import com.solstice.ledger.domain.management.ExpenseManager
import com.solstice.ledger.domain.matching.ExpenseReminderScheduler
import com.solstice.ledger.domain.matching.PipelineOutcome
import com.solstice.ledger.domain.matching.TransactionPipeline
import com.solstice.ledger.domain.memory.MemoryLearner
import com.solstice.ledger.domain.model.AiEndpointConfig
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.model.CandidateExpenseContext
import com.solstice.ledger.domain.model.EvidenceMatchStatus
import com.solstice.ledger.domain.model.EvidenceSourceType
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExpenseField
import com.solstice.ledger.domain.model.ExtractedTransaction
import com.solstice.ledger.domain.model.FailedNotificationItem
import com.solstice.ledger.domain.model.MatchDecision
import com.solstice.ledger.domain.model.MemoryType
import com.solstice.ledger.domain.model.MergedExpensePayload
import com.solstice.ledger.domain.model.RawNotificationInput
import com.solstice.ledger.domain.model.TransactionEvidence
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.model.UserMemory
import com.solstice.ledger.domain.recognition.ImagePayload
import com.solstice.ledger.domain.recognition.TransactionRecognizer
import com.solstice.ledger.service.SmsTransactionReceiver
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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

    private class InMemoryAgentStore : LedgerStore {
        private var nextExpId = 1L
        private var nextEvId = 1L
        private var nextFailId = 1L
        private var nextMemId = 1L

        val expenses = mutableMapOf<Long, Expense>()
        val evidences = mutableMapOf<Long, TransactionEvidence>()
        val dedups = mutableListOf<Triple<String, String, Long>>()
        val failed = mutableMapOf<Long, FailedNotificationItem>()
        val memories = mutableMapOf<Long, UserMemory>()
        private val memFlow = MutableStateFlow<List<UserMemory>>(emptyList())

        override fun observeExpenses(): Flow<List<Expense>> = MutableStateFlow(expenses.values.filter { !it.isRefunded })
        override fun observeExpense(id: Long): Flow<Expense?> = MutableStateFlow(expenses[id])
        override fun observeEvidencesForExpense(expenseId: Long): Flow<List<TransactionEvidence>> =
            MutableStateFlow(evidences.values.filter { it.expenseId == expenseId })
        override fun observePendingEvidences(): Flow<List<TransactionEvidence>> =
            MutableStateFlow(evidences.values.filter { it.matchStatus == EvidenceMatchStatus.PENDING_REVIEW })
        override fun observeFailedNotifications(): Flow<List<FailedNotificationItem>> =
            MutableStateFlow(failed.values.toList())

        override suspend fun insertExpense(expense: Expense): Long {
            val id = nextExpId++
            expenses[id] = expense.copy(id = id)
            return id
        }

        override suspend fun updateExpense(expense: Expense) {
            expenses[expense.id] = expense
        }

        override suspend fun deleteExpense(id: Long) {
            expenses.remove(id)
            evidences.entries.removeAll { it.value.expenseId == id }
        }

        override suspend fun getExpenseById(id: Long): Expense? = expenses[id]
        override suspend fun getExpensesByIds(ids: List<Long>): List<Expense> = ids.mapNotNull { expenses[it] }
        override suspend fun getAllExpenses(): List<Expense> = expenses.values.filter { !it.isRefunded }

        override suspend fun findActiveWindowCandidates(currency: String, amountMinor: Long, nowMillis: Long): List<Expense> =
            expenses.values.filter {
                !it.isRefunded && it.currency == currency && it.amountMinor == amountMinor &&
                    it.matchWindowExpiresAt >= nowMillis
            }

        override suspend fun findExpensesByOrderNo(orderNo: String): List<Expense> =
            expenses.values.filter { !it.isRefunded && it.orderNo == orderNo && orderNo.isNotBlank() }

        override suspend fun searchRecentExpenses(
            sinceMillis: Long,
            untilMillis: Long,
            amountMin: Long?,
            amountMax: Long?,
            keyword: String,
            transactionType: TransactionType?,
            limit: Int
        ): List<Expense> = expenses.values
            .filter { exp ->
                !exp.isRefunded &&
                    exp.occurredAt in sinceMillis..untilMillis &&
                    (amountMin == null || exp.amountMinor >= amountMin) &&
                    (amountMax == null || exp.amountMinor <= amountMax) &&
                    (transactionType == null || exp.transactionType == transactionType) &&
                    (keyword.isBlank() ||
                        exp.merchant.contains(keyword, true) ||
                        exp.purchasePlatform.contains(keyword, true) ||
                        exp.fundingAccount.contains(keyword, true) ||
                        exp.note.contains(keyword, true))
            }
            .sortedByDescending { it.occurredAt }
            .take(limit)

        override suspend fun markReminderHandled(expenseId: Long) {
            expenses[expenseId]?.let { expenses[expenseId] = it.copy(reminderHandled = true) }
        }

        override suspend fun insertEvidence(evidence: TransactionEvidence): Long {
            val id = nextEvId++
            evidences[id] = evidence.copy(id = id)
            return id
        }

        override suspend fun updateEvidence(evidence: TransactionEvidence) {
            evidences[evidence.id] = evidence
        }

        override suspend fun getEvidenceById(id: Long): TransactionEvidence? = evidences[id]
        override suspend fun getEvidencesForExpense(expenseId: Long): List<TransactionEvidence> =
            evidences.values.filter { it.expenseId == expenseId }
        override suspend fun reassignEvidences(sourceExpenseId: Long, targetExpenseId: Long) {
            evidences.replaceAll { _, ev ->
                if (ev.expenseId == sourceExpenseId) ev.copy(expenseId = targetExpenseId) else ev
            }
        }
        override suspend fun deleteEvidencesForExpense(expenseId: Long) {
            evidences.entries.removeAll { it.value.expenseId == expenseId }
        }
        override suspend fun deleteEvidence(id: Long) {
            evidences.remove(id)
        }

        override suspend fun hasDedupExactKey(exactKey: String): Boolean = dedups.any { it.first == exactKey }
        override suspend fun hasRecentDedupFingerprint(fingerprint: String, sinceMillis: Long): Boolean =
            dedups.any { it.second == fingerprint && it.third >= sinceMillis }
        override suspend fun recordDedup(exactKey: String, fingerprint: String, receivedAt: Long) {
            dedups.add(Triple(exactKey, fingerprint, receivedAt))
        }
        override suspend fun pruneDedupOlderThan(olderThanMillis: Long) {
            dedups.removeAll { it.third < olderThanMillis }
        }

        override suspend fun insertFailedNotification(item: FailedNotificationItem): Long {
            val id = nextFailId++
            failed[id] = item.copy(id = id)
            return id
        }
        override suspend fun updateFailedNotification(item: FailedNotificationItem) {
            failed[item.id] = item
        }
        override suspend fun getFailedNotificationById(id: Long): FailedNotificationItem? = failed[id]
        override suspend fun getAllFailedNotifications(): List<FailedNotificationItem> = failed.values.toList()
        override suspend fun deleteFailedNotification(id: Long) {
            failed.remove(id)
        }

        override fun observeMemories(): Flow<List<UserMemory>> = memFlow
        override suspend fun getAllMemories(): List<UserMemory> = memories.values.toList()
        override suspend fun upsertMemory(
            type: MemoryType,
            matchKey: String,
            valuePrimary: String,
            valueSecondary: String,
            nowMillis: Long
        ) {
            val existing = memories.values.firstOrNull { it.type == type && it.matchKey == matchKey }
            if (existing != null) {
                memories[existing.id] = existing.copy(
                    valuePrimary = valuePrimary,
                    valueSecondary = valueSecondary,
                    hitCount = existing.hitCount + 1,
                    updatedAt = nowMillis
                )
            } else {
                val id = nextMemId++
                memories[id] = UserMemory(id, type, matchKey, valuePrimary, valueSecondary, 1, nowMillis)
            }
            memFlow.value = memories.values.toList()
        }
        override suspend fun deleteMemory(id: Long) {
            memories.remove(id)
            memFlow.value = memories.values.toList()
        }
        override suspend fun clearAllMemories() {
            memories.clear()
            memFlow.value = emptyList()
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

    private object DummyRecognizer : TransactionRecognizer {
        override suspend fun extractFromNotification(input: RawNotificationInput): ExtractedTransaction =
            throw UnsupportedOperationException()
        override suspend fun extractFromScreenshots(images: List<ImagePayload>): ExtractedTransaction =
            throw UnsupportedOperationException()
        override suspend fun decideMatch(newEvidence: TransactionEvidence, candidates: List<CandidateExpenseContext>): MatchDecision =
            throw UnsupportedOperationException()
        override suspend fun mergeIntoExpense(target: Expense, targetEvidences: List<TransactionEvidence>, incomingEvidences: List<TransactionEvidence>): MergedExpensePayload =
            MergedExpensePayload(
                merchant = target.merchant,
                categoryPrimary = target.categoryPrimary,
                categorySecondary = target.categorySecondary,
                items = target.items,
                purchasePlatform = target.purchasePlatform,
                paymentChannel = target.paymentChannel,
                fundingAccount = target.fundingAccount,
                orderNo = target.orderNo,
                occurredAt = target.occurredAt
            )
        override suspend fun fetchModels(config: AiEndpointConfig): Result<List<String>> = Result.success(emptyList())
        override suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String> = Result.success("ok")
    }

    @Test
    fun `agent handles delayed SMS discount correction, respects amount lock, and keeps prefix cache static`() = runBlocking {
        val store = InMemoryAgentStore()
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
        val pipeline = TransactionPipeline(store, DummyRecognizer, { AiSettings() }, reminders, { now }, agent)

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
            store, DummyRecognizer, { AiSettings() }, reminders, { now + 5_000L },
            DeepSeekAccountingAgent(lockClient, store, { AiSettings() })
        )
        lockPipeline.processNotification(smsInput.copy(notificationKey = "sms|95555|2", body = "尾号1234扣款12.00元"))
        assertEquals(1590L, store.getExpenseById(origId)!!.amountMinor)
    }

    @Test
    fun `agent applies full and partial refunds, ignores internal transfer, and defers on max turns`() = runBlocking {
        val store = InMemoryAgentStore()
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
        val p1 = TransactionPipeline(store, DummyRecognizer, { AiSettings() }, reminders, { refundTime }, fullRefundAgent)
        val out1 = p1.processNotification(
            RawNotificationInput("com.taobao.taobao", "淘宝", "k1", refundTime, "退款成功", "您购买的商品已原路退回59.00元")
        )
        assertTrue(out1 is PipelineOutcome.RefundApplied && out1.isFullReversal)
        assertTrue(store.getExpenseById(orderA)!!.isRefunded)
        assertFalse(store.getAllExpenses().any { it.id == orderA }) // 退出有效支出统计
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
        val p2 = TransactionPipeline(store, DummyRecognizer, { AiSettings() }, reminders, { refundTime + 10_000L }, partialRefundAgent)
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
        val p3 = TransactionPipeline(store, DummyRecognizer, { AiSettings() }, reminders, { refundTime + 20_000L }, ignoreAgent)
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
        val p4 = TransactionPipeline(store, DummyRecognizer, { AiSettings() }, reminders, { refundTime + 30_000L }, loopAgent)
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
        val store = InMemoryAgentStore()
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
        val store = InMemoryAgentStore()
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
        val manager = ExpenseManager(store, DummyRecognizer, clock = { now + 5_000L })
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
