package com.example.util

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

object CurrencyFormatter {
    private val indianLocale = Locale("en", "IN")

    private val formatThreadLocal: ThreadLocal<NumberFormat> = ThreadLocal.withInitial {
        NumberFormat.getCurrencyInstance(indianLocale).apply {
            roundingMode = RoundingMode.HALF_UP
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
    }

    private val formatNoDecimalsThreadLocal: ThreadLocal<NumberFormat> = ThreadLocal.withInitial {
        NumberFormat.getCurrencyInstance(indianLocale).apply {
            roundingMode = RoundingMode.HALF_UP
            maximumFractionDigits = 0
            minimumFractionDigits = 0
        }
    }

    private val thermalDecimalThreadLocal: ThreadLocal<DecimalFormat> = ThreadLocal.withInitial {
        DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US)).apply {
            roundingMode = RoundingMode.HALF_UP
        }
    }

    private val plainDecimalThreadLocal: ThreadLocal<DecimalFormat> = ThreadLocal.withInitial {
        DecimalFormat("0.00", DecimalFormatSymbols(Locale.US)).apply {
            roundingMode = RoundingMode.HALF_UP
        }
    }

    private val onesWords = arrayOf(
        "", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine",
        "Ten", "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen",
        "Seventeen", "Eighteen", "Nineteen"
    )
    private val tensWords = arrayOf(
        "", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety"
    )

    private fun twoDigitsToWords(n: Int): String {
        return when {
            n <= 0 -> ""
            n < 20 -> onesWords[n]
            else -> {
                val t = tensWords[n / 10]
                val u = n % 10
                if (u == 0) t else "$t-${onesWords[u]}"
            }
        }
    }

    private fun indianIntegerToWords(n: Long): String {
        if (n <= 0L) return "Zero"
        val parts = mutableListOf<String>()
        val crores = n / 10_000_000L
        if (crores > 0L) {
            parts.add("${indianIntegerToWords(crores)} Crore")
        }
        val lakhs = ((n / 100_000L) % 100L).toInt()
        if (lakhs > 0) {
            parts.add("${twoDigitsToWords(lakhs)} Lakh")
        }
        val thousands = ((n / 1_000L) % 100L).toInt()
        if (thousands > 0) {
            parts.add("${twoDigitsToWords(thousands)} Thousand")
        }
        val hundreds = ((n / 100L) % 10L).toInt()
        if (hundreds > 0) {
            parts.add("${onesWords[hundreds]} Hundred")
        }
        val remainder = (n % 100L).toInt()
        if (remainder > 0) {
            parts.add(twoDigitsToWords(remainder))
        }
        return parts.joinToString(" ")
    }

    private fun safeDouble(amount: Double): Double = if (amount.isFinite()) amount else 0.0

    private fun round2(amount: Double): BigDecimal {
        val safe = safeDouble(amount)
        return BigDecimal.valueOf(safe).setScale(2, RoundingMode.HALF_UP)
    }

    fun format(amount: Double): String {
        val rounded = round2(amount)
        val normalized = if (rounded.compareTo(BigDecimal.ZERO) == 0) 0.0 else rounded.toDouble()
        return formatThreadLocal.get()!!.format(normalized)
    }

    fun format(amount: Float): String = format(amount.toDouble())

    fun format(amount: Int): String = format(amount.toDouble())

    fun formatNoDecimals(amount: Double): String {
        val safe = safeDouble(amount)
        val rounded = BigDecimal.valueOf(safe).setScale(0, RoundingMode.HALF_UP)
        val normalized = if (rounded.compareTo(BigDecimal.ZERO) == 0) 0.0 else rounded.toDouble()
        return formatNoDecimalsThreadLocal.get()!!.format(normalized)
    }

    fun formatNoDecimals(amount: Float): String = formatNoDecimals(amount.toDouble())

    fun formatNoDecimals(amount: Int): String = formatNoDecimals(amount.toDouble())

    fun formatForThermal(amount: Double): String {
        val rounded = round2(amount)
        return when {
            rounded.compareTo(BigDecimal.ZERO) < 0 -> "-Rs.${thermalDecimalThreadLocal.get()!!.format(rounded.abs().toDouble())}"
            rounded.compareTo(BigDecimal.ZERO) == 0 -> "Rs.${thermalDecimalThreadLocal.get()!!.format(0.0)}"
            else -> "Rs.${thermalDecimalThreadLocal.get()!!.format(rounded.toDouble())}"
        }
    }

    fun formatForThermal(amount: Float): String = formatForThermal(amount.toDouble())

    fun formatForThermal(amount: Int): String = formatForThermal(amount.toDouble())

    fun formatSigned(amount: Double): String {
        val rounded = round2(amount)
        return when {
            rounded > BigDecimal.ZERO -> "+${format(rounded.toDouble())}"
            rounded < BigDecimal.ZERO -> "-${format(abs(rounded.toDouble()))}"
            else -> format(0.0)
        }
    }

    fun formatSignedForThermal(amount: Double): String {
        val rounded = round2(amount)
        return when {
            rounded > BigDecimal.ZERO -> "+${formatForThermal(rounded.toDouble())}"
            rounded < BigDecimal.ZERO -> formatForThermal(rounded.toDouble())
            else -> formatForThermal(0.0)
        }
    }

    fun formatPlainThermal(amount: Double): String {
        val rounded = round2(amount)
        val normalized = if (rounded.compareTo(BigDecimal.ZERO) == 0) 0.0 else rounded.toDouble()
        return plainDecimalThreadLocal.get()!!.format(normalized)
    }

    fun formatSignedPlainThermal(amount: Double): String {
        val rounded = round2(amount)
        return when {
            rounded.compareTo(BigDecimal.ZERO) > 0 -> "+${plainDecimalThreadLocal.get()!!.format(rounded.toDouble())}"
            rounded.compareTo(BigDecimal.ZERO) < 0 -> plainDecimalThreadLocal.get()!!.format(rounded.toDouble())
            else -> "0.00"
        }
    }

    fun amountToIndianWords(amount: Double): String {
        val rounded = round2(amount).abs()
        val scaled = rounded.movePointRight(2)
        val totalPaise = try {
            scaled.longValueExact()
        } catch (_: ArithmeticException) {
            return "Rupees ${formatPlainThermal(rounded.toDouble())} Only"
        }
        val rupees = totalPaise / 100L
        val paise = (totalPaise % 100L).toInt()
        val rupeeWords = indianIntegerToWords(rupees)
        return if (paise > 0) {
            "Rupees $rupeeWords and ${twoDigitsToWords(paise)} Paise Only"
        } else {
            "Rupees $rupeeWords Only"
        }
    }
}
