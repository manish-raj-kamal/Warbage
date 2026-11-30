package com.warbage.recycling.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.warbage.recycling.data.entity.UpgradeRequestEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface UpgradeRequestDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRequest(request: UpgradeRequestEntity)

    @Update
    suspend fun updateRequest(request: UpgradeRequestEntity)

    @Query("SELECT * FROM upgrade_requests WHERE userId = :userId ORDER BY dateRequested DESC")
    fun getRequestsByUser(userId: String): Flow<List<UpgradeRequestEntity>>

    @Query("SELECT * FROM upgrade_requests WHERE userId = :userId ORDER BY dateRequested DESC")
    suspend fun getRequestsByUserOnce(userId: String): List<UpgradeRequestEntity>

    @Query("SELECT * FROM upgrade_requests ORDER BY dateRequested DESC")
    fun getAllRequests(): Flow<List<UpgradeRequestEntity>>

    @Query("SELECT * FROM upgrade_requests ORDER BY dateRequested DESC")
    suspend fun getAllRequestsOnce(): List<UpgradeRequestEntity>

    @Query("SELECT * FROM upgrade_requests WHERE userId = :userId AND dateRequested = :dateRequested LIMIT 1")
    suspend fun getByUserAndDate(userId: String, dateRequested: Long): UpgradeRequestEntity?

    @Query("SELECT * FROM upgrade_requests WHERE userId = :userId AND status = 'approved' ORDER BY dateRequested DESC LIMIT 1")
    suspend fun getApprovedRequestForUser(userId: String): UpgradeRequestEntity?

    @Query("UPDATE upgrade_requests SET status = :status WHERE id = :id")
    suspend fun updateRequestStatus(id: Int, status: String)

    @Query("DELETE FROM upgrade_requests WHERE id NOT IN (SELECT MIN(id) FROM upgrade_requests GROUP BY userId, dateRequested)")
    suspend fun deduplicateRequests()
}
