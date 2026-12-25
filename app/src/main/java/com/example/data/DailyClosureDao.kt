package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DailyClosureDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertClosure(closure: DailyClosure): Long

    @Query("SELECT * FROM daily_closures ORDER BY closedAtTimestamp DESC")
    fun getAllClosures(): Flow<List<DailyClosure>>

    @Query(
        "SELECT * FROM daily_closures " +
            "WHERE NOT (totalOrders = 0 AND totalSales = 0.0 AND (pdfFilePath IS NULL OR TRIM(pdfFilePath) = '')) " +
            "ORDER BY closedAtTimestamp DESC LIMIT :limit"
    )
    fun getRecentNonEmptyClosures(limit: Int): Flow<List<DailyClosure>>

    @Query(
        "SELECT * FROM daily_closures " +
            "WHERE NOT (totalOrders = 0 AND totalSales = 0.0 AND (pdfFilePath IS NULL OR TRIM(pdfFilePath) = '')) " +
            "ORDER BY closedAtTimestamp DESC"
    )
    fun getAllNonEmptyClosures(): Flow<List<DailyClosure>>

    @Query(
        "SELECT COUNT(*) FROM daily_closures " +
            "WHERE NOT (totalOrders = 0 AND totalSales = 0.0 AND (pdfFilePath IS NULL OR TRIM(pdfFilePath) = ''))"
    )
    fun getNonEmptyClosureCount(): Flow<Int>

    @Query("SELECT * FROM daily_closures ORDER BY closedAtTimestamp DESC")
    suspend fun getAllClosuresSync(): List<DailyClosure>

    @Query("SELECT * FROM daily_closures ORDER BY closedAtTimestamp DESC LIMIT 1")
    fun getLastClosureFlow(): Flow<DailyClosure?>

    @Query("SELECT * FROM daily_closures ORDER BY closedAtTimestamp DESC LIMIT 1")
    suspend fun getLastClosureSync(): DailyClosure?

    @Query("SELECT * FROM daily_closures WHERE dateString = :date LIMIT 1")
    suspend fun getClosureForDate(date: String): DailyClosure?

    @Query("SELECT * FROM daily_closures WHERE dateString = :date LIMIT 1")
    fun getClosureForDateFlow(date: String): Flow<DailyClosure?>
}
