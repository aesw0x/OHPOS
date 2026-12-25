package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "bills",
    indices = [
        Index(value = ["invoiceNumber"], name = "index_bills_invoiceNumber"),
        Index(value = ["timestamp"], name = "index_bills_timestamp"),
        Index(value = ["state", "timestamp"], name = "index_bills_state_timestamp")
    ]
)
data class Bill(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val timestamp: Long,
    val totalAmount: Double,
    val totalItems: Int,
    val orderMode: String = "Restaurant",
    val printStatus: String = "SAVED",
    val isDeleted: Boolean = false,
    val state: String = "ACTIVE",
    val paymentMethod: String = "CASH",
    val gstAmount: Double = 0.0,
    val discountAmount: Double = 0.0,
    val gstRatePercent: Double = 5.0,
    val isGstInclusive: Boolean = false,
    val invoiceNumber: String = ""
) {
    fun displayInvoiceNumber(): String = invoiceNumber.ifBlank { id.toString() }
}

@Entity(
    tableName = "bill_items",
    foreignKeys = [
        ForeignKey(
            entity = Bill::class,
            parentColumns = ["id"],
            childColumns = ["billId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["billId"])]
)
data class BillItem(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val billId: Int,
    val menuItemId: Int,
    val menuItemName: String,
    val menuItemCategory: String,
    val quantity: Int,
    val price: Double
)
