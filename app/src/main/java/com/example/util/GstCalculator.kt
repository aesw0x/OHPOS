package com.example.util

import com.example.data.Bill
import com.example.data.BillItem
import java.math.BigDecimal
import java.math.RoundingMode

data class TaxBreakdown(
    val subtotal: Double,
    val discount: Double,
    val taxableAmount: Double,
    val cgst: Double,
    val sgst: Double,
    val totalGst: Double,
    val rawTotal: Double,
    val roundOff: Double,
    val grandTotal: Double,
    val isInclusive: Boolean,
    val gstRatePercent: Double
)

object GstCalculator {
    private val HUNDRED = BigDecimal("100")
    private val TWO_HUNDRED = BigDecimal("200")
    private val TWO = BigDecimal("2")

    private fun bd(value: Double): BigDecimal =
        if (value.isFinite()) BigDecimal.valueOf(value) else BigDecimal.ZERO

    private fun round2(value: BigDecimal): BigDecimal =
        value.setScale(2, RoundingMode.HALF_UP)

    private fun round0(value: BigDecimal): BigDecimal =
        value.setScale(0, RoundingMode.HALF_UP)

    fun calculate(
        subtotal: Double,
        gstRatePercent: Double,
        isGstEnabled: Boolean,
        isInclusive: Boolean,
        discountAmount: Double = 0.0
    ): TaxBreakdown {
        val safeRate = if (gstRatePercent.isFinite()) gstRatePercent.coerceIn(0.0, 100.0) else 0.0
        val rateBd = bd(safeRate)

        val safeSubtotal = round2(bd(subtotal).max(BigDecimal.ZERO))
        val safeDiscount = round2(bd(discountAmount).max(BigDecimal.ZERO).min(safeSubtotal))
        val netSubtotal = round2(safeSubtotal.subtract(safeDiscount))

        val taxableAmount: BigDecimal
        val cgst: BigDecimal
        val sgst: BigDecimal
        val totalGst: BigDecimal
        val rawTotal: BigDecimal
        val effectiveRate: Double

        if (isInclusive) {
            effectiveRate = safeRate
            if (rateBd > BigDecimal.ZERO && netSubtotal > BigDecimal.ZERO) {
                val divisor = BigDecimal.ONE.add(rateBd.divide(HUNDRED, 8, RoundingMode.HALF_UP))
                val exactTaxable = netSubtotal.divide(divisor, 6, RoundingMode.HALF_UP)
                val rawGstExact = netSubtotal.subtract(exactTaxable)
                cgst = round2(rawGstExact.divide(TWO, 6, RoundingMode.HALF_UP))
                sgst = cgst
                totalGst = round2(cgst.add(sgst))
                taxableAmount = round2(netSubtotal.subtract(totalGst).max(BigDecimal.ZERO))
            } else {
                cgst = round2(BigDecimal.ZERO)
                sgst = round2(BigDecimal.ZERO)
                totalGst = round2(BigDecimal.ZERO)
                taxableAmount = netSubtotal
            }
            rawTotal = netSubtotal
        } else {
            taxableAmount = netSubtotal
            if (isGstEnabled && rateBd > BigDecimal.ZERO && taxableAmount > BigDecimal.ZERO) {
                effectiveRate = safeRate
                cgst = round2(taxableAmount.multiply(rateBd).divide(TWO_HUNDRED, 6, RoundingMode.HALF_UP))
                sgst = cgst
                totalGst = round2(cgst.add(sgst))
            } else {
                effectiveRate = 0.0
                cgst = round2(BigDecimal.ZERO)
                sgst = round2(BigDecimal.ZERO)
                totalGst = round2(BigDecimal.ZERO)
            }
            rawTotal = round2(taxableAmount.add(totalGst))
        }

        val grandTotal = round0(rawTotal)
        val roundOff = round2(grandTotal.subtract(rawTotal))

        return TaxBreakdown(
            subtotal = safeSubtotal.toDouble(),
            discount = safeDiscount.toDouble(),
            taxableAmount = taxableAmount.toDouble(),
            cgst = cgst.toDouble(),
            sgst = sgst.toDouble(),
            totalGst = totalGst.toDouble(),
            rawTotal = rawTotal.toDouble(),
            roundOff = roundOff.toDouble(),
            grandTotal = grandTotal.toDouble(),
            isInclusive = isInclusive && totalGst > BigDecimal.ZERO,
            gstRatePercent = effectiveRate
        )
    }

    fun fromBill(bill: Bill, items: List<BillItem>): TaxBreakdown {
        val rawItemsSum = items.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(bd(item.price).multiply(BigDecimal.valueOf(item.quantity.toLong())))
        }
        val sumOfItems = round2(rawItemsSum.max(BigDecimal.ZERO))
        val discount = round2(bd(bill.discountAmount).max(BigDecimal.ZERO))
        val netItems = round2(sumOfItems.subtract(discount).max(BigDecimal.ZERO))

        val billGst = round2(bd(bill.gstAmount).max(BigDecimal.ZERO))
        val cgst = round2(billGst.divide(TWO, 6, RoundingMode.HALF_UP))
        val sgst = round2(billGst.subtract(cgst))

        val rawTotal: BigDecimal
        val taxableAmount: BigDecimal
        if (bill.isGstInclusive) {
            rawTotal = netItems
            taxableAmount = round2(rawTotal.subtract(billGst).max(BigDecimal.ZERO))
        } else {
            taxableAmount = netItems
            rawTotal = round2(taxableAmount.add(billGst))
        }

        val grandTotal = round2(bd(bill.totalAmount).max(BigDecimal.ZERO))
        val roundOff = round2(grandTotal.subtract(rawTotal))

        return TaxBreakdown(
            subtotal = sumOfItems.toDouble(),
            discount = discount.toDouble(),
            taxableAmount = taxableAmount.toDouble(),
            cgst = cgst.toDouble(),
            sgst = sgst.toDouble(),
            totalGst = billGst.toDouble(),
            rawTotal = rawTotal.toDouble(),
            roundOff = roundOff.toDouble(),
            grandTotal = grandTotal.toDouble(),
            isInclusive = bill.isGstInclusive,
            gstRatePercent = bill.gstRatePercent
        )
    }
}
