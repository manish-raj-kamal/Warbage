package com.warbage.recycling.data.repository

import com.warbage.recycling.data.dao.UserDao
import com.warbage.recycling.data.entity.UserEntity
import kotlinx.coroutines.flow.Flow

class UserRepository(private val userDao: UserDao) {

    fun getUser(uid: String): Flow<UserEntity?> = userDao.getUser(uid)

    suspend fun getUserSync(uid: String): UserEntity? = userDao.getUserSync(uid)

    suspend fun getUserByEmail(email: String): UserEntity? = userDao.getUserByEmail(email)

    fun getLastActiveUser(): Flow<UserEntity?> = userDao.getLastActiveUser()

    suspend fun getLastActiveUserSync(): UserEntity? = userDao.getLastActiveUserSync()

    suspend fun saveUser(user: UserEntity) = userDao.insertUser(user)

    suspend fun updateUser(user: UserEntity) = userDao.updateUser(user)

    suspend fun deleteUserByUid(uid: String) = userDao.deleteUserByUid(uid)

    suspend fun clearUser() = userDao.clearUsers()
}

