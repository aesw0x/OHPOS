package com.example

import com.example.ui.screens.SelectedReportDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SelectedReportDateTest {

    @Test
    fun utcMidnightRoundTripPreservesCalendarDateAcrossTimezones() {
        val date = SelectedReportDate(2026, 12, 15)
        val utcMs = date.toUtcMidnightMillis()
        assertEquals(date, SelectedReportDate.fromUtcMidnightMillis(utcMs))

        // Verify local bounds use the exact timezone without shifting day
        val ist = TimeZone.getTimeZone("Asia/Kolkata")
        val ny = TimeZone.getTimeZone("America/New_York")

        for (tz in listOf(ist, ny, TimeZone.getTimeZone("UTC"))) {
            val (startMs, endMs) = date.toLocalDayBounds(tz)
            val startCal = Calendar.getInstance(tz).apply { timeInMillis = startMs }
            val endCal = Calendar.getInstance(tz).apply { timeInMillis = endMs }

            assertEquals(2026, startCal.get(Calendar.YEAR))
            assertEquals(Calendar.DECEMBER, startCal.get(Calendar.MONTH))
            assertEquals(15, startCal.get(Calendar.DAY_OF_MONTH))
            assertEquals(0, startCal.get(Calendar.HOUR_OF_DAY))
            assertEquals(0, startCal.get(Calendar.MINUTE))
            assertEquals(0, startCal.get(Calendar.SECOND))

            assertEquals(2026, endCal.get(Calendar.YEAR))
            assertEquals(Calendar.DECEMBER, endCal.get(Calendar.MONTH))
            assertEquals(16, endCal.get(Calendar.DAY_OF_MONTH))
            assertEquals(0, endCal.get(Calendar.HOUR_OF_DAY))
            assertTrue(endMs > startMs)
        }
    }

    @Test
    fun shiftDaysCrossesMonthAndYearBoundaries() {
        val dec31 = SelectedReportDate(2025, 12, 31)
        assertEquals(SelectedReportDate(2026, 1, 1), dec31.shiftDays(1))
        assertEquals(SelectedReportDate(2025, 12, 30), dec31.shiftDays(-1))

        val mar1Leap = SelectedReportDate(2024, 3, 1)
        assertEquals(SelectedReportDate(2024, 2, 29), mar1Leap.shiftDays(-1))
    }

    @Test
    fun dateStringParsingAndComparisonWork() {
        val parsed = SelectedReportDate.fromDateString("2026-04-01")
        assertEquals(SelectedReportDate(2026, 4, 1), parsed)
        assertEquals("2026-04-01", parsed?.toDateString())

        assertNull(SelectedReportDate.fromDateString("2026-02-30"))
        assertNull(SelectedReportDate.fromDateString("invalid"))

        val earlier = SelectedReportDate(2026, 4, 1)
        val later = SelectedReportDate(2026, 4, 2)
        assertTrue(later.isAfter(earlier))
        assertFalse(earlier.isAfter(later))
        assertFalse(earlier.isAfter(earlier))
    }
}
