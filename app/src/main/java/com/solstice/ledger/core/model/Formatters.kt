package com.solstice.ledger.core.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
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
    private val amountPattern = Regex("""([+-]?)(?:HK\$|JP¥|[¥￥\$€£])?\s*([+-]?)((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d*)?|\.\d+)([eE][+-]?\d+)?""")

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
        val sign = if (amountMinor < 0 || withMinus) "−" else ""
        return "$sign${currencySymbol(currency)}${formatPlainNumber(amountMinor, currency).removePrefix("-")}"
    }

    fun formatSignedAmount(amountMinor: Long, currency: String = "CNY", type: TransactionType): String {
        val sign = if (type == TransactionType.INCOME) "+" else "−"
        return "$sign${currencySymbol(currency)}${formatPlainNumber(amountMinor, currency).removePrefix("-")}"
    }

    fun formatSignedBalance(balanceMinor: Long, currency: String = "CNY"): String =
        formatAmount(balanceMinor, currency)

    fun formatPlainNumber(amountMinor: Long): String = formatPlainNumber(amountMinor, "CNY")

    fun formatPlainNumber(amountMinor: Long, currency: String): String =
        if (currency.equals("JPY", ignoreCase = true) && amountMinor % 100 == 0L) (amountMinor / 100).toString()
        else BigDecimal.valueOf(amountMinor, 2).toPlainString()

    fun parseMajorToMinor(input: String): Long? = parseSignedMajorToMinorAllowZero(input)?.takeIf { it > 0L }

    fun parseSignedMajorToMinor(input: String): Long? =
        parseSignedMajorToMinorAllowZero(input)?.takeIf { it != 0L }

    fun parseSignedMajorToMinorAllowZero(input: String): Long? {
        val match = amountPattern.matchEntire(input.trim().replace('−', '-')) ?: return null
        val (prefix, suffix, number, exponent) = match.destructured
        if (prefix.isNotEmpty() && suffix.isNotEmpty()) return null
        val value = (prefix + suffix + number.replace(",", "") + exponent).toBigDecimalOrNull() ?: return null
        if (value.signum() == 0) return 0L
        val integerDigits = value.precision().toLong() - value.scale()
        if (integerDigits > 17L) return null
        if (integerDigits < -2L) return 0L
        return try {
            value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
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

    data class ParsedOccurredAt(
        val epochMillis: Long,
        val hasTimeOfDay: Boolean
    )

    private val datePattern = Regex("""(?:(\d{4})-)?(\d{1,2})-(\d{1,2})(?: (.+))?""")
    private val dotDatePattern = Regex("""\b(\d{4})\.(\d{1,2})\.(\d{1,2})\b""")
    private val dotMonthDayPattern = Regex("""(?<!\d)(\d{1,2})\.(\d{1,2})(?=\s|$)""")
    private val chineseTimePattern = Regex("""(\d{1,2})时(\d{1,2})分(?:(\d{1,2})秒?)?""")
    private val isoTimezoneSuffix = Regex("""(?:\.\d{1,9})?(?:[Zz]|[+-]\d{2}:?\d{2})$""")
    private val clockPattern = DateTimeFormatter.ofPattern("H:mm[:ss]").withResolverStyle(java.time.format.ResolverStyle.STRICT)

    fun monthRangeMillis(month: YearMonth): Pair<Long, Long> {
        val start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return start to end
    }

    @JvmOverloads
    fun parseOccurredAtText(
        raw: String,
        referenceTimeMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Long? = parseOccurredAt(raw, referenceTimeMillis, zone)?.epochMillis

    fun parseOccurredAt(
        raw: String,
        referenceTimeMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): ParsedOccurredAt? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.contains('T') && isoTimezoneSuffix.containsMatchIn(trimmed)) {
            runCatching { java.time.OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
                .getOrNull()?.let { return ParsedOccurredAt(it, hasTimeOfDay = true) }
        }
        val cleaned = trimmed
            .let { dotDatePattern.replace(it, "$1-$2-$3") }
            .let { dotMonthDayPattern.replace(it, "$1-$2") }
            .let {
                chineseTimePattern.replace(it) { m ->
                    val sec = m.groupValues[3]
                    if (sec.isEmpty()) "${m.groupValues[1]}:${m.groupValues[2]}"
                    else "${m.groupValues[1]}:${m.groupValues[2]}:$sec"
                }
            }
            .replace('/', '-')
            .replace('T', ' ')
            .replace('年', '-')
            .replace('月', '-')
            .replace('日', ' ')
            .replace(isoTimezoneSuffix, "")
            .trim()
            .replace(Regex("\\s+"), " ")
        val reference = Instant.ofEpochMilli(referenceTimeMillis).atZone(zone)
        val date = datePattern.matchEntire(cleaned)
        return try {
            if (date == null) {
                val time = LocalTime.parse(cleaned, clockPattern)
                val today = reference.toLocalDate().atTime(time).atZone(zone)
                val resolved = if (today > reference.plusHours(1)) today.minusDays(1) else today
                ParsedOccurredAt(resolved.toInstant().toEpochMilli(), hasTimeOfDay = true)
            } else {
                val (year, month, day, timeText) = date.destructured
                val hasTime = timeText.isNotEmpty()
                val time = if (!hasTime) LocalTime.NOON else LocalTime.parse(timeText, clockPattern)
                val md = MonthDay.of(month.toInt(), day.toInt())
                val localDate = if (year.isNotEmpty()) {
                    LocalDate.of(year.toInt(), md.month, md.dayOfMonth)
                } else {
                    var inferred = reference.year
                    while (!md.isValidYear(inferred)) inferred--
                    if (md.atYear(inferred).atTime(time).atZone(zone) > reference.plusDays(7)) {
                        inferred--
                        while (!md.isValidYear(inferred)) inferred--
                    }
                    md.atYear(inferred)
                }
                ParsedOccurredAt(localDate.atTime(time).atZone(zone).toInstant().toEpochMilli(), hasTimeOfDay = hasTime)
            }
        } catch (_: DateTimeException) {
            null
        }
    }
}

object CardLast4Extractor {
    private val marked = Regex("""(?:\*|尾号\s*)(\d{4})\b""")
    private val digits = Regex("""\d{4}""")

    fun extract(text: String): String? = marked.find(text)?.groupValues?.get(1)
        ?: if ("银行" in text || "卡" in text) digits.findAll(text).lastOrNull()?.value else null
}
