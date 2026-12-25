package com.example.util

import android.content.Context
import com.example.data.AppDatabase
import com.example.data.Bill
import com.example.data.BillItem
import com.example.data.PrinterPreferencesRepository
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class ReceiptSettingsSnapshot(
    val resName: String = "",
    val resAddress: String = "",
    val resPhone: String = "",
    val resGst: String = "",
    val resFssai: String = "",
    val cashierName: String = "Manager",
    val logoUri: String? = null,
    val paperWidthMm: Int = 58,
    val invoiceFooter: String = "",
    val thankYouMsg: String = "Thank you for visiting!",
    val qrCodeContent: String = "",
    val printDate: Boolean = true,
    val printTime: Boolean = true,
    val printCashier: Boolean = true,
    val printPaymentMethod: Boolean = true,
    val printQr: Boolean = true,
    val printOrderType: Boolean = true,
    val printGstBreakdown: Boolean = true,
    val printDiscount: Boolean = true
) {
    val charsPerLine: Int get() = if (paperWidthMm == 80) 48 else 32
}

object ReceiptFormatter {

    suspend fun loadSyncedSettings(
        context: Context,
        printerPaperWidth: Int? = null
    ): ReceiptSettingsSnapshot {
        val prefRepo = PrinterPreferencesRepository(context)
        val profile = try {
            AppDatabase.getDatabase(context).restaurantProfileDao().getProfileSync()
        } catch (_: Exception) {
            null
        }

        val prefName = prefRepo.resNameFlow.first()
        val prefAddress = prefRepo.resAddressFlow.first()
        val prefPhone = prefRepo.resPhoneFlow.first()
        val prefGst = prefRepo.resGstFlow.first()
        val prefFssai = prefRepo.resFssaiFlow.first()
        val prefCashier = prefRepo.cashierNameFlow.first()
        val globalPaper = prefRepo.paperSizeFlow.first()
        val resolvedPaper = if (printerPaperWidth == 58 || printerPaperWidth == 80) {
            printerPaperWidth
        } else if (globalPaper == 80) {
            80
        } else {
            58
        }

        return ReceiptSettingsSnapshot(
            resName = prefName.ifBlank { profile?.name.orEmpty() },
            resAddress = prefAddress.ifBlank { profile?.address.orEmpty() },
            resPhone = prefPhone.ifBlank { profile?.phone.orEmpty() },
            resGst = prefGst.ifBlank { profile?.gstNumber.orEmpty() },
            resFssai = prefFssai,
            cashierName = prefCashier.ifBlank { "Manager" },
            logoUri = profile?.logoUri,
            paperWidthMm = resolvedPaper,
            invoiceFooter = prefRepo.invoiceFooterFlow.first(),
            thankYouMsg = prefRepo.thankYouMsgFlow.first(),
            qrCodeContent = prefRepo.qrCodeContentFlow.first(),
            printDate = prefRepo.printDateFlow.first(),
            printTime = prefRepo.printTimeFlow.first(),
            printCashier = prefRepo.printCashierFlow.first(),
            printPaymentMethod = prefRepo.printPaymentMethodFlow.first(),
            printQr = prefRepo.printQrFlow.first(),
            printOrderType = prefRepo.printOrderTypeFlow.first(),
            printGstBreakdown = prefRepo.printGstBreakdownFlow.first(),
            printDiscount = prefRepo.printDiscountFlow.first()
        )
    }

    fun sanitizeEscPos(text: String): String {
        return text
            .replace("\u20B9", "Rs.")
            .replace("\u2018", "'")
            .replace("\u2019", "'")
            .replace("\u201C", "\"")
            .replace("\u201D", "\"")
            .replace("\u2013", "-")
            .replace("\u2014", "-")
            .replace("\u2022", "-")
            .replace("<", "(")
            .replace(">", ")")
            .replace(Regex("""\[(L|C|R)]""", RegexOption.IGNORE_CASE), "($1)")
            .replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
    }

    fun formatPercentClean(rate: Double): String {
        if (!rate.isFinite()) return "0%"
        val roundedTwo = kotlin.math.round(rate * 100.0) / 100.0
        return if (abs(roundedTwo - roundedTwo.toLong()) < 0.001) {
            "${roundedTwo.toLong()}%"
        } else {
            val formatted = String.format(Locale.US, "%.2f", roundedTwo).trimEnd('0').trimEnd('.')
            "$formatted%"
        }
    }

    fun formatPaymentDisplay(method: String): String {
        return when (method.trim().uppercase(Locale.US)) {
            "CASH" -> "Cash"
            "UPI" -> "UPI"
            "CARD" -> "Card"
            else -> method.trim().ifBlank { "Cash" }
        }
    }

    fun wrapText(text: String, maxChars: Int): List<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty() || maxChars <= 0) return emptyList()
        val lines = mutableListOf<String>()
        val words = cleaned.split(Regex("\\s+"))
        var current = StringBuilder()

        for (word in words) {
            if (word.length > maxChars) {
                if (current.isNotEmpty()) {
                    lines.add(current.toString())
                    current = StringBuilder()
                }
                var idx = 0
                while (idx < word.length) {
                    val end = (idx + maxChars).coerceAtMost(word.length)
                    lines.add(word.substring(idx, end))
                    idx = end
                }
            } else if (current.isEmpty()) {
                current.append(word)
            } else if (current.length + 1 + word.length <= maxChars) {
                current.append(' ').append(word)
            } else {
                lines.add(current.toString())
                current = StringBuilder(word)
            }
        }
        if (current.isNotEmpty()) {
            lines.add(current.toString())
        }
        return lines
    }

    fun formatTwoColumns(left: String, right: String, width: Int): String {
        if (width <= 2) return left.take(width.coerceAtLeast(0))
        val cleanRight = right.trim().take(width - 2)
        val maxLeft = (width - cleanRight.length - 1).coerceAtLeast(1)
        val cleanLeft = if (left.length > maxLeft) {
            if (maxLeft >= 3) left.take(maxLeft - 1) + "." else left.take(maxLeft)
        } else {
            left
        }
        val gap = (width - cleanLeft.length - cleanRight.length).coerceAtLeast(1)
        return cleanLeft + " ".repeat(gap) + cleanRight
    }

    private fun centerText(text: String, width: Int): String {
        val trimmed = text.take(width)
        val leftPad = ((width - trimmed.length) / 2).coerceAtLeast(0)
        return " ".repeat(leftPad) + trimmed
    }

    fun formatItemTableHeader(cols: Int): String {
        return if (cols >= 48) {
            "Item".padEnd(22) + "Qty".padStart(5) + "Rate".padStart(10) + "Amount".padStart(11)
        } else {
            "Item".padEnd(12) + "Qty".padStart(4) + "Rate".padStart(8) + "Amt".padStart(8)
        }
    }

    fun formatItemRow(
        name: String,
        qty: Int,
        rateStr: String,
        amountStr: String,
        cols: Int
    ): List<String> {
        val itemW = if (cols >= 48) 22 else 12
        val qtyW = if (cols >= 48) 5 else 4
        val rateW = if (cols >= 48) 10 else 8
        val amtW = if (cols >= 48) 11 else 8

        val cleanName = sanitizeEscPos(name).ifBlank { "Item" }
        val wrappedName = wrapText(cleanName, itemW).ifEmpty { listOf("Item") }
        val qtyStr = qty.toString()

        val fitsTableCells =
            qtyStr.length < qtyW &&
                rateStr.length < rateW &&
                amountStr.length < amtW

        return if (fitsTableCells) {
            val lines = mutableListOf<String>()
            val firstLine = wrappedName.first().padEnd(itemW) +
                qtyStr.padStart(qtyW) +
                rateStr.padStart(rateW) +
                amountStr.padStart(amtW)
            lines.add(firstLine)
            for (extra in wrappedName.drop(1)) {
                lines.add(extra)
            }
            lines
        } else {
            val lines = wrapText(cleanName, cols).toMutableList()
            lines.add(formatTwoColumns("  $qtyStr x $rateStr", amountStr, cols))
            lines
        }
    }

    private data class ThermalModel(
        val cols: Int,
        val headerNameLines: List<String>,
        val addressLines: List<String>,
        val contactHeaderLines: List<String>,
        val isCancelled: Boolean,
        val metaLines: List<String>,
        val tableHeader: String,
        val itemRows: List<String>,
        val summaryRows: List<Pair<String, String>>,
        val grandTotalLine: String,
        val paymentLine: String?,
        val amountInWordsLines: List<String>,
        val footerLines: List<String>,
        val thankYouLines: List<String>,
        val qrContent: String?
    )

    private fun buildThermalModel(
        bill: Bill,
        items: List<BillItem>,
        settings: ReceiptSettingsSnapshot
    ): ThermalModel {
        val cols = settings.charsPerLine
        val breakdown = GstCalculator.fromBill(bill, items)

        val cleanName = sanitizeEscPos(settings.resName)
        val headerNameLines = if (cleanName.isNotEmpty()) {
            wrapText(cleanName.uppercase(Locale.US), cols)
        } else {
            emptyList()
        }
        val addressLines = settings.resAddress
            .split("\n")
            .map { sanitizeEscPos(it) }
            .filter { it.isNotEmpty() }
            .flatMap { wrapText(it, cols) }
        val cleanPhone = sanitizeEscPos(settings.resPhone)
        val cleanGst = sanitizeEscPos(settings.resGst)
        val cleanFssai = sanitizeEscPos(settings.resFssai)
        val cleanCashier = sanitizeEscPos(settings.cashierName)
        val contactHeaderLines = buildList {
            if (cleanPhone.isNotEmpty()) addAll(wrapText("Ph: $cleanPhone", cols))
            if (cleanGst.isNotEmpty()) addAll(wrapText("GSTIN: $cleanGst", cols))
            if (cleanFssai.isNotEmpty()) addAll(wrapText("FSSAI: $cleanFssai", cols))
        }

        val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.US)
        val timeFormat = SimpleDateFormat("hh:mm a", Locale.US)
        val date = Date(bill.timestamp)

        val metaLines = mutableListOf<String>()
        fun addPairedMeta(left: String, right: String) {
            when {
                left.isNotEmpty() && right.isNotEmpty() && left.length + 1 + right.length <= cols ->
                    metaLines.add(formatTwoColumns(left, right, cols))
                left.isNotEmpty() && right.isNotEmpty() -> {
                    metaLines.addAll(wrapText(left, cols))
                    metaLines.addAll(wrapText(right, cols))
                }
                left.isNotEmpty() -> metaLines.addAll(wrapText(left, cols))
                right.isNotEmpty() -> metaLines.addAll(wrapText(right, cols))
            }
        }

        val billNoLabel = "Bill No: ${sanitizeEscPos(bill.displayInvoiceNumber())}"
        val dateLabel = if (settings.printDate) "Date: ${dateFormat.format(date)}" else ""
        addPairedMeta(billNoLabel, dateLabel)

        val typeLabel = if (settings.printOrderType) "Type: ${sanitizeEscPos(bill.orderMode)}" else ""
        val timeLabel = if (settings.printTime) "Time: ${timeFormat.format(date)}" else ""
        addPairedMeta(typeLabel, timeLabel)

        if (settings.printCashier && cleanCashier.isNotEmpty()) {
            metaLines.addAll(wrapText("Cashier: $cleanCashier", cols))
        }

        val itemRows = items.flatMap { item ->
            val rateStr = CurrencyFormatter.formatPlainThermal(item.price)
            val lineTotalStr = CurrencyFormatter.formatPlainThermal(item.price * item.quantity)
            formatItemRow(
                name = item.menuItemName,
                qty = item.quantity,
                rateStr = rateStr,
                amountStr = lineTotalStr,
                cols = cols
            )
        }

        val summaryRows = mutableListOf<Pair<String, String>>()
        summaryRows.add("Subtotal" to CurrencyFormatter.formatPlainThermal(breakdown.subtotal))

        if (settings.printDiscount && breakdown.discount > 0.0) {
            summaryRows.add("Discount" to "-${CurrencyFormatter.formatPlainThermal(breakdown.discount)}")
        }
        if (settings.printGstBreakdown && breakdown.totalGst > 0.0) {
            summaryRows.add("Taxable Value" to CurrencyFormatter.formatPlainThermal(breakdown.taxableAmount))
            val halfPct = formatPercentClean(breakdown.gstRatePercent / 2.0)
            summaryRows.add("CGST @ $halfPct" to CurrencyFormatter.formatPlainThermal(breakdown.cgst))
            summaryRows.add("SGST @ $halfPct" to CurrencyFormatter.formatPlainThermal(breakdown.sgst))
        }
        if (abs(breakdown.roundOff) >= 0.005) {
            summaryRows.add("Round Off" to CurrencyFormatter.formatSignedPlainThermal(breakdown.roundOff))
        }

        val grandTotalValue = "Rs. ${CurrencyFormatter.formatPlainThermal(breakdown.grandTotal)}"
        val grandTotalLine = formatTwoColumns("GRAND TOTAL", grandTotalValue, cols)

        val paymentLine = if (settings.printPaymentMethod) {
            val modeStr = "Mode: ${sanitizeEscPos(formatPaymentDisplay(bill.paymentMethod))}"
            val paidStr = "Paid: ${CurrencyFormatter.formatPlainThermal(breakdown.grandTotal)}"
            val paddedInline = "$modeStr      $paidStr"
            if (cols >= 48 && paddedInline.length <= cols) {
                paddedInline
            } else {
                formatTwoColumns(modeStr, paidStr, cols)
            }
        } else null

        val amountInWordsLines = wrapText(CurrencyFormatter.amountToIndianWords(breakdown.grandTotal), cols)

        val footerLines = settings.invoiceFooter
            .split("\n")
            .map { sanitizeEscPos(it) }
            .filter { it.isNotEmpty() }
            .flatMap { wrapText(it, cols) }
        val thankYouLines = wrapText(sanitizeEscPos(settings.thankYouMsg), cols)
        val qrContent = if (settings.printQr && settings.qrCodeContent.isNotBlank()) {
            sanitizeEscPos(settings.qrCodeContent)
        } else null

        return ThermalModel(
            cols = cols,
            headerNameLines = headerNameLines,
            addressLines = addressLines,
            contactHeaderLines = contactHeaderLines,
            isCancelled = bill.state == "CANCELLED",
            metaLines = metaLines,
            tableHeader = formatItemTableHeader(cols),
            itemRows = itemRows,
            summaryRows = summaryRows,
            grandTotalLine = grandTotalLine,
            paymentLine = paymentLine,
            amountInWordsLines = amountInWordsLines,
            footerLines = footerLines,
            thankYouLines = thankYouLines,
            qrContent = qrContent
        )
    }

    fun buildThermalReceiptEscPos(
        bill: Bill,
        items: List<BillItem>,
        settings: ReceiptSettingsSnapshot
    ): String {
        val m = buildThermalModel(bill, items, settings)
        val dashDivider = "[C]" + "-".repeat(m.cols) + "\n"
        val sb = StringBuilder()

        sb.append(dashDivider)
        if (m.headerNameLines.size == 1 && m.headerNameLines.first().length <= m.cols / 2) {
            sb.append("[C]<b><font size='big'>${m.headerNameLines.first()}</font></b>\n")
        } else {
            m.headerNameLines.forEach { sb.append("[C]<b><font size='tall'>$it</font></b>\n") }
        }
        m.addressLines.forEach { sb.append("[C]$it\n") }
        m.contactHeaderLines.forEach { sb.append("[C]$it\n") }

        sb.append(dashDivider)
        if (m.isCancelled) {
            sb.append("[C]<b>*** CANCELLED ***</b>\n")
            sb.append(dashDivider)
        }

        m.metaLines.forEach { sb.append("[L]$it\n") }

        sb.append(dashDivider)
        sb.append("[L]<b>${m.tableHeader}</b>\n")
        sb.append(dashDivider)

        m.itemRows.forEach { row -> sb.append("[L]$row\n") }

        sb.append(dashDivider)
        m.summaryRows.forEach { (label, value) ->
            sb.append("[L]${formatTwoColumns(label, value, m.cols)}\n")
        }

        sb.append(dashDivider)
        sb.append("[L]<b><font size='tall'>${m.grandTotalLine}</font></b>\n")
        sb.append(dashDivider)

        m.paymentLine?.let { sb.append("[L]$it\n") }
        m.amountInWordsLines.forEach { sb.append("[L]$it\n") }
        if (m.footerLines.isNotEmpty() || m.thankYouLines.isNotEmpty()) {
            sb.append("[L]\n")
            m.footerLines.forEach { sb.append("[L]$it\n") }
            m.thankYouLines.forEach { sb.append("[L]$it\n") }
        }

        m.qrContent?.let { qr ->
            val qrSizeMm = if (m.cols >= 48) 30 else 22
            sb.append("[C]\n[C]<qrcode size='$qrSizeMm'>$qr</qrcode>\n")
        }

        return sb.toString()
    }

    fun buildThermalPreviewLines(
        bill: Bill,
        items: List<BillItem>,
        settings: ReceiptSettingsSnapshot
    ): List<String> {
        val m = buildThermalModel(bill, items, settings)
        val dashDivider = "-".repeat(m.cols)
        val lines = mutableListOf<String>()

        lines.add(dashDivider)
        m.headerNameLines.forEach { lines.add(centerText(it, m.cols)) }
        m.addressLines.forEach { lines.add(centerText(it, m.cols)) }
        m.contactHeaderLines.forEach { lines.add(centerText(it, m.cols)) }

        lines.add(dashDivider)
        if (m.isCancelled) {
            lines.add(centerText("*** CANCELLED ***", m.cols))
            lines.add(dashDivider)
        }

        lines.addAll(m.metaLines)

        lines.add(dashDivider)
        lines.add(m.tableHeader)
        lines.add(dashDivider)

        lines.addAll(m.itemRows)

        lines.add(dashDivider)
        m.summaryRows.forEach { (label, value) ->
            lines.add(formatTwoColumns(label, value, m.cols))
        }

        lines.add(dashDivider)
        lines.add(m.grandTotalLine)
        lines.add(dashDivider)

        m.paymentLine?.let { lines.add(it) }
        lines.addAll(m.amountInWordsLines)
        if (m.footerLines.isNotEmpty() || m.thankYouLines.isNotEmpty()) {
            lines.add("")
            lines.addAll(m.footerLines)
            lines.addAll(m.thankYouLines)
        }

        if (m.qrContent != null) {
            lines.add("")
            lines.add(centerText("[ QR CODE ]", m.cols))
        }

        return lines
    }

    fun buildKitchenTicketEscPos(
        bill: Bill,
        items: List<BillItem>,
        paperWidthMm: Int,
        isAddOn: Boolean = false
    ): String {
        val cols = if (paperWidthMm == 80) 48 else 32
        val eqDivider = "[C]" + "=".repeat(cols) + "\n"
        val dashDivider = "[C]" + "-".repeat(cols) + "\n"
        val timeFormat = SimpleDateFormat("hh:mm a", Locale.US)
        val date = Date(bill.timestamp)

        val title = if (isAddOn) "ADD-ON KOT" else "KITCHEN TICKET"
        val orderLine = "Order: #${sanitizeEscPos(bill.displayInvoiceNumber())}"
        val timeLine = "Time: ${timeFormat.format(date)}"
        val metaLine = if (orderLine.length + timeLine.length + 1 <= cols) {
            "[L]${formatTwoColumns(orderLine, timeLine, cols)}\n"
        } else {
            "[L]$orderLine\n[L]$timeLine\n"
        }

        val sb = StringBuilder()
        sb.append(eqDivider)
        sb.append("[C]<b><font size='big'>$title</font></b>\n")
        sb.append(eqDivider)
        sb.append(metaLine)
        sb.append("[L]Type: ${sanitizeEscPos(bill.orderMode)}\n")
        sb.append(dashDivider)

        items.forEach { item ->
            val cleanName = sanitizeEscPos(item.menuItemName)
            sb.append("[L]<b><font size='tall'>${item.quantity}x  $cleanName</font></b>\n")
            sb.append("[L]\n")
        }

        sb.append(dashDivider)
        sb.append("[L]<b>Total Qty: ${items.sumOf { it.quantity }}</b>\n")
        return sb.toString()
    }
}
