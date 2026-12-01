package com.padkeyext.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "user_words",
    indices = [
        Index(value = ["code", "word"], unique = true),
        Index(value = ["code"])
    ]
)
data class UserWordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val code: String,
    val word: String,
    val weight: Int = 50_000,
    val useCount: Int = 0,
    val lastUsedAt: Long = 0L,
    val isCustom: Boolean = true
)
