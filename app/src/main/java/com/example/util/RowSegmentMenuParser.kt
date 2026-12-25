package com.example.util

import com.google.mlkit.vision.text.Text
import kotlin.math.abs

data class OcrLineBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerY: Int get() = (top + bottom) / 2
    val height: Int get() = bottom - top
}

data class ParsedMenuItem(
    val name: String,
    val price: Double,
    val category: String
)

object RowSegmentMenuParser {

    // Linear-time trailing price regex supporting optional currency symbol and comma-grouped numbers.
    private val trailingPriceRegex = Regex(
        """(?:^|[\s.\-,]+)(?:Rs\.?|₹|INR|\$|%|=|~|™)?\s*((?:\d{1,3}(?:,\d{2,3})+|\d+)(?:\.\d{1,2})?)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val standalonePriceRegex = Regex(
        """^(?:Rs\.?|₹|INR|\$|%|=|~|™)?\s*((?:\d{1,3}(?:,\d{2,3})+|\d+)(?:\.\d{1,2})?)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private fun looksLikeCategoryCandidate(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.length in 2..40 && !trimmed.contains(Regex("""\d"""))
    }

    private fun extractNameAndPrice(text: String): Pair<String, Double>? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !trimmed.last().isDigit()) return null
        val match = trailingPriceRegex.find(trimmed) ?: return null
        val rawName = trimmed.substring(0, match.range.first)
            .trim()
            .trim('.', '-', ',', ':', ';', ' ')
        val price = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        if (rawName.length <= 1 || price <= 0.0) return null
        return rawName to price
    }

    fun parse(visionText: Text, pageWidthPx: Int): List<ParsedMenuItem> {
        val lines = mutableListOf<OcrLineBox>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val t = line.text.trim()
                if (t.isEmpty()) continue
                lines.add(OcrLineBox(t, box.left, box.top, box.right, box.bottom))
            }
        }
        return parseBoxes(lines, pageWidthPx)
    }

    fun parseBoxes(lines: List<OcrLineBox>, pageWidthPx: Int): List<ParsedMenuItem> {
        val safePageWidth = pageWidthPx.coerceAtLeast(1)
        if (lines.isEmpty()) return emptyList()

        val sortedByY = lines.sortedBy { it.centerY }
        val avgHeight = sortedByY.map { it.height }.average().takeIf { it > 0 } ?: 20.0
        val rowTolerance = (avgHeight * 0.6).toInt().coerceAtLeast(6)

        val rows = mutableListOf<MutableList<OcrLineBox>>()
        for (line in sortedByY) {
            val row = rows.lastOrNull()
            if (row != null && abs(line.centerY - row.first().centerY) <= rowTolerance) {
                row.add(line)
            } else {
                rows.add(mutableListOf(line))
            }
        }

        val gapThresholdPx = (safePageWidth * 0.12).toInt()
        val columnSplitX = (safePageWidth * 0.45).toInt()

        val categoryByCol = mutableMapOf<Int, String>()
        var lastGlobalCategory = "Uncategorized"
        val results = mutableListOf<ParsedMenuItem>()

        for (row in rows) {
            val sortedByX = row.sortedBy { it.left }
            val segments = mutableListOf<MutableList<OcrLineBox>>()
            for (box in sortedByX) {
                val seg = segments.lastOrNull()
                if (seg != null && (box.left - seg.last().right) <= gapThresholdPx) {
                    seg.add(box)
                } else {
                    segments.add(mutableListOf(box))
                }
            }

            // Re-merge adjacent [text-only] + [price-only] segments separated by wide horizontal whitespace
            val mergedSegments = mutableListOf<MutableList<OcrLineBox>>()
            var idx = 0
            while (idx < segments.size) {
                val current = segments[idx]
                if (idx + 1 < segments.size) {
                    val nextText = segments[idx + 1].joinToString(" ") { it.text }.trim()
                    val currentText = current.joinToString(" ") { it.text }.trim()
                    if (standalonePriceRegex.matches(nextText) && !standalonePriceRegex.matches(currentText)) {
                        current.addAll(segments[idx + 1])
                        mergedSegments.add(current)
                        idx += 2
                        continue
                    }
                }
                mergedSegments.add(current)
                idx++
            }

            for (seg in mergedSegments) {
                val segText = seg.joinToString(" ") { it.text }.trim()
                val segLeft = seg.first().left
                val segRight = seg.last().right
                val col = if (segLeft < columnSplitX) 0 else 1

                val parsed = extractNameAndPrice(segText)
                if (parsed != null) {
                    val (rawName, price) = parsed
                    val category = categoryByCol[col] ?: lastGlobalCategory
                    results.add(ParsedMenuItem(rawName, price, category))
                } else if (looksLikeCategoryCandidate(segText)) {
                    val isCentered = segLeft < safePageWidth * 0.35 && segRight > safePageWidth * 0.65
                    if (isCentered) {
                        lastGlobalCategory = segText
                        categoryByCol[0] = segText
                        categoryByCol[1] = segText
                    } else {
                        categoryByCol[col] = segText
                        if (mergedSegments.size == 1) {
                            lastGlobalCategory = segText
                        }
                    }
                }
            }
        }

        return results
    }
}
