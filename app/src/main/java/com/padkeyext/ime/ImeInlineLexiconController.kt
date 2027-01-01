package com.padkeyext.ime

import android.content.Intent
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.padkeyext.AppContainer
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.symbol.CustomSymbolRecord
import com.padkeyext.data.symbol.SymbolEntry
import com.padkeyext.data.symbol.SymbolGroupKey
import com.padkeyext.data.symbol.SymbolGroupModel
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.ui.MainActivity
import com.padkeyext.model.OverlayUiState
import com.padkeyext.model.PanelMode
import com.padkeyext.ui.overlay.OverlayCallbacks
import com.padkeyext.ui.overlay.OverlayPanel
import com.padkeyext.ui.overlay.computeSymbolColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ImeInlineLexiconController: extracted from PadKeyImeService (Wave 2 modularization).
 * All logic is delegated to the IME service receiver via `service.run { }`, preserving behavior 1:1.
 */
internal class ImeInlineLexiconController(private val service: PadKeyImeService) {
    private val container: AppContainer get() = AppContainer.current
    private val customLexiconStore get() = container.customLexiconStore
    private val radicalDictIndex get() = container.radicalDictIndex
    private val symbolRepository get() = container.symbolRepository
    private val symbolAssetsIndex get() = container.symbolAssetsIndex
    private val cloudSyncManager get() = container.cloudSyncManager
    private val pinyinEngine get() = container.pinyinEngine

    @Volatile
    internal var cachedSymbolUsage: Map<String, SymbolUsageEntity> = emptyMap()

    internal val overlayCallbacks = service.run {
        OverlayCallbacks(
        onClose = {
            val restore123 = returnTo123AfterOverlay
            returnTo123AfterOverlay = false
            _uiState.update { it.copy(isSoft123Page = restore123) }
            closePanel()
        },
        onSwitchTo123 = {
            returnTo123AfterOverlay = false
            _uiState.update { it.copy(isSoft123Page = true) }
            closePanel()
        },
        onSwitchIme = { showImePicker() },
        onDismissKeyboard = { service.hwRouter.handleSoftDismiss() },
        onSwitchMode = { mode -> openOrSwitchPanel(mode) },
        onSelectClipTab = { tabIdx -> service.clipboard.selectClipboardTab(tabIdx) },
        onSelectClip = { idx, clean -> service.clipboard.commitClipboardAt(idx, clean) },
        onCommitCustomText = { text ->
            if (text.isNotEmpty()) {
                service.clipboard.markClipboardPasteUndoable(text)
                service.softGesture.commitDirectText(text, applySmartRules = false)
                closePanel()
            }
        },
        onTogglePinClip = { id -> service.clipboard.togglePinClipById(id) },
        onDeleteClip = { id -> service.clipboard.deleteClipById(id) },
        onToggleQueueClip = { id -> service.clipboard.toggleQueueClipById(id) },
        onPasteNextQueue = { service.clipboard.pasteNextFromQueue() },
        onUndoClipboardPaste = { service.clipboard.handleUndoClipboardPaste() },
        onBatchCommitClips = { ids -> service.clipboard.handleBatchCommitClips(ids) },
        onBatchPinClips = { ids -> service.clipboard.handleBatchPinClips(ids) },
        onBatchDeleteClips = { ids -> service.clipboard.handleBatchDeleteClips(ids) },
        onEditClip = { item -> service.clipboard.launchClipboardEditDialog(item) },
        onSelectSymbolTab = { tabIdx -> updateSymbolFilter(_uiState.value.overlayState.query, tabIdx) },
        onSelectSymbolGroup = { groupKey -> updateSymbolGroupFilter(_uiState.value.overlayState.query, groupKey) },
        onToggleSymbolLock = {
            _uiState.update { st ->
                st.copy(overlayState = st.overlayState.copy(symbolPanelLocked = !st.overlayState.symbolPanelLocked))
            }
        },
        onSelectSymbol = { symbol ->
            val composing = _uiState.value.composingRaw
            val chemNorm = if (ChemFormulaEngine.isChemModeRaw(composing)) {
                ChemFormulaEngine.normalizeChemInputText(symbol)
            } else null
            if (chemNorm != null) {
                insertComposingText(chemNorm)
            } else {
                recordSymbolUsageAsync(symbol)
                if (symbol.contains('\n') || symbol.length >= 4) {
                    service.clipboard.markClipboardPasteUndoable(symbol)
                }
                service.softGesture.commitDirectSymbolOrPair(symbol)
            }
            if (!_uiState.value.overlayState.symbolPanelLocked) {
                closePanel()
            }
        },
        onTogglePinSymbol = { symbol ->
            val nowPinned = AppPrefs.togglePinnedSymbol(symbol)
            val ov = _uiState.value.overlayState
            if (ov.mode == PanelMode.SYMBOL) {
                updateSymbolGroupFilter(ov.query, ov.activeGroupKey)
            }
            val label = symbol.replace('\n', ' ').take(10)
            Toast.makeText(this, if (nowPinned) "已置顶「$label」" else "已取消置顶「$label」", Toast.LENGTH_SHORT).show()
        },
        onEditSymbolEntry = { entry -> startInlineLexiconEdit(entry) },
        onNewSymbolEntry = { tabIdx -> startInlineLexiconNew(tabIdx) },
        onCopySymbol = { sym ->
            service.clipboard.copyTextToSystemClipboard(sym, "已复制「${sym.replace('\n', ' ').take(10)}」")
        },
        onDeleteSymbolEntry = { entry -> deleteSymbolEntryFromOverlay(entry) },
        onQuickAddCustomSymbol = { rawText, isKaomoji ->
            val clean = rawText.trim()
            if (clean.isNotEmpty()) {
                val trigger = "zdy${(System.currentTimeMillis() % 10000)}"
                val rec = CustomSymbolRecord(
                    symbol = clean,
                    name = clean.take(8),
                    triggers = listOf(trigger, "fav")
                )
                if (isKaomoji) {
                    customLexiconStore.upsertCustomKaomoji(rec)
                    updateSymbolFilter("", SymbolRepository.CAT_KAOMOJI)
                    Toast.makeText(this, "已收藏到颜文字", Toast.LENGTH_SHORT).show()
                } else {
                    customLexiconStore.upsertCustomSymbol(rec)
                    updateSymbolFilter("", SymbolRepository.CAT_MATH)
                    Toast.makeText(this, "已收藏到常用符号", Toast.LENGTH_SHORT).show()
                }
            }
        },
        onOpenLexiconSettings = {
            closePanel()
            try {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(MainActivity.EXTRA_START_PAGE, "symbols")
                }
                startActivity(intent)
            } catch (_: Exception) {
            }
        },
        onDragMove = { dxPx, dyPx ->
            overlayWindowManager.moveBy(dxPx, dyPx)
        },
        onDragEnd = {
            overlayWindowManager.saveCurrentPosition()
        },
        onResizeDelta = { dWidthDp, dHeightDp ->
            _uiState.update { state ->
                val ov = state.overlayState
                val newW = (ov.overlayWidthDp + dWidthDp)
                    .coerceIn(AppPrefs.MIN_OVERLAY_WIDTH_DP, AppPrefs.MAX_OVERLAY_WIDTH_DP)
                val newH = (ov.overlayHeightDp + dHeightDp)
                    .coerceIn(AppPrefs.MIN_OVERLAY_HEIGHT_DP, AppPrefs.MAX_OVERLAY_HEIGHT_DP)
                state.copy(overlayState = ov.copy(overlayWidthDp = newW, overlayHeightDp = newH))
            }
        },
        onResizeEnd = {
            val ov = _uiState.value.overlayState
            AppPrefs.setOverlaySize(ov.overlayWidthDp, ov.overlayHeightDp)
        },
        onResetBounds = {
            overlayWindowManager.resetPosition()
            _uiState.update { state ->
                state.copy(
                    overlayState = state.overlayState.copy(
                        overlayWidthDp = AppPrefs.DEFAULT_OVERLAY_WIDTH_DP,
                        overlayHeightDp = AppPrefs.DEFAULT_OVERLAY_HEIGHT_DP
                    )
                )
            }
        }
    )
    }
    fun togglePanelFromBar(mode: PanelMode) : Unit = service.run {
        if (_uiState.value.overlayState.mode == mode) {
            closePanel()
        } else {
            openOrSwitchPanel(mode)
        }
    }

    fun showImePicker() : Unit = service.run {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.showInputMethodPicker()
    }

    fun syncFloatingImeBar() : Unit = service.run {
        val st = _uiState.value
        if ((!isEditableFieldActive && st.composingRaw.isEmpty()) || st.showSoftKeyboard) {
            hideFloatingImeBar()
            return
        }
        val settings = AppPrefs.settings.value
        val floated = if (floatingImeBarManager.isShowing) {
            true
        } else {
            floatingImeBarManager.showSession(
                pillContent = {
                    val liveState by _uiState.collectAsState()
                    Box(
                        modifier = Modifier
                            .onSizeChanged { sz -> floatingImeBarManager.onPillMeasured(sz.width, sz.height) }
                            .padding(horizontal = 6.dp, vertical = 10.dp)
                    ) {
                        IdleFloatingPill(
                            state = liveState,
                            isFloating = true,
                            onBarDrag = { dx, dy -> floatingImeBarManager.dragPillBy(dx, dy) },
                            onBarDragEnd = { floatingImeBarManager.onPillDragEnd() },
                            onToggleChineseMode = { toggleChineseMode() },
                            onOpenClipboard = { togglePanelFromBar(PanelMode.CLIPBOARD) },
                            onOpenSymbol = { togglePanelFromBar(PanelMode.SYMBOL) },
                            onSwitchIme = { showImePicker() },
                            onToggleIdleExpanded = { toggleIdleExpanded() },
                            onTogglePositionMode = { togglePositionMode() },
                            onSummonSoftKeyboard = { service.hwRouter.summonSoftKeyboardFromHw() }
                        )
                    }
                },
                drawerContent = {
                    val liveState by _uiState.collectAsState()
                    val drawerVisible by floatingImeBarManager.drawerAnimVisible.collectAsState()
                    Box(
                        modifier = Modifier.onSizeChanged { sz ->
                            floatingImeBarManager.onDrawerMeasured(sz.width, sz.height)
                        }
                    ) {
                        IdleDrawerContent(
                            visible = drawerVisible,
                            state = liveState,
                            onOpenClipboard = { togglePanelFromBar(PanelMode.CLIPBOARD) },
                            onOpenSymbol = { togglePanelFromBar(PanelMode.SYMBOL) },
                            onTogglePositionMode = { togglePositionMode() },
                            onToggleJapaneseMode = { toggleJapaneseMode() },
                            onSummonSoftKeyboard = { service.hwRouter.summonSoftKeyboardFromHw() },
                            onSwitchIme = { showImePicker() }
                        )
                    }
                },
                composingContent = {
                    val liveState by _uiState.collectAsState()
                    Box(
                        modifier = Modifier
                            .onSizeChanged { sz -> floatingImeBarManager.onComposingMeasured(sz.width, sz.height) }
                            .padding(10.dp)
                    ) {
                        ComposingCandidateBar(
                            state = liveState,
                            isFloating = true,
                            onBarDrag = { dx, dy -> floatingImeBarManager.dragComposingBy(dx, dy) },
                            onBarDragEnd = {},
                            onToggleChineseMode = { toggleChineseMode() },
                            onSelectCandidate = { idx -> commitCandidateAt(idx) },
                            onSetComposingCursor = { pos -> service.softGesture.handleSetComposingCursor(pos) },
                            onPrevPage = { changeCandidatePage(-1) },
                            onNextPage = { changeCandidatePage(+1) }
                        )
                    }
                }
            )
        }
        _uiState.update { it.copy(useFloatingImeBar = floated) }
        if (floated) {
            floatingImeBarManager.updateState(
                isComposing = st.composingRaw.isNotEmpty() || st.candidates.isNotEmpty(),
                isDrawerOpen = st.isIdleExpanded,
                positionMode = settings.candidatePositionMode,
                idleCompact = settings.idlePillCompact
            )
        }
    }

    fun hideFloatingImeBar() : Unit = service.run {
        floatingImeBarManager.hide()
        _uiState.update { it.copy(useFloatingImeBar = false, isIdleExpanded = false) }
    }

    fun handlePanelKeyDown(event: KeyEvent, mode: PanelMode): Boolean = service.run {
        val keyCode = event.keyCode
        if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK) {
            closePanel()
            return true
        }

        val settings = AppPrefs.settings.value
        if (event.repeatCount == 0) {
            if (settings.clipboardHotkey.matches(event)) {
                if (mode == PanelMode.CLIPBOARD) closePanel() else openOrSwitchPanel(PanelMode.CLIPBOARD)
                return true
            }
            if (settings.symbolHotkey.matches(event)) {
                if (mode == PanelMode.SYMBOL) closePanel() else openOrSwitchPanel(PanelMode.SYMBOL)
                return true
            }
        }

        if (mode == PanelMode.CLIPBOARD && event.isAltPressed && !event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_P -> {
                    _uiState.value.overlayState.clipboardItems
                        .getOrNull(_uiState.value.overlayState.selectedIndex)
                        ?.let { service.clipboard.togglePinClipById(it.id) }
                    return true
                }
                KeyEvent.KEYCODE_A -> {
                    _uiState.value.overlayState.clipboardItems
                        .getOrNull(_uiState.value.overlayState.selectedIndex)
                        ?.let { service.clipboard.toggleQueueClipById(it.id) }
                    return true
                }
                KeyEvent.KEYCODE_Q -> {
                    if (service.clipboard.pasteQueue.isNotEmpty()) service.clipboard.pasteNextFromQueue()
                    return true
                }
                in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                    service.clipboard.commitClipboardAt(keyCode - KeyEvent.KEYCODE_1, event.isShiftPressed)
                    return true
                }
            }
        }

        val overlay = _uiState.value.overlayState
        val itemCount = when (mode) {
            PanelMode.CLIPBOARD -> overlay.clipboardItems.size
            PanelMode.SYMBOL -> overlay.symbolItems.size
            PanelMode.NONE -> 0
        }

        if (mode == PanelMode.CLIPBOARD &&
            (keyCode == KeyEvent.KEYCODE_FORWARD_DEL || (event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_D))
        ) {
            overlay.clipboardItems.getOrNull(overlay.selectedIndex)?.let { service.clipboard.deleteClipById(it.id) }
            return true
        }

        val symCols = computeSymbolColumns(overlay.overlayWidthDp, overlay.activeTabIndex, overlay.query.isEmpty())
        when {
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN || (event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_N) -> {
                val step = if (mode == PanelMode.SYMBOL) symCols else 1
                movePanelSelection(+step, itemCount)
                return true
            }
            keyCode == KeyEvent.KEYCODE_DPAD_UP || (event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_P) -> {
                val step = if (mode == PanelMode.SYMBOL) symCols else 1
                movePanelSelection(-step, itemCount)
                return true
            }
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && mode == PanelMode.SYMBOL -> {
                movePanelSelection(+1, itemCount)
                return true
            }
            keyCode == KeyEvent.KEYCODE_DPAD_LEFT && mode == PanelMode.SYMBOL -> {
                movePanelSelection(-1, itemCount)
                return true
            }
        }

        if (keyCode == KeyEvent.KEYCODE_TAB) {
            if (mode == PanelMode.SYMBOL) {
                val visible = SymbolGroupModel.resolveVisibleDescriptors(
                    orderKeys = settings.symbolGroupOrder,
                    legacyIntOrder = settings.symbolCategoryOrder,
                    hiddenGroupKeys = settings.hiddenSymbolGroups,
                    customGroups = customLexiconStore.customVGroups.value
                )
                if (visible.isNotEmpty()) {
                    val curIdx = visible.indexOfFirst { it.key == overlay.activeGroupKey }.let { if (it >= 0) it else 0 }
                    val delta = if (event.isShiftPressed) -1 else +1
                    val nextKey = visible[((curIdx + delta) % visible.size + visible.size) % visible.size].key
                    updateSymbolGroupFilter(overlay.query, nextKey)
                }
            } else if (mode == PanelMode.CLIPBOARD) {
                service.clipboard.selectClipboardTab(if (overlay.clipboardTabIndex == 0) 1 else 0)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (mode == PanelMode.CLIPBOARD) {
                service.clipboard.commitClipboardAt(overlay.selectedIndex, event.isShiftPressed)
            } else {
                val sym = overlay.symbolItems.getOrNull(overlay.selectedIndex)?.symbol
                if (sym != null) {
                    recordSymbolUsageAsync(sym)
                    if (sym.contains('\n') || sym.length >= 4) {
                        service.clipboard.markClipboardPasteUndoable(sym)
                    }
                    service.softGesture.commitDirectText(sym)
                }
                if (!overlay.symbolPanelLocked) {
                    closePanel()
                }
            }
            return true
        }

        if (mode == PanelMode.CLIPBOARD && overlay.query.isEmpty() &&
            keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9
        ) {
            service.clipboard.commitClipboardAt(keyCode - KeyEvent.KEYCODE_1, event.isShiftPressed)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            if (overlay.query.isNotEmpty()) {
                updatePanelQuery(mode, overlay.query.dropLast(1), overlay.activeTabIndex)
            }
            return true
        }

        val unicode = event.unicodeChar
        if (unicode != 0 && !event.isCtrlPressed && !event.isAltPressed) {
            val ch = unicode.toChar()
            if (!ch.isISOControl()) {
                updatePanelQuery(mode, overlay.query + ch, overlay.activeTabIndex)
                return true
            }
        }

        return true
    }

    fun openOrSwitchPanel(targetMode: PanelMode, initialSymbolTab: Int = 0) : Unit = service.run {
        val keepChemComposing = targetMode == PanelMode.SYMBOL &&
            ChemFormulaEngine.isChemModeRaw(_uiState.value.composingRaw)
        if (_uiState.value.composingRaw.isNotEmpty() && !keepChemComposing) {
            commitRawComposing()
        }
        val settings = AppPrefs.settings.value
        val newOverlay = when (targetMode) {
            PanelMode.CLIPBOARD -> {
                service.clipboard.captureLiveClipboardAsync(refreshUiIfClipboardOpen = true)
                OverlayUiState(
                    mode = PanelMode.CLIPBOARD,
                    query = "",
                    selectedIndex = 0,
                    clipboardTabIndex = 0,
                    clipboardItems = service.clipboard.buildFilteredClipItems("", tabIndex = 0),
                    pasteQueueCount = service.clipboard.pasteQueue.size,
                    clipboardHotkeyLabel = settings.clipboardHotkey.label,
                    symbolHotkeyLabel = settings.symbolHotkey.label,
                    overlayWidthDp = settings.overlayWidthDp,
                    overlayHeightDp = settings.overlayHeightDp,
                    canUndoClipboardPaste = service.clipboard.lastClipboardCommitText.isNotEmpty()
                )
            }
            PanelMode.SYMBOL -> {
                val visible = SymbolGroupModel.resolveVisibleDescriptors(
                    orderKeys = settings.symbolGroupOrder,
                    legacyIntOrder = settings.symbolCategoryOrder,
                    hiddenGroupKeys = settings.hiddenSymbolGroups,
                    customGroups = customLexiconStore.customVGroups.value
                )
                val requestedKey = SymbolGroupKey.builtIn(
                    initialSymbolTab.coerceIn(0, (SymbolRepository.categories.size - 1).coerceAtLeast(0))
                )
                val safeGroupKey = if (visible.any { it.key == requestedKey } || visible.isEmpty()) {
                    requestedKey
                } else {
                    visible.first().key
                }
                val safeTab = SymbolGroupKey.builtInIdOf(safeGroupKey) ?: SymbolRepository.CAT_CUSTOM
                if (safeTab == SymbolRepository.CAT_RADICAL && radicalDictIndex.loadedCount.value == 0) {
                    ensureRadicalDictLoadedAsync(refreshComposing = false, refreshSymbols = true)
                }
                OverlayUiState(
                    mode = PanelMode.SYMBOL,
                    query = "",
                    selectedIndex = 0,
                    activeTabIndex = safeTab,
                    activeGroupKey = safeGroupKey,
                    symbolItems = symbolRepository.searchByGroupKey("", safeGroupKey, cachedSymbolUsage),
                    clipboardHotkeyLabel = settings.clipboardHotkey.label,
                    symbolHotkeyLabel = settings.symbolHotkey.label,
                    overlayWidthDp = settings.overlayWidthDp,
                    overlayHeightDp = settings.overlayHeightDp,
                    pinnedSymbols = settings.pinnedSymbols.toSet()
                )
            }
            PanelMode.NONE -> OverlayUiState()
        }

        val floated = if (_uiState.value.showSoftKeyboard) {
            overlayWindowManager.hide()
            false
        } else if (overlayWindowManager.isShowing) {
            true
        } else {
            overlayWindowManager.show {
                val st by _uiState.collectAsState()
                OverlayPanel(state = st.overlayState, callbacks = overlayCallbacks)
            }
        }

        _uiState.update {
            it.copy(
                overlayState = newOverlay,
                showInlineOverlay = !floated,
                isIdleExpanded = false
            )
        }
        updateInputViewShown()
    }

    fun closePanel() : Unit = service.run {
        overlayWindowManager.hide()
        _uiState.update {
            it.copy(
                overlayState = OverlayUiState(),
                showInlineOverlay = false
            )
        }
        updateInputViewShown()
    }

    fun movePanelSelection(delta: Int, count: Int) : Unit = service.run {
        if (count <= 0) return
        _uiState.update { state ->
            val next = (state.overlayState.selectedIndex + delta).coerceIn(0, count - 1)
            state.copy(overlayState = state.overlayState.copy(selectedIndex = next))
        }
    }

    fun updatePanelQuery(mode: PanelMode, query: String, activeTabIndex: Int) : Unit = service.run {
        when (mode) {
            PanelMode.CLIPBOARD -> {
                _uiState.update { state ->
                    val ov = state.overlayState
                    state.copy(
                        overlayState = ov.copy(
                            query = query,
                            selectedIndex = 0,
                            clipboardItems = service.clipboard.buildFilteredClipItems(query, ov.clipboardTabIndex)
                        )
                    )
                }
            }
            PanelMode.SYMBOL -> updateSymbolGroupFilter(query, _uiState.value.overlayState.activeGroupKey)
            PanelMode.NONE -> Unit
        }
    }

    fun updateSymbolFilter(query: String, activeTabIndex: Int) : Unit =
        updateSymbolGroupFilter(query, SymbolGroupKey.builtIn(activeTabIndex))

    fun updateSymbolGroupFilter(query: String, activeGroupKey: String) : Unit = service.run {
        val syncedTabIdx = SymbolGroupKey.builtInIdOf(activeGroupKey) ?: SymbolRepository.CAT_CUSTOM
        if ((syncedTabIdx == SymbolRepository.CAT_RADICAL || query.isNotBlank()) &&
            radicalDictIndex.loadedCount.value == 0
        ) {
            ensureRadicalDictLoadedAsync(refreshComposing = false, refreshSymbols = true)
        }
        _uiState.update { state ->
            state.copy(
                overlayState = state.overlayState.copy(
                    query = query,
                    activeTabIndex = syncedTabIdx,
                    activeGroupKey = activeGroupKey,
                    selectedIndex = 0,
                    symbolItems = symbolRepository.searchByGroupKey(query, activeGroupKey, cachedSymbolUsage),
                    pinnedSymbols = AppPrefs.settings.value.pinnedSymbols.toSet()
                )
            )
        }
    }

    fun demoteSymbolCandidateAt(index: Int) : Unit = service.run {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        AppPrefs.demoteSuggestSymbol(cand.commitText)
        Toast.makeText(this, "已降低「${cand.text}」联想频率", Toast.LENGTH_SHORT).show()
        if (state.composingRaw.isNotEmpty()) {
            updateComposing(state.composingRaw, state.composingCursor)
        }
    }

    fun blockSymbolCandidateAt(index: Int) : Unit = service.run {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        AppPrefs.blockSuggestSymbol(cand.commitText)
        Toast.makeText(this, "已屏蔽「${cand.text}」候选联想（可在通用设置恢复）", Toast.LENGTH_SHORT).show()
        if (state.composingRaw.isNotEmpty()) {
            updateComposing(state.composingRaw, state.composingCursor)
        }
    }

    fun editSymbolCandidateAt(index: Int) : Unit = service.run {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        val sym = cand.commitText
        val existing = SymbolRepository.allSymbols.firstOrNull { it.symbol == sym }
            ?: symbolAssetsIndex.lookupBySymbol(sym)
            ?: customLexiconStore.customSymbols.value.firstOrNull { it.symbol == sym }?.let {
                SymbolEntry(it.symbol, it.name, SymbolRepository.CAT_MATH, it.triggers)
            }
            ?: customLexiconStore.customKaomojis.value.firstOrNull { it.symbol == sym }?.let {
                SymbolEntry(it.symbol, it.name, SymbolRepository.CAT_KAOMOJI, it.triggers)
            }
            ?: SymbolEntry(
                symbol = sym,
                name = cand.annotation.ifEmpty { sym },
                category = SymbolRepository.CAT_MATH,
                aliases = listOfNotNull(state.composingRaw.lowercase().takeIf { it.isNotEmpty() })
            )
        startInlineLexiconEdit(existing)
    }

    fun startInlineLexiconEdit(entry: SymbolEntry) : Unit = service.run {
        val cat = when (entry.category) {
            SymbolRepository.CAT_KAOMOJI -> InlineLexiconCategory.KAOMOJI
            SymbolRepository.CAT_EMOJI -> InlineLexiconCategory.EMOJI
            else -> InlineLexiconCategory.SYMBOL
        }
        val isBuiltIn = when (cat) {
            InlineLexiconCategory.KAOMOJI -> symbolAssetsIndex.kaomojiEntries.any { it.symbol == entry.symbol }
            InlineLexiconCategory.EMOJI -> symbolAssetsIndex.emojiEntries.any { it.symbol == entry.symbol }
            else -> true
        }
        val draft = InlineLexiconDraft(
            category = cat,
            trigger = entry.aliases.joinToString(", "),
            body = entry.symbol,
            note = entry.name.takeUnless { it == entry.symbol }.orEmpty(),
            activeField = InlineLexiconField.BODY,
            cursor = entry.symbol.length,
            originalSymbol = entry.symbol,
            originalCategory = cat,
            isBuiltIn = isBuiltIn
        )
        resetComposingOnly()
        closePanel()
        _uiState.update { it.copy(inlineLexiconDraft = draft, isSoft123Page = false) }
    }

    fun startInlineLexiconNew(activeTabIndex: Int) : Unit = service.run {
        val cat = when (activeTabIndex) {
            SymbolRepository.CAT_KAOMOJI -> InlineLexiconCategory.KAOMOJI
            SymbolRepository.CAT_EMOJI -> InlineLexiconCategory.EMOJI
            else -> InlineLexiconCategory.SYMBOL
        }
        val draft = InlineLexiconDraft(
            category = cat,
            trigger = "",
            body = "",
            note = "",
            activeField = InlineLexiconField.BODY,
            cursor = 0
        )
        resetComposingOnly()
        closePanel()
        _uiState.update { it.copy(inlineLexiconDraft = draft, isSoft123Page = false) }
    }

    fun deleteSymbolEntryFromOverlay(entry: SymbolEntry) : Unit = service.run {
        val isKaomoji = entry.category == SymbolRepository.CAT_KAOMOJI
        val isEmoji = entry.category == SymbolRepository.CAT_EMOJI
        val removedFromVGroup = if (entry.category == SymbolRepository.CAT_CUSTOM) {
            var hit = false
            for (g in customLexiconStore.customVGroups.value) {
                if (g.items.any { it.content == entry.symbol }) {
                    customLexiconStore.removeVGroupItem(g.prefix, entry.symbol)
                    hit = true
                }
            }
            hit
        } else false

        if (isKaomoji) {
            val isBuiltIn = symbolAssetsIndex.kaomojiEntries.any { it.symbol == entry.symbol }
            customLexiconStore.removeOrHideKaomoji(entry.symbol, isBuiltIn)
            if (!isBuiltIn) cloudSyncManager.recordDeletedSymbol(this, com.padkeyext.data.sync.SyncSymbolCategory.KAOMOJI, entry.symbol)
        } else if (isEmoji) {
            val isBuiltIn = symbolAssetsIndex.emojiEntries.any { it.symbol == entry.symbol }
            customLexiconStore.removeOrHideEmoji(entry.symbol, isBuiltIn)
            if (!isBuiltIn) cloudSyncManager.recordDeletedSymbol(this, com.padkeyext.data.sync.SyncSymbolCategory.EMOJI, entry.symbol)
        } else if (!removedFromVGroup) {
            val isBuiltIn = SymbolRepository.allSymbols.any { it.symbol == entry.symbol }
            customLexiconStore.removeOrHideSymbol(entry.symbol, isBuiltIn = isBuiltIn)
            if (!isBuiltIn) cloudSyncManager.recordDeletedSymbol(this, com.padkeyext.data.sync.SyncSymbolCategory.SYMBOL, entry.symbol)
            if (entry.category == SymbolRepository.CAT_CUSTOM) {
                val isBuiltInKm = symbolAssetsIndex.kaomojiEntries.any { it.symbol == entry.symbol }
                customLexiconStore.removeOrHideKaomoji(entry.symbol, isBuiltIn = isBuiltInKm)
                if (!isBuiltInKm) cloudSyncManager.recordDeletedSymbol(this, com.padkeyext.data.sync.SyncSymbolCategory.KAOMOJI, entry.symbol)
                val isBuiltInEm = symbolAssetsIndex.emojiEntries.any { it.symbol == entry.symbol }
                customLexiconStore.removeOrHideEmoji(entry.symbol, isBuiltIn = isBuiltInEm)
                if (!isBuiltInEm) cloudSyncManager.recordDeletedSymbol(this, com.padkeyext.data.sync.SyncSymbolCategory.EMOJI, entry.symbol)
            }
        }
        val ov = _uiState.value.overlayState
        if (ov.mode == PanelMode.SYMBOL) {
            updateSymbolGroupFilter(ov.query, ov.activeGroupKey)
        }
        Toast.makeText(this, "已移除「${entry.symbol.replace('\n', ' ').take(10)}」并同步", Toast.LENGTH_SHORT).show()
    }

    fun cycleInlineLexiconCategory() : Unit = service.run {
        _uiState.update { st ->
            val d = st.inlineLexiconDraft ?: return@update st
            st.copy(inlineLexiconDraft = d.copy(category = d.category.next()))
        }
    }

    fun selectInlineLexiconField(field: InlineLexiconField, cursorPos: Int?) : Unit = service.run {
        if (_uiState.value.composingRaw.isNotEmpty()) {
            commitRawComposing()
        }
        _uiState.update { st ->
            val d = st.inlineLexiconDraft ?: return@update st
            st.copy(inlineLexiconDraft = d.focusField(field, cursorPos))
        }
    }

    fun cancelInlineLexiconDraft() : Unit = service.run {
        resetComposingOnly()
        _uiState.update { it.copy(inlineLexiconDraft = null) }
    }

    fun saveInlineLexiconDraft() : Unit = service.run {
        if (_uiState.value.composingRaw.isNotEmpty()) {
            commitRawComposing()
        }
        val draft = _uiState.value.inlineLexiconDraft ?: return
        val cleanBody = draft.body.trim()
        if (cleanBody.isEmpty()) {
            Toast.makeText(this, "「本体」不能为空", Toast.LENGTH_SHORT).show()
            return
        }
        val rawTriggers = draft.trigger
            .split(',', '，', ';', '；', ' ')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
        val cleanNote = draft.note.trim().ifEmpty { cleanBody.take(10) }

        // If the symbol body changed OR the category changed, cleanly remove/hide from the original store first
        val origSym = draft.originalSymbol
        val origCat = draft.originalCategory ?: draft.category
        if (origSym != null && (origSym != cleanBody || origCat != draft.category)) {
            when (origCat) {
                InlineLexiconCategory.KAOMOJI -> { customLexiconStore.removeOrHideKaomoji(origSym, draft.isBuiltIn); if (!draft.isBuiltIn) cloudSyncManager.recordDeletedSymbol(this, com.padkeyext.data.sync.SyncSymbolCategory.KAOMOJI, origSym) }
                InlineLexiconCategory.EMOJI -> { customLexiconStore.removeOrHideEmoji(origSym, draft.isBuiltIn); if (!draft.isBuiltIn) cloudSyncManager.recordDeletedSymbol(this, com.padkeyext.data.sync.SyncSymbolCategory.EMOJI, origSym) }
                InlineLexiconCategory.SYMBOL -> { customLexiconStore.removeOrHideSymbol(origSym, draft.isBuiltIn); if (!draft.isBuiltIn) cloudSyncManager.recordDeletedSymbol(this, com.padkeyext.data.sync.SyncSymbolCategory.SYMBOL, origSym) }
                InlineLexiconCategory.PHRASE -> Unit
            }
        }

        when (draft.category) {
            InlineLexiconCategory.KAOMOJI -> {
                val triggers = rawTriggers.ifEmpty { listOf("zdy${System.currentTimeMillis() % 10000}") }
                customLexiconStore.upsertCustomKaomoji(
                    CustomSymbolRecord(symbol = cleanBody, name = cleanNote, triggers = triggers)
                )
            }
            InlineLexiconCategory.EMOJI -> {
                val triggers = rawTriggers.ifEmpty { listOf("zdy${System.currentTimeMillis() % 10000}") }
                customLexiconStore.upsertCustomEmoji(
                    CustomSymbolRecord(symbol = cleanBody, name = cleanNote, triggers = triggers)
                )
            }
            InlineLexiconCategory.SYMBOL -> {
                val triggers = rawTriggers.ifEmpty { listOf("zdy${System.currentTimeMillis() % 10000}") }
                customLexiconStore.upsertCustomSymbol(
                    CustomSymbolRecord(symbol = cleanBody, name = cleanNote, triggers = triggers)
                )
            }
            InlineLexiconCategory.PHRASE -> {
                val codes = rawTriggers.ifEmpty {
                    Toast.makeText(this, "自定义短语需要填写触发编码", Toast.LENGTH_SHORT).show()
                    return
                }
                serviceScope.launch(Dispatchers.IO) {
                    val nowMs = System.currentTimeMillis()
                    val entities = codes.map { code ->
                        UserWordEntity(
                            code = code,
                            word = cleanBody,
                            weight = 120_000,
                            useCount = 1,
                            lastUsedAt = nowMs,
                            isCustom = true
                        )
                    }
                    database.userWordDao().upsertAll(entities)
                }
            }
        }
        _uiState.update { it.copy(inlineLexiconDraft = null) }
        Toast.makeText(this, "已保存并同步「${cleanBody.take(12)}」", Toast.LENGTH_SHORT).show()
    }

    fun forgetCandidateAt(index: Int) : Unit = service.run {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        val raw = state.composingRaw
        if (raw.isEmpty()) return
        val canonical = resolveCanonicalPinyinCode(raw, state, isFullComposing = true)
            .ifEmpty { raw.lowercase().replace("'", "") }
        pinyinEngine.forgetLearnedWordAsync(canonical, cand.commitText, serviceScope, database)
        cloudSyncManager.recordDeletedWord(this, canonical, cand.commitText)
        serviceScope.launch(Dispatchers.IO) {
            database.userWordDao().deleteExact(canonical, cand.commitText)
            val allWords = database.userWordDao().getAllWords()
            pinyinEngine.updateUserWords(allWords)
            withContext(Dispatchers.Main) {
                if (_uiState.value.composingRaw == raw) {
                    updateComposing(raw, _uiState.value.composingCursor)
                }
            }
        }
    }

    fun pinCandidateTopAt(index: Int) : Unit = service.run {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        val raw = state.composingRaw
        if (raw.isEmpty()) return
        val canonical = resolveCanonicalPinyinCode(raw, state, isFullComposing = true)
        if (canonical.isEmpty()) return
        serviceScope.launch(Dispatchers.IO) {
            database.userWordDao().upsert(
                UserWordEntity(
                    code = canonical,
                    word = cand.commitText,
                    weight = 140_000,
                    useCount = 10,
                    isCustom = true
                )
            )
            val allWords = database.userWordDao().getAllWords()
            pinyinEngine.updateUserWords(allWords)
            withContext(Dispatchers.Main) {
                if (_uiState.value.composingRaw == raw) {
                    updateComposing(_uiState.value.composingRaw, _uiState.value.composingCursor)
                }
            }
        }
    }

    fun recordSymbolUsageAsync(symbol: String) : Unit = service.run {
        val now = System.currentTimeMillis()
        val prev = cachedSymbolUsage[symbol]
        val updated = SymbolUsageEntity(
            symbol = symbol,
            useCount = (prev?.useCount ?: 0) + 1,
            lastUsedAt = now
        )
        cachedSymbolUsage = cachedSymbolUsage + (symbol to updated)
        serviceScope.launch {
            database.symbolUsageDao().upsert(updated)
        }
    }

    suspend fun refreshSymbolUsageFromDb() = service.run {
        cachedSymbolUsage = database.symbolUsageDao().getAllUsage().associateBy { it.symbol }
    }

    fun destroy() = service.run { }

}
