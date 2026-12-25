package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "daily_closures",
    indices = [
        Index(value = ["dateString"], unique = true, name = "index_daily_closures_dateString"),
        Index(value = ["closedAtTimestamp"], name = "index_daily_closures_closedAtTimestamp")
    ]
)
data class DailyClosure(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val dateString: String,
    val closedAtTimestamp: Long,
    val totalOrders: Int,
    val totalSales: Double,
    val pdfFilePath: String?
)
