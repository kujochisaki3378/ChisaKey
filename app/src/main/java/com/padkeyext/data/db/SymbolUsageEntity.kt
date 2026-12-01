package com.padkeyext.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "symbol_usage")
data class SymbolUsageEntity(
    @PrimaryKey
    val symbol: String,
    val useCount: Int = 0,
    val lastUsedAt: Long = 0L
)
