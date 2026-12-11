package com.solstice.ledger.feature.entry

import java.math.BigDecimal
import com.solstice.ledger.core.model.MoneyFormatters

/**
 * 记账页计算器算式求值器（支持 + / - 连续运算与 2 位小数约束）
 */
internal object LedgerCalculator {
    fun formatMinor(amountMinor: Long, currency: String = "CNY"): String = MoneyFormatters.formatPlainNumber(amountMinor, currency)

    fun appendDigit(expr: String, digit: Char): String {
        val lastToken = currentOperand(expr)
        val dotIndex = lastToken.indexOf('.')
        if (dotIndex >= 0 && lastToken.length - dotIndex - 1 >= 2) return expr
        if (lastToken == "0") {
            return expr.dropLast(1) + digit
        }
        if (lastToken.length >= 10) return expr
        return expr + digit
    }

    fun appendDot(expr: String): String {
        val lastToken = currentOperand(expr)
        if (lastToken.contains('.') || lastToken.length >= 10) return expr
        return if (lastToken.isEmpty()) "${expr}0." else "$expr."
    }

    fun appendOperator(expr: String, op: Char): String {
        if (expr.isEmpty()) return ""
        val last = expr.last()
        return when {
            last == '+' || last == '-' -> expr.dropLast(1) + op
            last == '.' -> expr.dropLast(1) + op
            else -> expr + op
        }
    }

    fun backspace(expr: String): String = if (expr.isNotEmpty()) expr.dropLast(1) else ""

    fun hasPendingOperator(expr: String): Boolean =
        expr.drop(1).any { it == '+' || it == '-' }

    fun evaluateToMinor(expr: String): Long? {
        if (expr.isBlank()) return null
        val cleaned = expr.trimEnd('+', '-', '.')
        if (cleaned.isEmpty() || cleaned.any { it !in '0'..'9' && it !in ".+-" }) return null

        var total = BigDecimal.ZERO
        var start = 0
        for (i in 1..cleaned.length) {
            if (i == cleaned.length || cleaned[i] == '+' || cleaned[i] == '-') {
                total += cleaned.substring(start, i).toBigDecimalOrNull() ?: return null
                start = i
            }
        }
        return MoneyFormatters.parseMajorToMinor(total.toPlainString())
    }

    private fun currentOperand(expr: String): String {
        val idx = maxOf(expr.lastIndexOf('+'), expr.lastIndexOf('-'))
        return if (idx < 0) expr else expr.substring(idx + 1)
    }
}
