package com.solstice.ledger.core.store

import androidx.room.*
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.feature.autocapture.TransactionPipeline
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class RepeatPeriod(val label: String, val unit: ChronoUnit) {
    DAILY("天", ChronoUnit.DAYS),
    WEEKLY("周", ChronoUnit.WEEKS),
    MONTHLY("月", ChronoUnit.MONTHS)
}

// 日历计划按当地日期和时分重复。始终以原始起始日为锚点，2 月截短不影响 3 月。
@Entity(tableName = "fixed_plans")
data class FixedPlan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val amount: Long,
    val currency: String,
    val category: String,
    val secondary: String,
    val startDay: Long,
    val period: RepeatPeriod,
    val paused: Boolean = false,
    val activeFrom: Long = startDay,
    // 旧计划没有指定时刻，仍按确认时刻入账。
    val startMinute: Int? = null,
    @ColumnInfo(defaultValue = "''") val note: String = "",
    @ColumnInfo(defaultValue = "1") val interval: Int = 1
) {
    init {
        require(interval > 0)
    }

    fun start(): LocalDate = LocalDate.ofEpochDay(startDay)

    fun time(): LocalTime? = startMinute?.let { LocalTime.of(it / 60, it % 60) }
    fun title(): String = name.ifBlank { secondary.ifBlank { category } }
    fun scheduleLabel(): String = listOfNotNull(cycleLabel(), time()?.toString()).joinToString(" ")

    fun cycleLabel(): String {
        if (interval > 1) {
            val unit = if (period == RepeatPeriod.MONTHLY) "个月" else period.label
            return "每 $interval $unit"
        }
        return when (period) {
            RepeatPeriod.DAILY -> "每天"
            RepeatPeriod.WEEKLY -> "每周" + "一二三四五六日"[start().dayOfWeek.value - 1]
            RepeatPeriod.MONTHLY -> "每月${start().dayOfMonth}日"
        }
    }

    fun occurs(date: LocalDate): Boolean = upcoming(date).firstOrNull() == date

    fun upcoming(from: LocalDate): Sequence<LocalDate> {
        if (paused) return emptySequence()
        val anchor = start()
        val first = LocalDate.ofEpochDay(maxOf(from.toEpochDay(), activeFrom, startDay))
        val unit = period.unit
        val elapsed = anchor.until(first, unit)
        val limit = anchor.until(LocalDate.MAX, unit)
        // 从起始日计算每一期，避免短月截断或修改生效日改变后续日期。
        return generateSequence(elapsed - elapsed % interval) { it + interval }
            .takeWhile { it <= limit }
            .map { anchor.plus(it, unit) }
            .dropWhile { it < first }
    }
}

// 每个计划每天至多处理一次。删除已入账的账单不会让该期重新出现。
@Entity(
    tableName = "fixed_decisions", primaryKeys = ["planId", "day"],
    indices = [Index(value = ["expenseId"], unique = true)],
    foreignKeys = [
        ForeignKey(entity = FixedPlan::class, parentColumns = ["id"], childColumns = ["planId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ExpenseEntity::class, parentColumns = ["id"], childColumns = ["expenseId"], onDelete = ForeignKey.SET_NULL)
    ]
)
data class FixedDecision(val planId: Long, val day: Long, val expenseId: Long?)

data class DueExpense(val plan: FixedPlan, val date: LocalDate) {
    fun isDue(now: LocalDateTime): Boolean = date.atTime(plan.time() ?: LocalTime.MIN) <= now

    fun matches(expense: Expense) = !expense.isRefunded && expense.transactionType == TransactionType.EXPENSE &&
        expense.amountMinor == plan.amount && expense.currency == plan.currency &&
        LedgerTimeFormatters.toLocalDate(expense.occurredAt) == date
}

data class FixedSchedule(
    val plans: List<FixedPlan> = emptyList(),
    val decisions: List<FixedDecision> = emptyList()
) {
    val posted = decisions.mapNotNullTo(mutableSetOf()) { it.expenseId }
    private val handled = decisions.mapTo(mutableSetOf()) { it.planId to it.day }

    fun candidates(due: DueExpense, expenses: List<Expense>): Sequence<Expense> =
        expenses.asSequence().filter { it.id !in posted && due.matches(it) }

    fun pending(month: YearMonth): List<DueExpense> = plans.flatMap { plan ->
        plan.upcoming(month.atDay(1)).takeWhile { it <= month.atEndOfMonth() }
            .filter { (plan.id to it.toEpochDay()) !in handled }
            .map { DueExpense(plan, it) }.toList()
    }.sortedBy { it.date }

    fun firstPending(plan: FixedPlan): LocalDate? = plan.upcoming(plan.start())
        .firstOrNull { (plan.id to it.toEpochDay()) !in handled }
}

@Dao
interface FixedDao {
    @Query("SELECT * FROM fixed_plans ORDER BY id DESC") fun observePlans(): Flow<List<FixedPlan>>
    @Query("SELECT * FROM fixed_decisions") fun observeDecisions(): Flow<List<FixedDecision>>
    @Query("SELECT * FROM fixed_plans WHERE id = :id") suspend fun plan(id: Long): FixedPlan?
    @Query("SELECT * FROM fixed_decisions WHERE planId = :id AND day = :day")
    suspend fun decision(id: Long, day: Long): FixedDecision?
    @Insert suspend fun insert(plan: FixedPlan): Long
    @Update suspend fun update(plan: FixedPlan): Int
    @Delete suspend fun remove(plan: FixedPlan)
    @Insert suspend fun record(decision: FixedDecision)
    @Query("DELETE FROM fixed_decisions WHERE planId = :id AND day = :day AND expenseId IS NULL")
    suspend fun restore(id: Long, day: Long)
    @Query("UPDATE OR IGNORE fixed_decisions SET expenseId = :target WHERE expenseId = :source")
    suspend fun reassign(source: Long, target: Long)
}

class FixedExpenses(private val db: LedgerDatabase, private val pipeline: TransactionPipeline) {
    private val dao = db.fixedDao()
    val schedule = combine(dao.observePlans(), dao.observeDecisions(), ::FixedSchedule)

    suspend fun save(plan: FixedPlan) {
        require(plan.amount > 0 && CategoryTaxonomy.isValidSelection(TransactionType.EXPENSE, plan.category, plan.secondary))
        require(plan.startMinute == null || plan.startMinute in 0 until 1440)
        if (plan.id == 0L) dao.insert(plan) else check(dao.update(plan) == 1)
    }

    suspend fun remove(plan: FixedPlan) = dao.remove(plan)

    suspend fun restore(decision: FixedDecision) = dao.restore(decision.planId, decision.day)

    // 同一事务中核对计划、创建手动账单和凭证、锁定本期，避免连点或中断产生重复。
    suspend fun resolve(due: DueExpense, skip: Boolean = false, existingId: Long? = null): Long? = db.withTransaction {
        val (plan, date) = due
        val day = date.toEpochDay()
        check(dao.plan(plan.id) == plan && plan.occurs(date))
        dao.decision(plan.id, day)?.let { return@withTransaction it.expenseId }
        val now = LocalDateTime.now()
        require(skip || due.isDue(now))
        val id = when {
            skip -> null
            existingId != null -> {
                val row = checkNotNull(db.expenseDao().getByIdWithCount(existingId))
                check(due.matches(row.expense.toDomain(row.evidenceCount)))
                existingId
            }
            else -> pipeline.saveDraft(
                PendingExpenseDraft(
                    transactionType = TransactionType.EXPENSE,
                    amountMinor = plan.amount,
                    currency = plan.currency,
                    merchant = plan.name,
                    categoryPrimary = plan.category,
                    categorySecondary = plan.secondary,
                    note = plan.note,
                    occurredAt = date.atTime(plan.time() ?: now.toLocalTime())
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                )
            )
        }
        dao.record(FixedDecision(plan.id, day, id))
        id
    }
}
