package com.padkeyext.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "clipboard_items",
    indices = [Index(value = ["text"], unique = true)]
)
data class ClipEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val text: String,
    val isPinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val useCount: Int = 0,
    val lastUsedAt: Long = 0L
)
