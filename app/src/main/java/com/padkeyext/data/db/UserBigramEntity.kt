package com.padkeyext.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "user_bigrams",
    indices = [
        Index(value = ["prevWord", "nextWord"], unique = true),
        Index(value = ["prevWord"])
    ]
)
data class UserBigramEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val prevWord: String,
    val nextWord: String,
    val useCount: Int = 1,
    val lastUsedAt: Long = System.currentTimeMillis()
)
