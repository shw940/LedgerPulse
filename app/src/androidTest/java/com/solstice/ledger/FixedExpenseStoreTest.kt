package com.solstice.ledger

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.solstice.ledger.core.ai.OpenAiCompatibleClient
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.*
import com.solstice.ledger.feature.autocapture.NotificationDecisionEngine
import com.solstice.ledger.feature.autocapture.TransactionPipeline
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FixedExpenseStoreTest {
    @Test fun confirmationIsAtomicAndReusingAnExpenseDoesNotDoubleCount() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        try {
            val store = RoomLedgerStore(db)
            val settings = { AiSettings() }
            val engine = NotificationDecisionEngine(OpenAiCompatibleClient(settings), settings)
            val pipeline = TransactionPipeline(store, engine, settings)
            val fixed = FixedExpenses(db, pipeline)
            val today = LocalDate.now()
            val start = today.minusDays(3)
            val plan = FixedPlan(name = "会员", amount = 1090, currency = "CNY", category = "娱乐",
                secondary = "影音会员", startDay = start.toEpochDay(), period = RepeatPeriod.DAILY,
                startMinute = 0, note = "会员续费", interval = 3)
            fixed.save(plan)
            val rule = fixed.schedule.first().plans.single()
            assertTrue(store.getAllExpenses().isEmpty())
            assertEquals(plan.copy(id = rule.id), rule)
            assertTrue(runCatching { fixed.resolve(DueExpense(rule, today.minusDays(1))) }.isFailure)
            val due = DueExpense(rule, start)
            val ids = List(4) { async(Dispatchers.IO) { fixed.resolve(due) } }.awaitAll()
            val bill = store.getAllExpenses().single()
            assertEquals(setOf(bill.id), ids.toSet())
            assertEquals(start, LedgerTimeFormatters.toLocalDate(bill.occurredAt))
            assertEquals("00:00", LedgerTimeFormatters.formatTime(bill.occurredAt))
            assertEquals("会员续费", bill.note)
            assertEquals(1, store.getEvidencesForExpense(bill.id).size)
            val next = DueExpense(rule, today)
            fixed.resolve(next, skip = true)
            val skipped = fixed.schedule.first().decisions.single { it.expenseId == null }
            assertFalse(next in fixed.schedule.first().pending(YearMonth.from(today)))
            fixed.restore(skipped)
            assertTrue(next in fixed.schedule.first().pending(YearMonth.from(today)))
            assertTrue(runCatching { fixed.resolve(next, existingId = bill.id) }.isFailure)
            val linked = pipeline.saveDraft(
                PendingExpenseDraft(TransactionType.EXPENSE, 1090, "CNY", "平台", "娱乐", occurredAt = System.currentTimeMillis())
            )
            assertEquals(linked, fixed.resolve(next, existingId = linked))
            assertEquals(2, store.getAllExpenses().size)
            assertTrue(runCatching { fixed.resolve(DueExpense(rule, today.plusDays(3))) }.isFailure)
            store.deleteExpense(bill.id)
            assertFalse(due in fixed.schedule.first().pending(YearMonth.from(start)))
            fixed.remove(rule)
            assertEquals(linked, store.getAllExpenses().single().id)
            assertTrue(fixed.schedule.first().decisions.isEmpty())
        } finally {
            db.close()
        }
    }
}
