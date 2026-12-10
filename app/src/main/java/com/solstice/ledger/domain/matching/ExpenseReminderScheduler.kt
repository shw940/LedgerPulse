package com.solstice.ledger.domain.matching

/**
 * 2 分钟汇总提醒调度器抽象：
 * - 创建自动记账账单时，按固定到期时间（createdAt + delayMillis，正式 2 分钟）调度一次提醒；
 * - 若用户在 2 分钟内已手动编辑或删除账单，则静默取消提醒；
 * - 满 2 分钟窗口关闭后，统一弹出 1 条提醒通知告知用户本次记账结果与合并凭证数。
 */
interface ExpenseReminderScheduler {
    fun scheduleReminder(expenseId: Long, delayMillis: Long)
    fun cancelReminder(expenseId: Long)
    /** 仅在优惠差额修正实付或退款冲销/抵扣原账单时发送 1 次克制即时提醒 */
    fun notifyImmediateUpdate(expenseId: Long, title: String, detail: String) = Unit
}

object NoOpReminderScheduler : ExpenseReminderScheduler {
    override fun scheduleReminder(expenseId: Long, delayMillis: Long) = Unit
    override fun cancelReminder(expenseId: Long) = Unit
}
