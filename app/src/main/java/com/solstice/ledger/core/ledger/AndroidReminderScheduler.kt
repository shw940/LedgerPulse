package com.solstice.ledger.core.ledger

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.solstice.ledger.R
import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.store.LedgerStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 2 分钟合并窗口到期后的单次汇总提醒调度器：
 * - 固定以首条凭证创建时间起满 2 分钟（演示模式 12 秒）触发一次；
 * - 若 2 分钟内用户已手动打开编辑过账单（editedByUser == true）或已删除，则静默跳过；
 * - 弹出单条 Material 通知，展示最终合并后的商户、金额、分类与关联凭证数，并附「查看/修改」快捷按钮。
 */
class AndroidReminderScheduler(
    private val context: Context,
    private val store: LedgerStore,
    private val scope: CoroutineScope,
    private val openExpenseIntentFactory: (Long) -> Intent
) : ExpenseReminderScheduler {

    private val jobs = ConcurrentHashMap<Long, Job>()

    init {
        ensureNotificationChannel()
    }

    override fun scheduleReminder(expenseId: Long, delayMillis: Long) {
        // 如果已为该账单安排过提醒，不顺延原窗口时间
        if (jobs.containsKey(expenseId)) {
            AppLogger.d("Reminder", "汇总提醒已安排 账单ID=$expenseId")
            return
        }

        val job = scope.launch {
            try {
                delay(delayMillis.coerceAtLeast(1_000L))
                val expense = store.getExpenseById(expenseId)
                if (expense == null) {
                    AppLogger.d("Reminder", "账单已删除，跳过汇总提醒 账单ID=$expenseId")
                    return@launch
                }
                if (expense.reminderHandled || expense.editedByUser) {
                    AppLogger.d("Reminder", "跳过汇总提醒 账单ID=$expenseId 已处理=${expense.reminderHandled} 已编辑=${expense.editedByUser}")
                    return@launch
                }
                val evidences = store.getEvidencesForExpense(expenseId)
                // 仅在真正发生过合并（关联凭证 >= 2）时通知用户
                if (evidences.size < 2) {
                    AppLogger.d("Reminder", "凭证不足，跳过汇总提醒 账单ID=$expenseId")
                    return@launch
                }
                postSummaryNotification(expense.id, expense.merchant, expense.amountMinor, expense.currency, expense.categoryDisplay(), evidences.size)
                store.markReminderHandled(expenseId)
            } finally {
                jobs.remove(expenseId)
            }
        }
        jobs[expenseId] = job
    }

    override fun cancelReminder(expenseId: Long) {
        jobs.remove(expenseId)?.cancel()
        NotificationManagerCompat.from(context).cancel(notificationIdFor(expenseId))
    }

    override fun notifyImmediateUpdate(expenseId: Long, title: String, detail: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                AppLogger.w("Reminder", "缺少通知权限，跳过即时提醒 账单ID=$expenseId")
                return
            }
        }
        val openIntent = openExpenseIntentFactory(expenseId)
        val notifId = 40_000 + (expenseId % 10_000).toInt()
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle(title)
            .setContentText(detail)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .addAction(0, "查看核对", pendingIntent)
            .build()
        NotificationManagerCompat.from(context).notify(notifId, notification)
        AppLogger.d("Reminder", "即时提醒已发送 账单ID=$expenseId")
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "自动记账汇总提醒",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "合并窗口（2分钟）结束后发送 1 条汇总记账结果通知"
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun postSummaryNotification(
        expenseId: Long,
        merchant: String,
        amountMinor: Long,
        currency: String,
        categoryText: String,
        evidenceCount: Int
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                AppLogger.w("Reminder", "缺少通知权限，跳过汇总提醒 账单ID=$expenseId")
                return
            }
        }

        val amountStr = MoneyFormatters.formatAmount(amountMinor, currency, withMinus = true)
        val openIntent = openExpenseIntentFactory(expenseId)
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationIdFor(expenseId),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val detailLine = if (evidenceCount > 1) {
            "$categoryText · 已自动关联 $evidenceCount 条凭证"
        } else {
            "$categoryText · 自动记账完成"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle("已记账：$merchant $amountStr")
            .setContentText(detailLine)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .addAction(0, "查看 / 修改", pendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(notificationIdFor(expenseId), notification)
        AppLogger.d("Reminder", "汇总提醒已发送 账单ID=$expenseId 凭证数=$evidenceCount")
    }

    private fun notificationIdFor(expenseId: Long): Int = 30_000 + (expenseId % 10_000).toInt()

    companion object {
        const val CHANNEL_ID = "ledger_expense_summary"
    }
}
