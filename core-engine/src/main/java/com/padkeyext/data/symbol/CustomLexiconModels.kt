package com.padkeyext.data.symbol

data class CustomSymbolRecord(
    val symbol: String,
    val name: String,
    val triggers: List<String>,
    val subGroup: String = ""
)

data class CustomVGroupItem(
    val content: String,
    val label: String = "",
    val key: String = "",
    val triggers: List<String> = emptyList(),
    val subGroup: String = ""
) {
    fun effectiveTriggers(): List<String> =
        (listOf(key) + triggers).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
}

data class CustomVGroupRecord(
    val prefix: String,
    val title: String,
    val items: List<CustomVGroupItem> = emptyList(),
    val allowDirectSuggest: Boolean = true
)
