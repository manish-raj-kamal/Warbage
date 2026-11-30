package com.warbage.recycling.data.repository

import android.util.Log
import com.warbage.recycling.data.dao.RecyclerDao
import com.warbage.recycling.data.entity.RecyclerEntity
import com.warbage.recycling.network.RetrofitClient
import kotlinx.coroutines.flow.Flow

class RecyclerRepository(private val recyclerDao: RecyclerDao) {

    fun getAllRecyclers(): Flow<List<RecyclerEntity>> = recyclerDao.getAllRecyclers()

    suspend fun getAllRecyclersOnce(): List<RecyclerEntity> = recyclerDao.getAllRecyclersOnce()

    fun getRecyclerById(id: Int): Flow<RecyclerEntity?> = recyclerDao.getRecyclerById(id)

    suspend fun getRecyclerByIdOnce(id: Int): RecyclerEntity? = recyclerDao.getRecyclerByIdOnce(id)

    suspend fun syncWithBackend() {
        try {
            val remoteRecyclers = RetrofitClient.api.getRecyclers()
            for (remote in remoteRecyclers) {
                val name = remote.name?.trim().orEmpty()
                if (name.isEmpty()) continue
                val existing = recyclerDao.getRecyclerByNameOnce(name)
                if (existing == null) {
                    recyclerDao.insertRecycler(
                        RecyclerEntity(
                            name = name,
                            location = remote.location?.takeIf { it.isNotBlank() } ?: "India",
                            latitude = remote.latitude ?: 20.5937,
                            longitude = remote.longitude ?: 78.9629,
                            materials = remote.materialsHandled?.takeIf { it.isNotBlank() }
                                ?: "PCB, Battery, Mobile, Cables",
                            pricePerKg = remote.pricePerKg?.toInt()?.takeIf { it > 0 } ?: 500,
                            authorized = remote.authorized ?: true
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w("RecyclerRepository", "Failed to sync recyclers from backend: ${e.message}")
        }
    }
}
