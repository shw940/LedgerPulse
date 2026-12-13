package com.solstice.ledger

import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ledger.ExpenseFieldReconciler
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
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.core.model.PipelineOutcome
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore
import com.solstice.ledger.core.store.toDomain
import com.solstice.ledger.core.store.toEntity
import com.solstice.ledger.feature.autocapture.TransactionPipeline
import com.solstice.ledger.service.SmsTransactionReceiver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import com.solstice.ledger.core.ai.ChatRequestOptions
import com.solstice.ledger.core.ai.OpenAiChatTransport
import com.solstice.ledger.core.ai.ResponseFormatMode
import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.feature.autocapture.NotificationDecisionEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

internal class NotificationTestTransport(
    val respond: suspend (JSONObject) -> String
) : OpenAiChatTransport {
    val systems = mutableListOf<String>()
    val requests = mutableListOf<JSONObject>()

    override suspend fun chatText(systemPrompt: String, userText: String, configOverride: AiEndpointConfig?, options: ChatRequestOptions): String {
        assertEquals(ChatRequestOptions(ResponseFormatMode.JSON_OBJECT, callTimeoutSeconds = 35L), options)
        systems.add(systemPrompt)
        val user = JSONObject(userText)
        requests.add(user)
        return respond(user)
    }
    override suspend fun chatVision(systemPrompt: String, userPrompt: String, images: List<ImagePayload>, configOverride: AiEndpointConfig?, options: ChatRequestOptions): String = error("unexpected vision")
    override suspend fun fetchModels(config: AiEndpointConfig): Result<List<String>> = error("unexpected fetch")
    override suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String> = error("unexpected probe")
}

internal fun decision(
    action: String, fields: String = "{}", ref: String? = null, discount: Boolean = false, note: String = ""
): String = JSONObject().put("v", 1).put("action", action).put("extracted", JSONObject(fields).apply { if (!has("tx_type")) put("tx_type", "EXPENSE") })
    .put("target_ref", ref).put("is_discount_settlement", discount).put("discount_note", note).toString()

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
        reply: suspend (JSONObject) -> String
    ) = TransactionPipeline(store, NotificationDecisionEngine(NotificationTestTransport(reply), ::defaultSettings),
        ::defaultSettings, reminders, clock)

    private fun createExpense(amountMinor: Long, merchant: String) =
        decision("CREATE", JSONObject().put("amount", MoneyFormatters.formatPlainNumber(amountMinor))
            .put("merchant", merchant).put("category_primary", "餐饮").toString())

    @Test
    fun `concurrent wechat and luckin notifications merge and a delayed bank SMS supplies the remembered card`() = runTest {
        val store = InMemoryLedgerStore()
        val reminder = RecordingReminderScheduler()
        var now = 1_700_000_000_000L
        store.upsertMemory(MemoryType.OWN_CARD_LAST4, "1234", "招行卡 *1234", nowMillis = now)
        val candidateCounts = mutableListOf<Int>()
        val pipeline = pipeline(store, { now }, reminder) { messages ->
            val candidates = messages.getJSONArray("candidates")
            candidateCounts.add(candidates.length())
            delay(10)
            val source = messages.getJSONObject("event").getString("package_name")
            val fields = when (source) {
                "com.lucky.luckyclient" -> """{"amount":"18.90","merchant":"瑞幸咖啡","category_primary":"餐饮",
                    "item_summary":"生椰拿铁"}"""
                "com.tencent.mm" -> """{"amount":"18.90","merchant":"瑞幸咖啡"}"""
                "system.sms" -> """{"amount":"18.90","merchant":"财付通-瑞幸咖啡","card_last4":"1234"}"""
                else -> error("意外来源 $source")
            }
            if (candidates.length() == 0) decision("CREATE", fields)
            else {
                val candidate = candidates.getJSONObject(0)
                assertFalse(candidate.has("purchase_platform"))
                decision("MERGE", fields, candidate.getString("ref"))
            }
        }

        val n1 = RawNotificationInput(
            packageName = "com.lucky.luckyclient",
            appName = "瑞幸咖啡",
            notificationKey = "k1",
            postTime = now,
            title = "瑞幸咖啡",
            body = "生椰拿铁订单微信支付成功，实付18.90元"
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
            packageName = "system.sms",
            appName = "招商银行",
            notificationKey = "k3",
            postTime = now + 300_000L,
            sourceType = EvidenceSourceType.SMS,
            title = "招商银行",
            body = "您尾号1234的储蓄卡在财付通-瑞幸咖啡消费18.90元"
        )

        val results = listOf(
            async { pipeline.processNotification(n2) },
            async { pipeline.processNotification(n1) }
        ).awaitAll()
        val beforeSms = store.getAllExpenses().single()
        assertEquals("生椰拿铁", beforeSms.itemSummary)
        assertEquals("微信支付", beforeSms.paymentMethodDisplay())
        now = n3.postTime
        val bank = pipeline.processNotification(n3) as PipelineOutcome.MatchedExisting
        assertEquals(beforeSms.id, bank.expenseId)

        assertEquals(1, results.count { it is PipelineOutcome.CreatedNew })
        assertEquals(1, results.count { it is PipelineOutcome.MatchedExisting })

        val expenses = store.getAllExpenses()
        assertEquals(1, expenses.size)
        val exp = expenses.first()
        assertEquals(1890L, exp.amountMinor)
        assertEquals("瑞幸咖啡", exp.merchant)
        assertEquals("餐饮", exp.categoryPrimary)
        assertEquals("", exp.categorySecondary)
        assertEquals("生椰拿铁", exp.itemSummary)
        assertEquals("招行卡 *1234", exp.fundingAccount)
        assertEquals(3, exp.evidenceCount)
        assertEquals(listOf(0, 0, 1, 1), candidateCounts)
        val evidences = store.getEvidencesForExpense(exp.id).associateBy { it.sourceAppPackage }
        assertEquals(setOf(n1.packageName, n2.packageName, n3.packageName), evidences.keys)
        assertEquals("生椰拿铁", evidences.getValue(n1.packageName).itemSummary)
        assertEquals("", evidences.getValue(n2.packageName).fundingAccount)
        assertEquals(EvidenceSourceType.SMS, evidences.getValue(n3.packageName).sourceType)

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
        val pipeline = pipeline(store, { now }, reminder) {
            decision("CREATE", """{"amount":"34.88","merchant":"美团","item_summary":"双人餐","note":"团购券抵扣5元"}""")
        }

        val res = pipeline.processNotification(
            RawNotificationInput("com.sankuai.meituan", "美团", "single_1", now, "美团", "双人餐，团购券抵扣5元，实付34.88元")
        )
        assertTrue(res is PipelineOutcome.CreatedNew)
        val expense = store.getAllExpenses().single()
        assertEquals("双人餐", expense.itemSummary)
        assertEquals("团购券抵扣5元", expense.note)
        assertEquals(expense.itemSummary, store.getEvidencesForExpense(expense.id).single().itemSummary)
        // 未发生合并时绝不调度提醒
        assertEquals(0, reminder.scheduled.size)
    }

    @Test
    fun `same merchant purchases stay independent and legacy identifiers cannot resolve ambiguity`() = runTest {
        val store = InMemoryLedgerStore()
        var now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) { messages ->
            val fields = """{"amount":"18.90","merchant":"瑞幸咖啡","order_no":"ignored"}"""
            val candidates = messages.getJSONArray("candidates")
            for (i in 0 until candidates.length()) assertFalse(candidates.getJSONObject(i).has("order_no"))
            if (messages.getJSONObject("event").getString("package_name") == "shop") decision("CREATE", fields)
            else decision("MERGE", fields, "c1")
        }
        repeat(2) {
            now += 45_000L
            val result = pipeline.processNotification(RawNotificationInput("shop", "瑞幸", "w$it", now,
                "瑞幸咖啡", "微信支付成功，实付18.90元，第${it+1}杯"))
            assertTrue(result is PipelineOutcome.CreatedNew)
        }
        assertTrue(store.getAllExpenses().all { it.orderNo.isBlank() })
        val third = pipeline.processNotification(RawNotificationInput("com.tencent.mm", "微信", "w3", now,
            "微信支付", "向瑞幸咖啡付款18.90元")) as PipelineOutcome.PendingReview
        assertEquals(2, third.candidateIds.size)
        assertEquals(2, store.getAllExpenses().size)
    }

    @Test
    fun `local guard blocks AI from mutating amount currency or user locked fields and cancels reminder on edit`() = runTest {
        val store = InMemoryLedgerStore()
        val reminder = RecordingReminderScheduler()
        var now = 1_700_000_000_000L

        val pipeline = pipeline(store, { now }, reminder) { messages ->
            if (messages.getJSONObject("event").getString("package_name") == "com.lucky.luckyclient") {
                createExpense(1890L, "瑞幸咖啡")
            } else {
                decision("MERGE", """{"amount":"10","merchant":"AI强行改名","category_primary":"交通",
                    "category_secondary":"打车","payment_method":"招商银行 *1234","note":"AI备注"}""", "c1", discount = true)
            }
        }
        val manager = ExpenseManager(store, reminder, clock = { now })

        val r1 = pipeline.processNotification(
            RawNotificationInput(
                packageName = "com.lucky.luckyclient",
                appName = "瑞幸咖啡",
                notificationKey = "g1",
                postTime = now,
                title = "瑞幸咖啡",
                body = "生椰拿铁订单微信支付成功，实付18.90元"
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
            itemSummary = "生椰拿铁",
            fundingAccount = "",
            note = "报销项",
            occurredAt = 1_700_000_000_000L
        )
        assertNotNull(edited)
        assertTrue(edited!!.userLockedFields.containsAll(
            setOf(ExpenseField.AMOUNT, ExpenseField.MERCHANT, ExpenseField.CATEGORY, ExpenseField.NOTE, ExpenseField.ITEM_SUMMARY)
        ))
        assertTrue(reminder.cancelled.contains(r1.expenseId))

        // 随后微信通知金额有冲突，先保留所有原字段。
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
        assertTrue(r2 is PipelineOutcome.PendingReview)
        val finalExp = store.getExpenseById(r1.expenseId)!!
        assertEquals(1790L, finalExp.amountMinor)
        assertEquals("CNY", finalExp.currency)
        assertEquals("请同事喝瑞幸", finalExp.merchant)
        assertEquals("报销项", finalExp.note)
        assertEquals("购物", finalExp.categoryPrimary)
        assertEquals("日用", finalExp.categorySecondary)
        assertEquals("", finalExp.fundingAccount)
    }

    @Test
    fun `same source consecutive purchases and different merchants stay separate while ambiguous bank debit becomes UNCERTAIN`() = runTest {
        val store = InMemoryLedgerStore()
        var now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) { messages ->
            when (val source = messages.getJSONObject("event").getString("package_name")) {
                "com.tencent.mm" -> createExpense(1890L, "瑞幸咖啡")
                "com.eg.android.AlipayGphone" -> createExpense(1890L, "麦当劳")
                "com.icbc" -> decision("DEFER", """{"amount":"18.90","payment_method":"中国工商银行 *8899"}""")
                else -> error("意外通知来源 $source")
            }
        }
        val manager = ExpenseManager(store, clock = { now })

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
        var calls = 0
        val pipeline = pipeline(store, { now }) {
            calls++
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
        assertEquals(2, calls)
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
            assertEquals("SMS", messages.getJSONObject("event").getString("source_type"))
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
            val input = messages.getJSONObject("event")
            if (input.getString("package_name") == "com.lucky.luckyclient") {
                createExpense(1890L, "瑞幸咖啡")
            } else {
                if (failWechat) throw RecognitionException("电梯断网")
                assertEquals(LedgerTimeFormatters.formatFullDateTime(now - 300_000L), input.getString("event_time"))
                decision("MERGE", """{"amount":"18.90","merchant":"瑞幸咖啡","payment_method":"微信支付"}""", "c1")
            }
        }

        // 12:30:01 瑞幸通知正常入账
        val r1 = pipeline.processNotification(
            RawNotificationInput("com.lucky.luckyclient", "瑞幸咖啡", "rt1", now, "瑞幸咖啡", "生椰拿铁订单微信支付成功，实付18.90元")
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
    fun `confirmed entries keep their merchant fallback and source without scheduling a match`() = runTest {
        val now = 1_700_000_000_000L
        val store = InMemoryLedgerStore()
        val reminders = RecordingReminderScheduler()
        val pipeline = pipeline(store, { now }, reminders) { error("确认入账不需要识别") }
        val draft = PendingExpenseDraft(
            TransactionType.EXPENSE, 2600, "usd", merchant = " ", categoryPrimary = "餐饮",
            categorySecondary = "正餐", note = " 午餐 ", occurredAt = now - 1000
        )
        val manual = pipeline.saveDraft(draft)
        val screenshot = pipeline.saveDraft(draft.copy(fromScreenshot = true))

        assertEquals(2, store.getAllExpenses().size)
        for (id in listOf(manual, screenshot)) {
            val bill = checkNotNull(store.getExpenseById(id))
            val evidence = store.getEvidencesForExpense(id).single()
            val merchant = if (id == manual) "午餐" else "餐饮"
            assertEquals(merchant, bill.merchant)
            assertEquals(merchant, evidence.merchant)
            assertEquals("午餐", bill.note)
            assertEquals("USD", bill.currency)
            assertEquals("USD", evidence.currency)
            assertEquals(2600L, bill.amountMinor)
            assertEquals(2600L, evidence.amountMinor)
            assertEquals(draft.occurredAt, bill.occurredAt)
            assertEquals(draft.occurredAt, evidence.occurredAt)
            assertEquals(if (id == manual) EvidenceSourceType.MANUAL else EvidenceSourceType.SCREENSHOT, evidence.sourceType)
            assertEquals(if (id == manual) "手动" else "VLM", evidence.recognizerTag)
            assertEquals(EvidenceMatchStatus.CREATED_NEW, evidence.matchStatus)
            assertTrue(bill.editedByUser && bill.reminderHandled && bill.matchWindowExpiresAt < now)
        }
        assertTrue(reminders.scheduled.isEmpty())
    }

    @Test
    fun `a failed evidence write leaves neither the bill nor its evidence`() = runTest {
        val backing = InMemoryLedgerStore()
        val failure = IllegalStateException("凭证写入失败")
        var evidenceId = 0L
        val store = object : LedgerStore by backing {
            override suspend fun insertEvidence(evidence: TransactionEvidence): Long {
                evidenceId = backing.insertEvidence(evidence)
                throw failure
            }
        }
        val pipeline = pipeline(store, { 1000L }) { error("无需识别") }
        for (screenshot in listOf(false, true)) {
            val draft = PendingExpenseDraft(TransactionType.EXPENSE, 1000, "CNY",
                categoryPrimary = "餐饮", occurredAt = 500L, fromScreenshot = screenshot)
            assertSame(failure, runCatching { pipeline.saveDraft(draft) }.exceptionOrNull())
            assertTrue(backing.getAllExpenses().isEmpty())
            assertNull(backing.getEvidenceById(evidenceId))
        }
    }

    @Test
    fun `active screenshot skips MATCH and creates standalone expense directly`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) { createExpense(1890L, "瑞幸咖啡") }

        pipeline.processNotification(
            RawNotificationInput("com.lucky.luckyclient", "瑞幸咖啡", "sc1", now, "瑞幸咖啡", "生椰拿铁订单微信支付成功，实付18.90元")
        )
        assertEquals(1, store.getAllExpenses().size)

        // 主动截图同样是瑞幸 18.90 -> 按约定直接新建独立账单，不触发 MATCH
        val screenshotExpenseId = pipeline.saveDraft(
            PendingExpenseDraft(
                TransactionType.EXPENSE, 1890L, "CNY", merchant = "瑞幸咖啡",
                categoryPrimary = "餐饮", categorySecondary = "饮品", itemSummary = " 生椰拿铁 ",
                fundingAccount = "招行卡 *1234", note = "出差早餐", occurredAt = now + 5_000L,
                fromScreenshot = true, recognizerTag = "识图模型"
            )
        )
        assertEquals(2, store.getAllExpenses().size)
        val screenshotEv = store.getEvidencesForExpense(screenshotExpenseId).single()
        assertEquals(EvidenceSourceType.SCREENSHOT, screenshotEv.sourceType)
        assertEquals("识图模型", screenshotEv.recognizerTag)
        assertEquals("生椰拿铁", screenshotEv.itemSummary)
        val expense = store.getExpenseById(screenshotExpenseId)!!
        assertEquals(screenshotEv.itemSummary, expense.itemSummary)
        assertEquals("出差早餐", expense.note)
        assertEquals("", expense.orderNo)
        assertEquals("招行卡 *1234", expense.paymentMethodDisplay())
    }

    @Test
    fun `unselected categories cannot be saved as manual or screenshot expenses`() = runTest {
        val store = InMemoryLedgerStore()
        val pipeline = pipeline(store, { 1_700_000_000_000L }) { error("无需识别") }
        for (primary in listOf("", "工资", "未分类")) {
            val draft = PendingExpenseDraft(TransactionType.EXPENSE, 500, "CNY", categoryPrimary = primary, occurredAt = 1000L)
            for (entry in listOf(draft, draft.copy(fromScreenshot = true))) {
                assertTrue(runCatching { pipeline.saveDraft(entry) }.exceptionOrNull() is IllegalArgumentException)
            }
        }
        assertTrue(store.getAllExpenses().isEmpty())
    }

    @Test
    fun `editing visible fields preserves hidden screenshot data and does not lock it`() = runTest {
        val now = 1_700_000_000_000L
        val store = InMemoryLedgerStore()
        val row = Expense(amountMinor = 1500, merchant = "咖啡店", categoryPrimary = "餐饮", categorySecondary = "饮品",
            itemSummary = "拿铁", paymentChannel = "微信支付", fundingAccount = "招行 *1234", note = "",
            occurredAt = now, createdAt = now, updatedAt = now, matchWindowExpiresAt = now)
        val id = store.insertExpense(row)
        val edited = ExpenseManager(store, clock = { now }).updateExpense(
            expenseId = id, amountMinor = row.amountMinor, merchant = row.merchant,
            categoryPrimary = row.categoryPrimary, categorySecondary = row.categorySecondary,
            note = "出差早餐", occurredAt = now
        )!!
        assertEquals(row.itemSummary, edited.itemSummary)
        assertEquals(row.fundingAccount, edited.fundingAccount)
        assertEquals(row.paymentChannel, edited.paymentChannel)
        assertEquals(setOf(ExpenseField.NOTE), edited.userLockedFields)
    }

    @Test
    fun `manual entry stores the summary on both the bill and its evidence`() = runTest {
        val store = InMemoryLedgerStore()
        val pipeline = pipeline(store, { 1_700_000_000_000L }) { error("手动记账无需识别") }
        val id = pipeline.saveDraft(
            PendingExpenseDraft(
                TransactionType.EXPENSE, 2400, "CNY", merchant = "出租车", categoryPrimary = "交通",
                itemSummary = " 打车 ", note = "去车站", occurredAt = 1_700_000_000_000L
            )
        )
        val expense = store.getExpenseById(id)!!
        assertEquals("打车", expense.itemSummary)
        assertEquals("去车站", expense.note)
        assertEquals("打车", store.getEvidencesForExpense(id).single().toEntity().itemSummary)
    }

    @Test
    fun `editing an old receipt preserves its item column, hidden fields and existing locks`() = runTest {
        val now = 1_700_000_000_000L
        val store = InMemoryLedgerStore()
        val manager = ExpenseManager(store, clock = { now })
        val items = listOf(ExpenseItem("咖啡", 2, 1000L), ExpenseItem("打包袋"), ExpenseItem("优惠券", 1, -500L))
        val row = Expense(
            amountMinor = 1500, merchant = "咖啡店", categoryPrimary = "餐饮", categorySecondary = "饮品",
            occurredAt = now, createdAt = now, updatedAt = now, matchWindowExpiresAt = now
        ).toEntity().copy(
            itemSummary = ExpenseItemCodec.toJson(items), purchasePlatform = "微信小程序",
            paymentChannel = "微信支付", orderNo = " A-001 ", userLockedFieldsCsv = "occurred_at"
        )
        val id = store.insertExpense(row.toDomain())
        manager.updateExpense(
            expenseId = id, amountMinor = 1450, merchant = row.merchant, categoryPrimary = row.categoryPrimary,
            categorySecondary = row.categorySecondary, itemSummary = "忽略只读明细的编辑值",
            fundingAccount = " 微信支付 ", note = "出差早餐", occurredAt = now
        )
        val saved = store.getExpenseById(id)!!
        assertEquals(items, saved.legacyItems)
        assertEquals("", saved.itemSummary)
        assertEquals(row.itemSummary, saved.toEntity().itemSummary)
        assertEquals(row.purchasePlatform, saved.purchasePlatform)
        assertEquals(row.paymentChannel, saved.paymentChannel)
        assertEquals("", saved.fundingAccount)
        assertEquals(row.orderNo, saved.orderNo)
        assertEquals(1450L, saved.amountMinor)
        assertEquals("出差早餐", saved.note)
        assertEquals(setOf(ExpenseField.OCCURRED_AT, ExpenseField.AMOUNT, ExpenseField.NOTE), saved.userLockedFields)
    }

    @Test
    fun `explicit edits clear the legacy payment channel and lock only changed fields`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val id = store.insertExpense(Expense(
            amountMinor = 1500, merchant = "咖啡店", categoryPrimary = "餐饮", categorySecondary = "",
            itemSummary = "美式", paymentChannel = "微信支付", orderNo = "A-001",
            occurredAt = now, createdAt = now, updatedAt = now, matchWindowExpiresAt = now
        ))
        val manager = ExpenseManager(store, clock = { now })
        suspend fun edit(method: String, summary: String) = manager.updateExpense(
            expenseId = id, amountMinor = 1500, merchant = "咖啡店", categoryPrimary = "餐饮",
            itemSummary = summary, fundingAccount = method, note = "", occurredAt = now
        )!!
        val cleared = edit("", " 美式 ")
        assertEquals("", cleared.fundingAccount)
        assertEquals("", cleared.paymentChannel)
        assertEquals("", cleared.paymentMethodDisplay())
        assertEquals(setOf(ExpenseField.FUNDING_ACCOUNT), cleared.userLockedFields)
        val mergedAfterClear = ExpenseFieldReconciler.mergeExpenseIntoExpense(
            target = cleared,
            incoming = cleared.copy(paymentChannel = "微信支付", fundingAccount = "", itemSummary = "  生椰拿铁  "),
            nowMillis = now + 1_000L
        )
        assertEquals("", mergedAfterClear.fundingAccount)
        assertEquals("", mergedAfterClear.paymentChannel)
        assertEquals("", mergedAfterClear.paymentMethodDisplay())
        val updated = edit(" 招行卡 *1234 ", "")
        assertEquals("招行卡 *1234", updated.fundingAccount)
        assertEquals("", updated.itemSummary)
        assertEquals("A-001", updated.orderNo)
        assertEquals(setOf(ExpenseField.FUNDING_ACCOUNT, ExpenseField.ITEM_SUMMARY), updated.userLockedFields)
    }

    @Test
    fun `pending create merge and ignore consume each evidence only once`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) {
            decision("DEFER",
                """{"amount":"18.90","merchant":"咖啡店","category_primary":"餐饮","item_summary":"生椰拿铁"}""")
        }
        val manager = ExpenseManager(store, clock = { now })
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
        assertEquals("生椰拿铁", store.getExpenseById(target)!!.itemSummary)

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
    fun `creating an expense from an old pending receipt retains its detailed items and channel`() = runTest {
        val now = 1_700_000_000_000L
        val store = InMemoryLedgerStore()
        val items = listOf(ExpenseItem("拌面", 2, 1500L), ExpenseItem("折扣", 1, -200L))
        val oldRow = TransactionEvidence(
            sourceType = EvidenceSourceType.NOTIFICATION, sourceAppPackage = "shop", sourceAppName = "餐馆",
            eventFingerprint = "old", amountMinor = 2800, occurredAt = now, receivedAt = now,
            matchStatus = EvidenceMatchStatus.PENDING_REVIEW
        ).toEntity().copy(itemSummary = ExpenseItemCodec.toJson(items), paymentChannel = "支付宝")
        val evidence = oldRow.toDomain()
        assertEquals(oldRow, evidence.toEntity())
        val id = store.insertEvidence(evidence)
        val expenseId = ExpenseManager(store, clock = { now }).resolvePendingCreateNew(id)!!
        val expense = store.getExpenseById(expenseId)!!
        assertEquals(items, expense.legacyItems)
        assertEquals(oldRow.itemSummary, expense.toEntity().itemSummary)
        assertEquals("支付宝", expense.paymentMethodDisplay())
    }

    @Test
    fun `manual merge moves all evidence to the target and deletes the source`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val pipeline = pipeline(store, { now }) { messages ->
            if (messages.getJSONObject("event").getString("package_name") == "com.lucky.luckyclient") {
                createExpense(1890L, "瑞幸咖啡")
            } else {
                decision("CREATE",
                    """{"amount":"18.90","merchant":"瑞幸咖啡","payment_method":"招商银行 *1234"}""")
            }
        }
        val manager = ExpenseManager(store, clock = { now })

        val target = pipeline.processNotification(
            RawNotificationInput("com.lucky.luckyclient", "瑞幸咖啡", "merge1", now, "瑞幸咖啡", "生椰拿铁订单微信支付成功，实付18.90元")
        ) as PipelineOutcome.CreatedNew
        val source = pipeline.processNotification(
            RawNotificationInput("cmb.pb", "招商银行", "merge2", now + 360_000L, "招商银行", "您尾号1234的储蓄卡在财付通-瑞幸咖啡消费18.90元")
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
            when (val body = messages.getJSONObject("event").getString("body")) {
                "向肯德基付款35.00元" -> createExpense(3500L, "肯德基")
                "微信支付收款到账100.00元" -> decision("CREATE",
                    """{"amount":"100","merchant":"微信","tx_type":"INCOME"}""")
                "向美团付款100.00元" -> createExpense(10000L, "美团")
                "卡间自己转账支出200.00元" -> decision("IGNORE")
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

        // 3. 收入通知在模型调用前过滤
        val income = pipeline.processNotification(
            RawNotificationInput("com.tencent.mm", "微信", "inc_1", now, "微信支付", "微信支付收款到账100.00元")
        )
        assertTrue(income is PipelineOutcome.FilteredOut)
        assertTrue(store.getAllExpenses().none { it.transactionType == TransactionType.INCOME })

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
    @Test
    fun `slow decision never blocks an unrelated notification`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val pipeline = pipeline(store, { now }) { user ->
            if (user.getJSONObject("event").getString("package_name") == "slow") {
                started.complete(Unit)
                release.await()
                createExpense(1500, "慢通知")
            } else createExpense(15000, "快通知")
        }
        val slow = async { pipeline.processNotification(RawNotificationInput("slow", "商户", "a", now, "支付", "消费15元")) }
        started.await()
        val fast = pipeline.processNotification(RawNotificationInput("fast", "商户", "b", now, "支付", "消费150元"))
        assertTrue(fast is PipelineOutcome.CreatedNew)
        assertTrue(!slow.isCompleted)
        release.complete(Unit)
        assertTrue(slow.await() is PipelineOutcome.CreatedNew)
    }

    @Test
    fun `invalid merges preserve the incoming evidence in review`() = runTest {
        val store = InMemoryLedgerStore()
        val now = 1_700_000_000_000L
        var fields = """{"amount":"20","merchant":"瑞幸咖啡","currency":"JPY"}"""
        var reply = decision("CREATE", fields)
        var beforeReply: suspend () -> Unit = {}
        val pipeline = pipeline(store, { now }) { beforeReply(); reply }
        suspend fun process(source: String, key: String) = pipeline.processNotification(
            RawNotificationInput(source, source, key, now, "支付", "消费20元 $key"))
        val original = process("merchant", "create") as PipelineOutcome.CreatedNew
        val id = original.expenseId
        suspend fun checkPending(source: String, key: String, amount: String, currency: String = "JPY",
            discount: Boolean = false, ref: String = "c1", type: String = "EXPENSE") {
            fields = """{"amount":"$amount","currency":"$currency","tx_type":"$type","merchant":"财付通","payment_method":"银行卡"}"""
            reply = decision("MERGE", fields, ref, discount)
            val review = process(source, key) as PipelineOutcome.PendingReview
            val saved = store.getEvidenceById(review.evidenceId)!!
            assertEquals(MoneyFormatters.parseMajorToMinor(amount), saved.amountMinor)
            assertEquals(currency, saved.currency)
            assertEquals("财付通", saved.merchant)
            assertEquals("银行卡", saved.fundingAccount)
            assertNull(saved.expenseId)
        }
        checkPending("bank", "涨价", "500", discount = true)
        checkPending("bank", "非立减", "18")
        checkPending("merchant", "同源连买", "20")
        checkPending("bank", "币种", "20", currency = "USD")
        reply = decision("MERGE", """{"amount":"20","currency":"JPY","tx_type":"INCOME"}""", "c1")
        assertTrue(process("bank", "收支类型") is PipelineOutcome.IgnoredNonExpense)
        checkPending("bank", "引用越界", "20", ref = "c999")
        assertEquals(2000L, store.getExpenseById(id)!!.amountMinor)
        val target = store.getExpenseById(id)!!
        beforeReply = { store.updateExpense(target.copy(occurredAt = now - 3 * 3_600_000L)) }
        checkPending("bank", "时间窗", "20")
        store.updateExpense(target)
        beforeReply = { store.updateExpense(target.copy(isRefunded = true)) }
        checkPending("bank", "已冲销", "15", discount = true)
        store.updateExpense(target)
        beforeReply = { store.deleteExpense(id) }
        checkPending("bank", "已删除", "18", discount = true)
    }

    @Test
    fun `local reconciliation preserves locks and upgrades only more specific fields`() {
        val now = 1_798_000_000_000L
        val target = Expense(amountMinor = 2000, merchant = "微信支付", fundingAccount = "招商银行 *1234",
            categoryPrimary = "购物", categorySecondary = "", occurredAt = now, createdAt = now, updatedAt = now,
            matchWindowExpiresAt = now, legacyItems = listOf(ExpenseItem("茶", 2)))
        val source = target.copy(amountMinor = 500, currency = "USD", merchant = "瑞幸咖啡", fundingAccount = "招商银行储蓄卡 *1234",
            categoryPrimary = "餐饮", categorySecondary = "饮品", occurredAt = 1_700_000_000_000L,
            purchasePlatform = "微信小程序", orderNo = "order", note = "备注", legacyItems = listOf(ExpenseItem("茶", 2, 1000)))
        val result = ExpenseFieldReconciler.mergeExpenseIntoExpense(target, source, now)
        assertEquals(target.occurredAt, result.occurredAt)
        assertEquals(target.amountMinor, result.amountMinor)
        assertEquals(target.currency, result.currency)
        assertEquals(source.merchant, result.merchant)
        assertEquals(source.fundingAccount, result.fundingAccount)
        assertEquals(source.categorySecondary, result.categorySecondary)
        assertEquals(source.legacyItems, result.legacyItems)
        val locked = target.copy(userLockedFields = ExpenseField.entries.toSet())
        assertEquals(locked, ExpenseFieldReconciler.mergeExpenseIntoExpense(locked, source, now))
        val otherCard = source.copy(fundingAccount = "工商银行超长描述储蓄卡 *6789", occurredAt = now - 86_400_000L)
        val other = ExpenseFieldReconciler.mergeExpenseIntoExpense(target, otherCard, now)
        assertEquals(target.fundingAccount, other.fundingAccount)
        assertEquals(otherCard.occurredAt, other.occurredAt)
        val fromWechat = ExpenseFieldReconciler.mergeExpenseIntoExpense(target.copy(merchant = "微信"), source, now)
        assertEquals("瑞幸咖啡", fromWechat.merchant)
    }

    @Test
    fun `merging summaries fills empty fields and protects legacy receipts and manual clears`() {
        val now = 1_700_000_000_000L
        val blank = Expense(amountMinor = 3000, merchant = "餐馆", categoryPrimary = "餐饮", categorySecondary = "",
            occurredAt = now, createdAt = now, updatedAt = now, matchWindowExpiresAt = now)
        val summary = blank.copy(itemSummary = "拌面")
        val legacy = blank.copy(legacyItems = listOf(ExpenseItem("拌面", 2), ExpenseItem("煎蛋")))
        fun merge(target: Expense, incoming: Expense) =
            ExpenseFieldReconciler.mergeExpenseIntoExpense(target, incoming, now)
        assertEquals(summary, merge(blank, summary))
        assertEquals(summary, merge(summary, legacy))
        assertEquals(legacy, merge(blank, legacy))
        assertEquals(legacy, merge(legacy, summary))
        val sparse = blank.copy(legacyItems = listOf(ExpenseItem("拌面", 2, 1500L)))
        assertEquals(legacy, merge(sparse, legacy))
        assertEquals(legacy, merge(legacy, sparse))
        val locked = blank.copy(userLockedFields = setOf(ExpenseField.ITEM_SUMMARY))
        assertEquals(locked, merge(locked, legacy))
        assertEquals(locked, merge(locked, summary))
    }

    @Test
    fun `pending refund merge deducts target expense, blocks over-refund or refunded targets, and prevents generic alias poisoning`() = runTest {
        val store = InMemoryLedgerStore()
        val reminder = RecordingReminderScheduler()
        val now = 1_798_000_000_000L
        val manager = ExpenseManager(store, reminder, clock = { now })

        val expId = store.insertExpense(
            Expense(
                amountMinor = 5000, merchant = "淘宝旗舰店", categoryPrimary = "购物", categorySecondary = "日用",
                occurredAt = now, createdAt = now, updatedAt = now, matchWindowExpiresAt = now + 120_000L
            )
        )
        // 超额待确认退款拒绝合并，不消耗 PENDING_REVIEW
        val overRefundId = store.insertEvidence(
            TransactionEvidence(
                transactionType = TransactionType.INCOME, sourceType = EvidenceSourceType.NOTIFICATION,
                sourceAppPackage = "com.taobao.taobao", sourceAppName = "淘宝", eventFingerprint = "over-ref",
                amountMinor = 6000, currency = "CNY", merchant = "淘宝旗舰店", categoryPrimary = "退款",
                occurredAt = now + 1000L, receivedAt = now + 1000L, matchStatus = EvidenceMatchStatus.PENDING_REVIEW,
                candidateExpenseIds = listOf(expId)
            )
        )
        assertNull(manager.resolvePendingMerge(overRefundId, expId))
        assertEquals(EvidenceMatchStatus.PENDING_REVIEW, store.getEvidenceById(overRefundId)!!.matchStatus)

        // 部分退款通过待确认合并 -> 扣减净额 + 取消提醒
        val partialId = store.insertEvidence(
            TransactionEvidence(
                transactionType = TransactionType.INCOME, sourceType = EvidenceSourceType.NOTIFICATION,
                sourceAppPackage = "com.taobao.taobao", sourceAppName = "淘宝", eventFingerprint = "part-ref",
                amountMinor = 1500, currency = "CNY", merchant = "淘宝旗舰店", categoryPrimary = "退款",
                occurredAt = now + 2000L, receivedAt = now + 2000L, matchStatus = EvidenceMatchStatus.PENDING_REVIEW,
                candidateExpenseIds = listOf(expId)
            )
        )
        val afterPartial = manager.resolvePendingMerge(partialId, expId)!!
        assertEquals(3500L, afterPartial.amountMinor)
        assertEquals(1500L, afterPartial.refundedAmountMinor)
        assertTrue(reminder.cancelled.contains(expId))

        // 合并含泛化商户「财付通」/「招商银行」的账单时，不污染 MERCHANT_ALIAS
        val coffeeId = store.insertExpense(
            Expense(
                amountMinor = 1890, merchant = "瑞幸咖啡", categoryPrimary = "餐饮", categorySecondary = "饮品",
                occurredAt = now, createdAt = now, updatedAt = now, matchWindowExpiresAt = now
            )
        )
        val genericId = store.insertExpense(
            Expense(
                amountMinor = 1890, merchant = "财付通", categoryPrimary = "购物", categorySecondary = "",
                fundingAccount = "招商银行 *1234", occurredAt = now + 1000L, createdAt = now, updatedAt = now, matchWindowExpiresAt = now
            )
        )
        val merged = manager.mergeTwoExpenses(genericId, coffeeId)!!
        assertEquals("瑞幸咖啡", merged.merchant)
        assertTrue(store.getAllMemories().none { it.type == MemoryType.MERCHANT_ALIAS && it.matchKey == "财付通" })
    }

    @Test
    fun `refund guards deleted target, multi-day same-app partial refunds, delayed cross-app dedup, and date-only occurred_at`() = runTest {
        val store = InMemoryLedgerStore()
        val zone = java.time.ZoneId.systemDefault()
        val evening = java.time.LocalDateTime.of(2026, 5, 1, 20, 30).atZone(zone).toInstant().toEpochMilli()
        var now = evening
        var reply = ""
        var onDecision: suspend (JSONObject) -> Unit = {}
        val pipeline = pipeline(store, { now }) { user ->
            onDecision(user)
            reply
        }

        // 1. 仅含月日 "05-01" 的通知保留 postTime（20:30），不误写成中午 12:00
        reply = decision("CREATE", """{"amount":"100.00","merchant":"淘宝店","occurred_at":"05-01","category_primary":"购物"}""")
        val created = pipeline.processNotification(
            RawNotificationInput("com.taobao.taobao", "淘宝", "date-only", evening, "淘宝", "05月01日消费100.00元")
        ) as PipelineOutcome.CreatedNew
        assertEquals(evening, store.getExpenseById(created.expenseId)!!.occurredAt)

        // 2. Day 1 退 50 元 -> 净额 50；30 分钟后延迟银行短信同额退款 -> 暂缓核对不双扣
        now = evening + 3600_000L
        reply = decision("REFUND", """{"tx_type":"INCOME","amount":"50.00","merchant":"淘宝店"}""", ref = "c1")
        val ref1 = pipeline.processNotification(
            RawNotificationInput("com.taobao.taobao", "淘宝", "ref-day1", now, "淘宝店退款", "退款50.00元成功")
        ) as PipelineOutcome.RefundApplied
        assertFalse(ref1.isFullReversal)
        assertEquals(5000L, store.getExpenseById(created.expenseId)!!.amountMinor)

        val delayedSmsTime = now + 1800_000L
        now = delayedSmsTime
        val dupCross = pipeline.processNotification(
            RawNotificationInput(SmsTransactionReceiver.SMS_VIRTUAL_PACKAGE, "银行短信", "ref-sms-delay", delayedSmsTime,
                "95555", "您尾号1234储蓄卡收到退款50.00元", sourceType = EvidenceSourceType.SMS)
        )
        assertTrue(dupCross is PipelineOutcome.PendingReview)
        assertEquals(5000L, store.getExpenseById(created.expenseId)!!.amountMinor)

        // 3. 另一笔同额退款需要手动确认后才全额冲销
        val day4 = evening + 3L * 86_400_000L
        now = day4
        val ref2 = pipeline.processNotification(
            RawNotificationInput("com.taobao.taobao", "淘宝", "ref-day4", day4, "淘宝店退款", "第二件商品退款50.00元成功")
        ) as PipelineOutcome.PendingReview
        assertEquals(5000L, store.getExpenseById(created.expenseId)!!.amountMinor)
        val manager = ExpenseManager(store, clock = { now })
        assertTrue(manager.resolvePendingMerge(ref2.evidenceId, created.expenseId)!!.isRefunded)
        assertTrue(store.getExpenseById(created.expenseId)!!.isRefunded)

        // 4. 退款目标在决策期间被删除 -> 转 PendingReview，不伪造新退款收入
        val tempId = store.insertExpense(
            Expense(amountMinor = 3000, merchant = "书店", categoryPrimary = "学习", categorySecondary = "",
                occurredAt = day4, createdAt = day4, updatedAt = day4, matchWindowExpiresAt = day4)
        )
        onDecision = { store.deleteExpense(tempId) }
        reply = decision("REFUND", """{"tx_type":"INCOME","amount":"30.00","merchant":"书店"}""", ref = "c1")
        val deletedTargetOutcome = pipeline.processNotification(
            RawNotificationInput("com.taobao.taobao", "淘宝", "ref-deleted", day4 + 5000L, "退款", "书店退款30.00元")
        )
        assertTrue(deletedTargetOutcome is PipelineOutcome.PendingReview)
        onDecision = {}

        // 5. MERGE 越界 target_ref 降级 PendingReview 时自动回填候选列表，允许用户一键合并
        val openId = store.insertExpense(
            Expense(amountMinor = 1890, merchant = "瑞幸咖啡", categoryPrimary = "餐饮", categorySecondary = "饮品",
                occurredAt = day4 + 6000L, createdAt = day4 + 6000L, updatedAt = day4 + 6000L, matchWindowExpiresAt = day4 + 126_000L)
        )
        reply = decision("MERGE", """{"amount":"18.90","merchant":"财付通"}""", ref = "c999")
        val badRef = pipeline.processNotification(
            RawNotificationInput("cmb.pb", "招商银行", "bad-ref", day4 + 7000L, "招行", "消费18.90元")
        ) as PipelineOutcome.PendingReview
        assertTrue(openId in badRef.candidateIds)
    }

}
