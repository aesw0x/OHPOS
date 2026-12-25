package com.example

import com.example.data.Bill
import com.example.data.BillItem
import com.example.data.BillWithItems
import com.example.data.DailyClosure
import com.example.util.DayClosingManager
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.Locale

class DayClosingManagerTest {

    @Test
    fun getActiveBusinessDayStartHandlesNullAndExistingClosure() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 8, 14, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis
        val expectedStartOfDay = DayClosingManager.startOfDay(now)
        assertEquals(expectedStartOfDay - 1L, DayClosingManager.getActiveBusinessDayStart(null, now))

        val closure = DailyClosure(
            id = 1,
            dateString = "2026-12-08",
            closedAtTimestamp = 123456789L,
            totalOrders = 5,
            totalSales = 500.0,
            pdfFilePath = null
        )
        assertEquals(123456789L, DayClosingManager.getActiveBusinessDayStart(closure, now))
    }

    @Test
    fun buildDayStatsUsesEarliestBillForOpeningTimeAndCaseInsensitivePayments() {
        val cal1 = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 8, 9, 15, 0) }
        val cal2 = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 8, 21, 45, 0) }

        val newestFirstBills = listOf(
            BillWithItems(
                bill = Bill(id = 2, timestamp = cal2.timeInMillis, totalAmount = 300.0, totalItems = 2, paymentMethod = "Upi", gstAmount = 15.0),
                items = listOf(BillItem(id = 2, billId = 2, menuItemId = 1, menuItemName = "Thali", menuItemCategory = "Mains", quantity = 2, price = 150.0))
            ),
            BillWithItems(
                bill = Bill(id = 1, timestamp = cal1.timeInMillis, totalAmount = 100.0, totalItems = 1, paymentMethod = "cash", gstAmount = 5.0),
                items = listOf(BillItem(id = 1, billId = 1, menuItemId = 2, menuItemName = "Tea", menuItemCategory = "Drinks", quantity = 1, price = 100.0))
            )
        )

        val stats = DayClosingManager.buildDayStats("Test Cafe", "2026-12-08", newestFirstBills, cal2.timeInMillis)
        assertEquals("09:15", stats.openingTime)
        assertEquals("21:45", stats.currentTime)
        assertEquals(100.0, stats.cash, 0.001)
        assertEquals(300.0, stats.upi, 0.001)
        assertEquals(0.0, stats.card, 0.001)
        assertEquals(400.0, stats.grossSales, 0.001)
    }

    @Test
    fun formatBusinessDateProducesAsciiInNonLatinLocale() {
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar", "EG"))
            val cal = Calendar.getInstance().apply { set(2026, Calendar.JANUARY, 5, 10, 0, 0) }
            assertEquals("2026-01-05", DayClosingManager.formatBusinessDate(cal.timeInMillis))
        } finally {
            Locale.setDefault(prevLocale)
        }
    }
}
