package com.warbage.recycling.auth

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.warbage.recycling.data.dao.UpgradeRequestDao
import com.warbage.recycling.data.entity.UpgradeRequestEntity
import com.warbage.recycling.data.entity.UserEntity
import com.warbage.recycling.data.repository.UserRepository
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await
import java.util.UUID
import com.warbage.recycling.network.AdminLoginRequest
import com.warbage.recycling.network.RetrofitClient
import com.warbage.recycling.network.BackendUser
import retrofit2.HttpException

class EmailNotVerifiedException(
    val email: String,
    message: String = "Please verify your email address before logging in."
) : Exception(message)

class AuthManager(
    private val userRepository: UserRepository,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val upgradeRequestDao: UpgradeRequestDao? = null,
    private val context: Context? = null
) {
    private fun sanitizeNonAdminRole(role: String?): String {
        return if (role.equals("recycler", ignoreCase = true)) "recycler" else "collector"
    }

    private fun checkSuspensionError(err: Throwable) {
        if (err is HttpException && err.code() == 403) {
            val detail = RetrofitClient.describeError(err)
            if (detail.contains("suspended", ignoreCase = true)) {
                throw Exception("Your account has been suspended by an administrator.")
            }
        }
    }

    fun hasValidAdminSession(user: UserEntity?): Boolean {
        return user != null &&
            user.uid == "admin_id" &&
            user.role.equals("admin", ignoreCase = true) &&
            user.authProvider == "admin" &&
            RetrofitClient.hasValidAdminToken()
    }
    val currentDbUser: Flow<UserEntity?> = userRepository.getLastActiveUser()

    val currentFirebaseUser: FirebaseUser?
        get() = auth.currentUser

    fun isUserLoggedIn(): Boolean {
        return auth.currentUser != null
    }

    /**
     * Sign in with Email and Password using Firebase Auth, then cache user in Room DB.
     * Enforces that the user's email must be verified before allowing access.
     */
    suspend fun loginWithEmail(email: String, password: String): Result<UserEntity> {
        return try {
            val trimmedEmail = email.trim()
            val existingByEmail = userRepository.getUserByEmail(trimmedEmail)

            val authResult = try {
                auth.signInWithEmailAndPassword(trimmedEmail, password).await()
            } catch (e: Exception) {
                if (existingByEmail?.authProvider == "google") {
                    throw Exception("This account was created via Google Sign-In. Please sign in with Google or use 'Forgot Password' to set an email password.")
                } else {
                    throw e
                }
            }

            val firebaseUser = authResult.user ?: throw Exception("User authentication failed.")

            // Refresh user state from Firebase to get latest verification status
            try {
                firebaseUser.reload().await()
            } catch (_: Exception) {}

            // Require email verification
            if (!firebaseUser.isEmailVerified) {
                userRepository.clearUser()
                throw EmailNotVerifiedException(
                    email = firebaseUser.email ?: trimmedEmail,
                    message = "Please verify your email address before logging in. We've sent a verification link to ${firebaseUser.email ?: trimmedEmail}."
                )
            }

            // Check if user already exists locally, in MongoDB, or has an approved upgrade request
            RetrofitClient.clearAdminSession(context)
            RetrofitClient.demoUserId = null
            val existing = userRepository.getUserSync(firebaseUser.uid) ?: existingByEmail
            var remoteUser: BackendUser? = null
            try {
                remoteUser = RetrofitClient.api.getUser(firebaseUser.uid).firstOrNull()
            } catch (e: Exception) {
                try {
                    checkSuspensionError(e)
                } catch (suspendedEx: Exception) {
                    try { auth.signOut() } catch (_: Exception) {}
                    userRepository.clearUser()
                    throw suspendedEx
                }
            }
            if (remoteUser?.status.equals("SUSPENDED", ignoreCase = true)) {
                try { auth.signOut() } catch (_: Exception) {}
                userRepository.clearUser()
                throw Exception("Your account has been suspended by an administrator.")
            }
            val approvedUpgrade = resolveApprovedUpgrade(firebaseUser.uid)

            val role = when {
                remoteUser?.role?.equals("RECYCLER", ignoreCase = true) == true -> "recycler"
                remoteUser?.role?.equals("COLLECTOR", ignoreCase = true) == true -> "collector"
                approvedUpgrade != null -> "recycler"
                else -> sanitizeNonAdminRole(existing?.role)
            }
            val resolvedDisplayName = approvedUpgrade?.recyclerName?.takeIf { it.isNotBlank() }
                ?: remoteUser?.name?.takeIf { it.isNotBlank() && role == "recycler" }
                ?: firebaseUser.displayName
                ?: existing?.displayName
                ?: email.substringBefore("@")

            val userEntity = UserEntity(
                uid = firebaseUser.uid,
                email = firebaseUser.email ?: email,
                displayName = resolvedDisplayName,
                role = role,
                phoneNumber = firebaseUser.phoneNumber ?: existing?.phoneNumber ?: "",
                photoUrl = firebaseUser.photoUrl?.toString() ?: existing?.photoUrl ?: "",
                authProvider = existing?.authProvider ?: "email"
            )

            restoreNetworkSession(userEntity)
            userRepository.saveUser(userEntity)
            Result.success(userEntity)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Create user with Email and Password using Firebase Auth, set display name, and send verification email.
     * Does NOT save user in local DB yet; the user must verify their email first.
     */
    suspend fun signupWithEmail(
        email: String,
        password: String,
        displayName: String,
        role: String
    ): Result<UserEntity> {
        return try {
            val trimmedEmail = email.trim()
            
            // Check if account already exists locally
            val existingUser = userRepository.getUserByEmail(trimmedEmail)
            if (existingUser != null) {
                if (existingUser.authProvider == "google") {
                    throw Exception("An account with this email already exists via Google Sign-In. Please sign in with Google or reset your password.")
                } else {
                    throw Exception("An account with this email address already exists. Please log in using your password.")
                }
            }

            val authResult = try {
                auth.createUserWithEmailAndPassword(trimmedEmail, password).await()
            } catch (e: Exception) {
                if (e.message?.contains("already in use", ignoreCase = true) == true ||
                    e is com.google.firebase.auth.FirebaseAuthUserCollisionException
                ) {
                    throw Exception("An account with this email address already exists. Please log in instead.")
                } else {
                    throw e
                }
            }

            val firebaseUser = authResult.user ?: throw Exception("User registration failed.")

            // Update Firebase Profile display name
            try {
                val profileUpdates = UserProfileChangeRequest.Builder()
                    .setDisplayName(displayName)
                    .build()
                firebaseUser.updateProfile(profileUpdates).await()
            } catch (_: Exception) {}

            // Send Verification Email
            firebaseUser.sendEmailVerification().await()

            // Do not save to local DB or backend yet; user is unverified
            val safeRole = sanitizeNonAdminRole(role)
            val pendingUser = UserEntity(
                uid = firebaseUser.uid,
                email = firebaseUser.email ?: trimmedEmail,
                displayName = displayName,
                role = safeRole,
                phoneNumber = "",
                photoUrl = "",
                authProvider = "email"
            )

            Result.success(pendingUser)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Check if the currently authenticated Firebase user has verified their email.
     * If verified, save user to local Room DB, sync to backend MongoDB, and activate session.
     */
    suspend fun verifyEmailAndActivate(displayName: String, role: String): Result<UserEntity> {
        return try {
            val fbUser = auth.currentUser ?: throw Exception("No active session found. Please sign in.")
            fbUser.reload().await()
            if (!fbUser.isEmailVerified) {
                return Result.failure(Exception("Your email has not been verified yet. Please click the verification link in your email and tap this button again."))
            }

            val safeRole = sanitizeNonAdminRole(role)
            val userEntity = UserEntity(
                uid = fbUser.uid,
                email = fbUser.email ?: "",
                displayName = if (displayName.isNotBlank()) displayName else (fbUser.displayName ?: fbUser.email?.substringBefore("@") ?: "User"),
                role = safeRole,
                phoneNumber = fbUser.phoneNumber ?: "",
                photoUrl = fbUser.photoUrl?.toString() ?: "",
                authProvider = "email"
            )

            userRepository.saveUser(userEntity)

            // Sync user to MongoDB Vercel Backend
            try {
                val backendUser = BackendUser(
                    userId = fbUser.uid,
                    name = userEntity.displayName,
                    email = userEntity.email,
                    phone = userEntity.phoneNumber,
                    role = safeRole.uppercase(),
                    authProvider = "email"
                )
                RetrofitClient.api.createUser(backendUser)
            } catch (e: Exception) {
                android.util.Log.e("AuthManager", "Backend sync error during email verification", e)
            }

            Result.success(userEntity)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resend verification email to the current logged-in Firebase user, or by signing in temporarily.
     */
    suspend fun resendVerificationEmail(email: String = "", password: String = ""): Result<Unit> {
        return try {
            var fbUser = auth.currentUser
            if (fbUser == null && email.isNotBlank() && password.isNotBlank()) {
                val authResult = auth.signInWithEmailAndPassword(email.trim(), password).await()
                fbUser = authResult.user
            }
            if (fbUser == null) {
                throw Exception("Unable to resend email. Please try signing in again.")
            }
            fbUser.sendEmailVerification().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Authenticate with Google using Credential Manager API and Firebase GoogleAuthProvider.
     */
    suspend fun signInWithGoogle(
        context: Context,
        webClientId: String = "",
        role: String = "collector"
    ): Result<UserEntity> {
        return try {
            val resolvedWebClientId = if (webClientId.isNotBlank()) {
                webClientId
            } else {
                try {
                    val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
                    if (resId != 0) context.getString(resId) else "28003673307-gno54bgcafonddlgfot5s4kns15of4gk.apps.googleusercontent.com"
                } catch (_: Exception) {
                    "28003673307-gno54bgcafonddlgfot5s4kns15of4gk.apps.googleusercontent.com"
                }
            }

            val activity = generateSequence(context) {
                (it as? android.content.ContextWrapper)?.baseContext
            }.filterIsInstance<android.app.Activity>().firstOrNull() ?: context

            val credentialManager = CredentialManager.create(activity)

            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(resolvedWebClientId)
                .setAutoSelectEnabled(false)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = try {
                credentialManager.getCredential(
                    context = activity,
                    request = request
                )
            } catch (e: NoCredentialException) {
                android.util.Log.w(
                    "AuthManager",
                    "GetGoogleIdOption returned NoCredentialException; falling back to GetSignInWithGoogleOption",
                    e
                )
                val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(resolvedWebClientId)
                    .build()
                val fallbackRequest = GetCredentialRequest.Builder()
                    .addCredentialOption(signInWithGoogleOption)
                    .build()
                credentialManager.getCredential(
                    context = activity,
                    request = fallbackRequest
                )
            }

            val credential = result.credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val idToken = googleIdTokenCredential.idToken

                val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
                val authResult = auth.signInWithCredential(firebaseCredential).await()
                val firebaseUser = authResult.user ?: throw Exception("Google authentication failed.")

                RetrofitClient.clearAdminSession(context)
                RetrofitClient.demoUserId = null
                val existing = userRepository.getUserSync(firebaseUser.uid)
                var remoteUser: BackendUser? = null
                try {
                    remoteUser = RetrofitClient.api.getUser(firebaseUser.uid).firstOrNull()
                } catch (e: Exception) {
                    try {
                        checkSuspensionError(e)
                    } catch (suspendedEx: Exception) {
                        try { auth.signOut() } catch (_: Exception) {}
                        userRepository.clearUser()
                        throw suspendedEx
                    }
                }
                if (remoteUser?.status.equals("SUSPENDED", ignoreCase = true)) {
                    try { auth.signOut() } catch (_: Exception) {}
                    userRepository.clearUser()
                    throw Exception("Your account has been suspended by an administrator.")
                }
                val approvedUpgrade = resolveApprovedUpgrade(firebaseUser.uid)

                val finalRole = when {
                    remoteUser?.role?.equals("RECYCLER", ignoreCase = true) == true -> "recycler"
                    remoteUser?.role?.equals("COLLECTOR", ignoreCase = true) == true -> "collector"
                    approvedUpgrade != null -> "recycler"
                    else -> sanitizeNonAdminRole(existing?.role ?: role)
                }
                val resolvedDisplayName = approvedUpgrade?.recyclerName?.takeIf { it.isNotBlank() }
                    ?: remoteUser?.name?.takeIf { it.isNotBlank() && finalRole == "recycler" }
                    ?: firebaseUser.displayName
                    ?: googleIdTokenCredential.displayName
                    ?: "Google User"

                val userEntity = UserEntity(
                    uid = firebaseUser.uid,
                    email = firebaseUser.email ?: "",
                    displayName = resolvedDisplayName,
                    role = finalRole,
                    phoneNumber = firebaseUser.phoneNumber ?: "",
                    photoUrl = firebaseUser.photoUrl?.toString() ?: googleIdTokenCredential.profilePictureUri?.toString() ?: "",
                    authProvider = "google"
                )

                restoreNetworkSession(userEntity)
                userRepository.saveUser(userEntity)
                
                // Sync to MongoDB Vercel Backend
                try {
                    val backendUser = BackendUser(
                        userId = firebaseUser.uid,
                        name = userEntity.displayName,
                        email = userEntity.email,
                        phone = userEntity.phoneNumber,
                        role = finalRole.uppercase(),
                        authProvider = "google"
                    )
                    android.util.Log.d("AuthManager", "Syncing google user to backend: $backendUser")
                    val response = RetrofitClient.api.createUser(backendUser)
                    android.util.Log.d("AuthManager", "Backend sync successful: $response")
                } catch (e: Exception) {
                    android.util.Log.e("AuthManager", "Backend sync failed", e)
                }
                
                Result.success(userEntity)
            } else {
                Result.failure(Exception("Unsupported credential type received from Google."))
            }
        } catch (e: GetCredentialCancellationException) {
            android.util.Log.d("AuthManager", "Google Sign-In was cancelled by user", e)
            Result.failure(Exception("Google Sign-In was cancelled."))
        } catch (e: NoCredentialException) {
            android.util.Log.e("AuthManager", "No Google credentials available after fallback", e)
            Result.failure(
                Exception("No Google account credentials available. Please ensure a signed-in Google account is active on this device and try again.")
            )
        } catch (e: GetCredentialException) {
            android.util.Log.e("AuthManager", "Credential Manager error: ${e.type} - ${e.errorMessage}", e)
            Result.failure(e)
        } catch (e: Exception) {
            android.util.Log.e("AuthManager", "Google Sign-In failed", e)
            Result.failure(e)
        }
    }

    /**
     * Resolve an approved recycler upgrade request from Room or the remote backend.
     */
    private suspend fun resolveApprovedUpgrade(uid: String): UpgradeRequestEntity? {
        val localApproved = upgradeRequestDao?.getApprovedRequestForUser(uid)
        if (localApproved != null) return localApproved

        return try {
            val remoteApproved = RetrofitClient.api.getUpgradeRequests()
                .firstOrNull {
                    it.userId == uid &&
                        it.status.equals("APPROVED", ignoreCase = true)
                } ?: return null

            val existingReq = upgradeRequestDao?.getByUserAndDate(
                remoteApproved.userId,
                remoteApproved.dateRequested
            )
            if (existingReq == null) {
                upgradeRequestDao?.insertRequest(
                    UpgradeRequestEntity(
                        userId = remoteApproved.userId,
                        recyclerName = remoteApproved.recyclerName,
                        location = remoteApproved.location,
                        dateRequested = remoteApproved.dateRequested,
                        status = "approved"
                    )
                )
            } else if (existingReq.status != "approved") {
                upgradeRequestDao?.updateRequestStatus(existingReq.id, "approved")
            }
            upgradeRequestDao?.getApprovedRequestForUser(uid)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Restore network auth tokens (admin/demo) from a cached Room user session.
     * Any stale or forged admin entry without a valid server-issued session token is purged.
     */
    suspend fun restoreNetworkSession(user: UserEntity?) {
        val claimsAdmin = user != null && (
            user.uid == "admin_id" ||
                user.authProvider == "admin" ||
                user.role.equals("admin", ignoreCase = true)
            )
        if (claimsAdmin) {
            RetrofitClient.demoUserId = null
            val validToken = user?.uid == "admin_id" &&
                user.authProvider == "admin" &&
                user.role.equals("admin", ignoreCase = true) &&
                RetrofitClient.restoreAdminSession(context)
            if (!validToken) {
                RetrofitClient.clearAdminSession(context)
                userRepository.clearUser()
            }
            return
        }

        RetrofitClient.clearAdminSession(context)
        if (user?.authProvider == "demo" && (user.uid == "demo_collector_id" || user.uid == "demo_recycler_id")) {
            RetrofitClient.demoUserId = user.uid
        } else {
            RetrofitClient.demoUserId = null
        }
    }

    /**
     * Authenticate administrator directly against the backend server and store the signed session token.
     */
    suspend fun loginAsAdmin(identifier: String, password: String): Result<UserEntity> {
        return try {
            RetrofitClient.clearAdminSession(context)
            RetrofitClient.demoUserId = null
            try {
                auth.signOut()
            } catch (_: Exception) {}

            val response = RetrofitClient.api.adminLogin(
                AdminLoginRequest(
                    identifier = identifier.trim(),
                    password = password
                )
            )

            if (response.token.isBlank()) {
                throw Exception("Server did not return a valid admin session token.")
            }

            RetrofitClient.saveAdminSession(context, response.token, response.expiresAt)

            val adminUser = UserEntity(
                uid = "admin_id",
                email = response.user.email.ifBlank { "admin@warbage.eco" },
                displayName = response.user.name.ifBlank { "Administrator" },
                role = "admin",
                authProvider = "admin",
                status = "active"
            )
            userRepository.saveUser(adminUser)
            Result.success(adminUser)
        } catch (e: Exception) {
            RetrofitClient.clearAdminSession(context)
            Result.failure(Exception(RetrofitClient.describeError(e), e))
        }
    }

    /**
     * Demo accounts for Google Play testers.
     */
    suspend fun signInAsDemoUser(role: String): Result<UserEntity> {
        return try {
            val isRecycler = role.lowercase() == "recycler"
            val demoId = if (isRecycler) "demo_recycler_id" else "demo_collector_id"
            val email = if (isRecycler) "demo.recycler@warbage.eco" else "demo.collector@warbage.eco"
            val name = if (isRecycler) "Demo Recycler" else "Demo Collector"

            val userEntity = UserEntity(
                uid = demoId,
                email = email,
                displayName = name,
                role = if (isRecycler) "recycler" else "collector",
                authProvider = "demo"
            )
            RetrofitClient.clearAdminSession(context)
            RetrofitClient.demoUserId = demoId
            userRepository.saveUser(userEntity)
            
            // Sync demo user to backend
            try {
                val backendUser = BackendUser(
                    userId = demoId,
                    name = name,
                    email = email,
                    phone = "",
                    role = userEntity.role.uppercase(),
                    authProvider = "demo"
                )
                RetrofitClient.api.createUser(backendUser)
            } catch (e: Exception) {
                android.util.Log.e("AuthManager", "Backend sync failed for demo user", e)
            }
            
            Result.success(userEntity)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Quick Guest / Demo login option for immediate testing even when offline or before Firebase is configured.
     */
    suspend fun signInAsGuest(
        displayName: String = "Eco Collector",
        role: String = "collector"
    ): Result<UserEntity> {
        return signInAsDemoUser(role)
    }

    /**
     * Request Account Deletion with a 7-day grace period.
     */
    suspend fun requestAccountDeletion(uid: String): Result<UserEntity> {
        return try {
            val existing = userRepository.getUserSync(uid) ?: throw Exception("User not found.")
            val updated = existing.copy(
                isPendingDeletion = true,
                deletionRequestedAt = System.currentTimeMillis()
            )
            userRepository.saveUser(updated)
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Cancel pending Account Deletion.
     */
    suspend fun cancelAccountDeletion(uid: String): Result<UserEntity> {
        return try {
            val existing = userRepository.getUserSync(uid) ?: throw Exception("User not found.")
            val updated = existing.copy(
                isPendingDeletion = false,
                deletionRequestedAt = 0L
            )
            userRepository.saveUser(updated)
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Permanently purge user account and all associated data from MongoDB backend, Firebase, and local storage.
     */
    suspend fun permanentlyDeleteAccount(uid: String): Result<Unit> {
        return try {
            // 1. Purge user and unfulfilled lots from Backend MongoDB
            try {
                RetrofitClient.api.deleteUser(uid)
            } catch (e: Exception) {
                android.util.Log.e("AuthManager", "Backend account purge error: ${e.message}")
            }

            // 2. Delete user from Firebase Auth
            currentFirebaseUser?.let { fbUser ->
                if (fbUser.uid == uid) {
                    try {
                        fbUser.delete().await()
                    } catch (e: Exception) {
                        android.util.Log.e("AuthManager", "Firebase Auth account deletion error: ${e.message}")
                    }
                }
            }

            // 3. Clear local session & DB
            logout()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Check if 7 days have passed since deletion request. If so, purge user completely.
     */
    suspend fun checkAndDeleteExpiredAccount(uid: String): Boolean {
        return try {
            val user = userRepository.getUserSync(uid) ?: return false
            if (user.isPendingDeletion && user.deletionRequestedAt > 0) {
                val sevenDaysMs = 7L * 24 * 60 * 60 * 1000
                if (System.currentTimeMillis() - user.deletionRequestedAt >= sevenDaysMs) {
                    permanentlyDeleteAccount(uid)
                    return true
                }
            }
            false
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Update user profile information in local DB and Firebase (if connected).
     */
    suspend fun updateProfile(
        uid: String,
        displayName: String,
        phoneNumber: String,
        role: String
    ): Result<UserEntity> {
        return try {
            val existing = userRepository.getUserSync(uid) ?: throw Exception("User not found.")
            // Never permit local role escalation via profile edits
            val preservedRole = sanitizeNonAdminRole(existing.role)
            val updated = existing.copy(
                displayName = displayName,
                phoneNumber = phoneNumber,
                role = preservedRole
            )

            currentFirebaseUser?.let { fbUser ->
                if (fbUser.uid == uid) {
                    val profileUpdates = UserProfileChangeRequest.Builder()
                        .setDisplayName(displayName)
                        .build()
                    fbUser.updateProfile(profileUpdates).await()
                }
            }

            userRepository.saveUser(updated)
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Send password reset email link via Firebase Auth.
     */
    suspend fun sendPasswordResetEmail(email: String): Result<Unit> {
        return try {
            val trimmedEmail = email.trim()
            if (trimmedEmail.isBlank()) throw Exception("Please enter your email address.")
            auth.sendPasswordResetEmail(trimmedEmail).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Sign out user from Firebase and clear active session.
     */
    suspend fun logout() {
        RetrofitClient.clearAdminSession(context)
        RetrofitClient.demoUserId = null
        try {
            auth.signOut()
        } catch (_: Exception) {}
        userRepository.clearUser()
    }
}

