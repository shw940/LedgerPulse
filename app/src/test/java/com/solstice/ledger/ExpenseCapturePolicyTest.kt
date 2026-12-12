package com.solstice.ledger

import com.solstice.ledger.core.ledger.ExpenseManager
import com.solstice.ledger.core.model.*
import com.solstice.ledger.core.store.toDomain
import com.solstice.ledger.core.store.toEntity
import com.solstice.ledger.feature.autocapture.NotificationDecisionEngine
import com.solstice.ledger.feature.autocapture.TransactionPipeline
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ExpenseCapturePolicyTest {
    private val now = LocalDateTime.of(2026, 11, 30, 23, 59).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val settings = AiSettings(listenerEnabled = true)

    private class Fixture(val time: Long, settings: AiSettings) {
        val store = InMemoryLedgerStore()
        val manager = ExpenseManager(store, clock = { time })
        var reply = ""
        val backend = NotificationTestTransport { reply }
        val pipeline = TransactionPipeline(store, NotificationDecisionEngine(backend) { settings }, { settings }, clock = { time })
        suspend fun send(source: String, body: String, result: String, offset: Long = 0, key: String = source): PipelineOutcome {
            reply = result
            return pipeline.processNotification(RawNotificationInput(source, source, key, time + offset, "交易提醒", body))
        }
        suspend fun conflict(): Pair<Expense, Long> {
            send("店铺", "咖啡店微信支付30元", decision("CREATE", """{"amount":"30","merchant":"咖啡店"}"""))
            val pending = send("支付", "咖啡店微信支付25元",
                decision("MERGE", """{"amount":"25","merchant":"咖啡店","order_total":"30"}""", "c1", true)
            ) as PipelineOutcome.PendingReview
            return store.getAllExpenses().single() to pending.evidenceId
        }
    }

    @Test
    fun verifiedDiscountIsIndependentOfArrivalOrderAndCrossesMidnight() = runTest {
        for (discountFirst in listOf(true, false)) {
            val f = Fixture(now, settings)
            for (i in 0..1) {
                val paid = (i == 0) == discountFirst
                val result = f.send(if (paid) "钱包" else "商户",
                    if (paid) "咖啡店微信支付，原价30元，优惠5元，实付25元" else "咖啡店微信支付30元",
                    decision(if (i == 0) "CREATE" else "MERGE",
                        if (paid) """{"amount":"25","merchant":"咖啡店","order_total":"30"}"""
                        else """{"amount":"30","merchant":"咖啡店"}""", if (i == 1) "c1" else null), i * 120_000L)
                if (i == 1) assertTrue(result is PipelineOutcome.MatchedExisting)
            }
            val bill = f.store.getAllExpenses().single()
            assertEquals(2500L, bill.amountMinor)
            val sources = f.store.getEvidencesForExpense(bill.id)
            assertEquals(2, sources.size)
            val paid = sources.single { it.amountMinor == 2500L }.toEntity().toDomain()
            assertEquals(3000L, paid.verifiedOriginalMinor)
            assertTrue(paid.timeReliable)
        }
    }

    @Test
    fun fiveResolutionsAreExclusiveAndOnlyExplicitConfirmationCanChangeAmount() = runTest {
        for (choice in listOf("keep", "replace", "custom", "separate", "ignore")) {
            val f = Fixture(now, settings)
            val (bill, id) = f.conflict()
            assertEquals(3000L, bill.amountMinor)
            val amount = when (choice) {
                "replace" -> 2500L
                "custom" -> 2750L
                else -> 3000L
            }
            when (choice) {
                "separate" -> assertNotNull(f.manager.resolvePendingCreateNew(id))
                "ignore" -> f.manager.resolvePendingIgnore(id)
                else -> {
                    val updated = f.manager.resolvePendingMerge(id, bill.id, amount, bill)!!
                    assertTrue(ExpenseField.AMOUNT in updated.userLockedFields)
                    assertEquals(2, f.store.getEvidencesForExpense(bill.id).size)
                }
            }
            assertEquals(if (choice == "separate") 5500L else amount, f.store.getAllExpenses().sumOf { it.amountMinor })
            assertTrue(f.store.observePendingEvidences().first().isEmpty())
            assertNull(f.manager.resolvePendingCreateNew(id))
        }
    }

    @Test
    fun staleOrInvalidConfirmationDoesNotOverwriteChanges() = runTest {
        val f = Fixture(now, settings)
        val (bill, id) = f.conflict()
        assertNull(f.manager.resolvePendingMerge(id, bill.id, 0, bill))
        f.store.updateExpense(bill.copy(amountMinor = 1100))
        assertNull(f.manager.resolvePendingMerge(id, bill.id, 2500, bill))
        assertEquals(1100L, f.store.getAllExpenses().single().amountMinor)
        assertEquals(id, f.store.observePendingEvidences().first().single().id)
    }

    @Test
    fun uncertainTimeChannelOrManualChangeBlocksAutomaticMerge() = runTest {
        for (case in listOf("date", "channel", "late", "locked")) {
            val f = Fixture(now, settings)
            f.send("商家", "咖啡店微信支付30元", decision("CREATE",
                if (case == "date") """{"amount":"30","merchant":"咖啡店","occurred_at":"11-30"}"""
                else """{"amount":"30","merchant":"咖啡店"}"""))
            val target = f.store.getAllExpenses().single()
            if (case == "locked") f.store.updateExpense(target.copy(userLockedFields = setOf(ExpenseField.AMOUNT)))
            val result = f.send("钱包", (if (case == "channel") "支付宝" else "微信支付") + "咖啡店优惠5元实付25元",
                decision("MERGE", """{"amount":"25","merchant":"咖啡店"}""", "c1"), if (case == "late") 300_001 else 1000)
            assertTrue(case, result is PipelineOutcome.PendingReview)
            assertEquals(3000L, f.store.getAllExpenses().single().amountMinor)
        }
    }

    @Test
    fun ambiguousRefundCanOnlyBeAssignedToAnExpenseManually() = runTest {
        val f = Fixture(now, settings)
        repeat(2) { i ->
            f.send("商家", "咖啡店微信支付30元", decision("CREATE", """{"amount":"30","merchant":"咖啡店"}"""), i * 1000L, "key$i")
        }
        assertEquals(2, f.store.getAllExpenses().size)
        val pending = f.send("钱包", "咖啡店退款到账10元",
            decision("REFUND", """{"amount":"10","merchant":"咖啡店","tx_type":"INCOME"}""", "c1"), 120_000) as PipelineOutcome.PendingReview
        assertEquals(2, pending.candidateIds.size)
        assertNull(f.manager.resolvePendingCreateNew(pending.evidenceId))
        assertEquals(6000L, f.store.getAllExpenses().sumOf { it.amountMinor })
        f.manager.resolvePendingMerge(pending.evidenceId, pending.candidateIds.first())
        assertEquals(5000L, f.store.getAllExpenses().sumOf { it.amountMinor })
    }

    @Test
    fun incomeCannotEnterFromAutomationRetryReviewOrScreenshot() = runTest {
        val f = Fixture(now, settings)
        val manual = f.pipeline.createManualExpense(TransactionType.INCOME, 1500, merchant = "工资", categoryPrimary = "工资")
        for (action in listOf("CREATE", "MERGE", "DEFER", "REFUND")) {
            val result = f.send(action, "交易15元",
                decision(action, """{"amount":"15","tx_type":"INCOME"}""", "c1"))
            assertTrue(result is PipelineOutcome.IgnoredNonExpense)
        }
        val failed = f.store.insertFailedNotification(FailedNotificationItem(packageName = "sms", appName = "银行",
            notificationKey = "old", postTime = now, title = "工资到账", body = "收到15元", eventFingerprint = "old",
            errorMessage = "offline", failedAt = now, sourceType = EvidenceSourceType.SMS))
        assertTrue(f.pipeline.retryFailedNotification(failed) is PipelineOutcome.IgnoredNonExpense)
        assertTrue(f.store.getAllFailedNotifications().isEmpty())
        assertTrue(f.store.observePendingEvidences().first().isEmpty())
        val legacy = f.store.getEvidencesForExpense(manual).single().copy(id = 0, expenseId = null,
            sourceType = EvidenceSourceType.BATCH_IMPORT, matchStatus = EvidenceMatchStatus.PENDING_REVIEW)
        val old = f.store.insertEvidence(legacy.toEntity().toDomain())
        assertEquals(EvidenceSourceType.BATCH_IMPORT, f.store.getEvidenceById(old)!!.sourceType)
        assertNull(f.manager.resolvePendingCreateNew(old))
        assertNull(f.manager.resolvePendingMerge(old, manual))
        assertTrue(runCatching {
            f.pipeline.commitScreenshotExpense(TransactionType.INCOME, 1500, "CNY", "工资", "工资", occurredAt = now)
        }.isFailure)
        assertEquals(manual, f.store.getAllExpenses().single().id)
    }

    @Test
    fun refundAmountMustBeInTheNotificationAndProcessingIsNotSettlement() = runTest {
        val f = Fixture(now, settings)
        f.send("shop", "咖啡店微信支付30元", decision("CREATE", """{"amount":"30","merchant":"咖啡店"}"""))
        val reply = decision("REFUND", """{"amount":"25","merchant":"咖啡店","tx_type":"INCOME"}""", "c1")
        assertTrue(f.send("wallet", "咖啡店退款处理中25元", reply) is PipelineOutcome.FilteredOut)
        assertTrue(f.send("bank", "咖啡店退款到账5元", reply) is PipelineOutcome.PendingReview)
        assertEquals(3000L, f.store.getAllExpenses().single().amountMinor)
    }
}
