package com.example.util

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DiscoveredPrinter(
    val name: String,
    val address: String,
    val type: String, // "WIFI", "USB", "BLUETOOTH"
    val extraInfo: String = ""
)

@SuppressLint("MissingPermission")
class DiscoveryHelper(private val context: Context) {
    private val _discoveredPrinters = MutableStateFlow<List<DiscoveredPrinter>>(emptyList())
    val discoveredPrinters: StateFlow<List<DiscoveredPrinter>> = _discoveredPrinters.asStateFlow()

    private val printersLock = Any()
    private val printers = mutableMapOf<String, DiscoveredPrinter>()

    private fun addPrinter(printer: DiscoveredPrinter, preserveExisting: Boolean = false) {
        synchronized(printersLock) {
            if (preserveExisting && printers.containsKey(printer.address)) return
            printers[printer.address] = printer
            _discoveredPrinters.value = printers.values.toList()
        }
    }

    // --- Wi-Fi (NSD) ---
    private var nsdManager: NsdManager? = null
    private val discoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var isResolving = false
    private var isNetworkDiscoveryActive = false

    private fun enqueueResolve(service: NsdServiceInfo) {
        synchronized(resolveLock) {
            if (!isNetworkDiscoveryActive) return
            resolveQueue.addLast(service)
            if (!isResolving) {
                resolveNextLocked()
            }
        }
    }

    private fun resolveNextLocked() {
        if (!isNetworkDiscoveryActive) {
            resolveQueue.clear()
            isResolving = false
            return
        }
        val next = resolveQueue.removeFirstOrNull()
        if (next == null) {
            isResolving = false
            return
        }
        isResolving = true
        try {
            nsdManager?.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(resolveLock) {
                        resolveNextLocked()
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val ip = serviceInfo.host?.hostAddress
                    val port = serviceInfo.port
                    if (!ip.isNullOrBlank()) {
                        addPrinter(
                            DiscoveredPrinter(
                                name = serviceInfo.serviceName,
                                address = "$ip:$port",
                                type = "WIFI",
                                extraInfo = "Network Printer"
                            )
                        )
                    }
                    synchronized(resolveLock) {
                        resolveNextLocked()
                    }
                }
            })
        } catch (_: Exception) {
            resolveNextLocked()
        }
    }

    fun startNetworkDiscovery() {
        stopNetworkDiscovery()
        nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        synchronized(resolveLock) {
            isNetworkDiscoveryActive = true
        }
        val serviceTypes = listOf("_printer._tcp.", "_pdl-datastream._tcp.", "_ipp._tcp.")

        serviceTypes.forEach { type ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    enqueueResolve(service)
                }
                override fun onServiceLost(service: NsdServiceInfo) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            discoveryListeners.add(listener)
            try {
                nsdManager?.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun stopNetworkDiscovery() {
        synchronized(resolveLock) {
            isNetworkDiscoveryActive = false
            resolveQueue.clear()
            isResolving = false
        }
        discoveryListeners.forEach { listener ->
            try {
                nsdManager?.stopServiceDiscovery(listener)
            } catch (_: Exception) {
            }
        }
        discoveryListeners.clear()
    }

    // --- USB ---
    private fun isPrinterClassDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_PRINTER) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_PRINTER) {
                return true
            }
        }
        return false
    }

    fun discoverUsbPrinters() {
        try {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
            val allDevices = usbManager.deviceList.values.toList()
            val printerDevices = allDevices.filter { isPrinterClassDevice(it) }
            val targetDevices = printerDevices.ifEmpty { allDevices }

            targetDevices.forEach { device ->
                val manufacturer = device.manufacturerName
                val stableId = "${device.vendorId}:${device.productId}"
                val extraInfo = if (!manufacturer.isNullOrBlank()) {
                    "Manufacturer: $manufacturer • VID: ${device.vendorId} PID: ${device.productId}"
                } else {
                    "VID: ${device.vendorId} PID: ${device.productId}"
                }
                addPrinter(
                    DiscoveredPrinter(
                        name = device.productName ?: "USB Printer ($stableId)",
                        address = stableId,
                        type = "USB",
                        extraInfo = extraInfo
                    )
                )
            }
        } catch (_: Exception) {
        }
    }

    // --- Bluetooth (API 24-30 and API 31+) ---
    private val bluetoothAdapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter()
    private var btReceiverRegistered = false

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasBluetoothScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED &&
                (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
        }
    }

    private val btDiscoveryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == BluetoothDevice.ACTION_FOUND) {
                val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                if (device != null && hasBluetoothConnectPermission()) {
                    val name = device.name
                    if (!name.isNullOrBlank()) {
                        val isPaired = device.bondState == BluetoothDevice.BOND_BONDED
                        addPrinter(
                            DiscoveredPrinter(
                                name = name,
                                address = device.address,
                                type = "BLUETOOTH",
                                extraInfo = if (isPaired) "Paired • Ready" else "Unpaired — pair in Bluetooth Settings"
                            ),
                            preserveExisting = true
                        )
                    }
                }
            }
        }
    }

    fun discoverBluetoothPrinters() {
        if (!hasBluetoothConnectPermission()) return
        try {
            bluetoothAdapter?.bondedDevices?.forEach { device ->
                addPrinter(
                    DiscoveredPrinter(
                        name = device.name ?: "Unknown Bluetooth Device",
                        address = device.address,
                        type = "BLUETOOTH",
                        extraInfo = "Paired • Ready"
                    )
                )
            }
        } catch (_: SecurityException) {
        }
    }

    fun startBluetoothDiscovery() {
        stopBluetoothDiscovery()
        discoverBluetoothPrinters()
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled || !hasBluetoothScanPermission()) return

        try {
            ContextCompat.registerReceiver(
                context,
                btDiscoveryReceiver,
                IntentFilter(BluetoothDevice.ACTION_FOUND),
                ContextCompat.RECEIVER_EXPORTED
            )
            btReceiverRegistered = true
            adapter.startDiscovery()
        } catch (_: Exception) {
            unregisterBtReceiverSafely()
        }
    }

    private fun unregisterBtReceiverSafely() {
        if (btReceiverRegistered) {
            try {
                context.unregisterReceiver(btDiscoveryReceiver)
            } catch (_: IllegalArgumentException) {
            }
            btReceiverRegistered = false
        }
    }

    fun stopBluetoothDiscovery() {
        unregisterBtReceiverSafely()
        if (hasBluetoothScanPermission()) {
            try {
                if (bluetoothAdapter?.isDiscovering == true) {
                    bluetoothAdapter.cancelDiscovery()
                }
            } catch (_: Exception) {
            }
        }
    }

    fun clear() {
        synchronized(printersLock) {
            printers.clear()
            _discoveredPrinters.value = emptyList()
        }
    }
}
