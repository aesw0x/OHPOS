package com.example

import com.example.data.InvoiceNumberConfig
import com.example.data.InvoiceNumberFormat
import com.example.util.InvoiceNumberGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class InvoiceNumberGeneratorTest {

    private val ist = TimeZone.getTimeZone("Asia/Kolkata")

    private fun millisAt(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        return Calendar.getInstance(ist).apply {
            clear()
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun allFormatsGenerateExpectedStringsAndRespectGstLimit() {
        val ts = millisAt(2026, Calendar.DECEMBER, 8)
        assertEquals("1", InvoiceNumberGenerator.formatNumber(InvoiceNumberFormat.SIMPLE, 1, ts, "INV", ist))
        assertEquals("261208-001", InvoiceNumberGenerator.formatNumber(InvoiceNumberFormat.DATE_SERIAL, 1, ts, "INV", ist))
        assertEquals("INV-0001", InvoiceNumberGenerator.formatNumber(InvoiceNumberFormat.PREFIX_SERIAL, 1, ts, "INV", ist))
        assertEquals("26-27/0001", InvoiceNumberGenerator.formatNumber(InvoiceNumberFormat.FY_SERIAL, 1, ts, "INV", ist))
        assertEquals("INV/26-27/0001", InvoiceNumberGenerator.formatNumber(InvoiceNumberFormat.PREFIX_FY_SERIAL, 1, ts, "INV", ist))
        assertEquals("202612-001", InvoiceNumberGenerator.formatNumber(InvoiceNumberFormat.MONTH_SERIAL, 1, ts, "INV", ist))

        InvoiceNumberFormat.entries.forEach { format ->
            val generated = InvoiceNumberGenerator.formatNumber(format, 999, ts, "CAFE", ist)
            assertTrue("Expected $generated to be <= 16 chars", generated.length <= InvoiceNumberGenerator.GST_MAX_INVOICE_LENGTH)
        }
    }

    @Test
    fun indianFinancialYearBoundariesWorkAcrossMarch31AndApril1() {
        val mar31Late = millisAt(2027, Calendar.MARCH, 31, 23, 59)
        val apr1Start = millisAt(2027, Calendar.APRIL, 1, 0, 0)
        val dec08 = millisAt(2026, Calendar.DECEMBER, 8, 10, 0)

        assertEquals(2026, InvoiceNumberGenerator.getFinancialYearStartYear(dec08, ist))
        assertEquals(2026, InvoiceNumberGenerator.getFinancialYearStartYear(mar31Late, ist))
        assertEquals(2027, InvoiceNumberGenerator.getFinancialYearStartYear(apr1Start, ist))

        assertEquals("26-27", InvoiceNumberGenerator.formatFinancialYearShort(2026))
        assertEquals("FY 2027-28", InvoiceNumberGenerator.formatFinancialYearLabel(2027))
    }

    @Test
    fun scheduledNextFySwitchActivatesOnApril1AndResetsTo1() {
        val config = InvoiceNumberConfig(
            activeFormat = InvoiceNumberFormat.DATE_SERIAL,
            customPrefix = "INV",
            lastSequence = 14,
            lastPeriodKey = "DATE_SERIAL:2027-03-31",
            isSequenceInitialized = true,
            scheduledNextFyEnabled = true,
            scheduledNextFyFormat = InvoiceNumberFormat.PREFIX_FY_SERIAL,
            scheduledNextFyPrefix = "OH",
            scheduledEffectiveFyStartYear = 2027
        )

        // Still March 31, 2027 -> keep existing format and increment
        val mar31 = millisAt(2027, Calendar.MARCH, 31, 22, 0)
        val beforePlan = InvoiceNumberGenerator.computeNextPlan(
            config = config,
            nowMs = mar31,
            existingFyInvoiceNumbers = emptySet(),
            maxExistingBillId = 100,
            timeZone = ist
        )
        assertFalse(beforePlan.didRollover)
        assertEquals("270331-015", beforePlan.invoiceNumber)

        // April 1, 2027 -> automatically switch format, apply prefix, reset to 1, clear schedule
        val apr1 = millisAt(2027, Calendar.APRIL, 1, 8, 0)
        val afterPlan = InvoiceNumberGenerator.computeNextPlan(
            config = config,
            nowMs = apr1,
            existingFyInvoiceNumbers = emptySet(),
            maxExistingBillId = 100,
            timeZone = ist
        )
        assertTrue(afterPlan.didRollover)
        assertEquals("OH/27-28/0001", afterPlan.invoiceNumber)
        assertEquals(InvoiceNumberFormat.PREFIX_FY_SERIAL, afterPlan.resolvedConfig.activeFormat)
        assertEquals("OH", afterPlan.resolvedConfig.customPrefix)
        assertFalse(afterPlan.resolvedConfig.scheduledNextFyEnabled)
        assertEquals(0, afterPlan.resolvedConfig.scheduledEffectiveFyStartYear)
    }

    @Test
    fun customStartingNumberAdaptsToEveryFormatAndExpandsDigitsCleanly() {
        val ts = millisAt(2026, Calendar.DECEMBER, 8)

        fun planWithStart(format: InvoiceNumberFormat, start: Int, prefix: String = "INV"): String {
            val pk = InvoiceNumberGenerator.buildPeriodKey(format, prefix, ts, ist)
            val cfg = InvoiceNumberConfig(
                activeFormat = format,
                customPrefix = prefix,
                isSequenceInitialized = true,
                pendingStartSequence = start,
                pendingStartPeriodKey = pk
            )
            return InvoiceNumberGenerator.computeNextPlan(cfg, ts, emptySet(), 0, ist).invoiceNumber
        }

        assertEquals("450", planWithStart(InvoiceNumberFormat.SIMPLE, 450))
        assertEquals("261208-450", planWithStart(InvoiceNumberFormat.DATE_SERIAL, 450))
        assertEquals("INV-0450", planWithStart(InvoiceNumberFormat.PREFIX_SERIAL, 450))
        assertEquals("26-27/0450", planWithStart(InvoiceNumberFormat.FY_SERIAL, 450))
        assertEquals("OH/26-27/0450", planWithStart(InvoiceNumberFormat.PREFIX_FY_SERIAL, 450, "OH"))
        assertEquals("202612-450", planWithStart(InvoiceNumberFormat.MONTH_SERIAL, 450))

        // Large sequence expands naturally beyond padding width
        assertEquals("26-27/12500", planWithStart(InvoiceNumberFormat.FY_SERIAL, 12500))
    }

    @Test
    fun periodResetAndContinuousBehaviorWorkAsExpected() {
        val day1 = millisAt(2026, Calendar.DECEMBER, 8)
        val day2 = millisAt(2026, Calendar.DECEMBER, 9)

        // Daily format resets on next day
        val dailyCfg = InvoiceNumberConfig(
            activeFormat = InvoiceNumberFormat.DATE_SERIAL,
            lastSequence = 25,
            lastPeriodKey = InvoiceNumberGenerator.buildPeriodKey(InvoiceNumberFormat.DATE_SERIAL, "INV", day1, ist),
            isSequenceInitialized = true
        )
        assertEquals("261209-001", InvoiceNumberGenerator.computeNextPlan(dailyCfg, day2, emptySet(), 0, ist).invoiceNumber)

        // Simple / Prefix continuous formats keep incrementing next day
        val simpleCfg = InvoiceNumberConfig(
            activeFormat = InvoiceNumberFormat.SIMPLE,
            lastSequence = 25,
            lastPeriodKey = InvoiceNumberGenerator.buildPeriodKey(InvoiceNumberFormat.SIMPLE, "INV", day1, ist),
            isSequenceInitialized = true
        )
        assertEquals("26", InvoiceNumberGenerator.computeNextPlan(simpleCfg, day2, emptySet(), 0, ist).invoiceNumber)

        // Legacy uninitialized Simple mode picks up from maxExistingBillId + 1
        val legacyCfg = InvoiceNumberConfig(activeFormat = InvoiceNumberFormat.SIMPLE, isSequenceInitialized = false)
        assertEquals("54", InvoiceNumberGenerator.computeNextPlan(legacyCfg, day2, emptySet(), 53, ist).invoiceNumber)
    }

    @Test
    fun collisionGuardSkipsUsedNumbersAndSanitizationIsSafe() {
        val ts = millisAt(2026, Calendar.DECEMBER, 8)
        val cfg = InvoiceNumberConfig(
            activeFormat = InvoiceNumberFormat.DATE_SERIAL,
            lastSequence = 0,
            lastPeriodKey = InvoiceNumberGenerator.buildPeriodKey(InvoiceNumberFormat.DATE_SERIAL, "INV", ts, ist),
            isSequenceInitialized = true
        )
        val plan = InvoiceNumberGenerator.computeNextPlan(
            config = cfg,
            nowMs = ts,
            existingFyInvoiceNumbers = setOf("261208-001", "261208-002"),
            maxExistingBillId = 2,
            timeZone = ist
        )
        assertEquals("261208-003", plan.invoiceNumber)
        assertEquals("INV_26-27_0001", InvoiceNumberGenerator.sanitizeForFilename("INV/26-27/0001"))
        assertEquals("CAFE", InvoiceNumberGenerator.sanitizePrefix("ca-f e123"))
        assertEquals("INV", InvoiceNumberGenerator.sanitizePrefix("---"))
    }
}
