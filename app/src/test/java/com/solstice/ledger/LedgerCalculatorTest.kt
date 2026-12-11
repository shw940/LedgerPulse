package com.solstice.ledger

import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.feature.entry.LedgerCalculator
import java.time.ZoneOffset
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerCalculatorTest {
    @Test
    fun appendDigitExtendsTheCurrentOperandAndReplacesLeadingZero() {
        assertEquals("4", LedgerCalculator.appendDigit("", '4'))
        assertEquals("42", LedgerCalculator.appendDigit("4", '2'))
        assertEquals("7", LedgerCalculator.appendDigit("0", '7'))
        assertEquals("42-7", LedgerCalculator.appendDigit("42-0", '7'))
        assertEquals("0.07", LedgerCalculator.appendDigit("0.0", '7'))
    }

    @Test
    fun eachOperandAllowsTwoDecimalPlacesAndTenCharacters() {
        assertEquals("1+2.34", LedgerCalculator.appendDigit("1+2.3", '4'))
        assertEquals("1+2.34", LedgerCalculator.appendDigit("1+2.34", '5'))
        assertEquals("1234567890", LedgerCalculator.appendDigit("123456789", '0'))
        assertEquals("1234567890", LedgerCalculator.appendDigit("1234567890", '1'))
        assertEquals("1234567890", LedgerCalculator.appendDot("1234567890"))
        assertEquals("1234567890+1", LedgerCalculator.appendDigit("1234567890+", '1'))
    }

    @Test
    fun appendDotStartsAnEmptyOperandAndIgnoresASecondDot() {
        assertEquals("0.", LedgerCalculator.appendDot(""))
        assertEquals("1.", LedgerCalculator.appendDot("1"))
        assertEquals("1.2-0.", LedgerCalculator.appendDot("1.2-"))
        assertEquals("1.2", LedgerCalculator.appendDot("1.2"))
    }

    @Test
    fun appendOperatorRequiresAnOperandAndReplacesTrailingOperatorOrDot() {
        assertEquals("", LedgerCalculator.appendOperator("", '+'))
        assertEquals("12+", LedgerCalculator.appendOperator("12", '+'))
        assertEquals("12-", LedgerCalculator.appendOperator("12+", '-'))
        assertEquals("12+", LedgerCalculator.appendOperator("12.", '+'))
    }

    @Test
    fun backspaceRemovesOneCharacter() {
        assertEquals("1+", LedgerCalculator.backspace("1+2"))
        assertEquals("", LedgerCalculator.backspace("1"))
        assertEquals("", LedgerCalculator.backspace(""))
    }

    @Test
    fun hasPendingOperatorIdentifiesBinaryOperators() {
        assertFalse(LedgerCalculator.hasPendingOperator(""))
        assertFalse(LedgerCalculator.hasPendingOperator("1.23"))
        assertFalse(LedgerCalculator.hasPendingOperator("-1"))
        assertTrue(LedgerCalculator.hasPendingOperator("1+"))
        assertTrue(LedgerCalculator.hasPendingOperator("2-1"))
    }

    @Test
    fun evaluateToMinorAddsAndSubtractsInCents() {
        assertEquals("19.90", LedgerCalculator.formatMinor(1990L))
        assertEquals(125L, LedgerCalculator.evaluateToMinor("1.25"))
        assertEquals(950L, LedgerCalculator.evaluateToMinor("10-2+1.50"))
        assertEquals(950L, LedgerCalculator.evaluateToMinor("10-2+1.50-"))
        assertEquals(2000L, LedgerCalculator.evaluateToMinor("19.90+0.10"))
    }

    @Test
    fun evaluateToMinorRejectsEmptyZeroAndNegativeResults() {
        assertNull(LedgerCalculator.evaluateToMinor(""))
        assertNull(LedgerCalculator.evaluateToMinor("0"))
        assertNull(LedgerCalculator.evaluateToMinor("0.3-0.1-0.2"))
        assertNull(LedgerCalculator.evaluateToMinor("1-2"))
    }
    @Test
    fun exactAmountsRoundTripIncludingLongBoundariesAndYen() {
        assertEquals(1L, LedgerCalculator.evaluateToMinor("900719925474099.99-900719925474099.98"))
        assertEquals(Long.MAX_VALUE, MoneyFormatters.parseMajorToMinor("92,233,720,368,547,758.07"))
        assertNull(MoneyFormatters.parseMajorToMinor("92233720368547758.08"))
        assertEquals("−¥92233720368547758.08", MoneyFormatters.formatAmount(Long.MIN_VALUE))
        assertEquals(-123456L, MoneyFormatters.parseSignedMajorToMinor("−HK$1,234.56"))
        assertEquals(150000L, MoneyFormatters.parseMajorToMinor("JP¥1500"))
        assertEquals("1500", LedgerCalculator.formatMinor(150000, "JPY"))
        assertEquals("1500.50", LedgerCalculator.formatMinor(150050, "JPY"))
        assertEquals("1500.00", MoneyFormatters.formatPlainNumber(150000))
    }

    @Test
    fun inferredTimestampsHandleMidnightLeapDaysAndExplicitDates() {
        fun parse(raw: String, reference: String) =
            LedgerTimeFormatters.parseOccurredAtText(raw, Instant.parse(reference).toEpochMilli(), ZoneOffset.UTC)
                ?.let(Instant::ofEpochMilli)?.toString()
        assertEquals("2026-12-31T23:57:02Z", parse("23:57:02", "2027-01-01T00:05:00Z"))
        assertEquals("2027-01-01T00:55:00Z", parse("0:55", "2027-01-01T00:05:00Z"))
        assertEquals("2024-02-29T12:00:00Z", parse("2-29", "2025-01-01T00:00:00Z"))
        assertNull(parse("2025-02-29", "2025-03-01T00:00:00Z"))
    }

}
