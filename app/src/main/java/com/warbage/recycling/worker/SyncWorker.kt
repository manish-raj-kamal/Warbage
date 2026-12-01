package com.warbage.recycling.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import com.warbage.recycling.data.WarbageDatabase
import com.warbage.recycling.data.repository.MaterialRepository
import com.warbage.recycling.data.repository.RecyclerRepository
import com.warbage.recycling.data.repository.RequestRepository
import com.warbage.recycling.data.repository.UpgradeRequestRepository
import com.warbage.recycling.data.repository.UserRepository
import com.warbage.recycling.network.RetrofitClient

/**
 * SyncWorker — Background sync using WorkManager.
 *
 * Ensures all lots, requests, materials, and transactions are synchronized with
 * the secured cloud backend database.
 */
class SyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val TAG = "SyncWorker"
        const val WORK_NAME = "warbage_sync"
    }

    override suspend fun doWork(): Result {
        Log.d(TAG, "SyncWorker started — synchronizing lots, requests, materials, and prices...")

        return try {
            val database = WarbageDatabase.getDatabase(applicationContext)

            val activeUser = UserRepository(database.userDao()).getLastActiveUserSync()
            val claimsAdmin = activeUser != null && (
                activeUser.authProvider == "admin" ||
                    activeUser.role.equals("admin", ignoreCase = true) ||
                    activeUser.uid == "admin_id"
                )
            if (claimsAdmin) {
                RetrofitClient.demoUserId = null
                val valid = activeUser?.uid == "admin_id" &&
                    activeUser.authProvider == "admin" &&
                    activeUser.role.equals("admin", ignoreCase = true) &&
                    RetrofitClient.restoreAdminSession(applicationContext)
                if (!valid) {
                    RetrofitClient.clearAdminSession(applicationContext)
                }
            } else {
                RetrofitClient.clearAdminSession(applicationContext)
                RetrofitClient.demoUserId = if (
                    activeUser?.authProvider == "demo" &&
                    (activeUser.uid == "demo_collector_id" || activeUser.uid == "demo_recycler_id")
                ) {
                    activeUser.uid
                } else {
                    null
                }
            }

            val isAuthenticated = activeUser != null || try {
                FirebaseAuth.getInstance().currentUser != null
            } catch (_: Exception) {
                false
            }
            val isAdmin = claimsAdmin && RetrofitClient.hasValidAdminToken()

            // 1. Sync Public Catalog & Prices with Backend
            val materialRepo = MaterialRepository(database.materialDao())
            materialRepo.syncWithBackend()

            try {
                val prices = RetrofitClient.api.getPrices()
                Log.d(TAG, "Synchronized ${prices.size} price records from backend")
            } catch (e: Exception) {
                Log.w(TAG, "Price board sync notice: ${e.message}")
            }

            if (!isAuthenticated || (claimsAdmin && !isAdmin)) {
                Log.d(TAG, "SyncWorker completed public sync (no active authorized user session)")
                return Result.success()
            }

            val recyclerRepo = RecyclerRepository(database.recyclerDao())
            recyclerRepo.syncWithBackend()

            val upgradeRepo = UpgradeRequestRepository(database.upgradeRequestDao())
            upgradeRepo.syncWithBackend(
                localUser = activeUser,
                recyclerDao = database.recyclerDao(),
                userDao = database.userDao()
            )

            // Admin accounts only manage upgrade requests and directory data;
            // skip uploading collector lots/requests or querying personal transactions as admin_id.
            if (isAdmin) {
                Log.d(TAG, "SyncWorker completed admin sync successfully")
                return Result.success()
            }

            // 2. Sync Lots & Requests bidirectionally for active collector/recycler
            val requestRepo = RequestRepository(
                requestDao = database.requestDao(),
                lotDao = database.lotDao(),
                recyclerDao = database.recyclerDao()
            )
            val syncResult = requestRepo.syncWithBackend(localUser = activeUser)
            syncResult.onSuccess { count ->
                Log.d(TAG, "Synchronized $count pickup requests and lots with backend")
            }.onFailure { err ->
                Log.w(TAG, "Request/lot sync notice: ${err.message}")
            }

            // 3. Fetch User's Transactions from Backend
            try {
                val transactions = RetrofitClient.api.getTransactions()
                Log.d(TAG, "Fetched ${transactions.size} transactions from backend")
            } catch (e: Exception) {
                Log.w(TAG, "Transaction query notice: ${e.message}")
            }

            Log.d(TAG, "SyncWorker completed successfully")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "SyncWorker failed", e)
            Result.retry()
        }
    }
}
