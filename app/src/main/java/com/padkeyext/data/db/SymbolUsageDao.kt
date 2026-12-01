package com.padkeyext.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface SymbolUsageDao {

    @Query("SELECT * FROM symbol_usage")
    suspend fun getAllUsage(): List<SymbolUsageEntity>

    @Query("SELECT * FROM symbol_usage WHERE symbol = :symbol LIMIT 1")
    suspend fun getBySymbol(symbol: String): SymbolUsageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SymbolUsageEntity)
}
