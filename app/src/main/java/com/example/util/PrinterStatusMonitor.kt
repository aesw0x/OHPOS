package com.example.util

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.hardware.usb.UsbManager
import com.example.data.AppDatabase
import com.example.data.SavedPrinter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.net.InetSocketAddress
import java.net.Socket

enum class PrinterState {
    CONNECTED, CONNECTING, STANDBY, OFFLINE, DISCONNECTED;

    fun getDisplayName(): String = when (this) {
        CONNECTED -> "Connected"
        CONNECTING -> "Connecting..."
        STANDBY -> "Standby"
        OFFLINE -> "Offline"
        DISCONNECTED -> "Disconnected"
    }
}

data class PrinterStatus(
    val state: PrinterState,
    val lastCheckTime: Long = System.currentTimeMillis()
)

@SuppressLint("MissingPermission")
object PrinterStatusMonitor {
    private val _statuses = MutableStateFlow<Map<Int, PrinterStatus>>(emptyMap())
    val statuses: StateFlow<Map<Int, PrinterStatus>> = _statuses.asStateFlow()

    private var monitorJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun startMonitoring(context: Context, database: AppDatabase) {
        if (monitorJob != null) return
        monitorJob = scope.launch {
            var pollJob: Job? = null
            database.printerDao().getAllPrinters().collect { printers ->
                // Cancel the previous polling loop before starting a new one.
                // Without this, every DB emit spawns a new while(isActive) loop
                // that races against older loops, causing stale CONNECTING writes
                // to overwrite freshly set CONNECTED states.
                pollJob?.cancel()
                pollJob = launch {
                    while (isActive) {
                        val currentStatuses = _statuses.value.toMutableMap()

                        for (printer in printers) {
                            if (!currentStatuses.containsKey(printer.id)) {
                                currentStatuses[printer.id] = PrinterStatus(PrinterState.CONNECTING)
                                _statuses.value = currentStatuses.toMap()
                            }

                            // IMPORTANT: For Bluetooth printers, skip the status probe entirely
                            // while PrinterManager is actively transmitting a receipt. Opening a
                            // second RFCOMM socket to the same SPP UUID during an active print
                            // disrupts the live data stream and causes partial receipts / missing
                            // auto-cut. We keep the last known status instead of probing.
                            if (printer.type == "BLUETOOTH" && PrinterManager.isPrinting) {
                                continue
                            }

                            val newStatus = checkPrinterStatus(context, printer)
                            currentStatuses[printer.id] = newStatus
                        }
                        _statuses.value = currentStatuses.toMap()

                        delay(5000) // Poll every 5 seconds
                    }
                }
            }
        }
    }

    private suspend fun checkPrinterStatus(context: Context, printer: SavedPrinter): PrinterStatus =
        withContext(Dispatchers.IO) {
            try {
                when (printer.type) {
                    "WIFI" -> {
                        // Wi-Fi: a lightweight TCP connect/close is safe — it does not share a
                        // channel with the print path (each print job opens its own TCP socket).
                        try {
                            val socket = Socket()
                            socket.connect(InetSocketAddress(printer.address, 9100), 2000)
                            socket.close()
                            PrinterStatus(PrinterState.CONNECTED)
                        } catch (e: Exception) {
                            PrinterStatus(PrinterState.OFFLINE)
                        }
                    }

                    "USB" -> {
                        // USB: permission-only check, no data channel opened.
                        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
                        val deviceList = usbManager.deviceList
                        val device = deviceList.values.find {
                            it.deviceName == printer.address ||
                                    "${it.vendorId}:${it.productId}" == printer.address
                        }
                        if (device != null) {
                            if (usbManager.hasPermission(device)) PrinterStatus(PrinterState.CONNECTED)
                            else PrinterStatus(PrinterState.OFFLINE) // device present, permission revoked
                        } else {
                            PrinterStatus(PrinterState.DISCONNECTED) // cable removed
                        }
                    }

                    "BLUETOOTH" -> {
                        // Bluetooth: bond-state check ONLY. No RFCOMM socket is opened here.
                        //
                        // Rationale: opening a real BluetoothSocket (createRfcommSocketToServiceRecord
                        // + connect) uses the same SPP UUID (00001101-0000-1000-8000-00805F9B34FB)
                        // that PrinterManager uses for printing. Most ESC/POS thermal printers have a
                        // single SPP channel. A second connect() during an active print disrupts the
                        // live byte stream and causes partial receipt output — printer stops after
                        // subtotal with no auto-cut. This is the exact physical failure observed.
                        //
                        // Bond state is a local Android record (no RF traffic). It tells us the
                        // device is paired and will accept a future RFCOMM connection. We report
                        // STANDBY (grey) rather than CONNECTED (green) to be honest: bonded does
                        // not prove the printer is currently powered on.
                        val adapter = BluetoothAdapter.getDefaultAdapter()
                        if (adapter == null || !adapter.isEnabled) {
                            return@withContext PrinterStatus(PrinterState.DISCONNECTED)
                        }
                        val device = adapter.bondedDevices?.find { it.address == printer.address }
                        if (device != null && device.bondState == BluetoothDevice.BOND_BONDED) {
                            // Paired and Bluetooth radio is on. Device may or may not be powered on;
                            // we cannot determine this without opening an RFCOMM connection.
                            // STANDBY = paired/ready, physical reachability unknown.
                            PrinterStatus(PrinterState.STANDBY)
                        } else {
                            // Device is no longer in the bonded set — unpaired or removed.
                            PrinterStatus(PrinterState.DISCONNECTED)
                        }
                    }

                    else -> PrinterStatus(PrinterState.DISCONNECTED)
                }
            } catch (e: Exception) {
                PrinterStatus(PrinterState.OFFLINE)
            }
        }
}
