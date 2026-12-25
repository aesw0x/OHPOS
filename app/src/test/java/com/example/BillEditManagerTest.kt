package com.example

import com.example.data.Bill
import com.example.data.BillItem
import com.example.data.DailyClosure
import com.example.util.BillEditManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class BillEditManagerTest {

    private fun billAt(timestamp: Long, state: String = "ACTIVE"): Bill {
        return Bill(
            id = 10,
            timestamp = timestamp,
            totalAmount = 210.0,
            totalItems = 2,
            orderMode = "Restaurant",
            state = state,
            gstAmount = 10.0,
            discountAmount = 0.0,
            gstRatePercent = 5.0,
            isGstInclusive = false,
            invoiceNumber = "261208-010"
        )
    }

    private fun todayAt(hour: Int, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun isBillEditableRespectsOpenDayClosureAndState() {
        val t9 = todayAt(9, 0)
        val t14 = todayAt(14, 0)
        val t16 = todayAt(16, 0)
        val closureAt15 = DailyClosure(
            id = 1,
            dateString = "2026-12-08",
            closedAtTimestamp = todayAt(15, 0),
            totalOrders = 5,
            totalSales = 1000.0,
            pdfFilePath = null
        )

        // Open day with closure at 15:00 -> bill at 14:00 is locked, bill at 16:00 is editable
        assertFalse(BillEditManager.isBillEditable(billAt(t14), closureAt15, t16 + 60_000L))
        assertTrue(BillEditManager.isBillEditable(billAt(t16), closureAt15, t16 + 60_000L))

        // Cancelled bills are never editable even in open day
        assertFalse(BillEditManager.isBillEditable(billAt(t16, state = "CANCELLED"), closureAt15, t16 + 60_000L))

        // No closure yet -> bills from today (t9) editable, yesterday locked
        val yesterday = todayAt(0, 0) - 3_600_000L
        assertTrue(BillEditManager.isBillEditable(billAt(t9), null, t16))
        assertFalse(BillEditManager.isBillEditable(billAt(yesterday), null, t16))
    }

    @Test
    fun computeAddOnKotItemsReturnsOnlyNetPositiveDeltas() {
        val original = listOf(
            BillItem(id = 1, billId = 10, menuItemId = 1, menuItemName = "Idli", menuItemCategory = "South", quantity = 2, price = 40.0),
            BillItem(id = 2, billId = 10, menuItemId = 2, menuItemName = "Chai", menuItemCategory = "Beverages", quantity = 3, price = 20.0)
        )
        val updated = listOf(
            BillItem(id = 1, billId = 10, menuItemId = 1, menuItemName = "Idli", menuItemCategory = "South", quantity = 4, price = 40.0), // +2
            BillItem(id = 2, billId = 10, menuItemId = 2, menuItemName = "Chai", menuItemCategory = "Beverages", quantity = 2, price = 20.0), // -1 (ignored)
            BillItem(id = 0, billId = 10, menuItemId = 3, menuItemName = "Dosa", menuItemCategory = "South", quantity = 1, price = 90.0) // +1 new
        )

        val addOn = BillEditManager.computeAddOnKotItems(original, updated)
        assertEquals(2, addOn.size)
        assertEquals("Idli", addOn[0].menuItemName)
        assertEquals(2, addOn[0].quantity)
        assertEquals("Dosa", addOn[1].menuItemName)
        assertEquals(1, addOn[1].quantity)
    }

    @Test
    fun buildUpdatedBillRecalculatesGstAndRoundingCorrectly() {
        val originalBill = Bill(
            id = 5,
            timestamp = 1_700_000_000_000L,
            totalAmount = 105.0,
            totalItems = 1,
            orderMode = "Restaurant",
            gstAmount = 5.0,
            discountAmount = 0.0,
            gstRatePercent = 5.0,
            isGstInclusive = false,
            invoiceNumber = "261208-005"
        )
        val updatedItems = listOf(
            BillItem(billId = 5, menuItemId = 1, menuItemName = "Dosa", menuItemCategory = "Main", quantity = 2, price = 100.0),
            BillItem(billId = 5, menuItemId = 2, menuItemName = "Coffee", menuItemCategory = "Drinks", quantity = 1, price = 47.0)
        )

        // Subtotal = 247.0, 5% exclusive GST -> CGST 6.18 + SGST 6.18 = 12.36, rawTotal = 259.36 -> rounded grand total = 259.0
        val updated = BillEditManager.buildUpdatedBill(originalBill, updatedItems)
        assertEquals(259.0, updated.totalAmount, 0.001)
        assertEquals(3, updated.totalItems)
        assertEquals(12.36, updated.gstAmount, 0.001)
        assertEquals("261208-005", updated.invoiceNumber)
        assertEquals(5, updated.id)

        // Inclusive GST mode preserves tax-inclusive sum with final-amount rounding
        val inclusiveUpdated = BillEditManager.buildUpdatedBill(
            originalBill.copy(isGstInclusive = true),
            listOf(BillItem(billId = 5, menuItemId = 1, menuItemName = "Meal", menuItemCategory = "Main", quantity = 1, price = 210.0))
        )
        assertEquals(210.0, inclusiveUpdated.totalAmount, 0.001)
        assertEquals(10.0, inclusiveUpdated.gstAmount, 0.001)
    }
}
