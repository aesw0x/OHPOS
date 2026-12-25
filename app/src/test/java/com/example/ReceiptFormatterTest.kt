package com.example

import com.example.data.Bill
import com.example.data.BillItem
import com.example.util.ReceiptFormatter
import com.example.util.ReceiptSettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptFormatterTest {

    private fun sampleBill(state: String = "ACTIVE", gstRate: Double = 5.0): Bill {
        val hasGst = gstRate > 0.0
        return Bill(
            id = 12,
            timestamp = 1_765_180_800_000L,
            totalAmount = if (hasGst) 236.0 else 225.0,
            totalItems = 3,
            orderMode = "Restaurant",
            paymentMethod = "UPI",
            gstAmount = if (hasGst) 11.25 else 0.0,
            discountAmount = 0.0,
            gstRatePercent = gstRate,
            isGstInclusive = false,
            state = state,
            invoiceNumber = "261208-012"
        )
    }

    private fun sampleItems(): List<BillItem> = listOf(
        BillItem(billId = 12, menuItemId = 1, menuItemName = "Masala Dosa Special Extra Crisp", menuItemCategory = "Main", quantity = 2, price = 90.0),
        BillItem(billId = 12, menuItemId = 2, menuItemName = "Filter Coffee", menuItemCategory = "Drinks", quantity = 1, price = 45.0)
    )

    @Test
    fun wrapTextAndColumnsRespectLineWidth() {
        val wrapped = ReceiptFormatter.wrapText("123 MG Road Indiranagar Bengaluru 560038", 20)
        assertTrue(wrapped.isNotEmpty())
        wrapped.forEach { line ->
            assertTrue("Line exceeded 20 chars: '$line'", line.length <= 20)
        }

        val col32 = ReceiptFormatter.formatTwoColumns("CGST @ 2.5%", "5.63", 32)
        assertEquals(32, col32.length)
        assertTrue(col32.startsWith("CGST @ 2.5%"))
        assertTrue(col32.endsWith("5.63"))

        val col48 = ReceiptFormatter.formatTwoColumns("VERY LONG ITEM SUBTOTAL LABEL THAT OVERFLOWS", "1234.00", 48)
        assertEquals(48, col48.length)

        val header80 = ReceiptFormatter.formatItemTableHeader(48)
        assertEquals(48, header80.length)
        val row80 = ReceiptFormatter.formatItemRow("Masala Dosa", 2, "90.00", "180.00", 48)
        assertEquals(1, row80.size)
        assertEquals(48, row80.first().length)

        val header58 = ReceiptFormatter.formatItemTableHeader(32)
        assertEquals(32, header58.length)
        val wrappedRow58 = ReceiptFormatter.formatItemRow("Masala Dosa Special", 2, "90.00", "180.00", 32)
        assertTrue(wrappedRow58.size >= 2)
        assertEquals(32, wrappedRow58.first().length)
    }

    @Test
    fun formatPercentCleanTrimsTrailingZeros() {
        assertEquals("2.5%", ReceiptFormatter.formatPercentClean(2.5))
        assertEquals("9%", ReceiptFormatter.formatPercentClean(9.0))
        assertEquals("0%", ReceiptFormatter.formatPercentClean(0.0))
        assertEquals("18%", ReceiptFormatter.formatPercentClean(18.0))
    }

    @Test
    fun buildThermalReceiptEscPosRespectsTogglesAndIndianGstLayout() {
        val settingsAllOn = ReceiptSettingsSnapshot(
            resName = "Spice & Harbour Cafe",
            resAddress = "MG Road, Kochi, Kerala",
            resPhone = "+91 98765 43210",
            resGst = "32AABCU9603R1ZM",
            resFssai = "11324001000456",
            cashierName = "Arjun",
            paperWidthMm = 80,
            invoiceFooter = "Visit Again",
            thankYouMsg = "Thank you! Visit again.",
            qrCodeContent = "upi://pay?pa=test@upi",
            printDate = true,
            printTime = true,
            printCashier = true,
            printPaymentMethod = true,
            printQr = true,
            printOrderType = true,
            printGstBreakdown = true,
            printDiscount = true
        )

        val escPosOn = ReceiptFormatter.buildThermalReceiptEscPos(sampleBill(), sampleItems(), settingsAllOn)
        assertTrue(escPosOn.contains("<b><font size='big'>SPICE & HARBOUR CAFE</font></b>"))
        assertTrue(escPosOn.contains("FSSAI: 11324001000456"))
        assertTrue(escPosOn.contains("Bill No: 261208-012"))
        assertTrue(escPosOn.contains("Cashier: Arjun"))
        assertTrue(escPosOn.contains("Taxable Value"))
        assertTrue(escPosOn.contains("CGST @ 2.5%"))
        assertTrue(escPosOn.contains("SGST @ 2.5%"))
        assertTrue(escPosOn.contains("Round Off"))
        assertTrue(escPosOn.contains("<b><font size='tall'>GRAND TOTAL"))
        assertTrue(escPosOn.contains("Rs. 236.00</font></b>"))
        assertTrue(escPosOn.contains("Mode: UPI"))
        assertTrue(escPosOn.contains("Paid: 236.00"))
        assertTrue(escPosOn.contains("Rupees Two Hundred Thirty-Six Only"))
        assertTrue(escPosOn.contains("<qrcode size='30'>upi://pay?pa=test@upi</qrcode>"))

        val longNameSettings = settingsAllOn.copy(resName = "The Great Indian Curry & Tandoor House")
        val escPosLongName = ReceiptFormatter.buildThermalReceiptEscPos(sampleBill(), sampleItems(), longNameSettings)
        assertFalse(escPosLongName.contains("<font size='big'>"))
        assertTrue(escPosLongName.contains("<b><font size='tall'>THE GREAT INDIAN CURRY & TANDOOR HOUSE</font></b>"))

        val escPos58 = ReceiptFormatter.buildThermalReceiptEscPos(sampleBill(), sampleItems(), settingsAllOn.copy(paperWidthMm = 58))
        assertTrue(escPos58.contains("<qrcode size='22'>upi://pay?pa=test@upi</qrcode>"))

        assertEquals("Rs. 150 'Cafe' - Bistro", ReceiptFormatter.sanitizeEscPos("₹ 150 ‘Cafe’ — Bistro"))

        val settingsToggledOff = settingsAllOn.copy(
            resGst = "",
            resFssai = "",
            printDate = false,
            printTime = false,
            printCashier = false,
            printPaymentMethod = false,
            printQr = false,
            printOrderType = false,
            printGstBreakdown = false
        )
        val escPosOff = ReceiptFormatter.buildThermalReceiptEscPos(sampleBill(gstRate = 0.0), sampleItems(), settingsToggledOff)
        assertFalse(escPosOff.contains("CGST"))
        assertFalse(escPosOff.contains("Taxable Value"))
        assertFalse(escPosOff.contains("FSSAI"))
        assertFalse(escPosOff.contains("Cashier:"))
        assertFalse(escPosOff.contains("Mode:"))
        assertFalse(escPosOff.contains("<qrcode"))

        val escPosCancelled = ReceiptFormatter.buildThermalReceiptEscPos(sampleBill(state = "CANCELLED"), sampleItems(), settingsAllOn)
        assertTrue(escPosCancelled.contains("*** CANCELLED ***"))
    }

    @Test
    fun buildPreviewLinesAndKitchenTicketsMatchPaperWidth() {
        val snapshot80 = ReceiptSettingsSnapshot(
            resName = "OH Bistro",
            resGst = "29ABCDE1234F1Z5",
            paperWidthMm = 80,
            qrCodeContent = "https://example.com"
        )
        val previewLines = ReceiptFormatter.buildThermalPreviewLines(sampleBill(), sampleItems(), snapshot80)
        assertTrue(previewLines.any { it == "-".repeat(48) })
        assertTrue(previewLines.any { it.contains("Item") && it.contains("Qty") && it.contains("Rate") && it.contains("Amount") && it.length == 48 })
        assertTrue(previewLines.any { it.contains("GRAND TOTAL") && it.endsWith("Rs. 236.00") && it.length == 48 })
        assertTrue(previewLines.any { it.contains("[ QR CODE ]") })

        val snapshot58 = snapshot80.copy(paperWidthMm = 58)
        val preview58 = ReceiptFormatter.buildThermalPreviewLines(sampleBill(), sampleItems(), snapshot58)
        assertTrue(preview58.any { it == "-".repeat(32) })
        assertTrue(preview58.any { it.contains("GRAND TOTAL") && it.length == 32 })

        val addOnKot = ReceiptFormatter.buildKitchenTicketEscPos(sampleBill(), sampleItems(), paperWidthMm = 58, isAddOn = true)
        assertTrue(addOnKot.contains("ADD-ON KOT"))
        assertTrue(addOnKot.contains("Total Qty: 3"))

        val normalKot = ReceiptFormatter.buildKitchenTicketEscPos(sampleBill(), sampleItems(), paperWidthMm = 80, isAddOn = false)
        assertTrue(normalKot.contains("KITCHEN TICKET"))
    }
}
