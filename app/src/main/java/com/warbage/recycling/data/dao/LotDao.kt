package com.warbage.recycling.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.warbage.recycling.data.entity.LotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LotDao {

    @Query("SELECT * FROM lots ORDER BY dateCreated DESC")
    fun getAllLots(): Flow<List<LotEntity>>

    @Query("SELECT * FROM lots WHERE userId = :userId ORDER BY dateCreated DESC")
    fun getLotsByUser(userId: String): Flow<List<LotEntity>>

    @Query("SELECT * FROM lots WHERE userId = :userId ORDER BY dateCreated DESC")
    suspend fun getLotsByUserOnce(userId: String): List<LotEntity>

    @Query("SELECT * FROM lots WHERE id = :id")
    fun getLotById(id: Int): Flow<LotEntity?>

    @Query("SELECT * FROM lots WHERE id = :id")
    suspend fun getLotByIdOnce(id: Int): LotEntity?

    @Query("SELECT * FROM lots WHERE lotId = :lotId LIMIT 1")
    suspend fun getLotByLotIdOnce(lotId: String): LotEntity?

    @Insert
    suspend fun insert(lot: LotEntity): Long

    @Update
    suspend fun update(lot: LotEntity)

    @Query("UPDATE lots SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Int, status: String)

    @Query("UPDATE lots SET recyclerId = :recyclerId, recyclerName = :recyclerName, recyclerLocation = :recyclerLocation, recyclerPricePerKg = :pricePerKg, status = :status WHERE id = :id")
    suspend fun updateRecycler(id: Int, recyclerId: String, recyclerName: String, recyclerLocation: String, pricePerKg: Double, status: String)

    @Query("SELECT COUNT(*) FROM lots")
    suspend fun getLotCount(): Int

    @Query("DELETE FROM lots WHERE id NOT IN (SELECT MIN(id) FROM lots GROUP BY lotId)")
    suspend fun deduplicateLots()
}
