package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BillDao {
    @Insert
    suspend fun insertBill(bill: Bill): Long

    @Insert
    suspend fun insertBills(bills: List<Bill>)

    @Insert
    suspend fun insertBillItems(billItems: List<BillItem>)

    @Transaction
    suspend fun insertBillWithItems(bill: Bill, items: List<BillItem>): Long {
        val billId = insertBill(bill)
        if (items.isNotEmpty()) {
            insertBillItems(items.map { it.copy(billId = billId.toInt()) })
        }
        return billId
    }

    @Transaction
    @Query("SELECT * FROM bills ORDER BY timestamp DESC")
    fun getAllBills(): Flow<List<BillWithItems>>

    @Transaction
    @Query("SELECT * FROM bills WHERE state = 'ACTIVE' ORDER BY timestamp DESC")
    fun getActiveBills(): Flow<List<BillWithItems>>

    @Query("SELECT * FROM bill_items")
    suspend fun getAllBillItemsSync(): List<BillItem>

    @Query("SELECT * FROM bill_items")
    fun getAllBillItems(): Flow<List<BillItem>>

    @Query("SELECT * FROM bills")
    suspend fun getBillsSync(): List<Bill>

    @Query("SELECT COALESCE(MAX(id), 0) FROM bills")
    suspend fun getMaxBillIdSync(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM bills LIMIT 1)")
    suspend fun hasAnyBillSync(): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM bills WHERE state = 'ACTIVE' AND timestamp > :afterMs LIMIT 1)")
    suspend fun hasActiveBillsAfterSync(afterMs: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM bills WHERE state = 'ACTIVE' AND timestamp >= :fromMs LIMIT 1)")
    suspend fun hasActiveBillsFromSync(fromMs: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM bills WHERE state = 'ACTIVE' LIMIT 1)")
    suspend fun hasAnyActiveBillSync(): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM bills WHERE invoiceNumber = :invoiceNumber AND timestamp >= :startMs AND timestamp < :endMs LIMIT 1)")
    suspend fun existsInvoiceNumberInRangeSync(invoiceNumber: String, startMs: Long, endMs: Long): Boolean

    @Transaction
    @Query("SELECT * FROM bills WHERE state = 'ACTIVE' AND timestamp > :afterMs ORDER BY timestamp DESC")
    fun getActiveBillsAfter(afterMs: Long): Flow<List<BillWithItems>>

    @Transaction
    @Query("SELECT * FROM bills WHERE state = 'ACTIVE' AND timestamp >= :fromMs ORDER BY timestamp DESC")
    fun getActiveBillsFrom(fromMs: Long): Flow<List<BillWithItems>>

    @Transaction
    @Query("SELECT * FROM bills WHERE state = 'ACTIVE' AND timestamp > :afterMs AND timestamp <= :untilMs ORDER BY timestamp DESC")
    suspend fun getActiveBillsBetweenExclusiveStartSync(afterMs: Long, untilMs: Long): List<BillWithItems>

    @Transaction
    @Query("SELECT * FROM bills WHERE state = 'ACTIVE' AND timestamp >= :fromMs ORDER BY timestamp DESC")
    suspend fun getActiveBillsFromSync(fromMs: Long): List<BillWithItems>

    @Transaction
    @Query("SELECT * FROM bills WHERE timestamp >= :startMs AND timestamp < :endMs ORDER BY timestamp DESC")
    fun getBillsInRange(startMs: Long, endMs: Long): Flow<List<BillWithItems>>

    @Transaction
    @Query("SELECT * FROM bills WHERE state = 'ACTIVE' AND timestamp >= :startMs AND timestamp < :endMs ORDER BY timestamp DESC")
    suspend fun getActiveBillsInRangeSync(startMs: Long, endMs: Long): List<BillWithItems>

    @Transaction
    @Query("SELECT * FROM bills ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentBills(limit: Int): Flow<List<BillWithItems>>

    @Transaction
    @Query("SELECT * FROM bills WHERE id = :billId LIMIT 1")
    suspend fun getBillWithItemsByIdSync(billId: Int): BillWithItems?

    @Query("SELECT * FROM bills WHERE timestamp > :afterMs ORDER BY timestamp DESC")
    fun getBillSummariesAfter(afterMs: Long): Flow<List<Bill>>

    @Query("SELECT * FROM bills WHERE timestamp >= :startMs AND timestamp < :endMs AND timestamp <= :maxTs ORDER BY timestamp DESC")
    fun getBillSummariesInRangeUpTo(startMs: Long, endMs: Long, maxTs: Long): Flow<List<Bill>>

    @Query("SELECT * FROM bills WHERE timestamp >= :fromMs ORDER BY timestamp DESC")
    fun getBillSummariesFrom(fromMs: Long): Flow<List<Bill>>

    @Query("SELECT * FROM bills ORDER BY timestamp DESC LIMIT :limit")
    fun getBillSummariesLimited(limit: Int): Flow<List<Bill>>

    @Query("SELECT * FROM bills WHERE invoiceNumber LIKE '%' || :query || '%' OR CAST(id AS TEXT) LIKE '%' || :query || '%' ORDER BY timestamp DESC LIMIT :limit")
    fun searchBillSummariesLimited(query: String, limit: Int): Flow<List<Bill>>

    @Query("SELECT invoiceNumber FROM bills WHERE timestamp >= :startMs AND timestamp < :endMs")
    suspend fun getInvoiceNumbersInRangeSync(startMs: Long, endMs: Long): List<String>

    @Query("SELECT * FROM bills WHERE id = :billId LIMIT 1")
    suspend fun getBillByIdSync(billId: Int): Bill?

    @Query("UPDATE bills SET printStatus = :status WHERE id = :billId")
    suspend fun updatePrintStatus(billId: Int, status: String)

    @Update
    suspend fun updateBill(bill: Bill)

    @Transaction
    suspend fun updateBillWithItems(bill: Bill, items: List<BillItem>) {
        updateBill(bill)
        deleteBillItemsForBill(bill.id)
        if (items.isNotEmpty()) {
            insertBillItems(items.map { it.copy(id = 0, billId = bill.id) })
        }
    }

    @Query("UPDATE bills SET state = 'CANCELLED', isDeleted = 1 WHERE id = :billId AND state = 'ACTIVE'")
    suspend fun cancelBill(billId: Int)

    @Query("DELETE FROM bill_items WHERE billId = :billId")
    suspend fun deleteBillItemsForBill(billId: Int)
}
