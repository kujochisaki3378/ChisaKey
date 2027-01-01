package com.padkeyext.data.prefs

enum class InputLanguage(val shortLabel: String) {
    CHINESE("中"),
    ENGLISH("EN"),
    JAPANESE("日")
}

enum class ChineseKeyLayout(val id: String, val label: String, val shortLabel: String) {
    QWERTY_26("qwerty26", "26键", "26键"),
    COMPACT_18("compact18", "18键", "18键"),
    COMPACT_14("compact14", "14键", "14键"),
    T9_9("t9", "九键", "九键");

    companion object {
        fun fromId(id: String?): ChineseKeyLayout = entries.firstOrNull { it.id == id } ?: QWERTY_26
    }
}

data class LearnedWordRecord(
    val code: String,
    val word: String,
    val weight: Int = 50_000,
    val useCount: Int = 1,
    val lastUsedAt: Long = 0L
)

data class UserBigramRecord(
    val prevWord: String,
    val nextWord: String,
    val useCount: Int = 1,
    val lastUsedAt: Long = 0L
)

data class SymbolUsageRecord(
    val symbol: String,
    val useCount: Int = 1,
    val lastUsedAt: Long = 0L
)
