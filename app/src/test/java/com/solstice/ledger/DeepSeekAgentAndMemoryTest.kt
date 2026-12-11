package com.solstice.ledger

import com.solstice.ledger.core.ledger.ExpenseManager
import com.solstice.ledger.core.ledger.ExpenseReminderScheduler
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.EvidenceMatchStatus
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.PipelineOutcome
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.store.LedgerStore
import com.solstice.ledger.core.store.MemoryLearner
import com.solstice.ledger.core.store.toDomain
import com.solstice.ledger.core.store.toEntity
import com.solstice.ledger.feature.autocapture.NotificationDecisionEngine
import com.solstice.ledger.feature.autocapture.NotificationPreQuery
import com.solstice.ledger.feature.autocapture.NotificationDeduplicator
import com.solstice.ledger.feature.autocapture.NotificationPreFilter
import com.solstice.ledger.feature.autocapture.TransactionPipeline
import com.solstice.ledger.service.SmsTransactionReceiver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
        val input = RawNotificationInput("system.sms", "银行短信", "search", now, "95555", "消费15.00元")
        val old = store.insertExpense(expense.copy(occurredAt = now - 7 * 86_400_000L))
        store.upsertMemory(MemoryType.MERCHANT_CATEGORY, "咖啡店", "餐饮")
        store.upsertMemory(MemoryType.OWN_CARD_LAST4, "1234", "招行卡 1234")
        val preQuery = NotificationPreQuery(store)
        val snapshot = preQuery.captureSnapshot(input)
        assertEquals(listOf(listOf(first, second)), batches)
        assertEquals(listOf("咖啡店"), snapshot.relevantMemories.map { it.matchKey })
        val client = NotificationTestTransport { decision("IGNORE") }
        val engine = NotificationDecisionEngine(client, ::settings)
        engine.decide(input, snapshot)
        val refund = input.copy(body = "尾号1234原路退回15.00元")
        val other = preQuery.captureSnapshot(refund)
        engine.decide(refund, other)
        assertEquals(listOf(old), other.refundCandidates.map { it.expense.id })
        assertEquals(setOf("1234", "咖啡店"), other.relevantMemories.map { it.matchKey }.toSet())
        assertEquals(client.systems.first(), client.systems.last())
        val candidates = client.requests.first().getJSONArray("candidates")
        assertEquals("c1", candidates.getJSONObject(0).getString("ref"))
        assertFalse(candidates.getJSONObject(0).has("id"))
        assertEquals("15.00", candidates.getJSONObject(0).getString("amount"))
        assertEquals(2, candidates.getJSONObject(0).getJSONArray("source_packages").length())
        assertEquals(0, candidates.getJSONObject(1).getJSONArray("source_packages").length())
    }

    private fun settings() = AiSettings()

    private val now = 1_700_000_000_000L
    private fun expense(amount: Long = 2000) = Expense(amountMinor = amount, merchant = "瑞幸咖啡",
        categoryPrimary = "餐饮", categorySecondary = "饮品", occurredAt = now, createdAt = now, updatedAt = now,
        matchWindowExpiresAt = now + 120_000L)

    @Test
    fun `delayed discount uses raw evidence and respects locked amount`() = runBlocking {
        val store = InMemoryLedgerStore()
        val id = store.insertExpense(expense())
        store.upsertMemory(MemoryType.OWN_CARD_LAST4, "1234", "招商银行储蓄卡 *1234")
        val reminders = RecordingReminderScheduler()
        val later = now + 90 * 60_000L
        var amount = "15.90"
        val engine = NotificationDecisionEngine(NotificationTestTransport {
            decision("MERGE", """{"amount":"$amount","merchant":"财付通","payment_method":"尾号1234","card_last4":"1234"}""",
                "c1", true, "微信立减金")
        }, ::settings)
        val pipeline = TransactionPipeline(store, engine, ::settings, reminders, clock = { later })
        val sms = RawNotificationInput("system.sms","银行短信","sms",later,"招商银行","尾号1234消费15.90元", sourceType = EvidenceSourceType.SMS)
        val result = pipeline.processNotification(sms) as PipelineOutcome.MatchedExisting
        val updated = store.getExpenseById(id)!!
        val ev = store.getEvidenceById(result.evidenceId)!!
        assertEquals(1590L, updated.amountMinor)
        assertEquals("瑞幸咖啡", updated.merchant)
        assertEquals("饮品", updated.categorySecondary)
        assertEquals("招商银行储蓄卡 *1234", updated.fundingAccount)
        assertEquals("尾号1234", ev.fundingAccount)
        assertEquals("财付通", ev.merchant)
        assertTrue(updated.note.contains("微信立减金"))
        store.updateExpense(updated.copy(userLockedFields = setOf(ExpenseField.AMOUNT)))
        amount = "12"
        pipeline.processNotification(sms.copy(body = "尾号1234消费12元"))
        assertEquals(1590L, store.getExpenseById(id)!!.amountMinor)
        assertEquals(1, reminders.immediate.size)
    }

    @Test
    fun `refund guards prevent duplicate credits and overpayment`() = runBlocking {
        val store = InMemoryLedgerStore()
        val id = store.insertExpense(expense(5000))
        var currency = "CNY"
        var amount = "15"
        var reverseDuringRequest = false
        var refundTimeText = "08:15"
        val engine = NotificationDecisionEngine(NotificationTestTransport {
            if (reverseDuringRequest) store.updateExpense(store.getExpenseById(id)!!.copy(isRefunded = true))
            decision("REFUND", """{"tx_type":"INCOME","amount":"$amount","currency":"$currency","occurred_at":"$refundTimeText"}""", "c1")
        }, ::settings)
        val later = now + 7 * 86_400_000L
        val pipeline = TransactionPipeline(store, engine, ::settings, clock = { later })
        suspend fun refund(key: String) = pipeline.processNotification(RawNotificationInput(key, key, key, later,
            "退款", "原路退回 $amount 元 $key"))
        assertTrue(refund("a") is PipelineOutcome.RefundApplied)
        refundTimeText = "10:35"
        assertTrue(refund("b") is PipelineOutcome.IgnoredNonExpense)
        assertEquals(3500L, store.getExpenseById(id)!!.amountMinor)
        currency = "JPY"
        assertTrue(refund("c") is PipelineOutcome.PendingReview)
        currency = "CNY"
        amount = "51"
        assertTrue(refund("d") is PipelineOutcome.PendingReview)
        amount = "35"
        assertTrue((refund("e") as PipelineOutcome.RefundApplied).isFullReversal)
        assertEquals(5000L, store.getExpenseById(id)!!.refundedAmountMinor)
        assertTrue(store.observeExpenses().first().isEmpty())
        store.updateExpense(expense().copy(id = id))
        reverseDuringRequest = true
        assertTrue(refund("f") is PipelineOutcome.IgnoredNonExpense)
        assertTrue(store.getAllExpenses().isEmpty())
    }

    @Test
    fun `refund without an original becomes income but an unknown reference requires review`() = runBlocking {
        val store = InMemoryLedgerStore()
        val original = store.insertExpense(expense())
        var ref: String? = "c999"
        val engine = NotificationDecisionEngine(NotificationTestTransport {
            decision("REFUND", """{"tx_type":"INCOME","amount":"15","currency":"CNY","merchant":"商家"}""", ref)
        }, ::settings)
        val pipeline = TransactionPipeline(store, engine, ::settings, clock = { now })
        val event = RawNotificationInput("wallet", "钱包", "refund", now, "退款", "退款到账15元")
        val review = pipeline.processNotification(event) as PipelineOutcome.PendingReview
        assertEquals(listOf(original), review.candidateIds)
        assertEquals(1, store.getAllExpenses().size)
        ref = null
        val fallback = pipeline.processNotification(event.copy(notificationKey = "other", body = "另一商家退款15元")) as PipelineOutcome.RefundApplied
        val income = store.getExpenseById(fallback.expenseId)!!
        assertEquals(com.solstice.ledger.core.model.TransactionType.INCOME, income.transactionType)
        assertEquals("退款", income.categoryPrimary)
        assertEquals(1500L, income.amountMinor)
    }

    @Test
    fun `refund relevance is ranked across the full month before applying the candidate limit`() = runBlocking {
        val store = InMemoryLedgerStore()
        val day = 86_400_000L
        val wanted = store.insertExpense(expense(1260).copy(merchant = "街角书店", occurredAt = now - 28 * day))
        repeat(35) { i -> store.insertExpense(expense().copy(merchant = "候选$i", occurredAt = now - day - i)) }
        val preQuery = NotificationPreQuery(store)
        val event = RawNotificationInput("bank", "银行", "a", now, "支付", "街角书店消费12.60元")
        assertTrue(preQuery.captureSnapshot(event).refundCandidates.isEmpty())
        val snapshot = preQuery.captureSnapshot(event.copy(title = "退款"))
        assertEquals(15, snapshot.refundCandidates.size)
        assertEquals(wanted, snapshot.refundCandidates.first().expense.id)
        assertEquals(15, snapshot.refToExpenseId.size)
    }

    @Test
    fun `malformed decisions queue SMS until one successful retry`() = runBlocking {
        val store = InMemoryLedgerStore()
        var reply = "truncated {"
        val client = NotificationTestTransport { reply }
        val pipeline = TransactionPipeline(store, NotificationDecisionEngine(client, ::settings),
            ::settings, clock = { now })
        val input = RawNotificationInput("system.sms","银行短信","sms",now,"扣款","尾号1234消费15元", sourceType = EvidenceSourceType.SMS)
        val id = (pipeline.processNotification(input) as PipelineOutcome.FailedQueued).failedItemId
        for (invalid in listOf(decision("UNKNOWN"), decision("CREATE", """{"amount_minor":1500}"""),
            decision("MERGE", """{"amount":"invalid"}""", "c999"), decision("REFUND", """{"amount":-5}"""), decision("DEFER"))) {
            reply = invalid
            assertTrue(pipeline.retryFailedNotification(id) is PipelineOutcome.FailedQueued)
        }
        assertTrue(store.getAllExpenses().isEmpty())
        assertTrue(store.observePendingEvidences().first().isEmpty())
        reply = decision("CREATE", """{"amount":"15"}""")
        val created = pipeline.retryFailedNotification(id) as PipelineOutcome.CreatedNew
        assertEquals(EvidenceSourceType.SMS, store.getEvidenceById(created.evidenceId)!!.sourceType)
        assertEquals(1500L, store.getExpenseById(created.expenseId)!!.amountMinor)
        assertTrue(store.getAllFailedNotifications().isEmpty())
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
                categoryPrimary = "购物",
                categorySecondary = "",
                occurredAt = now,
                createdAt = now,
                updatedAt = now,
                matchWindowExpiresAt = now + 120_000L
            )
        )
        val manager = ExpenseManager(store, clock = { now + 5_000L })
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
