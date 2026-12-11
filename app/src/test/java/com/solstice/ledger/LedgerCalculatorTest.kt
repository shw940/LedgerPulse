package com.solstice.ledger

import com.solstice.ledger.feature.entry.LedgerCalculator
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
}
