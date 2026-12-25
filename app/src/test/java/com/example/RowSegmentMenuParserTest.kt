package com.example

import com.example.util.OcrLineBox
import com.example.util.RowSegmentMenuParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RowSegmentMenuParserTest {

    @Test
    fun wideGapSingleColumnNameAndPriceAreMerged() {
        val boxes = listOf(
            OcrLineBox("SOUTH INDIAN", left = 40, top = 20, right = 240, bottom = 50),
            OcrLineBox("Masala Dosa", left = 40, top = 80, right = 260, bottom = 110),
            OcrLineBox("₹120", left = 800, top = 80, right = 900, bottom = 110)
        )

        val items = RowSegmentMenuParser.parseBoxes(boxes, pageWidthPx = 1000)
        assertEquals(1, items.size)
        assertEquals("Masala Dosa", items[0].name)
        assertEquals(120.0, items[0].price, 0.001)
        assertEquals("SOUTH INDIAN", items[0].category)
    }

    @Test
    fun twoColumnLayoutPreservesSeparateCategoriesAndItems() {
        val boxes = listOf(
            OcrLineBox("STARTERS", left = 40, top = 20, right = 200, bottom = 50),
            OcrLineBox("BEVERAGES", left = 540, top = 20, right = 720, bottom = 50),
            OcrLineBox("Paneer Tikka rs. 220", left = 40, top = 80, right = 380, bottom = 110),
            OcrLineBox("Cold Coffee INR 90", left = 540, top = 80, right = 900, bottom = 110)
        )

        val items = RowSegmentMenuParser.parseBoxes(boxes, pageWidthPx = 1000)
        assertEquals(2, items.size)
        assertEquals("Paneer Tikka", items[0].name)
        assertEquals(220.0, items[0].price, 0.001)
        assertEquals("STARTERS", items[0].category)
        assertEquals("Cold Coffee", items[1].name)
        assertEquals(90.0, items[1].price, 0.001)
        assertEquals("BEVERAGES", items[1].category)
    }

    @Test
    fun commaFormattedPricesAndZeroPriceRejectionAndLinearPerformance() {
        val longDotted = "Chef Special Seasonal Platter " + ". ".repeat(80) + "(Seasonal)"
        val boxes = listOf(
            OcrLineBox("Family Platter ₹1,250", left = 40, top = 60, right = 450, bottom = 90),
            OcrLineBox("Tap Water Rs. 0", left = 40, top = 120, right = 300, bottom = 150),
            OcrLineBox(longDotted, left = 40, top = 180, right = 900, bottom = 210)
        )

        val startNs = System.nanoTime()
        val items = RowSegmentMenuParser.parseBoxes(boxes, pageWidthPx = 1000)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertEquals(1, items.size)
        assertEquals("Family Platter", items[0].name)
        assertEquals(1250.0, items[0].price, 0.001)
        assertTrue("Parser took too long ($elapsedMs ms)", elapsedMs < 200L)
    }
}
