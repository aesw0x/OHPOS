package com.example.util

import android.content.Context
import com.example.data.AppDatabase
import com.example.data.Bill
import com.example.data.BillItem
import com.example.data.BillWithItems
import com.example.data.DailyClosure
import com.example.data.PrinterPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Locale

object BillEditManager {

    fun isBillEditable(
        bill: Bill,
        lastClosure: DailyClosure?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (bill.state != "ACTIVE") return false
        val activeStart = DayClosingManager.getActiveBusinessDayStart(lastClosure, nowMs)
        return bill.timestamp > activeStart
    }

    private fun itemKey(item: BillItem): String {
        return if (item.menuItemId > 0) {
            "ID:${item.menuItemId}:${item.price}"
        } else {
            "NAME:${item.menuItemName.trim().lowercase(Locale.US)}:${item.price}"
        }
    }

    fun computeAddOnKotItems(
        originalItems: List<BillItem>,
        updatedItems: List<BillItem>
    ): List<BillItem> {
        val originalQtyByKey = mutableMapOf<String, Int>()
        for (item in originalItems) {
            val key = itemKey(item)
            originalQtyByKey[key] = (originalQtyByKey[key] ?: 0) + item.quantity.coerceAtLeast(0)
        }

        val updatedAggregated = linkedMapOf<String, BillItem>()
        for (item in updatedItems) {
            if (item.quantity <= 0) continue
            val key = itemKey(item)
            val existing = updatedAggregated[key]
            updatedAggregated[key] = if (existing == null) {
                item
            } else {
                existing.copy(quantity = existing.quantity + item.quantity)
            }
        }

        val addOnItems = mutableListOf<BillItem>()
        for ((key, aggItem) in updatedAggregated) {
            val prevQty = originalQtyByKey[key] ?: 0
            val delta = aggItem.quantity - prevQty
            if (delta > 0) {
                addOnItems.add(aggItem.copy(id = 0, quantity = delta))
            }
        }
        return addOnItems
    }

    fun buildUpdatedBill(
        originalBill: Bill,
        updatedItems: List<BillItem>
    ): Bill {
        val subtotal = updatedItems.sumOf { it.price * it.quantity }
        val clampedDiscount = originalBill.discountAmount.coerceIn(0.0, subtotal.coerceAtLeast(0.0))
        val breakdown = GstCalculator.calculate(
            subtotal = subtotal,
            gstRatePercent = originalBill.gstRatePercent,
            isGstEnabled = originalBill.gstRatePercent > 0.0,
            isInclusive = originalBill.isGstInclusive,
            discountAmount = clampedDiscount
        )
        return originalBill.copy(
            totalAmount = breakdown.grandTotal,
            totalItems = updatedItems.sumOf { it.quantity },
            gstAmount = breakdown.totalGst,
            discountAmount = breakdown.discount
        )
    }

    suspend fun performCancelBill(
        context: Context,
        database: AppDatabase,
        billId: Int
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val billDao = database.billDao()
        val bill = billDao.getBillByIdSync(billId)
            ?: return@withContext false to "Bill not found."
        val lastClosure = database.dailyClosureDao().getLastClosureSync()
        if (!isBillEditable(bill, lastClosure)) {
            return@withContext false to if (bill.state != "ACTIVE") {
                "Bill is already cancelled."
            } else {
                "Cannot void bills from a closed day."
            }
        }
        billDao.cancelBill(billId)
        true to "Invoice #${bill.displayInvoiceNumber()} voided"
    }

    suspend fun performUpdateBill(
        context: Context,
        database: AppDatabase,
        original: BillWithItems,
        updatedItems: List<BillItem>,
        reprintCustomerCopy: Boolean,
        printAddOnKot: Boolean
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (updatedItems.isEmpty()) {
            return@withContext false to "A bill must keep at least one item. Use Void Bill instead."
        }
        val billDao = database.billDao()
        val latestBill = billDao.getBillByIdSync(original.bill.id) ?: original.bill
        val lastClosure = database.dailyClosureDao().getLastClosureSync()
        if (!isBillEditable(latestBill, lastClosure)) {
            return@withContext false to "Cannot edit bills from a closed day."
        }

        val normalizedItems = updatedItems.filter { it.quantity > 0 }
        if (normalizedItems.isEmpty()) {
            return@withContext false to "A bill must keep at least one item."
        }

        val updatedBill = buildUpdatedBill(latestBill, normalizedItems)
        val addOnItems = computeAddOnKotItems(original.items, normalizedItems)
        billDao.updateBillWithItems(updatedBill, normalizedItems)

        val shouldPrintAddOn = printAddOnKot && addOnItems.isNotEmpty()
        if (!shouldPrintAddOn && !reprintCustomerCopy) {
            return@withContext true to "Bill #${updatedBill.displayInvoiceNumber()} updated"
        }

        val defaultPrinter = database.printerDao().getEffectiveDefaultPrinterSync()
        if (defaultPrinter == null) {
            return@withContext true to "Bill updated (no printer connected)"
        }

        val isBt = defaultPrinter.type.uppercase(Locale.US).contains("BLUETOOTH")
        var attemptedAny = false
        var allSucceeded = true

        if (shouldPrintAddOn) {
            attemptedAny = true
            val kotOk = PrinterManager.printKitchen(
                context = context,
                printer = defaultPrinter,
                bill = updatedBill,
                items = addOnItems,
                isAddOn = true
            )
            if (!kotOk) allSucceeded = false
        }

        if (reprintCustomerCopy) {
            if (attemptedAny && isBt) delay(400)
            attemptedAny = true
            val prefRepo = PrinterPreferencesRepository(context)
            val receiptOk = PrinterManager.printReceipt(
                context = context,
                printer = defaultPrinter,
                bill = updatedBill,
                items = normalizedItems,
                resName = prefRepo.resNameFlow.first(),
                resAddress = prefRepo.resAddressFlow.first(),
                resPhone = prefRepo.resPhoneFlow.first(),
                resGst = prefRepo.resGstFlow.first(),
                invoiceFooter = prefRepo.invoiceFooterFlow.first(),
                thankYouMsg = prefRepo.thankYouMsgFlow.first(),
                printDate = prefRepo.printDateFlow.first(),
                printTime = prefRepo.printTimeFlow.first(),
                printCashier = prefRepo.printCashierFlow.first(),
                printPaymentMethod = prefRepo.printPaymentMethodFlow.first(),
                printQr = prefRepo.printQrFlow.first(),
                printOrderType = prefRepo.printOrderTypeFlow.first(),
                printItemNotes = prefRepo.printItemNotesFlow.first(),
                printGstBreakdown = prefRepo.printGstBreakdownFlow.first(),
                printDiscount = prefRepo.printDiscountFlow.first(),
                printCustomerName = prefRepo.printCustomerNameFlow.first(),
                printCustomerPhone = prefRepo.printCustomerPhoneFlow.first(),
                qrCodeContent = prefRepo.qrCodeContentFlow.first()
            )
            if (receiptOk) {
                billDao.updatePrintStatus(updatedBill.id, "PRINTED")
            } else {
                allSucceeded = false
                if (updatedBill.printStatus != "PRINTED") {
                    billDao.updatePrintStatus(updatedBill.id, "PRINT_FAILED")
                }
            }
        }

        val msg = if (allSucceeded) {
            "Bill #${updatedBill.displayInvoiceNumber()} updated & printed"
        } else {
            "Bill saved, but printing failed"
        }
        true to msg
    }
}
