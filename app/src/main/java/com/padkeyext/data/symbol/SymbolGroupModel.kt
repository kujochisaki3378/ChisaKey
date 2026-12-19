package com.padkeyext.data.symbol

import com.padkeyext.data.prefs.AppPrefs

/**
 * Stable string keys for unified symbol groups (built-in categories + user custom V-mode groups).
 * Preserves backward compatibility with legacy integer category IDs (`0..11`).
 */
object SymbolGroupKey {
    const val PREFIX_BUILTIN = "builtin:"
    const val PREFIX_CUSTOM = "custom:"

    fun builtIn(catId: Int): String = "$PREFIX_BUILTIN$catId"

    fun custom(prefix: String): String {
        val norm = CustomLexiconStore.normalizeVPrefix(prefix)
        return "$PREFIX_CUSTOM$norm"
    }

    fun builtInIdOf(key: String): Int? =
        if (key.startsWith(PREFIX_BUILTIN)) {
            key.removePrefix(PREFIX_BUILTIN).toIntOrNull()?.takeIf { it in SymbolRepository.categories.indices }
        } else null

    fun customPrefixOf(key: String): String? =
        if (key.startsWith(PREFIX_CUSTOM)) {
            CustomLexiconStore.normalizeVPrefix(key.removePrefix(PREFIX_CUSTOM)).takeIf { it.isNotEmpty() }
        } else null
}

/**
 * Unified descriptor representing one symbol group across:
 * 1) Symbol panel left sidebar (order, visibility, label)
 * 2) V-mode quick input (`vy`, `vb`, `vf`, `v<customPrefix>`)
 * 3) Candidate-bar pinyin direct suggestion toggle
 * 4) Editable content management (items with body, name, triggers, optional subGroup)
 */
data class SymbolGroupDescriptor(
    val key: String,
    val title: String,
    val panelLabel: String,
    val vPrefix: String?,
    val builtInCatId: Int?,
    val customPrefix: String?,
    val canHide: Boolean,
    val supportsDirectSuggest: Boolean,
    val isEditableContentGroup: Boolean
)

object SymbolGroupModel {

    val EDITABLE_BUILTIN_GROUP_KEYS: List<String> = listOf(
        SymbolGroupKey.builtIn(SymbolRepository.CAT_KAOMOJI),
        SymbolGroupKey.builtIn(SymbolRepository.CAT_EMOJI),
        SymbolGroupKey.builtIn(SymbolRepository.CAT_MATH)
    )

    fun builtInDescriptor(catId: Int): SymbolGroupDescriptor {
        val panelLabel = SymbolRepository.categories.getOrElse(catId) { "符号" }
        val (title, vPrefix, editable) = when (catId) {
            SymbolRepository.CAT_FREQUENT -> Triple("常用", null, false)
            SymbolRepository.CAT_PUNCT -> Triple("标点符号", null, false)
            SymbolRepository.CAT_MATH -> Triple("数学 / 直出符号", "vf", true)
            SymbolRepository.CAT_GREEK -> Triple("希腊字母", null, false)
            SymbolRepository.CAT_UNIT -> Triple("单位符号", null, false)
            SymbolRepository.CAT_SHAPE -> Triple("图形符号", null, false)
            SymbolRepository.CAT_ARROW -> Triple("箭头符号", null, false)
            SymbolRepository.CAT_RADICAL -> Triple("拆字输入", "u", false)
            SymbolRepository.CAT_EMOJI -> Triple("Emoji 表情", "vb", true)
            SymbolRepository.CAT_KAOMOJI -> Triple("颜文字", "vy", true)
            SymbolRepository.CAT_KANA -> Triple("日文假名", null, false)
            SymbolRepository.CAT_CUSTOM -> Triple("其他自定义", null, false)
            else -> Triple(panelLabel, null, false)
        }
        val canHide = catId != SymbolRepository.CAT_FREQUENT
        val supportsDirectSuggest = catId in setOf(
            SymbolRepository.CAT_PUNCT,
            SymbolRepository.CAT_MATH,
            SymbolRepository.CAT_GREEK,
            SymbolRepository.CAT_UNIT,
            SymbolRepository.CAT_SHAPE,
            SymbolRepository.CAT_ARROW,
            SymbolRepository.CAT_EMOJI,
            SymbolRepository.CAT_KAOMOJI,
            SymbolRepository.CAT_CUSTOM
        )
        return SymbolGroupDescriptor(
            key = SymbolGroupKey.builtIn(catId),
            title = title,
            panelLabel = panelLabel,
            vPrefix = vPrefix,
            builtInCatId = catId,
            customPrefix = null,
            canHide = canHide,
            supportsDirectSuggest = supportsDirectSuggest,
            isEditableContentGroup = editable
        )
    }

    fun customDescriptor(group: CustomVGroupRecord): SymbolGroupDescriptor {
        val norm = CustomLexiconStore.normalizeVPrefix(group.prefix)
        val cleanTitle = group.title.trim().ifEmpty { "v$norm 分组" }
        return SymbolGroupDescriptor(
            key = SymbolGroupKey.custom(norm),
            title = cleanTitle,
            panelLabel = cleanTitle.take(4),
            vPrefix = "v$norm",
            builtInCatId = null,
            customPrefix = norm,
            canHide = true,
            supportsDirectSuggest = true,
            isEditableContentGroup = true
        )
    }

    fun resolveAllDescriptors(
        orderKeys: List<String>,
        legacyIntOrder: List<Int>,
        customGroups: List<CustomVGroupRecord>
    ): List<SymbolGroupDescriptor> {
        val customByPrefix = customGroups.associateBy { CustomLexiconStore.normalizeVPrefix(it.prefix) }
        val normalizedKeys = AppPrefs.normalizeSymbolGroupOrder(
            rawOrder = orderKeys,
            legacyIntOrder = legacyIntOrder,
            customPrefixes = customByPrefix.keys.toList()
        )
        return normalizedKeys.mapNotNull { key ->
            val builtInId = SymbolGroupKey.builtInIdOf(key)
            if (builtInId != null) {
                builtInDescriptor(builtInId)
            } else {
                val prefix = SymbolGroupKey.customPrefixOf(key) ?: return@mapNotNull null
                customByPrefix[prefix]?.let { customDescriptor(it) }
            }
        }
    }

    fun resolveVisibleDescriptors(
        orderKeys: List<String>,
        legacyIntOrder: List<Int>,
        hiddenGroupKeys: Set<String>,
        customGroups: List<CustomVGroupRecord>
    ): List<SymbolGroupDescriptor> = resolveAllDescriptors(orderKeys, legacyIntOrder, customGroups)
        .filter { !it.canHide || it.key !in hiddenGroupKeys }
}
