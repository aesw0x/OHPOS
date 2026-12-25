package com.example

import com.example.util.CurrencyFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class CurrencyFormatterTest {

    @Test
    fun thermalFormatUsesPureAsciiAndHandlesNegatives() {
        val pos = CurrencyFormatter.formatForThermal(150.0)
        assertEquals("Rs.150.00", pos)
        assertFalse(pos.contains("₹"))

        val neg = CurrencyFormatter.formatForThermal(-0.26)
        assertEquals("-Rs.0.26", neg)
        assertFalse(neg.contains("₹"))

        val tinyNeg = CurrencyFormatter.formatForThermal(-0.001)
        assertEquals("Rs.0.00", tinyNeg)

        assertEquals("+Rs.0.24", CurrencyFormatter.formatSignedForThermal(0.24))
        assertEquals("-Rs.0.26", CurrencyFormatter.formatSignedForThermal(-0.26))
        assertEquals("180.00", CurrencyFormatter.formatPlainThermal(180.0))
        assertEquals("0.00", CurrencyFormatter.formatPlainThermal(-0.001))
        assertEquals("+0.24", CurrencyFormatter.formatSignedPlainThermal(0.24))
        assertEquals("-0.50", CurrencyFormatter.formatSignedPlainThermal(-0.5))
        assertTrue(CurrencyFormatter.formatSigned(0.24).startsWith("+"))
        assertTrue(CurrencyFormatter.formatSigned(-0.26).startsWith("-"))
    }

    @Test
    fun amountToIndianWordsFormatsIndianUnitsCorrectly() {
        assertEquals("Rupees Zero Only", CurrencyFormatter.amountToIndianWords(0.0))
        assertEquals("Rupees Four Hundred Fifty-One Only", CurrencyFormatter.amountToIndianWords(451.0))
        assertEquals("Rupees One Thousand Two Hundred Fifty and Fifty Paise Only", CurrencyFormatter.amountToIndianWords(1250.50))
        assertEquals("Rupees One Lakh Only", CurrencyFormatter.amountToIndianWords(100000.0))
        assertEquals("Rupees One Crore Twenty-Three Lakh Forty-Five Thousand Six Hundred Seventy-Eight Only", CurrencyFormatter.amountToIndianWords(12345678.0))
    }

    @Test
    fun concurrentFormattingIsThreadSafe() {
        val executor = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..8).map { threadIdx ->
                Callable {
                    for (i in 1..500) {
                        val amount = (threadIdx * 100) + (i / 100.0)
                        val thermal = CurrencyFormatter.formatForThermal(amount)
                        assertTrue(thermal.startsWith("Rs."))
                        val ui = CurrencyFormatter.format(amount)
                        assertTrue(ui.isNotBlank())
                        val whole = CurrencyFormatter.formatNoDecimals(amount)
                        assertTrue(whole.isNotBlank())
                    }
                    true
                }
            }
            val futures = executor.invokeAll(tasks)
            futures.forEach { assertTrue(it.get()) }
        } finally {
            executor.shutdownNow()
        }
    }
}
