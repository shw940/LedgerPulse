package com.solstice.ledger.core.model

import java.text.DecimalFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class CurrencyOption(
    val code: String,
    val symbol: String,
    val nameZh: String
)

object MoneyFormatters {
    private val decimalFormat = DecimalFormat("0.00")

    val supportedCurrencies: List<CurrencyOption> = listOf(
        CurrencyOption(code = "CNY", symbol = "¥", nameZh = "人民币"),
        CurrencyOption(code = "USD", symbol = "$", nameZh = "美元"),
        CurrencyOption(code = "HKD", symbol = "HK$", nameZh = "港币"),
        CurrencyOption(code = "EUR", symbol = "€", nameZh = "欧元"),
        CurrencyOption(code = "JPY", symbol = "JP¥", nameZh = "日元"),
        CurrencyOption(code = "GBP", symbol = "£", nameZh = "英镑")
    )

    fun currencySymbol(currency: String): String = when (currency.uppercase(Locale.ROOT)) {
        "CNY", "RMB" -> "¥"
        "USD" -> "$"
        "EUR" -> "€"
        "JPY" -> "JP¥"
        "HKD" -> "HK$"
        "GBP" -> "£"
        else -> "$currency "
    }

    /**
     * 记账页/详情页胶囊按钮简短标识：
     * - 单字符符号拼标准三字码（如 ¥ CNY、$ USD、€ EUR、£ GBP）；
     * - 自带地区前缀的符号直接展示（如 HK$、JP¥），避免 HK$ HKD / JP¥ JPY 重复拼接。
     */
    fun currencyChipLabel(currency: String): String {
        val code = currency.uppercase(Locale.ROOT).ifBlank { "CNY" }
        val sym = currencySymbol(code).trim()
        return if (sym.any { it in 'A'..'Z' }) sym else "$sym $code"
    }

    fun formatAmount(amountMinor: Long, currency: String = "CNY", withMinus: Boolean = false): String {
        val major = kotlin.math.abs(amountMinor) / 100.0
        val sign = when {
            amountMinor < 0L -> "−"
            withMinus -> "−"
            else -> ""
        }
        return "$sign${currencySymbol(currency)}${decimalFormat.format(major)}"
    }

    fun formatSignedAmount(
        amountMinor: Long,
        currency: String = "CNY",
        type: TransactionType
    ): String {
        val major = kotlin.math.abs(amountMinor) / 100.0
        val sign = if (type == TransactionType.INCOME) "+" else "−"
        return "$sign${currencySymbol(currency)}${decimalFormat.format(major)}"
    }

    fun formatSignedBalance(balanceMinor: Long, currency: String = "CNY"): String {
        val major = kotlin.math.abs(balanceMinor) / 100.0
        val sign = if (balanceMinor < 0L) "−" else ""
        return "$sign${currencySymbol(currency)}${decimalFormat.format(major)}"
    }

    fun formatPlainNumber(amountMinor: Long): String = decimalFormat.format(amountMinor / 100.0)

    fun parseMajorToMinor(input: String): Long? {
        val cleaned = input.trim().replace(",", "").replace("¥", "").replace("￥", "")
        if (cleaned.isEmpty()) return null
        val value = cleaned.toDoubleOrNull() ?: return null
        if (value <= 0.0) return null
        return Math.round(value * 100.0)
    }

    /**
     * 解析允许为负数的商品单价（用于红包/满减等负价优惠抵扣项，例如 "-5" / "−5.00" -> -500L；0 返回 null）。
     */
    fun parseSignedMajorToMinor(input: String): Long? {
        val cleaned = input.trim()
            .replace(",", "")
            .replace("¥", "")
            .replace("￥", "")
            .replace("−", "-")
        if (cleaned.isEmpty() || cleaned == "-") return null
        val value = cleaned.toDoubleOrNull() ?: return null
        val minor = Math.round(value * 100.0)
        return minor.takeIf { it != 0L }
    }
}

object LedgerTimeFormatters {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val timeOnly = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
    private val timeWithSec = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.CHINA)
    private val dateTime = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)
    private val fullDateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
    private val dayHeader = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA)
    private val monthTitle = DateTimeFormatter.ofPattern("yyyy年M月", Locale.CHINA)

    fun formatTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).format(timeOnly)

    fun formatTimeWithSeconds(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).format(timeWithSec)

    fun formatDateTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).format(dateTime)

    fun formatFullDateTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).format(fullDateTime)

    fun toLocalDate(epochMillis: Long): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

    fun formatDayHeader(date: LocalDate): String {
        val today = LocalDate.now(zone)
        return when (date) {
            today -> "今天 · ${date.format(dayHeader)}"
            today.minusDays(1) -> "昨天 · ${date.format(dayHeader)}"
            else -> date.format(dayHeader)
        }
    }

    fun formatMonth(month: YearMonth): String = month.format(monthTitle)

    private val dateTimePatterns = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy-M-d H:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-M-d H:mm")
    )
    private val dateOnlyPatterns = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd"),
        DateTimeFormatter.ofPattern("yyyy-M-d")
    )

    fun monthRangeMillis(month: YearMonth): Pair<Long, Long> {
        val start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return start to end
    }

    fun parseOccurredAtText(raw: String): Long? {
        val cleaned = raw.trim()
            .replace('/', '-')
            .replace('T', ' ')
            .replace("年", "-")
            .replace("月", "-")
            .replace("日", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return null
        for (fmt in dateTimePatterns) {
            try {
                val ldt = LocalDateTime.parse(cleaned, fmt)
                return ldt.atZone(zone).toInstant().toEpochMilli()
            } catch (_: Exception) {
                // try next pattern
            }
        }
        for (fmt in dateOnlyPatterns) {
            try {
                val ld = LocalDate.parse(cleaned, fmt)
                return ld.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            } catch (_: Exception) {
                // try next pattern
            }
        }
        return null
    }
}
