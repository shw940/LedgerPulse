package com.solstice.ledger.feature.entry

import java.math.BigDecimal
import kotlin.math.roundToLong

/**
 * 记账页计算器算式求值器（支持 + / - 连续运算与 2 位小数约束）
 */
internal object LedgerCalculator {
    fun formatMinor(amountMinor: Long): String = BigDecimal.valueOf(amountMinor, 2).toPlainString()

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
        if (cleaned.isBlank()) return null

        var acc = 0.0
        var sign = 1
        var numBuf = StringBuilder()

        fun flush() {
            if (numBuf.isNotEmpty()) {
                val v = numBuf.toString().toDoubleOrNull() ?: 0.0
                acc += sign * v
                numBuf = StringBuilder()
            }
        }

        for (i in cleaned.indices) {
            val ch = cleaned[i]
            if ((ch == '+' || ch == '-') && i > 0) {
                flush()
                sign = if (ch == '+') 1 else -1
            } else {
                numBuf.append(ch)
            }
        }
        flush()

        val minor = (acc * 100.0).roundToLong()
        return minor.takeIf { it > 0L }
    }

    private fun currentOperand(expr: String): String {
        val idx = maxOf(expr.lastIndexOf('+'), expr.lastIndexOf('-'))
        return if (idx < 0) expr else expr.substring(idx + 1)
    }
}
