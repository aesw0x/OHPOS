package com.example.util

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.hardware.usb.UsbManager
import com.example.data.AppDatabase
import com.example.data.SavedPrinter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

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
        if (monitorJob?.isActive == true) return
        val appContext = context.applicationContext
        monitorJob = scope.launch {
            var pollJob: Job? = null
            database.printerDao().getAllPrinters().collect { printers ->
                pollJob?.cancelAndJoin()
                pollJob = launch {
                    while (isActive) {
                        val validIds = printers.map { it.id }.toSet()
                        val currentStatuses = _statuses.value.toMutableMap()
                        currentStatuses.keys.retainAll(validIds)

                        for (printer in printers) {
                            if (!isActive) break
                            if (!currentStatuses.containsKey(printer.id)) {
                                currentStatuses[printer.id] = PrinterStatus(PrinterState.CONNECTING)
                                _statuses.value = currentStatuses.toMap()
                            }

                            val typeUpper = printer.type.uppercase(Locale.US)
                            if ((typeUpper == "BLUETOOTH" || typeUpper == "WIFI" || typeUpper == "NETWORK / WI-FI") &&
                                PrinterManager.isPrinting
                            ) {
                                continue
                            }

                            val newStatus = checkPrinterStatus(appContext, printer)
                            currentStatuses[printer.id] = newStatus
                        }
                        _statuses.value = currentStatuses.toMap()

                        delay(5000)
                    }
                }
            }
        }
    }

    fun stopMonitoring() {
        monitorJob?.cancel()
        monitorJob = null
    }

    fun clearStatuses() {
        _statuses.value = emptyMap()
    }

    private suspend fun checkPrinterStatus(context: Context, printer: SavedPrinter): PrinterStatus =
        withContext(Dispatchers.IO) {
            try {
                when (printer.type.uppercase(Locale.US)) {
                    "WIFI", "NETWORK / WI-FI" -> {
                        val trimmed = printer.address.trim()
                        val parts = trimmed.split(":")
                        val ip = parts.getOrNull(0)?.trim().orEmpty().ifEmpty { trimmed }
                        val port = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 9100
                        try {
                            Socket().use { socket ->
                                socket.connect(InetSocketAddress(ip, port), 2000)
                            }
                            PrinterStatus(PrinterState.CONNECTED)
                        } catch (_: Exception) {
                            PrinterStatus(PrinterState.OFFLINE)
                        }
                    }

                    "USB", "USB OTG" -> {
                        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
                            ?: return@withContext PrinterStatus(PrinterState.DISCONNECTED)
                        val target = printer.address.trim()
                        val device = usbManager.deviceList.values.find {
                            "${it.vendorId}:${it.productId}" == target || it.deviceName == target
                        }
                        if (device != null) {
                            if (usbManager.hasPermission(device)) PrinterStatus(PrinterState.CONNECTED)
                            else PrinterStatus(PrinterState.OFFLINE)
                        } else {
                            PrinterStatus(PrinterState.DISCONNECTED)
                        }
                    }

                    "BLUETOOTH" -> {
                        if (!PrinterManager.hasBluetoothConnectPermission(context)) {
                            return@withContext PrinterStatus(PrinterState.OFFLINE)
                        }
                        val adapter = BluetoothAdapter.getDefaultAdapter()
                        if (adapter == null || !adapter.isEnabled) {
                            return@withContext PrinterStatus(PrinterState.DISCONNECTED)
                        }
                        val target = printer.address.trim()
                        val device = adapter.bondedDevices?.find {
                            it.address.trim().equals(target, ignoreCase = true)
                        }
                        if (device != null && device.bondState == BluetoothDevice.BOND_BONDED) {
                            PrinterStatus(PrinterState.STANDBY)
                        } else {
                            PrinterStatus(PrinterState.DISCONNECTED)
                        }
                    }

                    else -> PrinterStatus(PrinterState.DISCONNECTED)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PrinterStatus(PrinterState.OFFLINE)
            }
        }
}
