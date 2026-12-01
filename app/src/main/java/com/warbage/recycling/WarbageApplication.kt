package com.warbage.recycling

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.warbage.recycling.auth.AuthManager
import com.warbage.recycling.data.WarbageDatabase
import com.warbage.recycling.data.repository.UserRepository
import com.warbage.recycling.util.NotificationHelper
import com.warbage.recycling.worker.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class WarbageApplication : Application() {

    lateinit var database: WarbageDatabase
        private set

    lateinit var userRepository: UserRepository
        private set

    lateinit var authManager: AuthManager
        private set

    override fun onCreate() {
        super.onCreate()

        // Initialize database (triggers prepopulation on first launch)
        database = WarbageDatabase.getDatabase(this)
        userRepository = UserRepository(database.userDao())
        authManager = AuthManager(
            userRepository = userRepository,
            upgradeRequestDao = database.upgradeRequestDao(),
            context = applicationContext
        )

        // Restore network session token (admin/demo) if a session is cached
        CoroutineScope(Dispatchers.IO).launch {
            authManager.restoreNetworkSession(userRepository.getLastActiveUserSync())
        }

        // Create notification channel
        NotificationHelper.createNotificationChannel(this)

        // Schedule periodic sync with WorkManager
        scheduleSyncWork()
    }

    private fun scheduleSyncWork() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val syncRequest = PeriodicWorkRequestBuilder<SyncWorker>(
            repeatInterval = 1,
            repeatIntervalTimeUnit = TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            SyncWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            syncRequest
        )

        // Also run an immediate one-time sync on launch if network is connected
        val immediateSync = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueue(immediateSync)
    }
}
