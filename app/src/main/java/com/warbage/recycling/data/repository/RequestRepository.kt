package com.warbage.recycling.data.repository

import android.util.Log
import com.warbage.recycling.data.dao.LotDao
import com.warbage.recycling.data.dao.RecyclerDao
import com.warbage.recycling.data.dao.RequestDao
import com.warbage.recycling.data.entity.LotEntity
import com.warbage.recycling.data.entity.RequestEntity
import com.warbage.recycling.data.entity.UserEntity
import com.warbage.recycling.network.BackendLot
import com.warbage.recycling.network.BackendRequest
import com.warbage.recycling.network.RetrofitClient
import com.warbage.recycling.network.StatusUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class RequestRepository(
    private val requestDao: RequestDao,
    private val lotDao: LotDao? = null,
    private val recyclerDao: RecyclerDao? = null
) {
    companion object {
        private const val TAG = "RequestRepository"
        private val syncMutex = Mutex()

        private fun parseIsoTimestamp(raw: String?): Long {
            if (raw.isNullOrBlank()) return System.currentTimeMillis()
            raw.toLongOrNull()?.let { return it }
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'"
            )
            for (pattern in patterns) {
                try {
                    val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    sdf.parse(raw)?.time?.let { return it }
                } catch (_: Exception) {}
            }
            return System.currentTimeMillis()
        }
    }

    fun getAllRequests(): Flow<List<RequestEntity>> = requestDao.getAllRequests()

    fun getPendingRequests(): Flow<List<RequestEntity>> = requestDao.getPendingRequests()

    fun getRequestById(id: Int): Flow<RequestEntity?> = requestDao.getRequestById(id)

    suspend fun getRequestByIdOnce(id: Int): RequestEntity? = requestDao.getRequestByIdOnce(id)

    suspend fun insert(request: RequestEntity): Long {
        val id = requestDao.insert(request)
        syncRequestToBackend(request)
        return id
    }

    suspend fun syncRequestToBackend(request: RequestEntity) {
        try {
            val linkedLot = lotDao?.getLotByIdOnce(request.lotId)
            val backendReq = BackendRequest(
                requestId = request.requestId,
                lotId = linkedLot?.lotId ?: request.lotId.toString(),
                collectorId = request.userId,
                collectorName = request.collectorName,
                collectorPhone = request.collectorPhone,
                recyclerId = request.recyclerId.toString(),
                recyclerName = request.recyclerName,
                recyclerLocation = request.recyclerLocation,
                pricePerKg = request.pricePerKg,
                status = request.status.uppercase()
            )
            RetrofitClient.api.createRequest(backendReq)
            Log.d(TAG, "Successfully synced request ${request.requestId} to backend")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync request ${request.requestId} to backend", e)
        }
    }

    suspend fun syncWithBackend(localUser: UserEntity? = null): Result<Int> = syncMutex.withLock {
        return try {
            recyclerDao?.let { RecyclerRepository(it).syncWithBackend() }

            if (localUser != null && !localUser.role.equals("admin", ignoreCase = true)) {
                lotDao?.getLotsByUserOnce(localUser.uid)?.forEach { lot ->
                    try {
                        RetrofitClient.api.createLot(
                            BackendLot(
                                lotId = lot.lotId,
                                collectorId = lot.userId,
                                collectorName = lot.collectorName,
                                collectorEmail = lot.collectorEmail,
                                collectorPhone = lot.collectorPhone,
                                recyclerId = lot.recyclerId,
                                recyclerName = lot.recyclerName,
                                recyclerLocation = lot.recyclerLocation,
                                recyclerPricePerKg = lot.recyclerPricePerKg,
                                materialId = lot.materialId,
                                weight = lot.weight,
                                estimatedMinValue = lot.estimatedMinValue,
                                estimatedMaxValue = lot.estimatedMaxValue,
                                description = lot.description,
                                status = lot.status.uppercase()
                            )
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Push lot failed for ${lot.lotId}: ${e.message}")
                    }
                }

                requestDao.getRequestsByUserOnce(localUser.uid).forEach { req ->
                    try {
                        val linkedLot = lotDao?.getLotByIdOnce(req.lotId)
                        RetrofitClient.api.createRequest(
                            BackendRequest(
                                requestId = req.requestId,
                                lotId = linkedLot?.lotId ?: req.lotId.toString(),
                                collectorId = req.userId,
                                collectorName = req.collectorName,
                                collectorPhone = req.collectorPhone,
                                recyclerId = req.recyclerId.toString(),
                                recyclerName = req.recyclerName,
                                recyclerLocation = req.recyclerLocation,
                                pricePerKg = req.pricePerKg,
                                status = req.status.uppercase()
                            )
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Push request failed for ${req.requestId}: ${e.message}")
                    }
                }
            }

            if (lotDao != null) {
                val remoteLots = RetrofitClient.api.getLots()
                for (remote in remoteLots) {
                    val existingLot = lotDao.getLotByLotIdOnce(remote.lotId)
                    val normalizedStatus = remote.status.lowercase()
                    if (existingLot == null) {
                        lotDao.insert(
                            LotEntity(
                                userId = remote.collectorId,
                                lotId = remote.lotId,
                                materialId = remote.materialId,
                                weight = remote.weight,
                                estimatedMinValue = remote.estimatedMinValue,
                                estimatedMaxValue = remote.estimatedMaxValue,
                                description = remote.description,
                                dateCreated = parseIsoTimestamp(remote.dateCreated),
                                status = normalizedStatus,
                                collectorName = remote.collectorName.orEmpty(),
                                collectorEmail = remote.collectorEmail.orEmpty(),
                                collectorPhone = remote.collectorPhone.orEmpty(),
                                recyclerId = remote.recyclerId.orEmpty(),
                                recyclerName = remote.recyclerName.orEmpty(),
                                recyclerLocation = remote.recyclerLocation.orEmpty(),
                                recyclerPricePerKg = remote.recyclerPricePerKg ?: 0.0
                            )
                        )
                    } else {
                        val updatedLot = existingLot.copy(
                            status = normalizedStatus,
                            collectorName = remote.collectorName?.takeIf { it.isNotBlank() } ?: existingLot.collectorName,
                            collectorEmail = remote.collectorEmail?.takeIf { it.isNotBlank() } ?: existingLot.collectorEmail,
                            collectorPhone = remote.collectorPhone?.takeIf { it.isNotBlank() } ?: existingLot.collectorPhone,
                            recyclerId = remote.recyclerId?.takeIf { it.isNotBlank() } ?: existingLot.recyclerId,
                            recyclerName = remote.recyclerName?.takeIf { it.isNotBlank() } ?: existingLot.recyclerName,
                            recyclerLocation = remote.recyclerLocation?.takeIf { it.isNotBlank() } ?: existingLot.recyclerLocation,
                            recyclerPricePerKg = remote.recyclerPricePerKg ?: existingLot.recyclerPricePerKg
                        )
                        if (updatedLot != existingLot) {
                            lotDao.update(updatedLot)
                        }
                    }
                }
                lotDao.deduplicateLots()
            }

            val fallbackFacilityId = if (localUser?.role.equals("recycler", ignoreCase = true)) {
                recyclerDao?.getRecyclerByNameOnce(localUser!!.displayName)?.id
            } else {
                null
            }

            val remoteRequests = RetrofitClient.api.getRequests()
            for (remote in remoteRequests) {
                val resolvedLotId = lotDao?.getLotByLotIdOnce(remote.lotId)?.id
                    ?: remote.lotId.toIntOrNull()?.let { lotDao?.getLotByIdOnce(it)?.id }
                    ?: 0
                val resolvedRecyclerId = remote.recyclerName?.takeIf { it.isNotBlank() }
                    ?.let { recyclerDao?.getRecyclerByNameOnce(it)?.id }
                    ?: fallbackFacilityId
                    ?: remote.recyclerId.toIntOrNull()
                    ?: 0

                val normalizedStatus = remote.status.lowercase()
                val existingReq = requestDao.getRequestByRequestIdOnce(remote.requestId)
                if (existingReq == null) {
                    requestDao.insert(
                        RequestEntity(
                            userId = remote.collectorId.orEmpty(),
                            requestId = remote.requestId,
                            lotId = resolvedLotId,
                            recyclerId = resolvedRecyclerId,
                            dateCreated = parseIsoTimestamp(remote.dateCreated),
                            status = normalizedStatus,
                            collectorName = remote.collectorName.orEmpty(),
                            collectorPhone = remote.collectorPhone.orEmpty(),
                            recyclerName = remote.recyclerName.orEmpty(),
                            recyclerLocation = remote.recyclerLocation.orEmpty(),
                            pricePerKg = remote.pricePerKg ?: 0.0
                        )
                    )
                } else {
                    val updatedReq = existingReq.copy(
                        userId = remote.collectorId?.takeIf { it.isNotBlank() } ?: existingReq.userId,
                        lotId = if (resolvedLotId > 0) resolvedLotId else existingReq.lotId,
                        recyclerId = if (resolvedRecyclerId > 0) resolvedRecyclerId else existingReq.recyclerId,
                        status = normalizedStatus,
                        collectorName = remote.collectorName?.takeIf { it.isNotBlank() } ?: existingReq.collectorName,
                        collectorPhone = remote.collectorPhone?.takeIf { it.isNotBlank() } ?: existingReq.collectorPhone,
                        recyclerName = remote.recyclerName?.takeIf { it.isNotBlank() } ?: existingReq.recyclerName,
                        recyclerLocation = remote.recyclerLocation?.takeIf { it.isNotBlank() } ?: existingReq.recyclerLocation,
                        pricePerKg = remote.pricePerKg?.takeIf { it > 0.0 } ?: existingReq.pricePerKg
                    )
                    if (updatedReq != existingReq) {
                        requestDao.update(updatedReq)
                    }
                }
            }
            requestDao.deduplicateRequests()

            Result.success(remoteRequests.size)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync requests from backend", e)
            Result.failure(Exception(RetrofitClient.describeError(e), e))
        }
    }

    suspend fun updateStatus(id: Int, status: String) {
        requestDao.updateStatus(id, status)
        try {
            val req = requestDao.getRequestByIdOnce(id)
            if (req != null) {
                RetrofitClient.api.updateRequestStatus(req.requestId, StatusUpdate(status.uppercase()))
                Log.d(TAG, "Synced request status ${req.requestId} -> $status to backend")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync request status update to backend", e)
        }
    }

    suspend fun getNextRequestNumber(): Int = requestDao.getRequestCount() + 1
}
