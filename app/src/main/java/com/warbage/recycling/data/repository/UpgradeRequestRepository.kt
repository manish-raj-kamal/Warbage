package com.warbage.recycling.data.repository

import android.util.Log
import com.warbage.recycling.data.dao.RecyclerDao
import com.warbage.recycling.data.dao.UpgradeRequestDao
import com.warbage.recycling.data.dao.UserDao
import com.warbage.recycling.data.entity.RecyclerEntity
import com.warbage.recycling.data.entity.UpgradeRequestEntity
import com.warbage.recycling.data.entity.UserEntity
import com.warbage.recycling.network.BackendUpgradeRequest
import com.warbage.recycling.network.RetrofitClient
import com.warbage.recycling.network.StatusUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class UpgradeRequestRepository(
    private val upgradeRequestDao: UpgradeRequestDao
) {
    companion object {
        private const val TAG = "UpgradeRequestRepo"
        private val syncMutex = Mutex()
    }

    fun getAllRequests(): Flow<List<UpgradeRequestEntity>> = upgradeRequestDao.getAllRequests()

    fun getRequestsByUser(userId: String): Flow<List<UpgradeRequestEntity>> =
        upgradeRequestDao.getRequestsByUser(userId)

    /**
     * Save upgrade request locally and immediately sync it to the cloud MongoDB backend.
     */
    suspend fun submitRequest(
        user: UserEntity,
        recyclerName: String,
        location: String
    ): Result<UpgradeRequestEntity> {
        val now = System.currentTimeMillis()
        val trimmedName = recyclerName.trim()
        val trimmedLocation = location.trim()
        val entity = UpgradeRequestEntity(
            userId = user.uid,
            recyclerName = trimmedName,
            location = trimmedLocation,
            dateRequested = now,
            status = "pending"
        )
        upgradeRequestDao.insertRequest(entity)

        return try {
            RetrofitClient.api.createUpgradeRequest(
                BackendUpgradeRequest(
                    requestId = "${user.uid}_$now",
                    userId = user.uid,
                    userName = user.displayName,
                    userEmail = user.email,
                    recyclerName = trimmedName,
                    location = trimmedLocation,
                    dateRequested = now,
                    status = "PENDING"
                )
            )
            Result.success(entity)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync upgrade request to backend", e)
            Result.failure(Exception(RetrofitClient.describeError(e), e))
        }
    }

    /**
     * Push any local unsynced requests for [localUser] and pull latest requests from MongoDB.
     * Admin sessions should pass [localUser] = null so all requests are fetched without pushing.
     */
    suspend fun syncWithBackend(
        localUser: UserEntity? = null,
        recyclerDao: RecyclerDao? = null,
        userDao: UserDao? = null
    ): Result<Int> = syncMutex.withLock {
        return try {
            if (localUser != null && !localUser.role.equals("admin", ignoreCase = true)) {
                val localRequests = upgradeRequestDao.getRequestsByUserOnce(localUser.uid)
                for (req in localRequests) {
                    try {
                        RetrofitClient.api.createUpgradeRequest(
                            BackendUpgradeRequest(
                                requestId = "${req.userId}_${req.dateRequested}",
                                userId = req.userId,
                                userName = localUser.displayName,
                                userEmail = localUser.email,
                                recyclerName = req.recyclerName,
                                location = req.location,
                                dateRequested = req.dateRequested,
                                status = req.status.uppercase()
                            )
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Push upgrade request failed for ${req.id}: ${e.message}")
                    }
                }
            }

            val remoteRequests = RetrofitClient.api.getUpgradeRequests()
            for (remote in remoteRequests) {
                val normalizedStatus = remote.status.lowercase()
                val existing = upgradeRequestDao.getByUserAndDate(remote.userId, remote.dateRequested)
                if (existing == null) {
                    upgradeRequestDao.insertRequest(
                        UpgradeRequestEntity(
                            userId = remote.userId,
                            recyclerName = remote.recyclerName,
                            location = remote.location,
                            dateRequested = remote.dateRequested,
                            status = normalizedStatus
                        )
                    )
                } else if (
                    existing.status != normalizedStatus ||
                    existing.recyclerName != remote.recyclerName ||
                    existing.location != remote.location
                ) {
                    upgradeRequestDao.updateRequest(
                        existing.copy(
                            recyclerName = remote.recyclerName,
                            location = remote.location,
                            status = normalizedStatus
                        )
                    )
                }

                if (normalizedStatus == "approved") {
                    applyApprovalLocally(
                        userId = remote.userId,
                        recyclerName = remote.recyclerName,
                        location = remote.location,
                        recyclerDao = recyclerDao,
                        userDao = userDao
                    )
                }
            }

            upgradeRequestDao.deduplicateRequests()
            Result.success(remoteRequests.size)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync upgrade requests from backend", e)
            Result.failure(Exception(RetrofitClient.describeError(e), e))
        }
    }

    /**
     * Admin action: update request status on backend MongoDB first, then mirror locally.
     */
    suspend fun updateStatus(
        request: UpgradeRequestEntity,
        newStatus: String,
        recyclerDao: RecyclerDao,
        userDao: UserDao
    ): Result<Unit> = syncMutex.withLock {
        return try {
            val requestKey = "${request.userId}_${request.dateRequested}"
            RetrofitClient.api.updateUpgradeRequestStatus(
                requestId = requestKey,
                status = StatusUpdate(newStatus.uppercase())
            )

            val normalized = newStatus.lowercase()
            upgradeRequestDao.updateRequestStatus(request.id, normalized)

            if (normalized == "approved") {
                applyApprovalLocally(
                    userId = request.userId,
                    recyclerName = request.recyclerName,
                    location = request.location,
                    recyclerDao = recyclerDao,
                    userDao = userDao
                )
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update upgrade request status on backend", e)
            Result.failure(Exception(RetrofitClient.describeError(e), e))
        }
    }

    private suspend fun applyApprovalLocally(
        userId: String,
        recyclerName: String,
        location: String,
        recyclerDao: RecyclerDao?,
        userDao: UserDao?
    ) {
        val facilityName = recyclerName.trim()
        val facilityLocation = location.trim().ifEmpty { "Local Area" }
        if (recyclerDao != null && facilityName.isNotEmpty()) {
            val existingRecycler = recyclerDao.getRecyclerByNameOnce(facilityName)
            if (existingRecycler == null) {
                recyclerDao.insertRecycler(
                    RecyclerEntity(
                        name = facilityName,
                        location = facilityLocation,
                        latitude = 20.5937,
                        longitude = 78.9629,
                        materials = "PCB, Battery, Mobile, Cables",
                        pricePerKg = 500,
                        authorized = true
                    )
                )
            }
        }

        if (userDao != null) {
            val existingUser = userDao.getUserSync(userId)
            if (existingUser != null && !existingUser.role.equals("admin", ignoreCase = true) && existingUser.authProvider != "demo") {
                if (!existingUser.role.equals("recycler", ignoreCase = true)) {
                    userDao.updateUser(
                        existingUser.copy(
                            role = "recycler",
                            displayName = facilityName.ifEmpty { existingUser.displayName }
                        )
                    )
                }
            }
        }
    }
}

