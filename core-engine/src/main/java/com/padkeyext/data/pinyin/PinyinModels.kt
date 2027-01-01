package com.padkeyext.data.pinyin

data class ImeCandidate(
    val text: String,
    val annotation: String = "",
    val consumedLength: Int,
    val isFromUserDict: Boolean = false,
    val isRadical: Boolean = false,
    val isCloud: Boolean = false,
    val commitText: String = text,
    val isSymbol: Boolean = false,
    val replaceBeforeCount: Int = 0,
    val canonicalWord: String = commitText
)

data class ComposingDisplayInfo(
    val displayText: String,
    val correctedHint: String = ""
)

data class PinyinQueryResult(
    val candidates: List<ImeCandidate>,
    val displayInfo: ComposingDisplayInfo,
    val cloudQuery: String
)

/**
 * Pure URL/email raw-input classifier shared by [ShuangpinEngine], [PinyinExtraRecall],
 * and [PinyinEngine] without any Android dependency.
 */
object PinyinUrlDetector {
    private val urlTriggerPrefixes = setOf(
        "www", "http", "https", "ftp", "mail", "api", "docs", "github", "localhost", "m"
    )

    fun isUrlOrEmailRaw(raw: String): Boolean {
        return raw.contains('@') || raw.contains('.') || raw.contains("://")
    }

    fun isUrlTriggerPrefix(raw: String): Boolean {
        if (raw.isEmpty()) return false
        if (isUrlOrEmailRaw(raw) || raw.any { it.isDigit() }) return true
        return raw.lowercase() in urlTriggerPrefixes
    }
}
