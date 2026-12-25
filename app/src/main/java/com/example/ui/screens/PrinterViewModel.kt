package com.example.ui.screens

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.SavedPrinter
import com.example.util.PrinterManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PrinterViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)

    private val _savedPrinters = MutableStateFlow<List<SavedPrinter>>(emptyList())
    val savedPrinters: StateFlow<List<SavedPrinter>> = _savedPrinters.asStateFlow()

    private val _isPrinting = MutableStateFlow(false)
    val isPrinting: StateFlow<Boolean> = _isPrinting.asStateFlow()

    private val _printError = MutableStateFlow<String?>(null)
    val printError: StateFlow<String?> = _printError.asStateFlow()

    init {
        viewModelScope.launch {
            database.printerDao().getAllPrinters().collect {
                _savedPrinters.value = it
            }
        }
    }

    fun addPrinter(name: String, type: String, address: String, paperWidth: Int, isDefault: Boolean) {
        viewModelScope.launch {
            database.printerDao().addPrinterAtomic(
                SavedPrinter(
                    name = name.trim(),
                    type = type,
                    address = address.trim(),
                    paperWidth = paperWidth,
                    isDefault = isDefault
                )
            )
        }
    }

    fun deletePrinter(printer: SavedPrinter) {
        viewModelScope.launch {
            database.printerDao().deleteAndPromoteDefault(printer)
        }
    }

    fun setDefaultPrinter(printer: SavedPrinter) {
        viewModelScope.launch {
            database.printerDao().setAsDefault(printer)
        }
    }

    fun testPrint(context: Context, printer: SavedPrinter) {
        viewModelScope.launch {
            _isPrinting.value = true
            _printError.value = null

            val success = PrinterManager.printTest(context, printer)

            if (!success) {
                _printError.value = "Failed to connect to printer. Please check if it's turned on and paired/connected properly."
            }

            _isPrinting.value = false
        }
    }

    fun clearError() {
        _printError.value = null
    }
}
