package com.example.util

import android.content.Context
import com.dantsu.escposprinter.EscPosPrinter
import com.dantsu.escposprinter.connection.DeviceConnection
import com.dantsu.escposprinter.connection.bluetooth.BluetoothPrintersConnections
import com.dantsu.escposprinter.connection.tcp.TcpConnection
import com.example.data.Bill
import com.example.data.BillItem
import com.example.data.SavedPrinter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SimpleDeviceInfo(val name: String, val address: String)

object PrinterManager {
    private const val RECEIPT_CUT_FEED_MM = 10f

    @android.annotation.SuppressLint("MissingPermission")
    fun getPairedBluetoothPrinters(context: Context): List<SimpleDeviceInfo> {
        val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
        return adapter?.bondedDevices?.map { SimpleDeviceInfo(it.name ?: "Unknown", it.address) } ?: emptyList()
    }

    private val printMutex = Mutex()

    /**
     * True while a print job is actively transmitting data through a Bluetooth socket.
     * PrinterStatusMonitor reads this flag before opening its own RFCOMM probe connection:
     * if isPrinting is true it skips the probe entirely to avoid competing on the same
     * SPP channel and causing partial receipt output.
     *
     * Written only inside printMutex.withLock{} with try/finally, so it is always
     * cleared when the print path exits — even on exception.
     */
    @Volatile
    var isPrinting: Boolean = false
        private set

    private fun getConnection(printer: SavedPrinter): DeviceConnection {
        return when (printer.type) {
            "WIFI", "Network / Wi-Fi" -> {
                val ip = printer.address.split(":").getOrNull(0) ?: printer.address
                val port = printer.address.split(":").getOrNull(1)?.toIntOrNull() ?: 9100
                TcpConnection(ip, port)
            }
                        "BLUETOOTH", "Bluetooth" -> {
                val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
                @android.annotation.SuppressLint("MissingPermission")
                val device = adapter?.bondedDevices?.firstOrNull { it.address == printer.address }
                device ?: throw Exception("Bluetooth printer not found")
                com.dantsu.escposprinter.connection.bluetooth.BluetoothConnection(device)
            }
            else -> throw Exception("Unsupported printer type: ${printer.type}")
        }
    }

    suspend fun printTest(context: Context, printer: SavedPrinter): Boolean = withContext(Dispatchers.IO) {
        printMutex.withLock {
            isPrinting = true
            try {
                val connection = getConnection(printer)
                connection.connect()
                val prefRepo = com.example.data.PrinterPreferencesRepository(context)
                val paperSize = prefRepo.paperSizeFlow.first()
                val charsPerLine = if (paperSize == 80) 48 else 32
                val escPos = EscPosPrinter(connection, 203, paperSize.toFloat(), charsPerLine)
                
                val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
                val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
                val date = Date(System.currentTimeMillis())
                escPos.printFormattedTextAndCut(
                    "[C]" + "-".repeat(charsPerLine) + "\n" +
                    "[C]<u><font size='big'>OH POS</font></u>\n" +
                    "[C]Printer Test\n" +
                    "[C]\n" +
                    "[C]Printer Connected Successfully\n" +
                    "[C]\n" +
                    "[C]Date: ${dateFormat.format(date)}\n" +
                    "[C]Time: ${timeFormat.format(date)}\n" +
                    "[C]Paper Width: ${paperSize} mm\n" +
                    "[C]" + "-".repeat(charsPerLine) + "\n",
                    RECEIPT_CUT_FEED_MM
                )
                escPos.disconnectPrinter()
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                isPrinting = false
            }
        }
    }

    suspend fun openDrawer(printer: SavedPrinter): Boolean = withContext(Dispatchers.IO) {
        printMutex.withLock {
            isPrinting = true
            try {
                val connection = getConnection(printer)
                connection.connect()
                connection.write(byteArrayOf(0x1B, 0x70, 0x00, 0x19, 0xFA.toByte()))
                connection.send()
                connection.disconnect()
                true
            } catch (e: Exception) {
                false
            } finally {
                isPrinting = false
            }
        }
    }

    suspend fun printReceipt(
        context: Context,
        printer: SavedPrinter,
        bill: Bill,
        items: List<BillItem>,
        resName: String,
        resAddress: String,
        resPhone: String,
        resGst: String,
        invoiceFooter: String,
        thankYouMsg: String,
        printDate: Boolean,
        printTime: Boolean,
        printCashier: Boolean,
        printPaymentMethod: Boolean,
        printQr: Boolean,
        printOrderType: Boolean,
        printItemNotes: Boolean,
        printGstBreakdown: Boolean,
        printDiscount: Boolean,
        printCustomerName: Boolean,
        printCustomerPhone: Boolean,
        qrCodeContent: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        printMutex.withLock {
            isPrinting = true
            var escPos: EscPosPrinter? = null
            try {
                val connection = getConnection(printer)
                connection.connect()
                val prefRepo = com.example.data.PrinterPreferencesRepository(context)
                val paperSize = prefRepo.paperSizeFlow.first()
                val charsPerLine = if (paperSize == 80) 48 else 32
                escPos = EscPosPrinter(connection, 203, paperSize.toFloat(), charsPerLine)
                
                val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
                val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
                val date = Date(bill.timestamp)
                
                var itemsText = ""
                items.forEach { item ->
                    val total = CurrencyFormatter.format(item.price * item.quantity)
                    itemsText += "[L]${item.menuItemName}\n"
                    if (printItemNotes && false) {
                        itemsText += "[L]  <font size='small'>* ${""}</font>\n"
                    }
                    itemsText += "[L]${item.quantity}x[C]${CurrencyFormatter.format(item.price)}[R]$total\n"
                }
                
                var headerText = ""
                if (resName.isNotBlank()) headerText += "[C]<u><font size='big'>${resName.uppercase()}</font></u>\n"
                if (resAddress.isNotBlank()) headerText += "[C]${resAddress}\n"
                if (resPhone.isNotBlank()) headerText += "[C]Phone: ${resPhone}\n"
                if (resGst.isNotBlank()) headerText += "[C]GST: ${resGst}\n"
                
                var metaText = ""
                metaText += "[L]Invoice: #${bill.id}\n"
                if (printOrderType) metaText += "[L]Type: ${bill.orderMode}\n"
                if (printCashier) metaText += "[L]Cashier: Admin\n"
                if (printDate && printTime) {
                    metaText += "[L]Date: ${dateFormat.format(date)}[R]Time: ${timeFormat.format(date)}\n"
                } else if (printDate) {
                    metaText += "[L]Date: ${dateFormat.format(date)}\n"
                } else if (printTime) {
                    metaText += "[L]Time: ${timeFormat.format(date)}\n"
                }
                
                var footerText = ""
                
                val sumOfItems = items.sumOf { it.price * it.quantity }
                val isInclusive = (Math.abs(bill.totalAmount - sumOfItems) < 0.01 && bill.gstAmount > 0)
                val labelBase = if (isInclusive) "Taxable Amount" else "Subtotal"
                val displayedBase = if (isInclusive) bill.totalAmount - bill.gstAmount else sumOfItems.toDouble()
                
                if (printGstBreakdown && bill.gstAmount > 0) {
                    val halfRate = bill.gstRatePercent / 2.0
                    val halfGst = bill.gstAmount / 2.0
                    footerText += "[L]${labelBase}[R]${CurrencyFormatter.format(displayedBase)}\n"
                    footerText += "[L]CGST (${halfRate}%)[R]${CurrencyFormatter.format(halfGst)}\n"
                    footerText += "[L]SGST (${halfRate}%)[R]${CurrencyFormatter.format(halfGst)}\n"
                    footerText += "[L]Total GST[R]${CurrencyFormatter.format(bill.gstAmount)}\n"
                }
                if (printDiscount && 0.0 > 0) {
                    footerText += "[L]Discount[R]-${CurrencyFormatter.format(0.0)}\n"
                }
                if (printPaymentMethod) {
                    footerText += "[L]Payment Method[R]${"Cash"}\n"
                }
                
                var finalMsg = ""
                if (invoiceFooter.isNotBlank()) finalMsg += "[C]${invoiceFooter}\n"
                if (thankYouMsg.isNotBlank()) finalMsg += "[C]${thankYouMsg}\n"
                if (printQr) {
                    val qrData = if (qrCodeContent.isNotBlank()) qrCodeContent else "https://example.com/invoice/${bill.id}"
                    finalMsg += "[C]\n[C]<qrcode size='20'>${qrData}</qrcode>\n"
                }
                
                // printFormattedTextAndCut sends the full receipt body then the cut command
                // as two separate DeviceConnection.send() calls. Both must complete before
                // disconnectPrinter() is called. Any IOException from either send (body or cut)
                // propagates here as an exception and is caught below → returns false.
                escPos.printFormattedTextAndCut(
                    headerText +
                    "[L]\n" +
                    metaText +
                    "[C]" + "-".repeat(charsPerLine) + "\n" +
                    "[L]Items[C]Price[R]Amount\n" +
                    "[C]" + "-".repeat(charsPerLine) + "\n" +
                    itemsText +
                    "[C]" + "-".repeat(charsPerLine) + "\n" +
                    footerText +
                    "[L]<font size='tall'>Grand Total</font>[R]<font size='tall'>${CurrencyFormatter.format(bill.totalAmount)}</font>\n" +
                    "[C]" + "-".repeat(charsPerLine) + "\n" +
                    "[C]\n" +
                    finalMsg,
                    RECEIPT_CUT_FEED_MM
                )
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                // Always disconnect — whether the print succeeded, failed, or threw an exception.
                // This guarantees the Bluetooth socket is never left open between print jobs,
                // preventing a broken socket from being reused on the next print attempt.
                try { escPos?.disconnectPrinter() } catch (_: Exception) { }
                isPrinting = false
            }
        }
    }

    suspend fun printKitchen(
        context: Context,
        printer: SavedPrinter,
        bill: Bill,
        items: List<BillItem>
    ): Boolean = withContext(Dispatchers.IO) {
        printMutex.withLock {
            isPrinting = true
            var escPos: EscPosPrinter? = null
            try {
                val connection = getConnection(printer)
                connection.connect()
                val prefRepo = com.example.data.PrinterPreferencesRepository(context)
                val paperSize = prefRepo.paperSizeFlow.first()
                val charsPerLine = if (paperSize == 80) 48 else 32
                escPos = EscPosPrinter(connection, 203, paperSize.toFloat(), charsPerLine)
                
                val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
                val date = Date(bill.timestamp)
                
                var itemsText = ""
                items.forEach { item ->
                    itemsText += "[L]${item.quantity}x <font size='tall'>${item.menuItemName}</font>\n"
                    itemsText += "[L]\n"
                }
                
                escPos.printFormattedTextAndCut(
                    "[C]<u><font size='big'>KITCHEN TICKET</font></u>\n" +
                    "[L]\n" +
                    "[L]Order: #${bill.id}[R]Time: ${timeFormat.format(date)}\n" +
                    "[L]Type: ${bill.orderMode}\n" +
                    "[C]" + "-".repeat(charsPerLine) + "\n" +
                    itemsText +
                    "[C]" + "-".repeat(charsPerLine) + "\n",
                    RECEIPT_CUT_FEED_MM
                )
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                try { escPos?.disconnectPrinter() } catch (_: Exception) { }
                isPrinting = false
            }
        }
    }
}
