package com.warbage.recycling.network

import android.content.Context
import com.warbage.recycling.BuildConfig
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import org.json.JSONObject
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object RetrofitClient {
    private const val BASE_URL = "https://warbage.vercel.app/"
    private const val APP_KEY = "warbage-android-v1"
    private const val ADMIN_PREFS = "warbage_admin_session"
    private const val KEY_ADMIN_TOKEN = "admin_token"
    private const val KEY_ADMIN_EXPIRES_AT = "admin_expires_at"

    /**
     * Stored demo user identifier if user is in demo mode (no Firebase session).
     */
    @Volatile
    var demoUserId: String? = null

    /**
     * Server-issued HMAC admin session token (never hardcoded in APK).
     */
    @Volatile
    var adminToken: String? = null

    @Volatile
    var adminTokenExpiresAt: Long = 0L

    fun hasValidAdminToken(): Boolean {
        val token = adminToken ?: return false
        if (token.isBlank()) return false
        val exp = adminTokenExpiresAt
        return exp == 0L || exp > System.currentTimeMillis()
    }

    fun saveAdminSession(context: Context?, token: String, expiresAt: Long) {
        adminToken = token
        adminTokenExpiresAt = expiresAt
        demoUserId = null
        context?.applicationContext
            ?.getSharedPreferences(ADMIN_PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_ADMIN_TOKEN, token)
            ?.putLong(KEY_ADMIN_EXPIRES_AT, expiresAt)
            ?.apply()
    }

    fun restoreAdminSession(context: Context?): Boolean {
        if (hasValidAdminToken()) return true
        val prefs = context?.applicationContext?.getSharedPreferences(ADMIN_PREFS, Context.MODE_PRIVATE)
            ?: return false
        val token = prefs.getString(KEY_ADMIN_TOKEN, null)
        val expiresAt = prefs.getLong(KEY_ADMIN_EXPIRES_AT, 0L)
        if (!token.isNullOrBlank() && (expiresAt == 0L || expiresAt > System.currentTimeMillis())) {
            adminToken = token
            adminTokenExpiresAt = expiresAt
            demoUserId = null
            return true
        }
        clearAdminSession(context)
        return false
    }

    fun clearAdminSession(context: Context? = null) {
        adminToken = null
        adminTokenExpiresAt = 0L
        context?.applicationContext
            ?.getSharedPreferences(ADMIN_PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.clear()
            ?.apply()
    }

    private val authInterceptor = Interceptor { chain ->
        val original = chain.request()
        val requestBuilder = original.newBuilder()
            .header("X-App-Key", APP_KEY)
            .header("Accept", "application/json")

        val activeAdminToken = if (hasValidAdminToken()) adminToken else null
        if (!activeAdminToken.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer $activeAdminToken")
        } else {
            // 1. Check Firebase Auth current user
            val currentUser = try {
                FirebaseAuth.getInstance().currentUser
            } catch (_: Exception) {
                null
            }

            if (currentUser != null) {
                try {
                    val tokenResult = Tasks.await(currentUser.getIdToken(false), 5, TimeUnit.SECONDS)
                    val idToken = tokenResult?.token
                    if (!idToken.isNullOrBlank()) {
                        requestBuilder.header("Authorization", "Bearer $idToken")
                    }
                } catch (e: Exception) {
                    // If token fetch times out, continue with App-Key
                    if (BuildConfig.DEBUG) {
                        android.util.Log.w("RetrofitClient", "Failed to retrieve Firebase ID token", e)
                    }
                }
            } else if (!demoUserId.isNullOrBlank()) {
                requestBuilder.header("Authorization", "Bearer demo:$demoUserId")
            }
        }

        chain.proceed(requestBuilder.build())
    }

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        level = if (BuildConfig.DEBUG) {
            HttpLoggingInterceptor.Level.BODY
        } else {
            HttpLoggingInterceptor.Level.NONE
        }
    }

    private val client = OkHttpClient.Builder()
        .addInterceptor(authInterceptor)
        .addInterceptor(loggingInterceptor)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val api: WarbageApiService by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(WarbageApiService::class.java)
    }

    /**
     * Format network and Retrofit HTTP exceptions with server JSON error text when available.
     */
    fun describeError(e: Throwable): String {
        if (e is HttpException) {
            val rawBody = try {
                e.response()?.errorBody()?.string()
            } catch (_: Exception) {
                null
            }
            val parsed = if (!rawBody.isNullOrBlank()) {
                try {
                    JSONObject(rawBody).optString("error").takeIf { it.isNotBlank() }
                } catch (_: Exception) {
                    null
                }
            } else null
            return if (parsed != null) "HTTP ${e.code()}: $parsed" else "HTTP ${e.code()}"
        }
        return e.localizedMessage ?: e.javaClass.simpleName
    }
}
