package com.solstice.ledger.ui.home

import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.LedgerTimeFormatters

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

/**
 * 账单行副标题：「HH:mm · 支付方式」，支付方式为空时只显示时间；
 * [withDate] 为 true 时（跨日的搜索结果）时间带上日期「MM-dd HH:mm」。
 */
internal fun expenseRowSubtitle(expense: Expense, withDate: Boolean = false): String {
    val time = if (withDate) {
        LedgerTimeFormatters.formatDateTime(expense.occurredAt)
    } else {
        LedgerTimeFormatters.formatTime(expense.occurredAt)
    }
    val method = expense.paymentMethodDisplay().trim()
    return if (method.isNotEmpty()) "$time · $method" else time
}
