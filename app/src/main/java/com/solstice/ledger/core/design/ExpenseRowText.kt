package com.solstice.ledger.core.design

import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.LedgerTimeFormatters
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class ExpenseRowTimeFormat {
    TIME_ONLY,
    NUMERIC_DATE_TIME,
    CHINESE_DATE_TIME
}

private val chineseDateTime = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)

/**
 * 账单行标题：优先商户；商户为空或只是一级分类名（手动记账时系统回填）时，
 * 改用更具体的二级分类，二级也为空才显示一级分类。保证同一行不重复写两次分类。
 */
internal fun expenseRowTitle(expense: Expense): String {
    val merchant = expense.merchant.trim()
    val primary = expense.categoryPrimary.trim()
    val secondary = expense.categorySecondary.trim()
    return when {
        merchant.isNotEmpty() && merchant != primary -> merchant
        secondary.isNotEmpty() -> secondary
        primary.isNotEmpty() -> primary
        else -> merchant.ifEmpty { "未分类" }
    }
}

/** 搜索页通过 [withDate] 显示数字日期，首页默认只显示时间。 */
internal fun expenseRowSubtitle(expense: Expense, withDate: Boolean = false): String =
    expenseRowSubtitle(
        expense,
        if (withDate) ExpenseRowTimeFormat.NUMERIC_DATE_TIME else ExpenseRowTimeFormat.TIME_ONLY
    )

internal fun expenseRowSubtitle(expense: Expense, timeFormat: ExpenseRowTimeFormat): String {
    val time = when (timeFormat) {
        ExpenseRowTimeFormat.TIME_ONLY -> LedgerTimeFormatters.formatTime(expense.occurredAt)
        ExpenseRowTimeFormat.NUMERIC_DATE_TIME -> LedgerTimeFormatters.formatDateTime(expense.occurredAt)
        ExpenseRowTimeFormat.CHINESE_DATE_TIME -> Instant.ofEpochMilli(expense.occurredAt)
            .atZone(ZoneId.systemDefault()).format(chineseDateTime)
    }
    val method = expense.paymentMethodDisplay().trim()
    return if (method.isNotEmpty()) "$time · $method" else time
}
