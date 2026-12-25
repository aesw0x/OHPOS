package com.example.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.Bill
import com.example.data.BillItem
import com.example.data.MenuItem
import com.example.data.MenuRepository
import com.example.util.GstCalculator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

data class CartItem(val menuItem: MenuItem, var quantity: Int = 1)

sealed class PrintEvent {
    object None : PrintEvent()
    object Printing : PrintEvent()
    data class Success(val billId: Int, val message: String = "Print Successful", val invoiceNumber: String = "") : PrintEvent()
    data class NoPrinter(val billId: Int, val invoiceNumber: String = "") : PrintEvent()
    data class Failed(val billId: Int, val message: String = "", val invoiceNumber: String = "") : PrintEvent()
    data class Offline(val billId: Int, val invoiceNumber: String = "") : PrintEvent()
}

class BillingViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)

    val defaultPrinter = database.printerDao().getAllPrinters().map { printers ->
        printers.firstOrNull { it.isDefault } ?: printers.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    private val repository: MenuRepository
    private val billDao: com.example.data.BillDao
    private val gstPrefRepo = com.example.data.GstPreferencesRepository(application)
    private val invoiceNumberPrefRepo = com.example.data.InvoiceNumberPreferencesRepository(application)
    private val checkoutMutex = Mutex()

    init {
        val menuDao = database.menuDao()
        billDao = database.billDao()
        repository = MenuRepository(menuDao)
    }

    private val _printEvent = MutableStateFlow<PrintEvent>(PrintEvent.None)
    val printEvent: StateFlow<PrintEvent> = _printEvent.asStateFlow()

    private val _isCheckingOut = MutableStateFlow(false)
    val isCheckingOut: StateFlow<Boolean> = _isCheckingOut.asStateFlow()

    fun clearPrintEvent() {
        _printEvent.value = PrintEvent.None
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    // For Menu Screen (all items, unfiltered by VM state)
    val allMenuItems: StateFlow<List<MenuItem>> = repository.allMenuItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val categories = allMenuItems.map { items ->
        val cats = items.map { it.category }.distinct().filter { it.isNotBlank() }
        listOf("All") + cats
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), listOf("All"))

    // For Billing (only active items, filtered)
    val activeMenuItems: StateFlow<List<MenuItem>> = combine(
        repository.activeMenuItems,
        _searchQuery,
        _selectedCategory
    ) { items, query, category ->
        items.filter {
            (category == "All" || it.category == category) &&
            (query.isEmpty() || it.name.contains(query, ignoreCase = true) || it.description.contains(query, ignoreCase = true))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _cart = MutableStateFlow<List<CartItem>>(emptyList())
    val cart: StateFlow<List<CartItem>> = _cart.asStateFlow()

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectCategory(category: String) {
        _selectedCategory.value = category
    }

    fun addToCart(menuItem: MenuItem) {
        if (!menuItem.isActive) return
        _cart.update { currentCart ->
            val existingItem = currentCart.find { it.menuItem.id == menuItem.id }
            if (existingItem != null) {
                currentCart.map {
                    if (it.menuItem.id == menuItem.id) it.copy(quantity = it.quantity + 1) else it
                }
            } else {
                currentCart + CartItem(menuItem, 1)
            }
        }
    }

    fun updateQuantity(menuItemId: Int, delta: Int) {
        _cart.update { currentCart ->
            currentCart.mapNotNull {
                if (it.menuItem.id == menuItemId) {
                    val newQuantity = it.quantity + delta
                    if (newQuantity > 0) it.copy(quantity = newQuantity) else null
                } else {
                    it
                }
            }
        }
    }

    fun pruneCartForOrderType(orderType: Int): Int {
        if (orderType != 1) return 0
        var removedCount = 0
        _cart.update { currentCart ->
            val filtered = currentCart.filter { it.menuItem.deliveryPrice != null }
            removedCount = currentCart.size - filtered.size
            filtered
        }
        return removedCount
    }

    fun clearCart() {
        _cart.value = emptyList()
    }

    fun checkout(orderType: Int, isGstEnabled: Boolean) {
        if (!checkoutMutex.tryLock()) return
        val currentCart = _cart.value
        if (currentCart.isEmpty()) {
            checkoutMutex.unlock()
            return
        }

        _isCheckingOut.value = true
        try {
            viewModelScope.launch {
                try {
                    val orderModeStr = if (orderType == 1) "Delivery" else "Restaurant"

                    val billItems = currentCart.map {
                        val effectivePrice = if (orderType == 1 && it.menuItem.deliveryPrice != null) it.menuItem.deliveryPrice else it.menuItem.price
                        BillItem(
                            billId = 0,
                            menuItemId = it.menuItem.id,
                            menuItemName = it.menuItem.name,
                            menuItemCategory = it.menuItem.category,
                            quantity = it.quantity,
                            price = effectivePrice
                        )
                    }

                    val subtotal = billItems.sumOf { it.price * it.quantity }

                    val appliedRate = if (orderType == 1) {
                        gstPrefRepo.deliveryGstPercent.first()
                    } else {
                        gstPrefRepo.restaurantGstPercent.first()
                    }

                    val isInclusive = if (orderType == 1) {
                        gstPrefRepo.deliveryGstInclusive.first()
                    } else {
                        gstPrefRepo.restaurantGstInclusive.first()
                    }

                    val breakdown = GstCalculator.calculate(
                        subtotal = subtotal,
                        gstRatePercent = appliedRate,
                        isGstEnabled = isGstEnabled,
                        isInclusive = isInclusive
                    )

                    val totalItems = currentCart.sumOf { it.quantity }
                    val now = System.currentTimeMillis()
                    val invoicePlan = com.example.util.InvoiceNumberGenerator.prepareNextInvoiceNumber(
                        repo = invoiceNumberPrefRepo,
                        billDao = billDao,
                        nowMs = now
                    )

                    val bill = Bill(
                        timestamp = now,
                        totalAmount = breakdown.grandTotal,
                        totalItems = totalItems,
                        orderMode = orderModeStr,
                        gstAmount = breakdown.totalGst,
                        gstRatePercent = breakdown.gstRatePercent,
                        isGstInclusive = breakdown.isInclusive,
                        invoiceNumber = invoicePlan.invoiceNumber
                    )

                    val billIdLong = billDao.insertBillWithItems(bill, billItems)
                    invoiceNumberPrefRepo.commitIssuedNumber(
                        resolvedConfig = invoicePlan.resolvedConfig,
                        issuedSequence = invoicePlan.sequence,
                        periodKey = invoicePlan.periodKey
                    )
                    val billId = billIdLong.toInt()
                    val invNum = invoicePlan.invoiceNumber
                    val itemsWithBillId = billItems.map { it.copy(billId = billId) }
                    clearCart()

                    val printerDao = database.printerDao()
                    val defaultPrinter = printerDao.getEffectiveDefaultPrinterSync()

                    if (defaultPrinter != null) {
                        _printEvent.value = PrintEvent.Printing
                        try {
                            val prefRepo = com.example.data.PrinterPreferencesRepository(getApplication<Application>())
                            val printCustomerCopy = prefRepo.printCustomerCopyFlow.first()
                            val printKitchenCopy = prefRepo.printKitchenCopyFlow.first()
                            val openDrawer = prefRepo.openDrawerFlow.first()

                            val isBt = defaultPrinter.type.uppercase().contains("BLUETOOTH")
                            var attemptedAny = false
                            var allSucceeded = true
                            var failureReason = ""

                            if (openDrawer) {
                                attemptedAny = true
                                val ok = com.example.util.PrinterManager.openDrawer(getApplication<Application>(), defaultPrinter)
                                if (!ok) {
                                    allSucceeded = false
                                    failureReason = "Failed to open cash drawer."
                                }
                            }

                            if (printKitchenCopy) {
                                if (attemptedAny && isBt) delay(400)
                                attemptedAny = true
                                val ok = com.example.util.PrinterManager.printKitchen(
                                    getApplication<Application>(),
                                    defaultPrinter,
                                    bill.copy(id = billId),
                                    itemsWithBillId
                                )
                                if (!ok) {
                                    allSucceeded = false
                                    if (failureReason.isEmpty()) failureReason = "Kitchen ticket print failed."
                                }
                            }

                            if (printCustomerCopy) {
                                if (attemptedAny && isBt) delay(400)
                                attemptedAny = true
                                val ok = com.example.util.PrinterManager.printReceipt(
                                    getApplication<Application>(),
                                    defaultPrinter,
                                    bill.copy(id = billId),
                                    itemsWithBillId,
                                    prefRepo.resNameFlow.first(),
                                    prefRepo.resAddressFlow.first(),
                                    prefRepo.resPhoneFlow.first(),
                                    prefRepo.resGstFlow.first(),
                                    prefRepo.invoiceFooterFlow.first(),
                                    prefRepo.thankYouMsgFlow.first(),
                                    prefRepo.printDateFlow.first(),
                                    prefRepo.printTimeFlow.first(),
                                    prefRepo.printCashierFlow.first(),
                                    prefRepo.printPaymentMethodFlow.first(),
                                    prefRepo.printQrFlow.first(),
                                    prefRepo.printOrderTypeFlow.first(),
                                    prefRepo.printItemNotesFlow.first(),
                                    prefRepo.printGstBreakdownFlow.first(),
                                    prefRepo.printDiscountFlow.first(),
                                    prefRepo.printCustomerNameFlow.first(),
                                    prefRepo.printCustomerPhoneFlow.first(),
                                    prefRepo.qrCodeContentFlow.first()
                                )
                                if (!ok) {
                                    allSucceeded = false
                                    failureReason = "Customer receipt print failed."
                                }
                            }

                            if (!attemptedAny) {
                                billDao.updatePrintStatus(billId, "SAVED")
                                _printEvent.value = PrintEvent.Success(billId, "Bill Saved (Printing Disabled)", invNum)
                            } else if (allSucceeded) {
                                billDao.updatePrintStatus(billId, "PRINTED")
                                _printEvent.value = PrintEvent.Success(billId, invoiceNumber = invNum)
                            } else {
                                billDao.updatePrintStatus(billId, "PRINT_FAILED")
                                _printEvent.value = PrintEvent.Failed(
                                    billId,
                                    failureReason.ifBlank { "Printer did not respond. Check connection." },
                                    invNum
                                )
                                com.example.util.AppNotificationManager.notifyPrinterFailure(
                                    getApplication<Application>(),
                                    "Receipt print failed for order #$invNum"
                                )
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                            billDao.updatePrintStatus(billId, "PRINT_FAILED")
                            _printEvent.value = PrintEvent.Failed(
                                billId,
                                e.message ?: "Unexpected error while printing.",
                                invNum
                            )
                            com.example.util.AppNotificationManager.notifyPrinterFailure(
                                getApplication<Application>(),
                                "Receipt print failed for order #$invNum"
                            )
                        }
                    } else {
                        billDao.updatePrintStatus(billId, "SAVED")
                        _printEvent.value = PrintEvent.NoPrinter(billId, invNum)
                    }
                } finally {
                    _isCheckingOut.value = false
                    if (checkoutMutex.isLocked) {
                        checkoutMutex.unlock()
                    }
                }
            }
        } catch (t: Throwable) {
            _isCheckingOut.value = false
            if (checkoutMutex.isLocked) {
                checkoutMutex.unlock()
            }
            throw t
        }
    }

    fun saveMenuItem(item: MenuItem) {
        viewModelScope.launch {
            repository.saveMenuItem(item)
            _cart.update { currentCart ->
                if (!item.isActive) {
                    currentCart.filter { it.menuItem.id != item.id }
                } else {
                    currentCart.map {
                        if (it.menuItem.id == item.id) it.copy(menuItem = item) else it
                    }
                }
            }
        }
    }

    fun deleteMenuItem(id: Int, imageUrl: String) {
        viewModelScope.launch {
            repository.deleteItem(id)
            if (imageUrl.startsWith("file://")) {
                try {
                    val uri = android.net.Uri.parse(imageUrl)
                    uri.path?.let { java.io.File(it).delete() }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            _cart.update { currentCart ->
                currentCart.filter { it.menuItem.id != id }
            }
        }
    }

    val isImportingPdf = MutableStateFlow(false)
    val importError = MutableStateFlow<String?>(null)
    fun clearImportError() {
        importError.value = null
    }
    val pdfParsedItems = MutableStateFlow<List<MenuItem>>(emptyList())

    fun importFromPdf(context: android.content.Context, uri: android.net.Uri) {
        viewModelScope.launch {
            isImportingPdf.value = true
            importError.value = null
            try {
                val items = com.example.util.PdfParser.parseMenuPdf(context, uri)
                pdfParsedItems.value = items
            } catch (e: Exception) {
                e.printStackTrace()
                importError.value = e.message ?: "An unknown error occurred during import."
            } finally {
                isImportingPdf.value = false
            }
        }
    }

    fun importFromImages(context: android.content.Context, uris: List<android.net.Uri>) {
        viewModelScope.launch {
            isImportingPdf.value = true
            importError.value = null
            try {
                val items = com.example.util.PdfParser.parseMenuImages(context, uris)
                pdfParsedItems.value = items
            } catch (e: Exception) {
                e.printStackTrace()
                importError.value = e.message ?: "An unknown error occurred during import."
            } finally {
                isImportingPdf.value = false
            }
        }
    }

    fun clearPdfParsedItems() {
        pdfParsedItems.value = emptyList()
    }

    fun updateParsedItem(index: Int, newItem: MenuItem) {
        val current = pdfParsedItems.value.toMutableList()
        if (index in current.indices) {
            current[index] = newItem
            pdfParsedItems.value = current
        }
    }

    fun updateMenuAvailability(id: Int, isActive: Boolean) {
        viewModelScope.launch {
            repository.updateAvailability(id, isActive)
            if (!isActive) {
                _cart.update { currentCart ->
                    currentCart.filter { it.menuItem.id != id }
                }
            }
        }
    }
}
