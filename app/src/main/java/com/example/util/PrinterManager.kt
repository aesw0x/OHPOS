package com.example.util

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.dantsu.escposprinter.EscPosPrinter
import com.dantsu.escposprinter.connection.DeviceConnection
import com.dantsu.escposprinter.connection.bluetooth.BluetoothConnection
import com.dantsu.escposprinter.connection.tcp.TcpConnection
import com.dantsu.escposprinter.connection.usb.UsbConnection
import com.dantsu.escposprinter.connection.usb.UsbPrintersConnections
import com.example.data.Bill
import com.example.data.BillItem
import com.example.data.PrinterPreferencesRepository
import com.example.data.SavedPrinter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

data class SimpleDeviceInfo(val name: String, val address: String)

object PrinterManager {
    private const val RECEIPT_CUT_FEED_MM = 20f
    private const val ACTION_USB_PERMISSION = "com.example.USB_PERMISSION"

    private fun resolvePrintableWidthMm(paperSizeMm: Int): Float =
        if (paperSizeMm == 80) 72f else 48f

    private val printMutex = Mutex()

    @Volatile
    var isPrinting: Boolean = false
        private set

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun getPairedBluetoothPrinters(context: Context): List<SimpleDeviceInfo> {
        if (!hasBluetoothConnectPermission(context)) return emptyList()
        return try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            adapter?.bondedDevices?.map { SimpleDeviceInfo(it.name ?: "Unknown", it.address) } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    private fun sanitizeEscPos(text: String): String {
        return text
            .replace("<", "(")
            .replace(">", ")")
            .replace(Regex("""\[(L|C|R)]""", RegexOption.IGNORE_CASE), "($1)")
            .replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
    }

    private suspend fun requestUsbPermissionIfNeeded(
        context: Context,
        usbManager: UsbManager,
        device: UsbDevice
    ): Boolean {
        if (usbManager.hasPermission(device)) return true

        val permIntent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pendingIntent = PendingIntent.getBroadcast(context, device.deviceId, permIntent, flags)

        val granted = withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        if (intent?.action == ACTION_USB_PERMISSION) {
                            try {
                                context.unregisterReceiver(this)
                            } catch (_: IllegalArgumentException) {
                            }
                            val result = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                            if (cont.isActive) cont.resume(result)
                        }
                    }
                }
                ContextCompat.registerReceiver(
                    context,
                    receiver,
                    IntentFilter(ACTION_USB_PERMISSION),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                cont.invokeOnCancellation {
                    try {
                        context.unregisterReceiver(receiver)
                    } catch (_: IllegalArgumentException) {
                    }
                }
                usbManager.requestPermission(device, pendingIntent)
            }
        }
        return granted == true || usbManager.hasPermission(device)
    }

    @SuppressLint("MissingPermission")
    private suspend fun getConnection(context: Context, printer: SavedPrinter): DeviceConnection {
        return when (printer.type.uppercase(Locale.US)) {
            "WIFI", "NETWORK / WI-FI" -> {
                val trimmed = printer.address.trim()
                val parts = trimmed.split(":")
                val ip = parts.getOrNull(0)?.trim().orEmpty().ifEmpty { trimmed }
                val port = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 9100
                TcpConnection(ip, port)
            }
            "BLUETOOTH" -> {
                if (!hasBluetoothConnectPermission(context)) {
                    throw SecurityException("Bluetooth permission not granted")
                }
                val adapter = BluetoothAdapter.getDefaultAdapter()
                    ?: throw Exception("Bluetooth adapter unavailable")
                val targetAddress = printer.address.trim()
                val device = adapter.bondedDevices?.firstOrNull {
                    it.address.trim().equals(targetAddress, ignoreCase = true)
                } ?: throw Exception("Bluetooth printer not found or not paired")
                BluetoothConnection(device)
            }
            "USB", "USB OTG" -> {
                val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
                    ?: throw Exception("USB manager unavailable")
                val targetAddress = printer.address.trim()
                val device = usbManager.deviceList.values.firstOrNull {
                    "${it.vendorId}:${it.productId}" == targetAddress || it.deviceName == targetAddress
                } ?: UsbPrintersConnections.selectFirstConnected(context)?.device
                    ?: throw Exception("USB printer not connected")

                val hasPermission = requestUsbPermissionIfNeeded(context, usbManager, device)
                if (!hasPermission) {
                    throw Exception("USB permission denied for printer")
                }
                UsbConnection(usbManager, device)
            }
            else -> throw Exception("Unsupported printer type: ${printer.type}")
        }
    }

    private suspend fun resolvePaperSize(context: Context, printer: SavedPrinter): Int {
        if (printer.paperWidth == 58 || printer.paperWidth == 80) {
            return printer.paperWidth
        }
        val prefRepo = PrinterPreferencesRepository(context)
        return prefRepo.paperSizeFlow.first()
    }

    suspend fun printTest(context: Context, printer: SavedPrinter): Boolean = withContext(Dispatchers.IO) {
        printMutex.withLock {
            isPrinting = true
            var connection: DeviceConnection? = null
            var escPos: EscPosPrinter? = null
            try {
                connection = getConnection(context, printer)
                connection.connect()
                val paperSize = resolvePaperSize(context, printer)
                val charsPerLine = if (paperSize == 80) 48 else 32
                escPos = EscPosPrinter(connection, 203, resolvePrintableWidthMm(paperSize), charsPerLine)

                val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.US)
                val timeFormat = SimpleDateFormat("HH:mm", Locale.US)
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
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                try {
                    if (escPos != null) escPos.disconnectPrinter() else connection?.disconnect()
                } catch (_: Exception) {
                }
                isPrinting = false
            }
        }
    }

    suspend fun openDrawer(context: Context, printer: SavedPrinter): Boolean = withContext(Dispatchers.IO) {
        printMutex.withLock {
            isPrinting = true
            var connection: DeviceConnection? = null
            try {
                connection = getConnection(context, printer)
                connection.connect()
                connection.write(byteArrayOf(0x1B, 0x70, 0x00, 0x19, 0xFA.toByte()))
                connection.send()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                try {
                    connection?.disconnect()
                } catch (_: Exception) {
                }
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
            var connection: DeviceConnection? = null
            var escPos: EscPosPrinter? = null
            try {
                connection = getConnection(context, printer)
                connection.connect()
                val paperSize = resolvePaperSize(context, printer)
                val charsPerLine = if (paperSize == 80) 48 else 32
                escPos = EscPosPrinter(connection, 203, resolvePrintableWidthMm(paperSize), charsPerLine)

                val profile = try {
                    com.example.data.AppDatabase.getDatabase(context).restaurantProfileDao().getProfileSync()
                } catch (_: Exception) {
                    null
                }
                val prefRepo = PrinterPreferencesRepository(context)
                val resFssai = prefRepo.resFssaiFlow.first()
                val cashierName = prefRepo.cashierNameFlow.first()
                val settings = ReceiptSettingsSnapshot(
                    resName = resName.ifBlank { profile?.name.orEmpty() },
                    resAddress = resAddress.ifBlank { profile?.address.orEmpty() },
                    resPhone = resPhone.ifBlank { profile?.phone.orEmpty() },
                    resGst = resGst.ifBlank { profile?.gstNumber.orEmpty() },
                    resFssai = resFssai,
                    cashierName = cashierName.ifBlank { "Manager" },
                    logoUri = profile?.logoUri,
                    paperWidthMm = paperSize,
                    invoiceFooter = invoiceFooter,
                    thankYouMsg = thankYouMsg,
                    qrCodeContent = qrCodeContent,
                    printDate = printDate,
                    printTime = printTime,
                    printCashier = printCashier,
                    printPaymentMethod = printPaymentMethod,
                    printQr = printQr,
                    printOrderType = printOrderType,
                    printGstBreakdown = printGstBreakdown,
                    printDiscount = printDiscount
                )
                val formattedReceipt = ReceiptFormatter.buildThermalReceiptEscPos(bill, items, settings)
                escPos.printFormattedTextAndCut(formattedReceipt, RECEIPT_CUT_FEED_MM)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                try {
                    if (escPos != null) escPos.disconnectPrinter() else connection?.disconnect()
                } catch (_: Exception) {
                }
                isPrinting = false
            }
        }
    }

    suspend fun printKitchen(
        context: Context,
        printer: SavedPrinter,
        bill: Bill,
        items: List<BillItem>,
        isAddOn: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        printMutex.withLock {
            isPrinting = true
            var connection: DeviceConnection? = null
            var escPos: EscPosPrinter? = null
            try {
                connection = getConnection(context, printer)
                connection.connect()
                val paperSize = resolvePaperSize(context, printer)
                val charsPerLine = if (paperSize == 80) 48 else 32
                escPos = EscPosPrinter(connection, 203, resolvePrintableWidthMm(paperSize), charsPerLine)

                val ticket = ReceiptFormatter.buildKitchenTicketEscPos(
                    bill = bill,
                    items = items,
                    paperWidthMm = paperSize,
                    isAddOn = isAddOn
                )
                escPos.printFormattedTextAndCut(ticket, RECEIPT_CUT_FEED_MM)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                false
            } finally {
                try {
                    if (escPos != null) escPos.disconnectPrinter() else connection?.disconnect()
                } catch (_: Exception) {
                }
                isPrinting = false
            }
        }
    }
}
