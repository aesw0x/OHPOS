package com.example.util

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.data.BillWithItems
import com.example.ui.screens.DayStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.data.PrinterPreferencesRepository
import kotlinx.coroutines.flow.first
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import android.graphics.Bitmap
import android.graphics.Color

object PdfGenerator {

    suspend fun generateReportToStream(
        context: Context,
        outStream: OutputStream,
        dayStats: DayStats,
        bills: List<BillWithItems>
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val document = PdfDocument()
            val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
            var page = document.startPage(pageInfo)
            var canvas = page.canvas
            var paint = Paint()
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
            
            val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
            canvas.drawText("Period: ${dayStats.businessDate}", 297f, yPos, paint)
            yPos += 20f
            canvas.drawText("Generated: ${dateFormat.format(java.util.Date())}", 297f, yPos, paint)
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
                "Gross Sales:" to com.example.util.CurrencyFormatter.format(dayStats.grossSales),
                "GST Collected:" to com.example.util.CurrencyFormatter.format(dayStats.gstCollected),
                "Discounts:" to com.example.util.CurrencyFormatter.format(dayStats.discounts),
                "Cash:" to com.example.util.CurrencyFormatter.format(dayStats.cash),
                "UPI:" to com.example.util.CurrencyFormatter.format(dayStats.upi),
                "Card:" to com.example.util.CurrencyFormatter.format(dayStats.card),
                "Average Bill:" to com.example.util.CurrencyFormatter.format(dayStats.averageBill),
                "Highest Bill:" to com.example.util.CurrencyFormatter.format(dayStats.highestBill),
                "Lowest Bill:" to com.example.util.CurrencyFormatter.format(dayStats.lowestBill),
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
            canvas.drawText("ID", 50f, yPos, paint)
            canvas.drawText("Time", 120f, yPos, paint)
            canvas.drawText("Type", 250f, yPos, paint)
            canvas.drawText("Payment", 350f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("Amount", 545f, yPos, paint)
            paint.textAlign = Paint.Align.LEFT
            
            yPos += 20f
            paint.isFakeBoldText = false
            
            val timeFormat = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            
            for (billWithItems in bills) {
                if (yPos > 780f) {
                    document.finishPage(page)
                    page = document.startPage(pageInfo)
                    canvas = page.canvas
                    yPos = 50f
                }
                
                val bill = billWithItems.bill
                val dateStr = java.text.SimpleDateFormat("MMM dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(bill.timestamp))
                canvas.drawText(bill.id.toString(), 50f, yPos, paint)
                canvas.drawText(dateStr, 100f, yPos, paint)
                canvas.drawText(bill.orderMode, 250f, yPos, paint)
                canvas.drawText(bill.paymentMethod, 350f, yPos, paint)
                
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(com.example.util.CurrencyFormatter.format(bill.totalAmount), 545f, yPos, paint)
                paint.textAlign = Paint.Align.LEFT
                
                yPos += 20f
            }
            
            document.finishPage(page)
            document.writeTo(outStream)
            outStream.close()
            document.close()
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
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
            
            // Calculate total pages for "Page X of Y"
            var totalPages = 1
            for (billWithItems in bills) {
                var itemsCount = billWithItems.items.size
                var pagesForBill = 1
                // roughly 20 items per page after the first page (which has header)
                if (itemsCount > 20) {
                    pagesForBill += (itemsCount - 20) / 30
                    if ((itemsCount - 20) % 30 > 0) pagesForBill++
                }
                totalPages += pagesForBill
            }

            var currentPageNum = 1

            fun drawFooter(canvas: Canvas, paint: Paint) {
                paint.textSize = 10f
                paint.textAlign = Paint.Align.CENTER
                paint.color = Color.DKGRAY
                canvas.drawText("Page $currentPageNum of $totalPages", 297f, 820f, paint)
                paint.color = Color.BLACK
                paint.textAlign = Paint.Align.LEFT
            }

            // Page 1: Summary
            var page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, currentPageNum).create())
            var canvas = page.canvas
            var paint = Paint()
            var yPos = 50f
            
            paint.textSize = 24f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText(dayStats.restaurantName, 297f, yPos, paint)
            yPos += 30f
            
            val prefRepo = PrinterPreferencesRepository(context)
            val gstIn = prefRepo.resGstFlow.first()
            val restaurantAddress = prefRepo.resAddressFlow.first()
            val restaurantPhone = prefRepo.resPhoneFlow.first()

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
            val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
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
                totalGst += b.bill.gstAmount
                val sumItems = b.items.sumOf { it.price * it.quantity }
                val isInclusive = (Math.abs(b.bill.totalAmount - sumItems) < 0.01 && b.bill.gstAmount > 0)
                if (isInclusive) {
                    taxableAmountTotal += (b.bill.totalAmount - b.bill.gstAmount)
                } else {
                    taxableAmountTotal += sumItems.toDouble()
                }
            }
            totalCgst = totalGst / 2.0
            totalSgst = totalGst / 2.0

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
                "Total Sales" to CurrencyFormatter.format(dayStats.grossSales - dayStats.gstCollected),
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
            
            for ((index, billWithItems) in bills.sortedBy { it.bill.timestamp }.withIndex()) {
                currentPageNum++
                page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, currentPageNum).create())
                canvas = page.canvas
                yPos = 50f
                paint.color = Color.BLACK
                
                // Invoice Header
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
                val billTime = SimpleDateFormat("dd/MM/yyyy hh:mm a", Locale.getDefault()).format(Date(billWithItems.bill.timestamp))
                
                canvas.drawText("Invoice: #${billWithItems.bill.id}", 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText("Date: $billTime", 545f, yPos, paint)
                yPos += 20f
                
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText("Type: ${billWithItems.bill.orderMode}", 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText("Customer: Walk-in", 545f, yPos, paint)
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
                
                // Items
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
                    canvas.drawText(item.menuItemName, 50f, yPos, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(item.quantity.toString(), 350f, yPos, paint)
                    canvas.drawText(CurrencyFormatter.formatNoDecimals(item.price), 450f, yPos, paint)
                    canvas.drawText(CurrencyFormatter.formatNoDecimals(item.price * item.quantity), 545f, yPos, paint)
                    yPos += 20f
                }
                
                yPos += 10f
                canvas.drawLine(50f, yPos, 545f, yPos, paint)
                yPos += 20f
                
                // Totals
                if (yPos > 650f) {
                    drawFooter(canvas, paint)
                    document.finishPage(page)
                    currentPageNum++
                    page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, currentPageNum).create())
                    canvas = page.canvas
                    yPos = 50f
                }
                
                val sumItems = billWithItems.items.sumOf { it.price * it.quantity }
                val bAmt = billWithItems.bill.totalAmount
                val bGst = billWithItems.bill.gstAmount
                val bIsInc = (Math.abs(bAmt - sumItems) < 0.01 && bGst > 0)
                val baseLabel = if (bIsInc) "Taxable Amount" else "Subtotal"
                val bBase = if (bIsInc) bAmt - bGst else sumItems.toDouble()
                
                if (bGst > 0) {
                    val hRate = billWithItems.bill.gstRatePercent / 2.0
                    val hGst = bGst / 2.0
                    
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText(baseLabel, 50f, yPos, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(CurrencyFormatter.formatNoDecimals(bBase), 545f, yPos, paint)
                    yPos += 20f
                    
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText("CGST ($hRate%)", 50f, yPos, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(CurrencyFormatter.formatNoDecimals(hGst), 545f, yPos, paint)
                    yPos += 20f
                    
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText("SGST ($hRate%)", 50f, yPos, paint)
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(CurrencyFormatter.formatNoDecimals(hGst), 545f, yPos, paint)
                    yPos += 20f
                }
                
                paint.isFakeBoldText = true
                paint.textSize = 14f
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText("Grand Total", 50f, yPos, paint)
                paint.textAlign = Paint.Align.RIGHT
                canvas.drawText(CurrencyFormatter.formatNoDecimals(bAmt), 545f, yPos, paint)
                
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
                val outStream: OutputStream? = context.contentResolver.openOutputStream(newFile.uri)
                if (outStream != null) {
                    document.writeTo(outStream)
                    outStream.close()
                    document.close()
                    onProgress("Complete.")
                    return@withContext newFile.uri.toString()
                } else {
                    throw Exception("Could not open output stream to save PDF.")
                }
            } else {
                throw Exception("Failed to create PDF file in the specified directory.")
            }
        } catch (e: Exception) {
            document?.close()
            e.printStackTrace()
            throw Exception("Failed to generate PDF: ${e.localizedMessage ?: e.message}")
        }
    }

    suspend fun generateInvoicePdf(context: Context, billWithItems: BillWithItems): java.io.File = withContext(Dispatchers.IO) {
        val prefRepo = PrinterPreferencesRepository(context)
        
        val resName = prefRepo.resNameFlow.first()
        val resAddress = prefRepo.resAddressFlow.first()
        val resPhone = prefRepo.resPhoneFlow.first()
        val resGst = prefRepo.resGstFlow.first()
        
        val invoiceFooter = prefRepo.invoiceFooterFlow.first()
        val thankYouMsg = prefRepo.thankYouMsgFlow.first()
        var qrCodeContent = prefRepo.qrCodeContentFlow.first()
        
        val printDate = prefRepo.printDateFlow.first()
        val printTime = prefRepo.printTimeFlow.first()
        val printCashier = prefRepo.printCashierFlow.first()
        val printPaymentMethod = prefRepo.printPaymentMethodFlow.first()
        val printQr = prefRepo.printQrFlow.first()
        val printOrderType = prefRepo.printOrderTypeFlow.first()
        val printGstBreakdown = prefRepo.printGstBreakdownFlow.first()
        val printDiscount = prefRepo.printDiscountFlow.first()
        
        val document = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = document.startPage(pageInfo)
        val canvas = page.canvas
        val paint = Paint()
        var yPos = 50f
        
        paint.textAlign = Paint.Align.CENTER
        
        if (resName.isNotBlank()) {
            paint.textSize = 28f
            paint.isFakeBoldText = true
            canvas.drawText(resName.uppercase(Locale.getDefault()), 297f, yPos, paint)
            yPos += 30f
        }
        
        paint.textSize = 14f
        paint.isFakeBoldText = false
        if (resAddress.isNotBlank()) {
            canvas.drawText(resAddress, 297f, yPos, paint)
            yPos += 20f
        }
        if (resPhone.isNotBlank()) {
            canvas.drawText("Phone: $resPhone", 297f, yPos, paint)
            yPos += 20f
        }
        if (resGst.isNotBlank()) {
            canvas.drawText("GST: $resGst", 297f, yPos, paint)
            yPos += 20f
        }
        
        yPos += 20f
        paint.textAlign = Paint.Align.LEFT
        paint.isFakeBoldText = true
        canvas.drawText("INVOICE #${billWithItems.bill.id}", 50f, yPos, paint)
        yPos += 20f
        
        paint.isFakeBoldText = false
        if (printOrderType) {
            canvas.drawText("Type: ${billWithItems.bill.orderMode}", 50f, yPos, paint)
            yPos += 20f
        }
        if (printCashier) {
            canvas.drawText("Cashier: Admin", 50f, yPos, paint)
            yPos += 20f
        }
        
        val date = Date(billWithItems.bill.timestamp)
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        
        if (printDate && printTime) {
            canvas.drawText("Date: ${dateFormat.format(date)}", 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("Time: ${timeFormat.format(date)}", 545f, yPos, paint)
            paint.textAlign = Paint.Align.LEFT
            yPos += 20f
        } else if (printDate) {
            canvas.drawText("Date: ${dateFormat.format(date)}", 50f, yPos, paint)
            yPos += 20f
        } else if (printTime) {
            canvas.drawText("Time: ${timeFormat.format(date)}", 50f, yPos, paint)
            yPos += 20f
        }
        
        yPos += 10f
        canvas.drawLine(50f, yPos, 545f, yPos, paint)
        yPos += 20f
        
        paint.textAlign = Paint.Align.LEFT
        paint.isFakeBoldText = true
        canvas.drawText("Item", 50f, yPos, paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Qty", 350f, yPos, paint)
        canvas.drawText("Price", 450f, yPos, paint)
        canvas.drawText("Amount", 545f, yPos, paint)
        yPos += 20f
        canvas.drawLine(50f, yPos, 545f, yPos, paint)
        yPos += 20f
        
        paint.isFakeBoldText = false
        for (item in billWithItems.items) {
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(item.menuItemName, 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(item.quantity.toString(), 350f, yPos, paint)
            canvas.drawText(CurrencyFormatter.formatNoDecimals(item.price), 450f, yPos, paint)
            canvas.drawText(CurrencyFormatter.formatNoDecimals(item.price * item.quantity), 545f, yPos, paint)
            yPos += 20f
        }
        
        yPos += 10f
        canvas.drawLine(50f, yPos, 545f, yPos, paint)
        yPos += 20f
        
        val sumOfItems = billWithItems.items.sumOf { it.price * it.quantity }
        val totalAmt = billWithItems.bill.totalAmount
        val gstAmt = billWithItems.bill.gstAmount
        val isInclusive = (Math.abs(totalAmt - sumOfItems) < 0.01 && gstAmt > 0)
        val labelBase = if (isInclusive) "Taxable Amount" else "Subtotal"
        val displayedBase = if (isInclusive) totalAmt - gstAmt else sumOfItems.toDouble()

        paint.textAlign = Paint.Align.LEFT
        
        if (printGstBreakdown && gstAmt > 0) {
            val halfRate = billWithItems.bill.gstRatePercent / 2.0
            val halfGst = gstAmt / 2.0

            canvas.drawText(labelBase, 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(CurrencyFormatter.formatNoDecimals(displayedBase), 545f, yPos, paint)
            yPos += 20f
            
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("CGST ($halfRate%)", 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(CurrencyFormatter.formatNoDecimals(halfGst), 545f, yPos, paint)
            yPos += 20f

            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("SGST ($halfRate%)", 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(CurrencyFormatter.formatNoDecimals(halfGst), 545f, yPos, paint)
            yPos += 20f

            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("Total GST", 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(CurrencyFormatter.formatNoDecimals(gstAmt), 545f, yPos, paint)
            yPos += 20f
        }
        
        if (printDiscount && 0.0 > 0) {
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("Discount", 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("-" + CurrencyFormatter.formatNoDecimals(0.0), 545f, yPos, paint)
            yPos += 20f
        }
        
        if (printPaymentMethod) {
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("Payment Method", 50f, yPos, paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText("Cash", 545f, yPos, paint)
            yPos += 20f
        }
        
        yPos += 10f
        canvas.drawLine(50f, yPos, 545f, yPos, paint)
        yPos += 30f

        paint.isFakeBoldText = true
        paint.textSize = 18f
        paint.textAlign = Paint.Align.LEFT
        canvas.drawText("Grand Total", 50f, yPos, paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText(CurrencyFormatter.formatNoDecimals(totalAmt), 545f, yPos, paint)
        
        yPos += 40f
        
        paint.isFakeBoldText = false
        paint.textSize = 14f
        paint.textAlign = Paint.Align.CENTER
        
        if (invoiceFooter.isNotBlank()) {
            canvas.drawText(invoiceFooter, 297f, yPos, paint)
            yPos += 20f
        }
        if (thankYouMsg.isNotBlank()) {
            canvas.drawText(thankYouMsg, 297f, yPos, paint)
            yPos += 20f
        }
        
        if (printQr) {
            yPos += 10f
            if (qrCodeContent.isBlank()) {
                qrCodeContent = "https://example.com/invoice/${billWithItems.bill.id}"
            }
            try {
                val size = 150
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
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
                
                val left = 297f - (size / 2f)
                canvas.drawBitmap(bitmap, left, yPos, null)
                yPos += size + 20f
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        
        document.finishPage(page)
        
        val file = java.io.File(context.cacheDir, "Invoice_${billWithItems.bill.id}.pdf")
        val outStream = java.io.FileOutputStream(file)
        document.writeTo(outStream)
        outStream.close()
        document.close()
        
        file
    }
}
