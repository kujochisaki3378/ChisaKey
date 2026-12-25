package com.padkeyext.service

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.ClipEntity
import com.padkeyext.data.db.ClipboardRepository
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.ime.PadKeyImeService
import com.padkeyext.model.ClipPreviewItem
import com.padkeyext.model.OverlayUiState
import com.padkeyext.model.PanelMode
import com.padkeyext.overlay.OverlayWindowManager
import com.padkeyext.ui.overlay.OverlayCallbacks
import com.padkeyext.ui.overlay.OverlayPanel
import com.padkeyext.ui.overlay.computeSymbolColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Core AccessibilityService:
 * - Customizable global shortcuts + per-app ignore list + Paste Stack (Alt+Q).
 * - Sensitive clipboard filtering (EXTRA_IS_SENSITIVE + ignored packages).
 * - Touch/stylus + pure keyboard dual interaction in non-focusable Compose overlay.
 * - Full 132K+ radical-pinyin search with tone-marked pinyin + Frecency learning.
 */
class KeyInterceptAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var overlayWindowManager: OverlayWindowManager
    private lateinit var clipboardManager: ClipboardManager
    private lateinit var database: AppDatabase

    private val _uiState = MutableStateFlow(OverlayUiState())
    private var cachedFocusNode: AccessibilityNodeInfo? = null
    private val swallowedKeyCodes = mutableSetOf<Int>()
    private val pasteQueue = mutableListOf<ClipEntity>()
    private val pasteQueueLock = Any()

    @Volatile
    private var currentForegroundPackage: String? = null

    @Volatile
    private var cachedClips: List<ClipEntity> = emptyList()

    @Volatile
    private var cachedSymbolUsage: Map<String, SymbolUsageEntity> = emptyMap()

    @Volatile
    private var suppressedSystemClipTexts: Set<String> = emptySet()

    @Volatile
    private var radicalDictLoading = false

    private val overlayCallbacks = OverlayCallbacks(
        onClose = { closePanel() },
        onSwitchMode = { targetMode -> openOrSwitchPanel(targetMode) },
        onSelectClipTab = { tabIdx -> selectClipboardTab(tabIdx) },
        onSelectClip = { index, cleanPaste -> commitClipboardAt(index, cleanPaste) },
        onCommitCustomText = { text -> if (text.isNotEmpty()) commitText(text) },
        onTogglePinClip = { id -> togglePinClipById(id) },
        onDeleteClip = { id -> deleteClipById(id) },
        onToggleQueueClip = { id -> toggleQueueClipById(id) },
        onPasteNextQueue = { pasteNextFromQueue() },
        onSelectSymbolTab = { tabIdx -> updateSymbolFilter(_uiState.value.query, tabIdx) },
        onSelectSymbolGroup = { groupKey -> updateSymbolGroupFilter(_uiState.value.query, groupKey) },
        onSelectSymbol = { symbol ->
            recordSymbolUsageAsync(symbol)
            commitText(symbol)
        },
        onDragMove = { dxPx, dyPx ->
            overlayWindowManager.moveBy(dxPx, dyPx)
        },
        onDragEnd = {
            overlayWindowManager.saveCurrentPosition()
        },
        onResizeDelta = { dWidthDp, dHeightDp ->
            _uiState.update { state ->
                val newW = (state.overlayWidthDp + dWidthDp)
                    .coerceIn(AppPrefs.MIN_OVERLAY_WIDTH_DP, AppPrefs.MAX_OVERLAY_WIDTH_DP)
                val newH = (state.overlayHeightDp + dHeightDp)
                    .coerceIn(AppPrefs.MIN_OVERLAY_HEIGHT_DP, AppPrefs.MAX_OVERLAY_HEIGHT_DP)
                state.copy(overlayWidthDp = newW, overlayHeightDp = newH)
            }
        },
        onResizeEnd = {
            val st = _uiState.value
            AppPrefs.setOverlaySize(st.overlayWidthDp, st.overlayHeightDp)
        },
        onResetBounds = {
            overlayWindowManager.resetPosition()
            _uiState.update {
                it.copy(
                    overlayWidthDp = AppPrefs.DEFAULT_OVERLAY_WIDTH_DP,
                    overlayHeightDp = AppPrefs.DEFAULT_OVERLAY_HEIGHT_DP
                )
            }
        }
    )

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        // When PadKeyImeService is active, it already owns system clipboard capture; skip here
        // to avoid duplicate listener work and concurrent Room DB writes (observeAllClips stays synced).
        if (PadKeyImeService.isImeRunning.value) {
            return@OnPrimaryClipChangedListener
        }
        captureLiveClipboardAsync(fromClipChangedEvent = true)
    }

    private fun recycleNodeSafely(node: AccessibilityNodeInfo?) {
        if (node != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            runCatching { node.recycle() }
        }
    }

    private fun updateCachedFocusNode(newNode: AccessibilityNodeInfo?) {
        val old = cachedFocusNode
        if (old === newNode) return
        cachedFocusNode = newNode
        recycleNodeSafely(old)
    }

    private fun obtainNodeCopySafely(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                AccessibilityNodeInfo(node)
            } else {
                @Suppress("DEPRECATION")
                AccessibilityNodeInfo.obtain(node)
            }
        }.getOrNull()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isRunning.value = true
        AppPrefs.init(applicationContext)
        overlayWindowManager = OverlayWindowManager(this)
        clipboardManager = getSystemService(ClipboardManager::class.java)
        database = AppDatabase.getInstance(applicationContext)

        try {
            clipboardManager.addPrimaryClipChangedListener(clipListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register clip listener", e)
        }

        serviceScope.launch {
            // B8: RadicalDictIndex (132K u-mode lookup entries) is loaded lazily on first radical-tab
            // switch / symbol search instead of during accessibility service startup.
            refreshCachesFromDb()
            captureLiveClipboardInternal()
            database.clipDao().observeAllClips().collect { clips ->
                cachedClips = clips
            }
        }
        Log.i(TAG, "KeyInterceptAccessibilityService connected (Stage 6)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()?.takeIf { it.isNotBlank() }
            if (pkg != null && pkg != packageName) {
                currentForegroundPackage = pkg
            }
            // Clear and recycle cached focus node when switching windows (keep only while our
            // own overlay panel window is actively open over the target input).
            if (pkg != packageName || _uiState.value.mode == PanelMode.NONE) {
                updateCachedFocusNode(null)
            }
        }

        if (_uiState.value.mode == PanelMode.NONE &&
            (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
                event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED)
        ) {
            event.source?.let { node ->
                val isPassword = node.isPassword
                if (isPassword || !TextInjector.isDirectlyEditable(node)) {
                    recycleNodeSafely(node)
                    if (isPassword) {
                        updateCachedFocusNode(null)
                    }
                } else {
                    updateCachedFocusNode(node)
                }
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val currentMode = _uiState.value.mode
        if (currentMode == PanelMode.NONE && PadKeyImeService.isSessionActive) {
            return false
        }

        if (event.action == KeyEvent.ACTION_UP) {
            if (swallowedKeyCodes.remove(event.keyCode)) {
                return true
            }
            if (currentMode != PanelMode.NONE && !isModifierKey(event.keyCode)) {
                return true
            }
            return false
        }

        if (event.action != KeyEvent.ACTION_DOWN) {
            return currentMode != PanelMode.NONE && !isModifierKey(event.keyCode)
        }

        val settings = AppPrefs.settings.value

        // 1. Panel closed: obey ignored apps, check global hotkeys & Alt+Q sequential paste
        if (currentMode == PanelMode.NONE) {
            val fgPkg = currentForegroundPackage
            if (fgPkg != null && fgPkg in settings.ignoredPackages) {
                return false
            }

            if (event.repeatCount == 0) {
                if (settings.clipboardHotkey.matches(event)) {
                    swallowedKeyCodes.add(event.keyCode)
                    openOrSwitchPanel(PanelMode.CLIPBOARD)
                    return true
                }
                if (settings.symbolHotkey.matches(event)) {
                    swallowedKeyCodes.add(event.keyCode)
                    openOrSwitchPanel(PanelMode.SYMBOL)
                    return true
                }
                if (synchronized(pasteQueueLock) { pasteQueue.isNotEmpty() } && event.isAltPressed && !event.isCtrlPressed &&
                    !event.isShiftPressed && event.keyCode == KeyEvent.KEYCODE_Q
                ) {
                    swallowedKeyCodes.add(event.keyCode)
                    pasteNextFromQueue()
                    return true
                }
            }
            return false
        }

        // 2. Panel open: let modifier keys update metastate cleanly
        if (isModifierKey(event.keyCode)) {
            return false
        }

        swallowedKeyCodes.add(event.keyCode)
        return handlePanelKeyDown(event, currentMode)
    }

    private fun handlePanelKeyDown(event: KeyEvent, mode: PanelMode): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE || event.keyCode == KeyEvent.KEYCODE_BACK) {
            closePanel()
            return true
        }

        val settings = AppPrefs.settings.value

        if (settings.clipboardHotkey.matches(event)) {
            if (mode == PanelMode.CLIPBOARD) closePanel() else openOrSwitchPanel(PanelMode.CLIPBOARD)
            return true
        }
        if (settings.symbolHotkey.matches(event)) {
            if (mode == PanelMode.SYMBOL) closePanel() else openOrSwitchPanel(PanelMode.SYMBOL)
            return true
        }

        if (mode == PanelMode.CLIPBOARD && event.isAltPressed && !event.isCtrlPressed) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_P -> {
                    _uiState.value.clipboardItems.getOrNull(_uiState.value.selectedIndex)?.let {
                        togglePinClipById(it.id)
                    }
                    return true
                }
                KeyEvent.KEYCODE_A -> {
                    _uiState.value.clipboardItems.getOrNull(_uiState.value.selectedIndex)?.let {
                        toggleQueueClipById(it.id)
                    }
                    return true
                }
                KeyEvent.KEYCODE_Q -> {
                    if (synchronized(pasteQueueLock) { pasteQueue.isNotEmpty() }) {
                        pasteNextFromQueue()
                    }
                    return true
                }
                in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                    commitClipboardAt(event.keyCode - KeyEvent.KEYCODE_1, cleanPaste = event.isShiftPressed)
                    return true
                }
            }
        }

        val state = _uiState.value
        val itemCount = when (mode) {
            PanelMode.CLIPBOARD -> state.clipboardItems.size
            PanelMode.SYMBOL -> state.symbolItems.size
            PanelMode.NONE -> 0
        }

        if (mode == PanelMode.CLIPBOARD &&
            (event.keyCode == KeyEvent.KEYCODE_FORWARD_DEL ||
                (event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_D))
        ) {
            state.clipboardItems.getOrNull(state.selectedIndex)?.let { deleteClipById(it.id) }
            return true
        }

        val symCols = computeSymbolColumns(state.overlayWidthDp, state.activeTabIndex, state.query.isEmpty())
        when {
            event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                (event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_N) -> {
                val step = if (mode == PanelMode.SYMBOL) symCols else 1
                moveSelection(+step, itemCount)
                return true
            }
            event.keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                (event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_P) -> {
                val step = if (mode == PanelMode.SYMBOL) symCols else 1
                moveSelection(-step, itemCount)
                return true
            }
            event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && mode == PanelMode.SYMBOL -> {
                moveSelection(+1, itemCount)
                return true
            }
            event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && mode == PanelMode.SYMBOL -> {
                moveSelection(-1, itemCount)
                return true
            }
        }

        if (event.keyCode == KeyEvent.KEYCODE_TAB) {
            if (mode == PanelMode.SYMBOL) {
                val visible = com.padkeyext.data.symbol.SymbolGroupModel.resolveVisibleDescriptors(
                    orderKeys = settings.symbolGroupOrder,
                    legacyIntOrder = settings.symbolCategoryOrder,
                    hiddenGroupKeys = settings.hiddenSymbolGroups,
                    customGroups = com.padkeyext.data.symbol.CustomLexiconStore.customVGroups.value
                )
                if (visible.isNotEmpty()) {
                    val curIdx = visible.indexOfFirst { it.key == state.activeGroupKey }.let { if (it >= 0) it else 0 }
                    val delta = if (event.isShiftPressed) -1 else +1
                    val nextKey = visible[((curIdx + delta) % visible.size + visible.size) % visible.size].key
                    updateSymbolGroupFilter(query = state.query, activeGroupKey = nextKey)
                }
            } else if (mode == PanelMode.CLIPBOARD) {
                val nextTab = if (state.clipboardTabIndex == 0) 1 else 0
                selectClipboardTab(nextTab)
            }
            return true
        }

        if (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            commitSelectedItem(cleanPaste = event.isShiftPressed)
            return true
        }

        if (mode == PanelMode.CLIPBOARD && state.query.isEmpty() &&
            event.keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9
        ) {
            commitClipboardAt(event.keyCode - KeyEvent.KEYCODE_1, cleanPaste = event.isShiftPressed)
            return true
        }

        if (event.keyCode == KeyEvent.KEYCODE_DEL) {
            if (state.query.isNotEmpty()) {
                updateQuery(mode, state.query.dropLast(1), state.activeTabIndex)
            }
            return true
        }

        val unicode = event.unicodeChar
        if (unicode != 0 && !event.isCtrlPressed && !event.isAltPressed) {
            val ch = unicode.toChar()
            if (!ch.isISOControl()) {
                updateQuery(mode, state.query + ch, state.activeTabIndex)
                return true
            }
        }

        return true
    }

    private fun openOrSwitchPanel(targetMode: PanelMode) {
        if (_uiState.value.mode == PanelMode.NONE) {
            TextInjector.findActiveInputNode(this)?.let { node ->
                if (node.isPassword) {
                    recycleNodeSafely(node)
                    updateCachedFocusNode(null)
                } else {
                    updateCachedFocusNode(node)
                }
            }
        }

        val settings = AppPrefs.settings.value

        when (targetMode) {
            PanelMode.CLIPBOARD -> {
                captureLiveClipboardAsync(refreshUiIfClipboardOpen = true)
                _uiState.value = OverlayUiState(
                    mode = PanelMode.CLIPBOARD,
                    query = "",
                    selectedIndex = 0,
                    clipboardTabIndex = 0,
                    clipboardItems = buildFilteredClipItems("", tabIndex = 0),
                    pasteQueueCount = synchronized(pasteQueueLock) { pasteQueue.size },
                    clipboardHotkeyLabel = settings.clipboardHotkey.label,
                    symbolHotkeyLabel = settings.symbolHotkey.label,
                    overlayWidthDp = settings.overlayWidthDp,
                    overlayHeightDp = settings.overlayHeightDp
                )
            }
            PanelMode.SYMBOL -> {
                _uiState.value = OverlayUiState(
                    mode = PanelMode.SYMBOL,
                    query = "",
                    selectedIndex = 0,
                    activeTabIndex = 0,
                    symbolItems = SymbolRepository.search("", 0, cachedSymbolUsage),
                    clipboardHotkeyLabel = settings.clipboardHotkey.label,
                    symbolHotkeyLabel = settings.symbolHotkey.label,
                    overlayWidthDp = settings.overlayWidthDp,
                    overlayHeightDp = settings.overlayHeightDp
                )
            }
            PanelMode.NONE -> Unit
        }

        if (!overlayWindowManager.isShowing) {
            val shown = overlayWindowManager.show {
                val uiState by _uiState.collectAsState()
                OverlayPanel(state = uiState, callbacks = overlayCallbacks)
            }
            if (!shown) {
                _uiState.value = OverlayUiState(mode = PanelMode.NONE)
                Toast.makeText(this, "悬浮窗显示失败，请在系统设置开启悬浮窗权限", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun closePanel() {
        _uiState.value = OverlayUiState(mode = PanelMode.NONE)
        overlayWindowManager.hide()
    }

    private fun selectClipboardTab(tabIndex: Int) {
        _uiState.update { state ->
            val updated = buildFilteredClipItems(state.query, tabIndex = tabIndex)
            state.copy(
                clipboardTabIndex = tabIndex,
                selectedIndex = 0,
                clipboardItems = updated
            )
        }
    }

    private fun moveSelection(delta: Int, count: Int) {
        if (count <= 0) return
        _uiState.update { state ->
            val next = (state.selectedIndex + delta).coerceIn(0, count - 1)
            state.copy(selectedIndex = next)
        }
    }

    private fun updateQuery(mode: PanelMode, query: String, activeTabIndex: Int) {
        when (mode) {
            PanelMode.CLIPBOARD -> {
                _uiState.update {
                    it.copy(
                        query = query,
                        selectedIndex = 0,
                        clipboardItems = buildFilteredClipItems(query, it.clipboardTabIndex)
                    )
                }
            }
            PanelMode.SYMBOL -> updateSymbolFilter(query, activeTabIndex)
            PanelMode.NONE -> Unit
        }
    }

    private fun updateSymbolFilter(query: String, activeTabIndex: Int) {
        updateSymbolGroupFilter(query, com.padkeyext.data.symbol.SymbolGroupKey.builtIn(activeTabIndex))
    }

    private fun updateSymbolGroupFilter(query: String, activeGroupKey: String) {
        val syncedTabIdx = com.padkeyext.data.symbol.SymbolGroupKey.builtInIdOf(activeGroupKey) ?: SymbolRepository.CAT_CUSTOM
        if ((syncedTabIdx == SymbolRepository.CAT_RADICAL || query.isNotBlank()) &&
            RadicalDictIndex.loadedCount.value == 0
        ) {
            ensureRadicalDictLoadedAsync()
        }
        _uiState.update {
            it.copy(
                query = query,
                activeTabIndex = syncedTabIdx,
                activeGroupKey = activeGroupKey,
                selectedIndex = 0,
                symbolItems = SymbolRepository.searchByGroupKey(query, activeGroupKey, cachedSymbolUsage)
            )
        }
    }

    private fun buildFilteredClipItems(query: String, tabIndex: Int): List<ClipPreviewItem> {
        val queueOrderById = synchronized(pasteQueueLock) {
            pasteQueue.mapIndexed { idx, entity -> entity.id to (idx + 1) }.toMap()
        }
        return ClipboardRepository.buildFilteredClipItems(
            cachedClips = cachedClips,
            query = query,
            tabIndex = tabIndex,
            pasteQueueOrderById = queueOrderById
        )
    }

    private fun togglePinClipById(id: Long) {
        val target = cachedClips.firstOrNull { it.id == id } ?: return
        val newPinned = !target.isPinned
        val now = System.currentTimeMillis()

        cachedClips = cachedClips.map {
            if (it.id == id) it.copy(isPinned = newPinned, updatedAt = now) else it
        }
        refreshClipboardUi()

        serviceScope.launch {
            database.clipDao().setPinned(id, newPinned, now)
            refreshCachesFromDb()
        }
    }

    private fun deleteClipById(id: Long) {
        val deletedText = cachedClips.firstOrNull { it.id == id }?.text
        cachedClips = cachedClips.filterNot { it.id == id }
        synchronized(pasteQueueLock) { pasteQueue.removeAll { it.id == id } }
        if (!deletedText.isNullOrBlank()) {
            ClipboardRepository.invalidateRecentSavedText(deletedText)
            suppressedSystemClipTexts = (suppressedSystemClipTexts + deletedText).toList().takeLast(16).toSet()
            val live = extractSafeClipboardText()
            if (live == deletedText && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { clipboardManager.clearPrimaryClip() }
            }
        }
        refreshClipboardUi()

        serviceScope.launch {
            database.clipDao().deleteById(id)
            refreshCachesFromDb()
        }
    }

    private fun toggleQueueClipById(id: Long) {
        synchronized(pasteQueueLock) {
            val existingIdx = pasteQueue.indexOfFirst { it.id == id }
            if (existingIdx >= 0) {
                pasteQueue.removeAt(existingIdx)
            } else {
                val entity = cachedClips.firstOrNull { it.id == id } ?: return
                pasteQueue.add(entity)
            }
        }
        refreshClipboardUi()
    }

    private fun pasteNextFromQueue() {
        val (nextItem, remaining) = synchronized(pasteQueueLock) {
            val item = pasteQueue.removeFirstOrNull() ?: return
            item to pasteQueue.size
        }
        recordClipUsageAsync(nextItem.id)
        commitText(nextItem.text)
        if (remaining > 0) {
            Toast.makeText(this, "顺序粘贴完成，队列剩余 $remaining 项 (Alt+Q 继续)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "顺序队列已全部粘贴完毕", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshClipboardUi() {
        _uiState.update { state ->
            val updated = buildFilteredClipItems(state.query, state.clipboardTabIndex)
            state.copy(
                clipboardItems = updated,
                pasteQueueCount = synchronized(pasteQueueLock) { pasteQueue.size },
                selectedIndex = state.selectedIndex.coerceIn(0, (updated.size - 1).coerceAtLeast(0))
            )
        }
    }

    private fun commitSelectedItem(cleanPaste: Boolean = false) {
        val state = _uiState.value
        when (state.mode) {
            PanelMode.CLIPBOARD -> commitClipboardAt(state.selectedIndex, cleanPaste)
            PanelMode.SYMBOL -> {
                val symbol = state.symbolItems.getOrNull(state.selectedIndex)?.symbol ?: return
                recordSymbolUsageAsync(symbol)
                commitText(symbol)
            }
            PanelMode.NONE -> Unit
        }
    }

    private fun commitClipboardAt(index: Int, cleanPaste: Boolean = false) {
        val item = _uiState.value.clipboardItems.getOrNull(index) ?: return
        recordClipUsageAsync(item.id)
        val finalText = if (cleanPaste) {
            SmartInputHelper.cleanTextForPaste(item.text)
        } else {
            item.text
        }
        commitText(finalText)
    }

    private fun commitText(text: String) {
        val nodeSnapshot = obtainNodeCopySafely(cachedFocusNode)
        closePanel()
        mainHandler.postDelayed({
            try {
                val result = TextInjector.inject(
                    service = this,
                    cachedNode = nodeSnapshot,
                    text = text,
                    writeClipboard = ::writeClipboardInternally
                )
                if (result == InjectionResult.COPIED_FALLBACK) {
                    Toast.makeText(this, "目标输入框不支持直注，已复制请按 Ctrl+V", Toast.LENGTH_SHORT).show()
                }
            } finally {
                recycleNodeSafely(nodeSnapshot)
            }
        }, 50L)
    }

    private fun writeClipboardInternally(text: String) {
        ClipboardRepository.recordInternalWrite(text)
        try {
            clipboardManager.setPrimaryClip(ClipData.newPlainText("ChisaKey", text))
        } catch (e: Exception) {
            ClipboardRepository.clearInternalWriteRecord(text)
            Log.w(TAG, "Failed to write clipboard internally", e)
        }
    }

    private fun extractSafeClipboardText(): String? =
        ClipboardRepository.extractSafeClipboardText(
            context = this,
            clipboardManager = clipboardManager,
            foregroundPackage = currentForegroundPackage
        )

    private fun captureLiveClipboardAsync(
        refreshUiIfClipboardOpen: Boolean = false,
        fromClipChangedEvent: Boolean = false
    ) {
        val liveText = extractSafeClipboardText() ?: return
        if (ClipboardRepository.shouldSkipInternalWriteEcho(liveText)) return
        if (fromClipChangedEvent) {
            suppressedSystemClipTexts = emptySet()
        } else if (liveText in suppressedSystemClipTexts) {
            return
        }

        serviceScope.launch {
            val saved = saveClipboardText(liveText)
            if (saved || refreshUiIfClipboardOpen) {
                refreshCachesFromDb()
            }
            if (refreshUiIfClipboardOpen) {
                mainHandler.post {
                    if (_uiState.value.mode == PanelMode.CLIPBOARD) {
                        refreshClipboardUi()
                    }
                }
            }
        }
    }

    private suspend fun captureLiveClipboardInternal() {
        val liveText = extractSafeClipboardText() ?: return
        if (ClipboardRepository.shouldSkipInternalWriteEcho(liveText)) return
        if (liveText in suppressedSystemClipTexts) return
        if (saveClipboardText(liveText)) {
            refreshCachesFromDb()
        }
    }

    private suspend fun saveClipboardText(text: String): Boolean =
        ClipboardRepository.saveClipboardText(database.clipDao(), text)

    private fun recordClipUsageAsync(id: Long) {
        val now = System.currentTimeMillis()
        cachedClips = cachedClips.map {
            if (it.id == id) it.copy(useCount = it.useCount + 1, lastUsedAt = now, updatedAt = now) else it
        }
        serviceScope.launch {
            database.clipDao().recordUse(id, now)
            refreshCachesFromDb()
        }
    }

    private fun recordSymbolUsageAsync(symbol: String) {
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

    private suspend fun refreshCachesFromDb() {
        cachedClips = database.clipDao().getAllClips()
        cachedSymbolUsage = database.symbolUsageDao().getAllUsage().associateBy { it.symbol }
    }

    /**
     * B8: loads RadicalDictIndex's 132K entries on demand (radical tab / non-empty symbol search)
     * off the main thread, then re-runs the open symbol search so results fill in. Never blocks UI.
     */
    private fun ensureRadicalDictLoadedAsync() {
        if (RadicalDictIndex.loadedCount.value > 0 || radicalDictLoading) return
        radicalDictLoading = true
        serviceScope.launch(Dispatchers.IO) {
            RadicalDictIndex.ensureLoaded(applicationContext)
            radicalDictLoading = false
            if (RadicalDictIndex.loadedCount.value == 0) return@launch
            mainHandler.post {
                val st = _uiState.value
                if (st.mode == PanelMode.SYMBOL) {
                    updateSymbolFilter(st.query, st.activeTabIndex)
                }
            }
        }
    }

    private fun isModifierKey(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_ALT_LEFT ||
            keyCode == KeyEvent.KEYCODE_ALT_RIGHT ||
            keyCode == KeyEvent.KEYCODE_CTRL_LEFT ||
            keyCode == KeyEvent.KEYCODE_CTRL_RIGHT ||
            keyCode == KeyEvent.KEYCODE_SHIFT_LEFT ||
            keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT ||
            keyCode == KeyEvent.KEYCODE_META_LEFT ||
            keyCode == KeyEvent.KEYCODE_META_RIGHT
    }

    override fun onInterrupt() {
        closePanel()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isRunning.value = false
        updateCachedFocusNode(null)
        closePanel()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isRunning.value = false
        updateCachedFocusNode(null)
        try {
            clipboardManager.removePrimaryClipChangedListener(clipListener)
        } catch (_: Exception) {
        }
        closePanel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PadKeyExt"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    }
}
