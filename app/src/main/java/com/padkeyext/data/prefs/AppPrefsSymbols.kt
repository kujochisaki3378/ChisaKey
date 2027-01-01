package com.padkeyext.data.prefs

import com.padkeyext.data.symbol.SymbolGroupKey
import com.padkeyext.data.symbol.SymbolRepository

interface AppPrefsSymbolOps {
    fun setClipboardHotkey(hotkey: TriggerHotkey)
    fun setSymbolHotkey(hotkey: TriggerHotkey)
    fun setIgnoreSensitiveClips(enabled: Boolean)
    fun setEnableClipboardTransientLexicon(enabled: Boolean)
    fun toggleIgnoredPackage(packageName: String)
    fun addIgnoredPackage(packageName: String)
    fun setSymbolCategoryOrder(order: List<Int>)
    fun moveSymbolCategory(catId: Int, delta: Int)
    fun resetSymbolCategoryOrder()
    fun setSymbolGroupOrder(order: List<String>)
    fun resetSymbolGroupOrder()
    fun setSymbolGroupVisible(groupKey: String, visible: Boolean)
    fun toggleSymbolGroupVisible(groupKey: String)
    fun setSymbolTrackpadReleaseToCommit(isLandscape: Boolean, releaseToCommit: Boolean)
    fun setSymbolTrackpadOnLeft(isLandscape: Boolean, onLeft: Boolean)
    fun setSymbolSidebarWidthDp(isLandscape: Boolean, widthDp: Int)
    fun setSymbolTrackpadWidthDp(isLandscape: Boolean, widthDp: Int)
    fun setSymbolTrackpadReleaseToCommit(releaseToCommit: Boolean)
    fun setSymbolTrackpadOnLeft(onLeft: Boolean)
    fun setSymbolSidebarWidthDp(widthDp: Int)
    fun setSymbolTrackpadWidthDp(widthDp: Int)
    fun setSymbolTrackpadSameSideAsTabs(enabled: Boolean)
    fun setSymbolShowTrackpadOnPhone(enabled: Boolean)
    fun setEnableDirectSymbolSuggest(enabled: Boolean)
    fun toggleSymbolSuggestCategory(categoryId: Int)
    fun blockSuggestSymbol(symbol: String)
    fun unblockSuggestSymbol(symbol: String)
    fun demoteSuggestSymbol(symbol: String)
    fun resetSymbolSuggestAdjustments()
    fun togglePinnedSymbol(symbol: String): Boolean
}

internal class AppPrefsSymbolOpsImpl(
    private val storeProvider: () -> AppPrefsCoreStore,
    private val onTransientLexiconDisabled: () -> Unit = {
        com.padkeyext.AppContainer.current.clipboardTransientLexicon.clear()
    }
) : AppPrefsSymbolOps {

    private val store: AppPrefsCoreStore get() = storeProvider()

    override fun setClipboardHotkey(hotkey: TriggerHotkey) = store.persistAndUpdate(
        { putString(KEY_CLIPBOARD_HOTKEY, hotkey.id) },
        { it.copy(clipboardHotkey = hotkey) }
    )

    override fun setSymbolHotkey(hotkey: TriggerHotkey) = store.persistAndUpdate(
        { putString(KEY_SYMBOL_HOTKEY, hotkey.id) },
        { it.copy(symbolHotkey = hotkey) }
    )

    override fun setIgnoreSensitiveClips(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_IGNORE_SENSITIVE, enabled) },
        { it.copy(ignoreSensitiveClips = enabled) }
    )

    override fun setEnableClipboardTransientLexicon(enabled: Boolean) {
        store.persistAndUpdate(
            { putBoolean(KEY_ENABLE_CLIPBOARD_TRANSIENT_LEXICON, enabled) },
            { it.copy(enableClipboardTransientLexicon = enabled) }
        )
        if (!enabled) onTransientLexiconDisabled()
    }

    override fun toggleIgnoredPackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val current = store.current().ignoredPackages
        val updated = if (pkg in current) current - pkg else current + pkg
        store.persistAndUpdate(
            { putStringSet(KEY_IGNORED_PACKAGES, updated) },
            { it.copy(ignoredPackages = updated) }
        )
    }

    override fun addIgnoredPackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val updated = store.current().ignoredPackages + pkg
        store.persistAndUpdate(
            { putStringSet(KEY_IGNORED_PACKAGES, updated) },
            { it.copy(ignoredPackages = updated) }
        )
    }

    override fun setSymbolCategoryOrder(order: List<Int>) {
        val norm = AppPrefs.normalizeSymbolCategoryOrder(order)
        store.persistAndUpdate(
            { putString(KEY_SYMBOL_CATEGORY_ORDER, norm.joinToString(",")) },
            { it.copy(symbolCategoryOrder = norm) }
        )
    }

    override fun moveSymbolCategory(catId: Int, delta: Int) {
        val list = store.current().symbolCategoryOrder.toMutableList()
        val idx = list.indexOf(catId)
        if (idx < 0) return
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return
        val item = list.removeAt(idx)
        list.add(target, item)
        setSymbolCategoryOrder(list)
    }

    override fun resetSymbolCategoryOrder() = setSymbolCategoryOrder(AppPrefs.DEFAULT_SYMBOL_CATEGORY_ORDER)

    override fun setSymbolGroupOrder(order: List<String>) {
        val cleaned = order.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val builtInInts = AppPrefs.normalizeSymbolCategoryOrder(cleaned.mapNotNull { SymbolGroupKey.builtInIdOf(it) })
        store.persistAndUpdate(
            {
                putString(KEY_SYMBOL_GROUP_ORDER, cleaned.joinToString(","))
                putString(KEY_SYMBOL_CATEGORY_ORDER, builtInInts.joinToString(","))
            },
            { it.copy(symbolGroupOrder = cleaned, symbolCategoryOrder = builtInInts) }
        )
    }

    override fun resetSymbolGroupOrder() = store.persistAndUpdate(
        {
            remove(KEY_SYMBOL_GROUP_ORDER)
            putString(KEY_SYMBOL_CATEGORY_ORDER, AppPrefs.DEFAULT_SYMBOL_CATEGORY_ORDER.joinToString(","))
        },
        { it.copy(symbolGroupOrder = emptyList(), symbolCategoryOrder = AppPrefs.DEFAULT_SYMBOL_CATEGORY_ORDER) }
    )

    override fun setSymbolGroupVisible(groupKey: String, visible: Boolean) {
        val freqKey = SymbolGroupKey.builtIn(SymbolRepository.CAT_FREQUENT)
        if (groupKey == freqKey && !visible) return
        val cur = store.current().hiddenSymbolGroups
        val next = if (visible) cur - groupKey else cur + groupKey
        if (next == cur) return
        store.persistAndUpdate(
            { putStringSet(KEY_HIDDEN_SYMBOL_GROUPS, next) },
            { it.copy(hiddenSymbolGroups = next) }
        )
    }

    override fun toggleSymbolGroupVisible(groupKey: String) {
        val isHidden = groupKey in store.current().hiddenSymbolGroups
        setSymbolGroupVisible(groupKey, visible = isHidden)
    }

    override fun setSymbolTrackpadReleaseToCommit(isLandscape: Boolean, releaseToCommit: Boolean) {
        store.editPrefs {
            putBoolean(if (isLandscape) KEY_SYMBOL_TRACKPAD_RELEASE_COMMIT else KEY_PORTRAIT_SYM_RELEASE_COMMIT, releaseToCommit)
        }
        store.updateSoftProfile(isLandscape) { it.copy(symbolTrackpadReleaseToCommit = releaseToCommit) }
    }

    override fun setSymbolTrackpadOnLeft(isLandscape: Boolean, onLeft: Boolean) {
        store.editPrefs {
            putBoolean(if (isLandscape) KEY_SYMBOL_TRACKPAD_ON_LEFT else KEY_PORTRAIT_SYM_ON_LEFT, onLeft)
        }
        store.updateSoftProfile(isLandscape) { it.copy(symbolTrackpadOnLeft = onLeft) }
    }

    override fun setSymbolSidebarWidthDp(isLandscape: Boolean, widthDp: Int) {
        val clamped = widthDp.coerceIn(AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP, AppPrefs.MAX_SYMBOL_SIDEBAR_WIDTH_DP)
        store.editPrefs {
            putInt(if (isLandscape) KEY_SYMBOL_SIDEBAR_WIDTH_DP else KEY_PORTRAIT_SYM_SIDEBAR_W, clamped)
        }
        store.updateSoftProfile(isLandscape) { it.copy(symbolSidebarWidthDp = clamped) }
    }

    override fun setSymbolTrackpadWidthDp(isLandscape: Boolean, widthDp: Int) {
        val clamped = widthDp.coerceIn(AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP, AppPrefs.MAX_SYMBOL_TRACKPAD_WIDTH_DP)
        store.editPrefs {
            putInt(if (isLandscape) KEY_SYMBOL_TRACKPAD_WIDTH_DP else KEY_PORTRAIT_SYM_TRACKPAD_W, clamped)
        }
        store.updateSoftProfile(isLandscape) { it.copy(symbolTrackpadWidthDp = clamped) }
    }

    override fun setSymbolTrackpadReleaseToCommit(releaseToCommit: Boolean) = setSymbolTrackpadReleaseToCommit(true, releaseToCommit)
    override fun setSymbolTrackpadOnLeft(onLeft: Boolean) = setSymbolTrackpadOnLeft(true, onLeft)
    override fun setSymbolSidebarWidthDp(widthDp: Int) = setSymbolSidebarWidthDp(true, widthDp)
    override fun setSymbolTrackpadWidthDp(widthDp: Int) = setSymbolTrackpadWidthDp(true, widthDp)

    override fun setSymbolTrackpadSameSideAsTabs(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_SYM_TRACKPAD_SAME_SIDE, enabled) },
        { it.copy(symbolTrackpadSameSideAsTabs = enabled) }
    )

    override fun setSymbolShowTrackpadOnPhone(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_SYM_SHOW_TRACKPAD_PHONE, enabled) },
        { it.copy(symbolShowTrackpadOnPhone = enabled) }
    )

    override fun setEnableDirectSymbolSuggest(enabled: Boolean) = store.persistAndUpdate(
        { putBoolean(KEY_ENABLE_DIRECT_SYMBOL_SUGGEST, enabled) },
        { it.copy(enableDirectSymbolSuggest = enabled) }
    )

    override fun toggleSymbolSuggestCategory(categoryId: Int) {
        store.updateSettings { cur ->
            val next = if (categoryId in cur.disabledSymbolSuggestCategories) {
                cur.disabledSymbolSuggestCategories - categoryId
            } else {
                cur.disabledSymbolSuggestCategories + categoryId
            }
            store.editPrefs { putStringSet(KEY_DISABLED_SYMBOL_SUGGEST_CATS, next.map { it.toString() }.toSet()) }
            cur.copy(disabledSymbolSuggestCategories = next)
        }
    }

    override fun blockSuggestSymbol(symbol: String) {
        val s = symbol.trim()
        if (s.isEmpty()) return
        store.updateSettings { cur ->
            val next = cur.blockedSuggestSymbols + s
            store.editPrefs { putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, next) }
            cur.copy(blockedSuggestSymbols = next)
        }
    }

    override fun unblockSuggestSymbol(symbol: String) {
        store.updateSettings { cur ->
            val next = cur.blockedSuggestSymbols - symbol
            store.editPrefs { putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, next) }
            cur.copy(blockedSuggestSymbols = next)
        }
    }

    override fun demoteSuggestSymbol(symbol: String) {
        val s = symbol.trim()
        if (s.isEmpty()) return
        store.updateSettings { cur ->
            val next = cur.demotedSuggestSymbols + s
            store.editPrefs { putStringSet(KEY_DEMOTED_SUGGEST_SYMBOLS, next) }
            cur.copy(demotedSuggestSymbols = next)
        }
    }

    override fun resetSymbolSuggestAdjustments() = store.persistAndUpdate(
        {
            putStringSet(KEY_DISABLED_SYMBOL_SUGGEST_CATS, emptySet())
            putStringSet(KEY_BLOCKED_SUGGEST_SYMBOLS, emptySet())
            putStringSet(KEY_DEMOTED_SUGGEST_SYMBOLS, emptySet())
        },
        { it.copy(disabledSymbolSuggestCategories = emptySet(), blockedSuggestSymbols = emptySet(), demotedSuggestSymbols = emptySet()) }
    )

    override fun togglePinnedSymbol(symbol: String): Boolean {
        if (symbol.isEmpty()) return false
        val cur = store.current().pinnedSymbols
        val nowPinned: Boolean
        val next = if (symbol in cur) {
            nowPinned = false
            cur.filterNot { it == symbol }
        } else {
            nowPinned = true
            (listOf(symbol) + cur).take(60)
        }
        store.persistAndUpdate(
            { putString(KEY_PINNED_SYMBOLS, next.joinToString("\u001F")) },
            { it.copy(pinnedSymbols = next) }
        )
        return nowPinned
    }
}
