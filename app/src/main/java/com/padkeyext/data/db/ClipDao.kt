package com.padkeyext.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ClipDao {

    @Query("SELECT * FROM clipboard_items ORDER BY isPinned DESC, updatedAt DESC")
    suspend fun getAllClips(): List<ClipEntity>

    @Query("SELECT * FROM clipboard_items ORDER BY isPinned DESC, updatedAt DESC")
    fun observeAllClips(): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clipboard_items WHERE text = :text LIMIT 1")
    suspend fun findByExactText(text: String): ClipEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ClipEntity): Long

    @Update
    suspend fun update(entity: ClipEntity)

    @Query("DELETE FROM clipboard_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE clipboard_items SET isPinned = :pinned, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean, updatedAt: Long)

    @Query("UPDATE clipboard_items SET text = :text, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateTextById(id: Long, text: String, updatedAt: Long)

    @Query("UPDATE clipboard_items SET useCount = useCount + 1, lastUsedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun recordUse(id: Long, now: Long)

    @Query("DELETE FROM clipboard_items WHERE isPinned = 0")
    suspend fun clearNonPinned()

    @Query("SELECT COUNT(*) FROM clipboard_items WHERE isPinned = 0")
    suspend fun countNonPinned(): Int

    @Query(
        "DELETE FROM clipboard_items WHERE id IN (" +
            "SELECT id FROM clipboard_items WHERE isPinned = 0 " +
            "ORDER BY useCount ASC, updatedAt ASC LIMIT :limitToDelete" +
            ")"
    )
    suspend fun deleteLowestValueOverflow(limitToDelete: Int)
}
