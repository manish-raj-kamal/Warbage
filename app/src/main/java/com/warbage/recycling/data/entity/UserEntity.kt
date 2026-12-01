package com.warbage.recycling.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey
    val uid: String,
    val email: String,
    val displayName: String,
    val role: String, // "collector", "recycler", or "admin"
    val phoneNumber: String = "",
    val photoUrl: String = "",
    val authProvider: String = "email", // "email", "google", "demo", "admin"
    val status: String = "active", // "active" or "suspended"
    val createdAt: Long = System.currentTimeMillis(),
    val isPendingDeletion: Boolean = false,
    val deletionRequestedAt: Long = 0L
)

