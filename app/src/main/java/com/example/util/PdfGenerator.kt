package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.data.BillWithItems
import com.example.data.PrinterPreferencesRepository
import com.example.ui.screens.DayStats
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object PdfGenerator {

    private fun drawTruncatedText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        maxWidth: Float,
        paint: Paint
    ) {
        val count = paint.breakText(text, true, maxWidth, null)
        val toDraw = if (count < text.length && count > 1) {
            text.substring(0, count - 1) + "…"
        } else {
            text
        }
        canvas.drawText(toDraw, x, y, paint)
    }

    private fun formatPaymentLabel(method: String): String {
        return when (method.trim().uppercase(Locale.US)) {
            "CASH" -> "Cash"
            "UPI" -> "UPI"
            "CARD" -> "Card"
            else -> method
        }
    }

    suspend fun generateReportToStream(
        context: Context,
        outStream: OutputStream,
        dayStats: DayStats,
        bills: List<BillWithItems>
    ): Boolean = withContext(Dispatchers.IO) {
        var document: PdfDocument? = null
        try {
            document = PdfDocument()
            var pageNumber = 1
            var page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
            var canvas = page.canvas
            val paint = Paint()
            var yPos = 50f

            paint.textSize = 24f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText(dayStats.restaurantName, 297f, yPos, paint)
            yPos += 40f

            paint.textSize = 14f
            paint.isFakeBoldText = false
            canvas.drawText("Sales Report", 297f, yPos, paint)
            yPos += 25f

            val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            canvas.drawText("Period: ${dayStats.businessDate}", 297f, yPos, paint)
            yPos += 20f
            canvas.drawText("Generated: ${dateFormat.format(Date())}", 297f, yPos, paint)
            yPos += 30f

            paint.textAlign = Paint.Align.LEFT
            paint.isFakeBoldText = true
            canvas.drawText("Business Summary", 50f, yPos, paint)
            yPos += 20f
            canvas.drawLine(50f, yPos, 545f, yPos, paint)
            yPos += 30f

            paint.isFakeBoldText = false
            val summaryItems = listOf(
                "Orders:" to dayStats.orders.toString(),
                "Gross Sales:" to CurrencyFormatter.format(dayStats.grossSales),
                "GST Collected:" to CurrencyFormatter.format(dayStats.gstCollected),
                "Discounts:" to CurrencyFormatter.format(dayStats.discounts),
                "Cash:" to CurrencyFormatter.format(dayStats.cash),
                "UPI:" to CurrencyFormatter.format(dayStats.upi),
                "Card:" to CurrencyFormatter.format(dayStats.card),
                "Average Bill:" to CurrencyFormatter.format(dayStats.averageBill),
                "Highest Bill:" to CurrencyFormatter.format(dayStats.highestBill),
                "Lowest Bill:" to CurrencyFormatter.format(dayStats.lowestBill),
                "Top Selling Item:" to dayStats.topSellingItem,
                "Top Selling Category:" to dayStats.topSellingCategory,
                "Items Sold:" to dayStats.itemsSold.toString()
            )

            for ((label, value) in summaryItems) {
                canvas.drawText(label, 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(value, 545f, yPos, paint)
                paint.textAlign = Paint.Align.LEFT
                yPos += 20f
            }

            yPos += 40f
            paint.isFakeBoldText = true
            canvas.drawText("Order List", 50f, yPos, paint)
            yPos += 20f
            canvas.drawLine(50f, yPos, 545f, yPos, paint)
            yPos += 20f

            paint.isFakeBoldText = true
            canvas.drawText("Invoice", 50f, yPos, paint)
            canvas.drawText("Time", 165f, yPos, paint)
            canvas.drawText("Type", 270f, yPos, paint)
            canvas.drawText("Payment", 360f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("Amount", 545f, yPos, paint)
            paint.textAlign = Paint.Align.LEFT

            yPos += 20f
            paint.isFakeBoldText = false

            val billDateFormat = SimpleDateFormat("MMM dd HH:mm", Locale.getDefault())

            for (billWithItems in bills) {
                if (yPos > 780f) {
                    document.finishPage(page)
                    pageNumber++
                    page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
                    canvas = page.canvas
                    yPos = 50f
                }

                val bill = billWithItems.bill
                val dateStr = billDateFormat.format(Date(bill.timestamp))
                drawTruncatedText(canvas, bill.displayInvoiceNumber(), 50f, yPos, 110f, paint)
                canvas.drawText(dateStr, 165f, yPos, paint)
                drawTruncatedText(canvas, bill.orderMode, 270f, yPos, 85f, paint)
                canvas.drawText(formatPaymentLabel(bill.paymentMethod), 360f, yPos, paint)

                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(CurrencyFormatter.format(bill.totalAmount), 545f, yPos, paint)
                paint.textAlign = Paint.Align.LEFT

                yPos += 20f
            }

            document.finishPage(page)
            document.writeTo(outStream)
            outStream.flush()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            try {
                document?.close()
            } catch (_: Exception) {
            }
        }
    }

    suspend fun generateDailyReport(
        context: Context,
        folderUri: Uri,
        dayStats: DayStats,
        bills: List<BillWithItems>,
        onProgress: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        var document: PdfDocument? = null
        try {
            onProgress("Preparing summary...")
            document = PdfDocument()

            val prefRepo = PrinterPreferencesRepository(context)
            val gstIn = prefRepo.resGstFlow.first()
            val restaurantAddress = prefRepo.resAddressFlow.first()
            val restaurantPhone = prefRepo.resPhoneFlow.first()

            // Simulate exact pagination so "Page X of Y" matches rendered page count
            var totalPages = 1
            val sortedBills = bills.sortedBy { it.bill.timestamp }
            for (billWithItems in sortedBills) {
                var simY = 50f + 25f + 15f + 15f + (if (gstIn.isNotBlank()) 15f else 0f) + 20f + 20f + 20f + 20f + 10f + 20f
                var pagesForBill = 1
                for (@Suppress("UNUSED_VARIABLE") item in billWithItems.items) {
                    if (simY > 750f) {
                        pagesForBill++
                        simY = 50f
                    }
                    simY += 20f
                }
                simY += 30f
                if (simY > 650f) {
                    pagesForBill++
                }
                totalPages += pagesForBill
            }

            var currentPageNum = 1

            fun drawFooter(canvas: Canvas, paint: Paint) {
                val prevSize = paint.textSize
                val prevBold = paint.isFakeBoldText
                val prevColor = paint.color
                val prevAlign = paint.textAlign
                try {
                    paint.textSize = 10f
                    paint.isFakeBoldText = false
                    paint.textAlign = Paint.Align.CENTER
                    paint.color = Color.DKGRAY
                    canvas.drawText("Page $currentPageNum of $totalPages", 297f, 820f, paint)
                } finally {
                    paint.textSize = prevSize
                    paint.isFakeBoldText = prevBold
                    paint.color = prevColor
                    paint.textAlign = prevAlign
                }
            }

            // Page 1: Summary
            var page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, currentPageNum).create())
            var canvas = page.canvas
            val paint = Paint()
            var yPos = 50f

            paint.textSize = 24f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText(dayStats.restaurantName, 297f, yPos, paint)
            yPos += 30f

            paint.textSize = 12f
            paint.isFakeBoldText = false
            canvas.drawText(restaurantAddress, 297f, yPos, paint)
            yPos += 15f
            canvas.drawText("Phone: $restaurantPhone", 297f, yPos, paint)
            yPos += 15f
            if (gstIn.isNotBlank()) {
                canvas.drawText("GSTIN: $gstIn", 297f, yPos, paint)
                yPos += 15f
            }
            yPos += 15f

            paint.textSize = 18f
            paint.isFakeBoldText = true
            canvas.drawText("Daily Closing Report", 297f, yPos, paint)
            yPos += 30f

            paint.textSize = 14f
            paint.isFakeBoldText = false
            val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
            val now = Date()

            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("Date: ${dayStats.businessDate}", 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("Closing Time: ${timeFormat.format(now)}", 545f, yPos, paint)
            yPos += 20f
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("Cashier/User: Admin", 50f, yPos, paint)
            yPos += 30f

            paint.isFakeBoldText = true
            canvas.drawText("Business Summary", 50f, yPos, paint)
            yPos += 20f
            canvas.drawLine(50f, yPos, 545f, yPos, paint)
            yPos += 30f

            paint.isFakeBoldText = false

            var totalCgst = 0.0
            var totalSgst = 0.0
            var totalGst = 0.0
            var taxableAmountTotal = 0.0

            for (b in bills) {
                val breakdown = GstCalculator.fromBill(b.bill, b.items)
                totalCgst += breakdown.cgst
                totalSgst += breakdown.sgst
                totalGst += breakdown.totalGst
                taxableAmountTotal += breakdown.taxableAmount
            }

            val restOrders = bills.count { it.bill.orderMode != "Delivery" }
            val onlineOrders = bills.count { it.bill.orderMode == "Delivery" }

            val summaryItems = listOf(
                "Total Orders" to dayStats.orders.toString(),
                "Restaurant Orders Count" to restOrders.toString(),
                "Online Orders Count" to onlineOrders.toString(),
                "" to "",
                "Taxable Amount" to CurrencyFormatter.format(taxableAmountTotal),
                "Total CGST" to CurrencyFormatter.format(totalCgst),
                "Total SGST" to CurrencyFormatter.format(totalSgst),
                "Total GST" to CurrencyFormatter.format(totalGst),
                "" to "",
                "Total Sales (Excl. GST)" to CurrencyFormatter.format(dayStats.grossSales - dayStats.gstCollected),
                "Grand Total" to CurrencyFormatter.format(dayStats.grossSales)
            )

            for ((label, value) in summaryItems) {
                if (label.isBlank()) {
                    yPos += 10f
                    canvas.drawLine(50f, yPos, 545f, yPos, paint)
                    yPos += 20f
                    continue
                }
                canvas.drawText(label, 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(value, 545f, yPos, paint)
                paint.textAlign = Paint.Align.LEFT
                yPos += 25f
            }

            drawFooter(canvas, paint)
            document.finishPage(page)

            onProgress("Generating invoices...")
            val billTimeFormat = SimpleDateFormat("dd/MM/yyyy hh:mm a", Locale.getDefault())

            for (billWithItems in sortedBills) {
                currentPageNum++
                page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, currentPageNum).create())
                canvas = page.canvas
                yPos = 50f
                paint.color = Color.BLACK

                paint.textSize = 20f
                paint.textAlign = Paint.Align.CENTER
                paint.isFakeBoldText = true
                canvas.drawText(dayStats.restaurantName, 297f, yPos, paint)
                yPos += 25f

                paint.textSize = 12f
                paint.isFakeBoldText = false
                canvas.drawText(restaurantAddress, 297f, yPos, paint)
                yPos += 15f
                canvas.drawText("Phone: $restaurantPhone", 297f, yPos, paint)
                yPos += 15f
                if (gstIn.isNotBlank()) {
                    canvas.drawText("GSTIN: $gstIn", 297f, yPos, paint)
                    yPos += 15f
                }
                yPos += 20f

                paint.textAlign = Paint.Align.LEFT
                paint.textSize = 12f
                val billTime = billTimeFormat.format(Date(billWithItems.bill.timestamp))

                canvas.drawText("Invoice: #${billWithItems.bill.displayInvoiceNumber()}", 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText("Date: $billTime", 545f, yPos, paint)
                yPos += 20f

                paint.textAlign = Paint.Align.LEFT
                canvas.drawText("Type: ${billWithItems.bill.orderMode}", 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText("Payment: ${formatPaymentLabel(billWithItems.bill.paymentMethod)}", 545f, yPos, paint)
                yPos += 20f

                // Table Header
                canvas.drawLine(50f, yPos, 545f, yPos, paint)
                yPos += 20f
                paint.isFakeBoldText = true
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText("Items", 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText("Qty", 350f, yPos, paint)
                canvas.drawText("Rate", 450f, yPos, paint)
                canvas.drawText("Amount", 545f, yPos, paint)
                yPos += 10f
                canvas.drawLine(50f, yPos, 545f, yPos, paint)
                yPos += 20f

                paint.isFakeBoldText = false
                paint.textSize = 12f

                for (item in billWithItems.items) {
                    if (yPos > 750f) {
                        drawFooter(canvas, paint)
                        document.finishPage(page)
                        currentPageNum++
                        page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, currentPageNum).create())
                        canvas = page.canvas
                        yPos = 50f
                    }
                    paint.textAlign = Paint.Align.LEFT
                    drawTruncatedText(canvas, item.menuItemName, 50f, yPos, 260f, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(item.quantity.toString(), 350f, yPos, paint)
                    canvas.drawText(CurrencyFormatter.format(item.price), 450f, yPos, paint)
                    canvas.drawText(CurrencyFormatter.format(item.price * item.quantity), 545f, yPos, paint)
                    yPos += 20f
                }

                yPos += 10f
                canvas.drawLine(50f, yPos, 545f, yPos, paint)
                yPos += 20f

                if (yPos > 650f) {
                    drawFooter(canvas, paint)
                    document.finishPage(page)
                    currentPageNum++
                    page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, currentPageNum).create())
                    canvas = page.canvas
                    yPos = 50f
                }

                val breakdown = GstCalculator.fromBill(billWithItems.bill, billWithItems.items)
                val baseLabel = if (breakdown.isInclusive) "Taxable Amount" else "Subtotal"

                paint.textAlign = Paint.Align.LEFT
                canvas.drawText(baseLabel, 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(CurrencyFormatter.format(breakdown.taxableAmount), 545f, yPos, paint)
                yPos += 20f

                if (breakdown.discount > 0) {
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText("Discount", 50f, yPos, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText("-${CurrencyFormatter.format(breakdown.discount)}", 545f, yPos, paint)
                    yPos += 20f
                }

                if (breakdown.totalGst > 0) {
                    val hRateLabel = ReceiptFormatter.formatPercentClean(breakdown.gstRatePercent / 2.0)
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText("CGST ($hRateLabel)", 50f, yPos, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(CurrencyFormatter.format(breakdown.cgst), 545f, yPos, paint)
                    yPos += 20f

                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText("SGST ($hRateLabel)", 50f, yPos, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(CurrencyFormatter.format(breakdown.sgst), 545f, yPos, paint)
                    yPos += 20f
                }

                if (abs(breakdown.roundOff) >= 0.005) {
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText("Round Off", 50f, yPos, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(CurrencyFormatter.formatSigned(breakdown.roundOff), 545f, yPos, paint)
                    yPos += 20f
                }

                paint.isFakeBoldText = true
                paint.textSize = 14f
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText("Grand Total", 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(CurrencyFormatter.format(breakdown.grandTotal), 545f, yPos, paint)
                paint.isFakeBoldText = false
                paint.textSize = 12f

                drawFooter(canvas, paint)
                document.finishPage(page)
            }

            onProgress("Saving report...")

            val df = DocumentFile.fromTreeUri(context, folderUri)
                ?: throw Exception("Could not access the selected folder. Please check folder permissions.")
            val fileName = "OHPOS_Daily_Report_${dayStats.businessDate}.pdf"
            var newFile = df.findFile(fileName)
            if (newFile == null) {
                newFile = df.createFile("application/pdf", fileName)
            }

            if (newFile != null) {
                val outStream = context.contentResolver.openOutputStream(newFile.uri, "wt")
                    ?: throw Exception("Could not open output stream to save PDF.")
                outStream.use { os ->
                    document.writeTo(os)
                    os.flush()
                }
                onProgress("Complete.")
                return@withContext newFile.uri.toString()
            } else {
                throw Exception("Failed to create PDF file in the specified directory.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            throw Exception("Failed to generate PDF: ${e.localizedMessage ?: e.message}")
        } finally {
            try {
                document?.close()
            } catch (_: Exception) {
            }
        }
    }

    suspend fun generateInvoicePdf(context: Context, billWithItems: BillWithItems): File = withContext(Dispatchers.IO) {
        val settings = ReceiptFormatter.loadSyncedSettings(context)
        val resName = settings.resName
        val resAddress = settings.resAddress
        val resPhone = settings.resPhone
        val resGst = settings.resGst
        val invoiceFooter = settings.invoiceFooter
        val thankYouMsg = settings.thankYouMsg
        val qrCodeContent = settings.qrCodeContent

        val document = PdfDocument()
        try {
            val left = 44f
            val right = 551f
            val center = 297.5f
            val colorDark = Color.parseColor("#111827")
            val colorMuted = Color.parseColor("#4B5563")
            val colorCardBg = Color.parseColor("#F7F8FA")
            val colorDivider = Color.parseColor("#E5E7EB")
            val colorDanger = Color.parseColor("#DC2626")

            var pageNum = 1
            var page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNum).create())
            var canvas = page.canvas
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            var yPos = 44f

            fun ensureSpace(needed: Float) {
                if (yPos + needed > 800f) {
                    document.finishPage(page)
                    pageNum++
                    page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNum).create())
                    canvas = page.canvas
                    yPos = 44f
                }
            }

            // Optional outlet logo
            val logoUriStr = settings.logoUri
            if (!logoUriStr.isNullOrBlank() && logoUriStr.startsWith("file://")) {
                val logoPath = Uri.parse(logoUriStr).path
                val logoFile = logoPath?.let { File(it) }
                if (logoFile != null && logoFile.exists()) {
                    var decoded: Bitmap? = null
                    var scaled: Bitmap? = null
                    try {
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(logoFile.absolutePath, opts)
                        val maxDim = maxOf(opts.outWidth, opts.outHeight).coerceAtLeast(1)
                        val sample = (maxDim / 140).coerceAtLeast(1)
                        decoded = BitmapFactory.decodeFile(
                            logoFile.absolutePath,
                            BitmapFactory.Options().apply { inSampleSize = sample }
                        )
                        if (decoded != null) {
                            val targetSize = 56
                            val ratio = targetSize.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1)
                            val w = (decoded.width * ratio).toInt().coerceAtLeast(1)
                            val h = (decoded.height * ratio).toInt().coerceAtLeast(1)
                            scaled = Bitmap.createScaledBitmap(decoded, w, h, true)
                            canvas.drawBitmap(scaled, center - (w / 2f), yPos, null)
                            yPos += h + 14f
                        }
                    } catch (_: Exception) {
                    } finally {
                        if (scaled != null && scaled != decoded) scaled.recycle()
                        decoded?.recycle()
                    }
                }
            }

            paint.textAlign = Paint.Align.CENTER
            if (resName.isNotBlank()) {
                paint.color = colorDark
                paint.textSize = 22f
                paint.isFakeBoldText = true
                yPos += 18f
                canvas.drawText(resName.uppercase(Locale.getDefault()), center, yPos, paint)
                yPos += 20f
            }

            paint.color = colorMuted
            paint.textSize = 11f
            paint.isFakeBoldText = false
            if (resAddress.isNotBlank()) {
                resAddress.split("\n").flatMap { ReceiptFormatter.wrapText(it, 65) }.forEach { line ->
                    canvas.drawText(line, center, yPos, paint)
                    yPos += 15f
                }
            }
            if (resPhone.isNotBlank()) {
                canvas.drawText("Phone: $resPhone", center, yPos, paint)
                yPos += 15f
            }
            if (resGst.isNotBlank()) {
                canvas.drawText("GSTIN: $resGst", center, yPos, paint)
                yPos += 15f
            }

            val breakdown = GstCalculator.fromBill(billWithItems.bill, billWithItems.items)
            val isCancelled = billWithItems.bill.state == "CANCELLED"
            val docTitle = when {
                isCancelled -> "CANCELLED INVOICE"
                breakdown.totalGst > 0.0 || resGst.isNotBlank() -> "TAX INVOICE"
                else -> "BILL OF SUPPLY"
            }

            yPos += 8f
            paint.color = if (isCancelled) colorDanger else colorDark
            paint.style = Paint.Style.FILL
            val pillRect = RectF(center - 90f, yPos, center + 90f, yPos + 24f)
            canvas.drawRoundRect(pillRect, 12f, 12f, paint)
            paint.color = Color.WHITE
            paint.textSize = 11f
            paint.isFakeBoldText = true
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(docTitle, center, yPos + 16f, paint)
            yPos += 38f

            // Metadata Card
            val date = Date(billWithItems.bill.timestamp)
            val dateFormat = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
            val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())

            val leftMeta = mutableListOf("Invoice #${billWithItems.bill.displayInvoiceNumber()}")
            if (settings.printOrderType) leftMeta.add("Type: ${billWithItems.bill.orderMode}")
            if (settings.printCashier) leftMeta.add("Cashier: Manager")

            val rightMeta = mutableListOf<String>()
            if (settings.printDate) rightMeta.add("Date: ${dateFormat.format(date)}")
            if (settings.printTime) rightMeta.add("Time: ${timeFormat.format(date)}")
            if (settings.printPaymentMethod) rightMeta.add("Payment: ${formatPaymentLabel(billWithItems.bill.paymentMethod)}")

            val metaRows = maxOf(leftMeta.size, rightMeta.size).coerceAtLeast(1)
            val metaBoxHeight = 20f + (metaRows * 17f)
            paint.color = colorCardBg
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(RectF(left, yPos, right, yPos + metaBoxHeight), 8f, 8f, paint)
            paint.color = colorDivider
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f
            canvas.drawRoundRect(RectF(left, yPos, right, yPos + metaBoxHeight), 8f, 8f, paint)
            paint.style = Paint.Style.FILL

            var metaY = yPos + 22f
            paint.textSize = 11f
            for (i in 0 until metaRows) {
                if (i < leftMeta.size) {
                    paint.color = colorDark
                    paint.isFakeBoldText = (i == 0)
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText(leftMeta[i], left + 14f, metaY, paint)
                }
                if (i < rightMeta.size) {
                    paint.color = colorMuted
                    paint.isFakeBoldText = false
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(rightMeta[i], right - 14f, metaY, paint)
                }
                metaY += 17f
            }
            yPos += metaBoxHeight + 18f

            // Items Table Header
            paint.color = colorDark
            canvas.drawRoundRect(RectF(left, yPos, right, yPos + 26f), 6f, 6f, paint)
            paint.color = Color.WHITE
            paint.textSize = 11f
            paint.isFakeBoldText = true
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("ITEM", left + 12f, yPos + 17f, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("QTY", 355f, yPos + 17f, paint)
            canvas.drawText("RATE", 450f, yPos + 17f, paint)
            canvas.drawText("AMOUNT", right - 12f, yPos + 17f, paint)
            yPos += 42f

            // Item Rows
            paint.isFakeBoldText = false
            paint.textSize = 11f
            for ((idx, item) in billWithItems.items.withIndex()) {
                ensureSpace(30f)
                paint.color = colorDark
                paint.textAlign = Paint.Align.LEFT
                drawTruncatedText(canvas, item.menuItemName, left + 12f, yPos, 265f, paint)

                paint.color = colorMuted
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(item.quantity.toString(), 355f, yPos, paint)
                canvas.drawText(CurrencyFormatter.format(item.price), 450f, yPos, paint)
                paint.color = colorDark
                canvas.drawText(CurrencyFormatter.format(item.price * item.quantity), right - 12f, yPos, paint)

                yPos += 8f
                if (idx < billWithItems.items.size - 1) {
                    paint.color = colorDivider
                    canvas.drawLine(left + 8f, yPos, right - 8f, yPos, paint)
                }
                yPos += 16f
            }

            yPos += 8f
            // Summary Card (right aligned)
            val summaryLines = mutableListOf<Pair<String, String>>()
            val labelBase = if (breakdown.isInclusive) "Taxable Amount" else "Subtotal"
            summaryLines.add(labelBase to CurrencyFormatter.format(breakdown.taxableAmount))
            if (settings.printDiscount && breakdown.discount > 0) {
                summaryLines.add("Discount" to "-${CurrencyFormatter.format(breakdown.discount)}")
            }
            if (settings.printGstBreakdown && breakdown.totalGst > 0) {
                val halfPct = ReceiptFormatter.formatPercentClean(breakdown.gstRatePercent / 2.0)
                summaryLines.add("CGST ($halfPct)" to CurrencyFormatter.format(breakdown.cgst))
                summaryLines.add("SGST ($halfPct)" to CurrencyFormatter.format(breakdown.sgst))
                summaryLines.add("Total GST" to CurrencyFormatter.format(breakdown.totalGst))
            }
            if (abs(breakdown.roundOff) >= 0.005) {
                summaryLines.add("Round Off" to CurrencyFormatter.formatSigned(breakdown.roundOff))
            }

            val summaryHeight = 20f + (summaryLines.size * 18f) + 34f
            ensureSpace(summaryHeight + 24f)

            val sumLeft = 295f
            paint.color = colorCardBg
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(RectF(sumLeft, yPos, right, yPos + summaryHeight), 8f, 8f, paint)
            paint.color = colorDivider
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f
            canvas.drawRoundRect(RectF(sumLeft, yPos, right, yPos + summaryHeight), 8f, 8f, paint)
            paint.style = Paint.Style.FILL

            var sumY = yPos + 22f
            paint.textSize = 11f
            for ((lbl, amt) in summaryLines) {
                paint.color = colorMuted
                paint.isFakeBoldText = false
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText(lbl, sumLeft + 14f, sumY, paint)
                paint.color = colorDark
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(amt, right - 14f, sumY, paint)
                sumY += 18f
            }

            val grandTop = yPos + summaryHeight - 32f
            paint.color = colorDark
            canvas.drawRoundRect(RectF(sumLeft, grandTop, right, yPos + summaryHeight), 8f, 8f, paint)
            paint.color = Color.WHITE
            paint.isFakeBoldText = true
            paint.textSize = 13f
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("GRAND TOTAL", sumLeft + 14f, grandTop + 21f, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(CurrencyFormatter.format(breakdown.grandTotal), right - 14f, grandTop + 21f, paint)

            yPos += summaryHeight + 28f

            // Footer + QR Code
            paint.isFakeBoldText = false
            paint.textSize = 11f
            paint.color = colorMuted
            paint.textAlign = Paint.Align.CENTER

            if (invoiceFooter.isNotBlank()) {
                invoiceFooter.split("\n").flatMap { ReceiptFormatter.wrapText(it, 65) }.forEach { line ->
                    ensureSpace(18f)
                    canvas.drawText(line, center, yPos, paint)
                    yPos += 16f
                }
            }
            if (thankYouMsg.isNotBlank()) {
                ensureSpace(24f)
                paint.color = colorDark
                paint.isFakeBoldText = true
                canvas.drawText(thankYouMsg, center, yPos, paint)
                yPos += 20f
            }

            if (settings.printQr && qrCodeContent.isNotBlank()) {
                ensureSpace(165f)
                yPos += 6f
                var qrBitmap: Bitmap? = null
                try {
                    val size = 128
                    val bitMatrix = MultiFormatWriter().encode(qrCodeContent, BarcodeFormat.QR_CODE, size, size)
                    val width = bitMatrix.width
                    val height = bitMatrix.height
                    val pixels = IntArray(width * height)
                    for (y in 0 until height) {
                        val offset = y * width
                        for (x in 0 until width) {
                            pixels[offset + x] = if (bitMatrix[x, y]) Color.BLACK else Color.WHITE
                        }
                    }
                    qrBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    qrBitmap.setPixels(pixels, 0, width, 0, 0, width, height)

                    val qrLeft = center - (size / 2f)
                    canvas.drawBitmap(qrBitmap, qrLeft, yPos, null)
                    paint.color = colorMuted
                    paint.isFakeBoldText = false
                    paint.textSize = 10f
                    canvas.drawText("Scan QR", center, yPos + size + 14f, paint)
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    qrBitmap?.recycle()
                }
            }

            document.finishPage(page)

            val safeNum = InvoiceNumberGenerator.sanitizeForFilename(billWithItems.bill.displayInvoiceNumber())
            val file = File(context.cacheDir, "Invoice_${safeNum}.pdf")
            FileOutputStream(file).use { outStream ->
                document.writeTo(outStream)
                outStream.flush()
            }
            file
        } finally {
            try {
                document.close()
            } catch (_: Exception) {
            }
        }
    }
}
