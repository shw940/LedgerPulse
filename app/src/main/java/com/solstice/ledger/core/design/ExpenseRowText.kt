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

/** 商户为空或与一级分类同名时，优先展示二级分类。 */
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
    return when (timeFormat) {
        ExpenseRowTimeFormat.TIME_ONLY -> LedgerTimeFormatters.formatTime(expense.occurredAt)
        ExpenseRowTimeFormat.NUMERIC_DATE_TIME -> LedgerTimeFormatters.formatDateTime(expense.occurredAt)
        ExpenseRowTimeFormat.CHINESE_DATE_TIME -> Instant.ofEpochMilli(expense.occurredAt)
            .atZone(ZoneId.systemDefault()).format(chineseDateTime)
    }
}
