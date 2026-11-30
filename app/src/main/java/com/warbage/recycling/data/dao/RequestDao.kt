package com.warbage.recycling.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.warbage.recycling.data.entity.RequestEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RequestDao {

    @Query("SELECT * FROM requests ORDER BY dateCreated DESC")
    fun getAllRequests(): Flow<List<RequestEntity>>

    @Query("SELECT * FROM requests WHERE userId = :userId ORDER BY dateCreated DESC")
    fun getRequestsByUser(userId: String): Flow<List<RequestEntity>>

    @Query("SELECT * FROM requests WHERE userId = :userId ORDER BY dateCreated DESC")
    suspend fun getRequestsByUserOnce(userId: String): List<RequestEntity>

    @Query("SELECT * FROM requests WHERE recyclerId = :recyclerId AND (LOWER(status) = 'pending' OR LOWER(status) = 'accepted') ORDER BY dateCreated ASC")
    fun getPendingRequestsForRecycler(recyclerId: Int): Flow<List<RequestEntity>>

    @Query("SELECT * FROM requests WHERE recyclerId = :recyclerId ORDER BY dateCreated DESC")
    fun getAllRequestsForRecycler(recyclerId: Int): Flow<List<RequestEntity>>

    @Query("""
        SELECT * FROM requests
        WHERE (recyclerId = :recyclerId OR (:recyclerName != '' AND LOWER(TRIM(recyclerName)) = LOWER(TRIM(:recyclerName))))
        AND (LOWER(status) = 'pending' OR LOWER(status) = 'accepted')
        ORDER BY dateCreated ASC
    """)
    fun getPendingRequestsForFacility(recyclerId: Int, recyclerName: String): Flow<List<RequestEntity>>

    @Query("""
        SELECT * FROM requests
        WHERE recyclerId = :recyclerId OR (:recyclerName != '' AND LOWER(TRIM(recyclerName)) = LOWER(TRIM(:recyclerName)))
        ORDER BY dateCreated DESC
    """)
    fun getAllRequestsForFacility(recyclerId: Int, recyclerName: String): Flow<List<RequestEntity>>

    @Query("SELECT * FROM requests WHERE status = 'pending' OR status = 'accepted' ORDER BY dateCreated DESC")
    fun getPendingRequests(): Flow<List<RequestEntity>>

    @Query("SELECT * FROM requests WHERE id = :id")
    fun getRequestById(id: Int): Flow<RequestEntity?>

    @Query("SELECT * FROM requests WHERE id = :id")
    suspend fun getRequestByIdOnce(id: Int): RequestEntity?

    @Query("SELECT * FROM requests WHERE requestId = :requestId LIMIT 1")
    suspend fun getRequestByRequestIdOnce(requestId: String): RequestEntity?

    @Insert
    suspend fun insert(request: RequestEntity): Long

    @Update
    suspend fun update(request: RequestEntity)

    @Query("UPDATE requests SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Int, status: String)

    @Query("SELECT COUNT(*) FROM requests")
    suspend fun getRequestCount(): Int

    @Query("DELETE FROM requests WHERE id NOT IN (SELECT MIN(id) FROM requests GROUP BY requestId)")
    suspend fun deduplicateRequests()
}
