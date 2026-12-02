package com.padkeyext.data.prefs

import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomSymbolRecord
import com.padkeyext.data.symbol.CustomWordRecord
import org.json.JSONArray
import org.json.JSONObject

data class FullBackupSummary(
    val settingsRestored: Boolean,
    val wordsRestored: Int,
    val kaomojisRestored: Int,
    val symbolsRestored: Int,
    val launcherIconStyle: String
)

data class ParsedBackupPayload(
    val settingsJson: JSONObject?,
    val customWords: List<CustomWordRecord>,
    val customKaomojis: List<CustomSymbolRecord>,
    val hiddenKaomojis: Set<String>,
    val customSymbols: List<CustomSymbolRecord>,
    val hiddenSymbols: Set<String>
)

/**
 * Single-file full JSON backup/restore for ChisaKey:
 * bundles AppPrefs (including theme + independent landscape/portrait keyboard layouts),
 * custom dictionary words, custom/hidden kaomojis, and custom/hidden direct symbols.
 */
object ChisaBackupManager {

    const val BACKUP_VERSION = 1

    fun buildBackupJson(
        settings: PadKeySettings = AppPrefs.settings.value,
        customWords: List<CustomWordRecord>,
        customKaomojis: List<CustomSymbolRecord> = CustomLexiconStore.customKaomojis.value,
        hiddenKaomojis: Set<String> = CustomLexiconStore.hiddenKaomojis.value,
        customSymbols: List<CustomSymbolRecord> = CustomLexiconStore.customSymbols.value,
        hiddenSymbols: Set<String> = CustomLexiconStore.hiddenSymbols.value,
        selection: BackupExportSelection = BackupExportSelection()
    ): String {
        val root = JSONObject().apply {
            put("app", "ChisaKey")
            put("version", BACKUP_VERSION)
            put("exportedAt", System.currentTimeMillis())
            if (selection.hasAnySettings) {
                put("settings", AppPrefs.exportSettingsJson(settings, selection))
            }
            if (selection.includeCustomWords) {
                put("customWords", JSONArray().apply {
                    customWords.forEach { w ->
                        put(JSONObject().apply {
                            put("code", w.code)
                            put("word", w.word)
                            put("weight", w.weight)
                        })
                    }
                })
            }
            if (selection.includeKaomojiAndSymbols) {
                put("customKaomojis", symbolListToJson(customKaomojis))
                put("hiddenKaomojis", JSONArray(hiddenKaomojis.toList()))
                put("customSymbols", symbolListToJson(customSymbols))
                put("hiddenSymbols", JSONArray(hiddenSymbols.toList()))
            }
        }
        return root.toString(2)
    }

    fun parseBackupJson(raw: String): ParsedBackupPayload {
        val trimmed = raw.trim()
        require(trimmed.startsWith("{")) { "备份文件格式无效（需为 ChisaKey 导出的 JSON 对象）" }
        val root = JSONObject(trimmed)
        val settingsObj = root.optJSONObject("settings")

        val words = mutableListOf<CustomWordRecord>()
        val wordsArr = root.optJSONArray("customWords")
        if (wordsArr != null) {
            for (i in 0 until wordsArr.length()) {
                val obj = wordsArr.optJSONObject(i) ?: continue
                val code = obj.optString("code").trim().lowercase()
                val word = obj.optString("word").trim()
                val weight = obj.optInt("weight", 80_000)
                if (code.isNotEmpty() && word.isNotEmpty()) {
                    words.add(CustomWordRecord(code, word, weight))
                }
            }
        }

        val customKaomojis = symbolListFromJson(root.optJSONArray("customKaomojis"))
        val hiddenKaomojis = stringSetFromJson(root.optJSONArray("hiddenKaomojis"))
        val customSymbols = symbolListFromJson(root.optJSONArray("customSymbols"))
        val hiddenSymbols = stringSetFromJson(root.optJSONArray("hiddenSymbols"))

        return ParsedBackupPayload(
            settingsJson = settingsObj,
            customWords = words,
            customKaomojis = customKaomojis,
            hiddenKaomojis = hiddenKaomojis,
            customSymbols = customSymbols,
            hiddenSymbols = hiddenSymbols
        )
    }

    private fun symbolListToJson(list: List<CustomSymbolRecord>): JSONArray = JSONArray().apply {
        list.forEach { item ->
            put(JSONObject().apply {
                put("symbol", item.symbol)
                put("name", item.name)
                put("triggers", JSONArray(item.triggers))
            })
        }
    }

    private fun symbolListFromJson(arr: JSONArray?): List<CustomSymbolRecord> {
        if (arr == null) return emptyList()
        val result = mutableListOf<CustomSymbolRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val symbol = obj.optString("symbol").trim()
            val name = obj.optString("name").trim().ifEmpty { symbol }
            val trigsArr = obj.optJSONArray("triggers")
            val trigs = mutableListOf<String>()
            if (trigsArr != null) {
                for (j in 0 until trigsArr.length()) {
                    val t = trigsArr.optString(j).trim().lowercase()
                    if (t.isNotEmpty()) trigs.add(t)
                }
            }
            if (symbol.isNotEmpty() && trigs.isNotEmpty()) {
                result.add(CustomSymbolRecord(symbol, name, trigs.distinct()))
            }
        }
        return result
    }

    private fun stringSetFromJson(arr: JSONArray?): Set<String> {
        if (arr == null) return emptySet()
        return buildSet {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i).trim()
                if (v.isNotEmpty()) add(v)
            }
        }
    }
}
