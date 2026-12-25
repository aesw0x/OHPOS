package com.example

import com.example.data.Bill
import com.example.data.BillItem
import com.example.util.GstCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GstCalculatorTest {

    @Test
    fun exclusiveWholeRupeeSubtotal_exactPaiseAndNoOvercharge() {
        // ₹20 at 5% exclusive -> 1.00 GST (0.50 CGST + 0.50 SGST), Total = 21.00
        val b20 = GstCalculator.calculate(subtotal = 20.0, gstRatePercent = 5.0, isGstEnabled = true, isInclusive = false)
        assertEquals(20.0, b20.taxableAmount, 0.001)
        assertEquals(0.50, b20.cgst, 0.001)
        assertEquals(0.50, b20.sgst, 0.001)
        assertEquals(1.00, b20.totalGst, 0.001)
        assertEquals(0.0, b20.roundOff, 0.001)
        assertEquals(21.0, b20.grandTotal, 0.001)

        // ₹60 at 5% exclusive -> 3.00 GST (1.50 CGST + 1.50 SGST), Total = 63.00
        val b60 = GstCalculator.calculate(subtotal = 60.0, gstRatePercent = 5.0, isGstEnabled = true, isInclusive = false)
        assertEquals(1.50, b60.cgst, 0.001)
        assertEquals(1.50, b60.sgst, 0.001)
        assertEquals(3.00, b60.totalGst, 0.001)
        assertEquals(0.0, b60.roundOff, 0.001)
        assertEquals(63.0, b60.grandTotal, 0.001)
    }

    @Test
    fun exclusiveFractionalGst_roundsOnlyFinalGrandTotal() {
        // ₹15 at 5% -> raw GST 0.75 -> half 0.375 -> CGST 0.38, SGST 0.38, Total GST 0.76, rawTotal 15.76 -> Grand Total 16.0, roundOff +0.24
        val b15 = GstCalculator.calculate(subtotal = 15.0, gstRatePercent = 5.0, isGstEnabled = true, isInclusive = false)
        assertEquals(15.0, b15.taxableAmount, 0.001)
        assertEquals(0.38, b15.cgst, 0.001)
        assertEquals(0.38, b15.sgst, 0.001)
        assertEquals(0.76, b15.totalGst, 0.001)
        assertEquals(15.76, b15.rawTotal, 0.001)
        assertEquals(0.24, b15.roundOff, 0.001)
        assertEquals(16.0, b15.grandTotal, 0.001)
        assertEquals(b15.grandTotal, b15.taxableAmount + b15.cgst + b15.sgst + b15.roundOff, 0.001)

        // ₹105 at 5% -> raw GST 5.25 -> CGST 2.63, SGST 2.63, Total GST 5.26, rawTotal 110.26 -> Grand Total 110.0, roundOff -0.26
        val b105 = GstCalculator.calculate(subtotal = 105.0, gstRatePercent = 5.0, isGstEnabled = true, isInclusive = false)
        assertEquals(2.63, b105.cgst, 0.001)
        assertEquals(2.63, b105.sgst, 0.001)
        assertEquals(5.26, b105.totalGst, 0.001)
        assertEquals(110.26, b105.rawTotal, 0.001)
        assertEquals(-0.26, b105.roundOff, 0.001)
        assertEquals(110.0, b105.grandTotal, 0.001)
        assertEquals(b105.grandTotal, b105.taxableAmount + b105.cgst + b105.sgst + b105.roundOff, 0.001)
    }

    @Test
    fun inclusiveGst_preservesInvariantAcrossWholeAndDecimalPrices() {
        val amounts = listOf(15.0, 21.0, 50.0, 99.50, 100.0, 149.75, 299.99)
        val rates = listOf(5.0, 12.0, 18.0)

        for (amount in amounts) {
            for (rate in rates) {
                val b = GstCalculator.calculate(
                    subtotal = amount,
                    gstRatePercent = rate,
                    isGstEnabled = true,
                    isInclusive = true
                )
                assertTrue("Expected inclusive flag true", b.isInclusive)
                val reconstructed = b.taxableAmount + b.cgst + b.sgst + b.roundOff
                assertTrue(
                    "Invariant failed for amount=$amount rate=$rate: $reconstructed != ${b.grandTotal}",
                    abs(reconstructed - b.grandTotal) < 0.001
                )
                assertTrue(abs(b.roundOff) <= 0.501)
            }
        }
    }

    @Test
    fun disabledAndEdgeRatesAndDiscounts() {
        val disabled = GstCalculator.calculate(subtotal = 100.25, gstRatePercent = 18.0, isGstEnabled = false, isInclusive = false)
        assertEquals(0.0, disabled.totalGst, 0.001)
        assertEquals(0.0, disabled.gstRatePercent, 0.001)
        assertEquals(100.0, disabled.grandTotal, 0.001)
        assertEquals(-0.25, disabled.roundOff, 0.001)

        val negativeRate = GstCalculator.calculate(subtotal = 100.0, gstRatePercent = -100.0, isGstEnabled = true, isInclusive = true)
        assertEquals(0.0, negativeRate.totalGst, 0.001)
        assertEquals(100.0, negativeRate.grandTotal, 0.001)
        assertFalse(negativeRate.isInclusive)

        val discounted = GstCalculator.calculate(
            subtotal = 200.0,
            gstRatePercent = 5.0,
            isGstEnabled = true,
            isInclusive = false,
            discountAmount = 50.0
        )
        assertEquals(150.0, discounted.taxableAmount, 0.001)
        assertEquals(7.50, discounted.totalGst, 0.001)
        assertEquals(158.0, discounted.grandTotal, 0.001)
        assertEquals(0.50, discounted.roundOff, 0.001)
    }

    @Test
    fun fromBill_reconstructsInclusiveAndExclusiveWithoutHeuristics() {
        val inclusiveBill = Bill(
            id = 1,
            timestamp = 1000L,
            totalAmount = 100.0,
            totalItems = 1,
            gstAmount = 4.74,
            gstRatePercent = 5.0,
            isGstInclusive = true
        )
        val items = listOf(
            BillItem(id = 1, billId = 1, menuItemId = 1, menuItemName = "Dosa", menuItemCategory = "Mains", quantity = 1, price = 99.50)
        )
        val incBreakdown = GstCalculator.fromBill(inclusiveBill, items)
        assertTrue(incBreakdown.isInclusive)
        assertEquals(94.76, incBreakdown.taxableAmount, 0.001)
        assertEquals(4.74, incBreakdown.totalGst, 0.001)
        assertEquals(0.50, incBreakdown.roundOff, 0.001)
        assertEquals(100.0, incBreakdown.grandTotal, 0.001)

        val exclusiveBill = Bill(
            id = 2,
            timestamp = 2000L,
            totalAmount = 110.0,
            totalItems = 1,
            gstAmount = 5.26,
            gstRatePercent = 5.0,
            isGstInclusive = false
        )
        val excItems = listOf(
            BillItem(id = 2, billId = 2, menuItemId = 2, menuItemName = "Thali", menuItemCategory = "Mains", quantity = 1, price = 105.0)
        )
        val excBreakdown = GstCalculator.fromBill(exclusiveBill, excItems)
        assertFalse(excBreakdown.isInclusive)
        assertEquals(105.0, excBreakdown.taxableAmount, 0.001)
        assertEquals(5.26, excBreakdown.totalGst, 0.001)
        assertEquals(-0.26, excBreakdown.roundOff, 0.001)
        assertEquals(110.0, excBreakdown.grandTotal, 0.001)
    }
}
