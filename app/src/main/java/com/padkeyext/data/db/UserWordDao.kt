package com.padkeyext.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UserWordDao {

    @Query("SELECT * FROM user_words ORDER BY isCustom DESC, useCount DESC, weight DESC")
    suspend fun getAllWords(): List<UserWordEntity>

    @Query("SELECT * FROM user_words ORDER BY isCustom DESC, useCount DESC, weight DESC")
    fun observeAllWords(): Flow<List<UserWordEntity>>

    @Query("SELECT * FROM user_words WHERE isCustom = 1 ORDER BY id DESC")
    fun observeCustomWords(): Flow<List<UserWordEntity>>

    @Query("SELECT * FROM user_words WHERE isCustom = 0 ORDER BY useCount DESC, weight DESC, id DESC")
    fun observeLearnedWords(): Flow<List<UserWordEntity>>

    @Query("SELECT * FROM user_words WHERE code = :code AND word = :word LIMIT 1")
    suspend fun findExact(code: String, word: String): UserWordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserWordEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<UserWordEntity>)

    @Query("DELETE FROM user_words WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM user_words WHERE code = :code AND word = :word")
    suspend fun deleteExact(code: String, word: String)

    @Query("DELETE FROM user_words WHERE word = :word AND isCustom = 0")
    suspend fun deleteLearnedByWord(word: String)

    @Query("DELETE FROM user_words WHERE isCustom = 1")
    suspend fun clearCustomWords()

    @Query("DELETE FROM user_words WHERE isCustom = 0")
    suspend fun clearLearnedWords()
}
