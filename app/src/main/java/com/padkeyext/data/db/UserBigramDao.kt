package com.padkeyext.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface UserBigramDao {
    @Query("SELECT * FROM user_bigrams ORDER BY lastUsedAt DESC LIMIT 512")
    suspend fun getRecentBigrams(): List<UserBigramEntity>

    @Query("SELECT * FROM user_bigrams WHERE prevWord = :prev AND nextWord = :next LIMIT 1")
    suspend fun findExact(prev: String, next: String): UserBigramEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserBigramEntity): Long

    @Query("DELETE FROM user_bigrams WHERE id NOT IN (SELECT id FROM user_bigrams ORDER BY lastUsedAt DESC LIMIT 512)")
    suspend fun trimToLimit()

    @Query("DELETE FROM user_bigrams")
    suspend fun clearAll()
}
