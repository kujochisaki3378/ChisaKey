package com.padkeyext.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.hardware.input.InputManager
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.ClipEntity
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.japanese.JapaneseEngine
import com.padkeyext.data.japanese.RomajiConverter
import com.padkeyext.data.pinyin.CloudPinyinClient
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.ChemFormulaEngine
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CandidatePositionMode
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.HwSoftKeyboardPolicy
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PostDeleteMode
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomSymbolRecord
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolEntry
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.ui.ClipboardEditActivity
import com.padkeyext.ui.MainActivity
import com.padkeyext.model.ClipPreviewItem
import com.padkeyext.model.OverlayUiState
import com.padkeyext.model.PanelMode
import com.padkeyext.model.formatRelativeTime
import com.padkeyext.overlay.ComposeLifecycleOwner
import com.padkeyext.overlay.CursorRectF
import com.padkeyext.overlay.FloatingImeBarManager
import com.padkeyext.overlay.OverlayWindowManager
import com.padkeyext.ui.overlay.OverlayCallbacks
import com.padkeyext.ui.overlay.OverlayPanel
import com.padkeyext.ui.overlay.computeSymbolColumns
import com.padkeyext.ui.theme.PadKeyExtTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full physical-keyboard Android system InputMethodService (Route A):
 * - Ultra-slim bottom composing bar + freely draggable/resizable floating overlay window.
 * - Typo corrector + Configurable Fuzzy Pinyin + DP sentence + Cloud Pinyin (google.cn).
 * - Inline 'u' radical-pinyin lookup + Custom dictionary + Long-press Scenario A & B.
 */
class PadKeyImeService : InputMethodService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleOwner = ComposeLifecycleOwner()

    private lateinit var overlayWindowManager: OverlayWindowManager
    private lateinit var floatingImeBarManager: FloatingImeBarManager
    private lateinit var clipboardManager: ClipboardManager
    private lateinit var inputManager: InputManager
    private lateinit var database: AppDatabase

    private val _uiState = MutableStateFlow(ImeUiState())
    private val swallowedKeyCodes = mutableSetOf<Int>()
    private val pasteQueue = mutableListOf<ClipEntity>()
    private var cloudJob: Job? = null
    private var inputRootView: View? = null
    private val touchableRect = Rect()
    private var isEditableFieldActive = false
    private val cursorPts = FloatArray(4)
    private var swipeDeleteAnchorEnd = -1
    private var swipeClearedComposingLock = false
    private var editSelectionAnchor = -1
    private var lastDeletedUndoText = ""
    private var lastClipboardCommitText = ""
    private val clearUndoRunnable = Runnable {
        lastDeletedUndoText = ""
        _uiState.update { it.copy(canUndoSoftDelete = false) }
    }

    @Volatile
    private var cachedClips: List<ClipEntity> = emptyList()

    @Volatile
    private var cachedSymbolUsage: Map<String, SymbolUsageEntity> = emptyMap()

    @Volatile
    private var lastInternalClipWriteAtMs = 0L

    private var shiftAloneCandidate = false
    private var quoteOpenSingle = true
    private var quoteOpenDouble = true

    private var pendingPhraseCode = ""
    private var pendingPhraseWord = ""
    private var lastCommittedPinyinCode = ""
    private var lastCommittedWord = ""
    private var lastCommittedAtMs = 0L
    private var returnTo123AfterOverlay = false

    private var pendingLongPressKey: Int? = null
    private var longPressTriggeredKey: Int? = null
    private var longPressFromComposing: Boolean = false
    private val longPressRunnable = Runnable {
        val key = pendingLongPressKey ?: return@Runnable
        val secondary = resolveLongPressSymbol(key) ?: return@Runnable
        val ic = currentInputConnection ?: return@Runnable
        if (longPressFromComposing && _uiState.value.composingRaw.isNotEmpty()) {
            val raw = _uiState.value.composingRaw
            val cur = _uiState.value.composingCursor.coerceIn(0, raw.length)
            val trimmed = if (cur > 0) raw.removeRange(cur - 1, cur) else raw.dropLast(1)
            resetComposingOnly()
            if (trimmed.isNotEmpty()) {
                commitDirectText(trimmed, applySmartRules = false)
            }
            commitDirectText(secondary)
        } else {
            ic.deleteSurroundingText(1, 0)
            commitDirectText(secondary)
        }
        longPressTriggeredKey = key
        pendingLongPressKey = null
        longPressFromComposing = false
    }

    private val overlayCallbacks = OverlayCallbacks(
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
        onDismissKeyboard = { handleSoftDismiss() },
        onSwitchMode = { mode -> openOrSwitchPanel(mode) },
        onSelectClipTab = { tabIdx -> selectClipboardTab(tabIdx) },
        onSelectClip = { idx, clean -> commitClipboardAt(idx, clean) },
        onCommitCustomText = { text ->
            if (text.isNotEmpty()) {
                if (_uiState.value.inlineLexiconDraft == null) {
                    lastClipboardCommitText = text
                }
                commitDirectText(text, applySmartRules = false)
                closePanel()
            }
        },
        onTogglePinClip = { id -> togglePinClipById(id) },
        onDeleteClip = { id -> deleteClipById(id) },
        onToggleQueueClip = { id -> toggleQueueClipById(id) },
        onPasteNextQueue = { pasteNextFromQueue() },
        onUndoClipboardPaste = { handleUndoClipboardPaste() },
        onBatchCommitClips = { ids -> handleBatchCommitClips(ids) },
        onBatchPinClips = { ids -> handleBatchPinClips(ids) },
        onBatchDeleteClips = { ids -> handleBatchDeleteClips(ids) },
        onEditClip = { item -> launchClipboardEditDialog(item) },
        onSelectSymbolTab = { tabIdx -> updateSymbolFilter(_uiState.value.overlayState.query, tabIdx) },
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
                commitDirectText(symbol)
            }
            if (!_uiState.value.overlayState.symbolPanelLocked) {
                closePanel()
            }
        },
        onTogglePinSymbol = { symbol ->
            val nowPinned = AppPrefs.togglePinnedSymbol(symbol)
            val ov = _uiState.value.overlayState
            if (ov.mode == PanelMode.SYMBOL) {
                updateSymbolFilter(ov.query, ov.activeTabIndex)
            }
            val label = symbol.replace('\n', ' ').take(10)
            Toast.makeText(this, if (nowPinned) "已置顶「$label」" else "已取消置顶「$label」", Toast.LENGTH_SHORT).show()
        },
        onEditSymbolEntry = { entry -> startInlineLexiconEdit(entry) },
        onNewSymbolEntry = { tabIdx -> startInlineLexiconNew(tabIdx) },
        onCopySymbol = { sym ->
            copyTextToSystemClipboard(sym, "已复制「${sym.replace('\n', ' ').take(10)}」")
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
                    CustomLexiconStore.upsertCustomKaomoji(rec)
                    updateSymbolFilter("", SymbolRepository.CAT_KAOMOJI)
                    Toast.makeText(this, "已收藏到颜文字", Toast.LENGTH_SHORT).show()
                } else {
                    CustomLexiconStore.upsertCustomSymbol(rec)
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
                    putExtra(MainActivity.EXTRA_START_PAGE, "lexicon")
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

    private val clearRecentClipRunnable = Runnable {
        _uiState.update { it.copy(recentClipSuggestion = null) }
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (SystemClock.uptimeMillis() - lastInternalClipWriteAtMs < 600L) {
            return@OnPrimaryClipChangedListener
        }
        captureLiveClipboardAsync(showTopBarSuggestion = true)
    }

    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {
            mainHandler.post { refreshHardwareKeyboardState() }
        }

        override fun onInputDeviceRemoved(deviceId: Int) {
            mainHandler.post { refreshHardwareKeyboardState() }
        }

        override fun onInputDeviceChanged(deviceId: Int) {
            mainHandler.post { refreshHardwareKeyboardState() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        _isImeRunning.value = true
        AppPrefs.init(applicationContext)
        CustomLexiconStore.init(applicationContext)
        serviceScope.launch(Dispatchers.IO) {
            com.padkeyext.data.pinyin.ExtensionDictManager.init(applicationContext)
        }
        lifecycleOwner.onCreate()
        lifecycleOwner.onResume()

        overlayWindowManager = OverlayWindowManager(this)
        floatingImeBarManager = FloatingImeBarManager(this).apply {
            onIdleDockSideChanged = { dockedRight ->
                _uiState.update { it.copy(isIdleDockedRight = dockedRight) }
            }
            onRequestCloseDrawer = {
                _uiState.update { it.copy(isIdleExpanded = false) }
            }
        }
        clipboardManager = getSystemService(ClipboardManager::class.java)
        inputManager = getSystemService(InputManager::class.java)
        database = AppDatabase.getInstance(applicationContext)

        try {
            inputManager.registerInputDeviceListener(inputDeviceListener, mainHandler)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register input device listener", e)
        }
        try {
            clipboardManager.addPrimaryClipChangedListener(clipListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register IME clip listener", e)
        }
        refreshHardwareKeyboardState()

        serviceScope.launch {
            PinyinDictIndex.ensureLoaded(applicationContext)
            PinyinBigramIndex.ensureLoaded(applicationContext)
            EnglishDictIndex.ensureLoaded(applicationContext)
            SymbolAssetsIndex.ensureLoaded(applicationContext)
            RadicalDictIndex.ensureLoaded(applicationContext)
            // JapaneseDictIndex (~280K entries) is loaded lazily only when user switches to Japanese,
            // saving ~100 MB of JVM heap and preventing OOM/lag on phones!
            seedDatabaseIfEmpty()
            refreshCachesFromDb()
            try {
                PinyinBigramIndex.loadUserBigrams(database.userBigramDao().getRecentBigrams())
            } catch (_: Exception) {
            }
            captureLiveClipboardInternal()
        }
        serviceScope.launch {
            database.clipDao().observeAllClips().collect { clips ->
                cachedClips = clips
                mainHandler.post {
                    if (_uiState.value.overlayState.mode == PanelMode.CLIPBOARD) {
                        refreshClipboardUi()
                    }
                }
            }
        }
        serviceScope.launch {
            database.userWordDao().observeAllWords().collect { words ->
                PinyinEngine.updateUserWords(words)
            }
        }
        serviceScope.launch {
            var lastHwSig: String? = null
            AppPrefs.settings.collect { s ->
                val hwSig = "${s.forceSoftKeyboardIgnoreHw}|${s.hwSoftKeyboardPolicy}|${s.autoSwitchImeWhenNoHardwareKeyboard}"
                val hwChanged = lastHwSig != hwSig
                lastHwSig = hwSig
                mainHandler.post {
                    val prof = s.softProfile(isCurrentlyLandscape())
                    _uiState.update {
                        it.copy(
                            clipboardHotkeyLabel = s.clipboardHotkey.label,
                            symbolHotkeyLabel = s.symbolHotkey.label,
                            idlePillCompact = s.idlePillCompact,
                            isIdleDockedRight = s.idlePillDockedRight,
                            candidatePositionMode = s.candidatePositionMode,
                            softKeyboardSplitLandscape = prof.splitEnabled,
                            softKeyboardNumpadLeft = prof.numpadLeft,
                            softKeyboardSplitHalfPercent = prof.splitHalfPercent,
                            softKeyboardHeightLevel = prof.heightLevel,
                            softKeyboardFloating = prof.floating,
                            softKeyboardFloatingAlign = prof.floatingAlign,
                            enableFlickUpSubLabel = s.enableFlickUpSubLabel
                        )
                    }
                    if (hwChanged) {
                        refreshHardwareKeyboardState()
                    }
                    syncImeWindowChrome()
                    if (isEditableFieldActive || _uiState.value.composingRaw.isNotEmpty()) {
                        syncFloatingImeBar()
                    }
                }
            }
        }
        Log.i(TAG, "PadKeyImeService created")
    }

    private fun isCurrentlyLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun syncOrientationSoftProfile(isLandscape: Boolean) {
        val prof = AppPrefs.settings.value.softProfile(isLandscape)
        _uiState.update {
            it.copy(
                softKeyboardSplitLandscape = prof.splitEnabled,
                softKeyboardNumpadLeft = prof.numpadLeft,
                softKeyboardSplitHalfPercent = prof.splitHalfPercent,
                softKeyboardHeightLevel = prof.heightLevel,
                softKeyboardFloating = prof.floating,
                softKeyboardFloatingAlign = prof.floatingAlign
            )
        }
        window?.window?.decorView?.requestLayout()
        syncImeWindowChrome()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncOrientationSoftProfile(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
        refreshHardwareKeyboardState()
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return _uiState.value.showSoftKeyboard ||
            !Settings.canDrawOverlays(this) ||
            _uiState.value.showInlineOverlay
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onWindowShown() {
        super.onWindowShown()
        applyTransparentImeWindow()
        syncImeWindowChrome()
    }

    @Suppress("DEPRECATION")
    private fun applyTransparentImeWindow() {
        window?.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setBackgroundColor(Color.TRANSPARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            navigationBarColor = Color.TRANSPARENT
            statusBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                navigationBarDividerColor = Color.TRANSPARENT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                isNavigationBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setDecorFitsSystemWindows(false)
            }
        }
    }

    /**
     * Keeps system navigationBarColor matched to the active keyboard background when docked,
     * preventing OEM freeform/small-window ROMs from showing a translucent white floating gap
     * beneath the keyboard; switches back to TRANSPARENT for floating keyboard & HW candidate bar.
     */
    @Suppress("DEPRECATION")
    private fun syncImeWindowChrome() {
        val win = window?.window ?: return
        val st = _uiState.value
        val dockedSoft = st.showSoftKeyboard && (!st.softKeyboardFloating || st.showInlineOverlay)
        if (!dockedSoft) {
            win.navigationBarColor = Color.TRANSPARENT
            return
        }
        val sysDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val palette = KeyboardThemePresets.resolve(AppPrefs.settings.value, sysDark)
        val argb = android.graphics.Color.argb(
            (palette.panelBg.alpha * 255f).toInt().coerceIn(0, 255),
            (palette.panelBg.red * 255f).toInt().coerceIn(0, 255),
            (palette.panelBg.green * 255f).toInt().coerceIn(0, 255),
            (palette.panelBg.blue * 255f).toInt().coerceIn(0, 255)
        )
        win.navigationBarColor = argb
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appearance = if (!palette.isDark) {
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            } else {
                0
            }
            win.insetsController?.setSystemBarsAppearance(
                appearance,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val st = _uiState.value
        if (st.showSoftKeyboard && (!st.softKeyboardFloating || st.showInlineOverlay)) {
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_CONTENT
            return
        }

        val decor = window?.window?.decorView
        val h = decor?.height?.takeIf { it > 0 } ?: inputRootView?.height ?: 0
        if (h <= 0) return

        // When floating overlay permission is NOT granted and we are showing the inline
        // candidate/status bar or inline panel inside the IME window, report its actual top
        // so Android pushes the host app's bottom input box cleanly above our bar (zero overlap!).
        val showingInlinePhysicalUi = !st.showSoftKeyboard && (!st.useFloatingImeBar || st.showInlineOverlay)
        if (showingInlinePhysicalUi && !touchableRect.isEmpty) {
            val topInset = touchableRect.top.coerceIn(0, h)
            outInsets.contentTopInsets = topInset
            outInsets.visibleTopInsets = topInset
        } else {
            outInsets.contentTopInsets = h
            outInsets.visibleTopInsets = h
        }

        if (touchableRect.isEmpty) {
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_CONTENT
        } else {
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.set(
                (touchableRect.left - 4).coerceAtLeast(0),
                (touchableRect.top - 4).coerceAtLeast(0),
                touchableRect.right + 4,
                touchableRect.bottom + 4
            )
        }
    }

    override fun onCreateInputView(): View {
        applyTransparentImeWindow()
        window?.window?.decorView?.let { lifecycleOwner.attachToView(it) }
        return ComposeView(this).apply {
            inputRootView = this
            setBackgroundColor(Color.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            lifecycleOwner.attachToView(this)
            setContent {
                val state by _uiState.collectAsState()
                PadKeyExtTheme {
                    ImeRootView(
                        state = state,
                        overlayCallbacks = overlayCallbacks,
                        onContentBoundsChanged = { rect ->
                            val prevTop = touchableRect.top
                            val prevHeight = touchableRect.height()
                            touchableRect.set(rect)
                            if (prevTop != rect.top || prevHeight != rect.height()) {
                                window?.window?.decorView?.requestLayout()
                            }
                        },
                        onToggleChineseMode = { toggleChineseMode() },
                        onToggleJapaneseMode = { toggleJapaneseMode() },
                        onSelectCandidate = { idx -> commitCandidateAt(idx) },
                        onDismissSuggestions = { clearIdleSuggestions() },
                        onForgetCandidate = { idx -> forgetCandidateAt(idx) },
                        onPinCandidateTop = { idx -> pinCandidateTopAt(idx) },
                        onDemoteSymbolCandidate = { idx -> demoteSymbolCandidateAt(idx) },
                        onBlockSymbolCandidate = { idx -> blockSymbolCandidateAt(idx) },
                        onEditSymbolCandidate = { idx -> editSymbolCandidateAt(idx) },
                        onOpenClipboard = {
                            if (_uiState.value.overlayState.mode == PanelMode.CLIPBOARD) {
                                closePanel()
                            } else {
                                openOrSwitchPanel(PanelMode.CLIPBOARD)
                            }
                        },
                        onOpenSymbol = {
                            if (_uiState.value.overlayState.mode == PanelMode.SYMBOL) {
                                val restore123 = returnTo123AfterOverlay
                                returnTo123AfterOverlay = false
                                _uiState.update { it.copy(isSoft123Page = restore123) }
                                closePanel()
                            } else {
                                returnTo123AfterOverlay = _uiState.value.isSoft123Page
                                openOrSwitchPanel(PanelMode.SYMBOL)
                            }
                        },
                        onOpenEmoji = {
                            if (_uiState.value.overlayState.mode == PanelMode.SYMBOL &&
                                _uiState.value.overlayState.activeTabIndex == SymbolRepository.CAT_EMOJI
                            ) {
                                closePanel()
                            } else {
                                openOrSwitchPanel(PanelMode.SYMBOL, initialSymbolTab = SymbolRepository.CAT_EMOJI)
                            }
                        },
                        onPrevPage = { changeCandidatePage(-1) },
                        onNextPage = { changeCandidatePage(+1) },
                        onSwitchIme = {
                            val imm = getSystemService(InputMethodManager::class.java)
                            imm?.showInputMethodPicker()
                        },
                        onToggleIdleExpanded = { toggleIdleExpanded() },
                        onTogglePositionMode = { togglePositionMode() },
                        onSummonSoftKeyboard = { summonSoftKeyboardFromHw() },
                        onSoftChar = { ch -> handleSoftChar(ch) },
                        onSoftText = { text -> handleSoftText(text) },
                        onSoftPairSymbol = { sym -> handleSoftPairSymbol(sym) },
                        onSoftBackspace = { handleSoftBackspace() },
                        onSoftBackspaceSwipePreview = { steps -> handleSoftBackspaceSwipePreview(steps) },
                        onSoftBackspaceSwipeCommit = { steps -> handleSoftBackspaceSwipeCommit(steps) },
                        onSoftUndo = { handleSoftUndo() },
                        onSoftSpace = { handleSoftSpace() },
                        onSoftEnter = { handleSoftEnter() },
                        onSoftCursorMove = { dx, dy -> handleSoftCursorMove(dx, dy) },
                        onSetComposingCursor = { pos -> handleSetComposingCursor(pos) },
                        onSetSoft123Page = { is123 -> _uiState.update { it.copy(isSoft123Page = is123) } },
                        onSoftSelectionDrag = { dx, dy -> handleSoftSelectionDrag(dx, dy) },
                        onSoftSelectionDragEnd = { handleSoftSelectionDragEnd() },
                        onCommitRecentClip = { handleCommitRecentClip() },
                        onDismissRecentClip = { clearRecentClipSuggestion() },
                        onSoftEditAction = { action, selecting -> handleSoftEditAction(action, selecting) },
                        onToggleSoftSplit = { toggleSoftSplit() },
                        onToggleSoftNumpadSide = { toggleSoftNumpadSide() },
                        onAdjustSoftSplitWidth = { delta -> adjustSoftSplitWidth(delta) },
                        onToggleSoftFloating = { toggleSoftFloating() },
                        onCycleSoftFloatingAlign = { cycleSoftFloatingAlign() },
                        onCycleSoftHeight = { cycleSoftHeight() },
                        onSoftFloatingSettled = { window?.window?.decorView?.requestLayout() },
                        onSoftDismiss = { handleSoftDismiss() },
                        onT9Digit = { ch -> handleT9Digit(ch) },
                        onT9SelectSyllable = { syl -> handleT9SelectSyllable(syl) },
                        onT9Clear = { resetComposingOnly() },
                        onToggleT9 = {
                            resetComposingOnly()
                            AppPrefs.cycleChineseKeyLayout(isCurrentlyLandscape())
                        },
                        onSetComposingRaw = { nextRaw ->
                            if (nextRaw.isEmpty()) resetComposingOnly() else updateComposing(nextRaw, nextRaw.length)
                        },
                        onCycleInlineLexiconCategory = { cycleInlineLexiconCategory() },
                        onSelectInlineLexiconField = { field, pos -> selectInlineLexiconField(field, pos) },
                        onSaveInlineLexiconDraft = { saveInlineLexiconDraft() },
                        onCancelInlineLexiconDraft = { cancelInlineLexiconDraft() }
                    )
                }
            }
        }
    }

    private fun isEditableEditor(attribute: EditorInfo?, fromStartInputView: Boolean): Boolean {
        if (attribute == null) return false
        if (attribute.inputType != InputType.TYPE_NULL) return true
        if (fromStartInputView) return true
        if (attribute.packageName == "com.termux") return true
        val action = attribute.imeOptions and EditorInfo.IME_MASK_ACTION
        return action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
    }

    private fun clearCrossSessionTransientState() {
        swipeDeleteAnchorEnd = -1
        swipeClearedComposingLock = false
        editSelectionAnchor = -1
        lastClipboardCommitText = ""
        lastCommittedPinyinCode = ""
        lastCommittedWord = ""
        lastCommittedAtMs = 0L
        swallowedKeyCodes.clear()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        isSessionActive = true
        isEditableFieldActive = isEditableEditor(attribute, fromStartInputView = false)
        floatingImeBarManager.clearCursor()
        resetComposingOnly()
        closePanel()
        cancelLongPress()
        clearCrossSessionTransientState()
        _uiState.update { it.copy(hasActiveSoftSelection = false, inlineLexiconDraft = null) }
        clearSoftUndo()

        val settings = AppPrefs.settings.value
        val hasHwKb = hasPhysicalKeyboard()
        if (!hasHwKb && isEditableFieldActive && settings.autoSwitchImeWhenNoHardwareKeyboard) {
            if (trySwitchImeOnDetach()) return
        }
        val nowMs = System.currentTimeMillis()
        if (!restarting && (nowMs - lastHwKeyTimeMs) > 4_000L) {
            hwKeyboardActivelyTyping = false
            manualSoftSummoned = false
        }
        val showSoft = computeShouldShowSoftKeyboard(hasHwKb, settings)
        com.padkeyext.data.prefs.CrashGuard.logEvent(
            "IME",
            "onStartInput restart=$restarting editable=$isEditableFieldActive hasHw=$hasHwKb showSoft=$showSoft"
        )
        val autoEnglish = isEnglishPreferredField(attribute)
        val isNumeric = isNumericOnlyField(attribute)
        val isPassword = isPasswordField(attribute)
        val softProf = settings.softProfile(isCurrentlyLandscape())
        _uiState.update {
            it.copy(
                inputLanguage = if (autoEnglish || isPassword) InputLanguage.ENGLISH else it.inputLanguage,
                clipboardHotkeyLabel = settings.clipboardHotkey.label,
                symbolHotkeyLabel = settings.symbolHotkey.label,
                idlePillCompact = settings.idlePillCompact,
                isIdleDockedRight = settings.idlePillDockedRight,
                candidatePositionMode = settings.candidatePositionMode,
                isIdleExpanded = false,
                showSoftKeyboard = showSoft,
                softKeyboardSplitLandscape = softProf.splitEnabled,
                softKeyboardNumpadLeft = softProf.numpadLeft,
                softKeyboardSplitHalfPercent = softProf.splitHalfPercent,
                softKeyboardHeightLevel = softProf.heightLevel,
                softKeyboardFloating = softProf.floating,
                softKeyboardFloatingAlign = softProf.floatingAlign,
                enableFlickUpSubLabel = settings.enableFlickUpSubLabel,
                canUndoSoftDelete = false,
                softEnterLabel = resolveSoftEnterLabel(attribute),
                isNumericField = isNumeric,
                isSoft123Page = isNumeric,
                isPasswordField = isPassword,
                inputSessionId = it.inputSessionId + 1
            )
        }
        updateInputViewShown()
        if (isEditableFieldActive) {
            requestCursorTracking(true)
            syncFloatingImeBar()
        } else {
            requestCursorTracking(false)
            hideFloatingImeBar()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        isEditableFieldActive = isEditableEditor(info, fromStartInputView = true)
        refreshHardwareKeyboardState()
        com.padkeyext.data.prefs.CrashGuard.logEvent(
            "IME",
            "onStartInputView restart=$restarting editable=$isEditableFieldActive showSoft=${_uiState.value.showSoftKeyboard}"
        )
        if (isEditableFieldActive) {
            requestCursorTracking(true)
            syncFloatingImeBar()
        } else {
            hideFloatingImeBar()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        val hasHw = hasPhysicalKeyboard()
        com.padkeyext.data.prefs.CrashGuard.logEvent(
            "IME",
            "onFinishInputView finishing=$finishingInput editable=$isEditableFieldActive hasHw=$hasHw"
        )
        if (manualSoftSummoned && hasHw) {
            manualSoftSummoned = false
        }
        if (finishingInput || !isEditableFieldActive || !hasHw) {
            requestCursorTracking(false)
            hideFloatingImeBar()
        } else {
            // Soft keyboard was hidden while mechanical/BT keyboard is still connected to an active input box:
            // immediately switch back to hardware floating bar mode so mechanical keyboard never goes dead!
            refreshHardwareKeyboardState()
            syncFloatingImeBar()
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        isSessionActive = false
        isEditableFieldActive = false
        requestCursorTracking(false)
        hideFloatingImeBar()
        resetComposingOnly()
        closePanel()
        cancelLongPress()
        clearCrossSessionTransientState()
        _uiState.update { it.copy(hasActiveSoftSelection = false, inlineLexiconDraft = null) }
        clearSoftUndo()
        super.onFinishInput()
    }

    override fun onUpdateCursorAnchorInfo(cursorAnchorInfo: CursorAnchorInfo?) {
        if (cursorAnchorInfo == null) return
        val hx = cursorAnchorInfo.insertionMarkerHorizontal
        val top = cursorAnchorInfo.insertionMarkerTop
        val bottom = cursorAnchorInfo.insertionMarkerBottom
        if (!hx.isNaN() && !top.isNaN() && !bottom.isNaN()) {
            cursorPts[0] = hx
            cursorPts[1] = top
            cursorPts[2] = hx
            cursorPts[3] = bottom
            cursorAnchorInfo.matrix.mapPoints(cursorPts)
            val mappedBottom = maxOf(cursorPts[3], cursorPts[1] + 12f)
            floatingImeBarManager.updateCursor(
                CursorRectF(cursorPts[0], cursorPts[1], cursorPts[0], mappedBottom)
            )
            return
        }
        val charBounds = cursorAnchorInfo.getCharacterBounds(cursorAnchorInfo.composingTextStart)
        if (charBounds != null) {
            cursorPts[0] = charBounds.left
            cursorPts[1] = charBounds.top
            cursorPts[2] = charBounds.right
            cursorPts[3] = charBounds.bottom
            cursorAnchorInfo.matrix.mapPoints(cursorPts)
            val mappedBottom = maxOf(cursorPts[3], cursorPts[1] + 12f)
            floatingImeBarManager.updateCursor(
                CursorRectF(cursorPts[0], cursorPts[1], cursorPts[2], mappedBottom)
            )
        }
    }

    private fun requestCursorTracking(enable: Boolean) {
        val mode = if (enable) {
            InputConnection.CURSOR_UPDATE_IMMEDIATE or InputConnection.CURSOR_UPDATE_MONITOR
        } else {
            0
        }
        try {
            currentInputConnection?.requestCursorUpdates(mode)
        } catch (_: Exception) {
        }
    }

    private fun toggleIdleExpanded() {
        _uiState.update { it.copy(isIdleExpanded = !it.isIdleExpanded) }
        syncFloatingImeBar()
    }

    private fun togglePositionMode() {
        val next = if (AppPrefs.settings.value.candidatePositionMode == CandidatePositionMode.SMART_FOLLOW) {
            CandidatePositionMode.FIXED_BOTTOM
        } else {
            CandidatePositionMode.SMART_FOLLOW
        }
        AppPrefs.setCandidatePositionMode(next)
    }

    private fun togglePanelFromBar(mode: PanelMode) {
        if (_uiState.value.overlayState.mode == mode) {
            closePanel()
        } else {
            openOrSwitchPanel(mode)
        }
    }

    private fun showImePicker() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.showInputMethodPicker()
    }

    private fun syncFloatingImeBar() {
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
                            onSummonSoftKeyboard = { summonSoftKeyboardFromHw() }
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
                            onSummonSoftKeyboard = { summonSoftKeyboardFromHw() },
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
                            onSetComposingCursor = { pos -> handleSetComposingCursor(pos) },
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

    private fun hideFloatingImeBar() {
        floatingImeBarManager.hide()
        _uiState.update { it.copy(useFloatingImeBar = false, isIdleExpanded = false) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val currentState = _uiState.value
        val settings = AppPrefs.settings.value

        // Real physical keyboard keystroke detected: auto-collapse soft keyboard into sleek HW bar
        // under SMART_ON_DEMAND or AUTO_HIDE policy (never leave mechanical keyboard stranded!).
        if (event.device != null && !event.device.isVirtual &&
            !settings.forceSoftKeyboardIgnoreHw &&
            keyCode != KeyEvent.KEYCODE_BACK &&
            keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            lastHwKeyTimeMs = System.currentTimeMillis()
            if (!hwKeyboardActivelyTyping || manualSoftSummoned || currentState.showSoftKeyboard) {
                hwKeyboardActivelyTyping = true
                manualSoftSummoned = false
                if (settings.hwSoftKeyboardPolicy != HwSoftKeyboardPolicy.ALWAYS_ALLOW &&
                    currentState.showSoftKeyboard
                ) {
                    refreshHardwareKeyboardState()
                    syncFloatingImeBar()
                    // Only hide the IME window when floating overlay is ACTUALLY active!
                    // If SYSTEM_ALERT_WINDOW is not granted, the inline candidate bar lives INSIDE
                    // the IME window — calling requestHideSelf(0) would hide the candidate bar!
                    if (Settings.canDrawOverlays(this) && _uiState.value.useFloatingImeBar) {
                        com.padkeyext.data.prefs.CrashGuard.logEvent(
                            "HW",
                            "onKeyDown hideSoft overlay=true policy=${settings.hwSoftKeyboardPolicy.name}"
                        )
                        requestHideSelf(0)
                    } else {
                        com.padkeyext.data.prefs.CrashGuard.logEvent(
                            "HW",
                            "onKeyDown inlineBar overlay=${Settings.canDrawOverlays(this)} policy=${settings.hwSoftKeyboardPolicy.name}"
                        )
                        updateInputViewShown()
                    }
                }
            }
        }

        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            if (event.repeatCount == 0 && !event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed) {
                shiftAloneCandidate = true
            }
            return super.onKeyDown(keyCode, event)
        }
        shiftAloneCandidate = false

        val fgPkg = currentInputEditorInfo?.packageName
        if (fgPkg != null && fgPkg in settings.ignoredPackages && currentState.overlayState.mode == PanelMode.NONE) {
            return super.onKeyDown(keyCode, event)
        }

        if (event.repeatCount > 0 && (keyCode == pendingLongPressKey || keyCode == longPressTriggeredKey)) {
            return true
        }
        if (pendingLongPressKey != null && keyCode != pendingLongPressKey) {
            cancelLongPress()
        }

        if (event.repeatCount == 0) {
            if (settings.clipboardHotkey.matches(event)) {
                swallowedKeyCodes.add(keyCode)
                if (currentState.overlayState.mode == PanelMode.CLIPBOARD) closePanel() else openOrSwitchPanel(PanelMode.CLIPBOARD)
                return true
            }
            if (settings.symbolHotkey.matches(event)) {
                swallowedKeyCodes.add(keyCode)
                if (currentState.overlayState.mode == PanelMode.SYMBOL) closePanel() else openOrSwitchPanel(PanelMode.SYMBOL)
                return true
            }
            if (currentState.overlayState.mode == PanelMode.NONE &&
                pasteQueue.isNotEmpty() && event.isAltPressed && !event.isCtrlPressed &&
                !event.isShiftPressed && keyCode == KeyEvent.KEYCODE_Q
            ) {
                swallowedKeyCodes.add(keyCode)
                pasteNextFromQueue()
                return true
            }
            if (event.isCtrlPressed && !event.isAltPressed && keyCode == KeyEvent.KEYCODE_SPACE) {
                swallowedKeyCodes.add(keyCode)
                toggleChineseMode()
                return true
            }
            if (event.isAltPressed && !event.isCtrlPressed && !event.isShiftPressed && keyCode == KeyEvent.KEYCODE_J) {
                swallowedKeyCodes.add(keyCode)
                toggleJapaneseMode()
                return true
            }
        }

        val capsNow = event.isCapsLockOn
        if (currentState.isCapsLockOn != capsNow) {
            _uiState.update { it.copy(isCapsLockOn = capsNow) }
            syncFloatingImeBar()
        }

        if (currentState.overlayState.mode != PanelMode.NONE) {
            if (isModifierKey(keyCode)) return false
            swallowedKeyCodes.add(keyCode)
            return handlePanelKeyDown(event, currentState.overlayState.mode)
        }

        if (currentState.composingRaw.isNotEmpty()) {
            if (isModifierKey(keyCode)) return false
            val isForgetHotkey = currentState.inputLanguage == InputLanguage.CHINESE &&
                event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed &&
                keyCode == KeyEvent.KEYCODE_K
            if (!isForgetHotkey && (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed)) {
                commitRawComposing()
                return super.onKeyDown(keyCode, event)
            }
            swallowedKeyCodes.add(keyCode)
            return handleComposingKeyDown(keyCode, event)
        }

        // Route hardware keys cleanly into active InlineLexiconDraft so keys never leak into host App
        if (currentState.inlineLexiconDraft != null) {
            if (isModifierKey(keyCode)) return false
            swallowedKeyCodes.add(keyCode)
            when (keyCode) {
                KeyEvent.KEYCODE_ESCAPE -> {
                    cancelInlineLexiconDraft()
                    return true
                }
                KeyEvent.KEYCODE_DEL -> {
                    handleSoftBackspace()
                    return true
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    handleSoftEnter()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    handleSoftCursorMove(-1, 0)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    handleSoftCursorMove(+1, 0)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    handleSoftCursorMove(0, -1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    handleSoftCursorMove(0, +1)
                    return true
                }
                KeyEvent.KEYCODE_TAB -> {
                    handleSoftCursorMove(0, if (event.isShiftPressed) -1 else +1)
                    return true
                }
                else -> {
                    val u = event.unicodeChar
                    if (u > 0 && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
                        handleSoftChar(u.toChar())
                        return true
                    }
                    return true
                }
            }
        }

        if (!isModifierKey(keyCode) && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
            when (currentState.inputLanguage) {
                InputLanguage.CHINESE -> {
                    if (!event.isShiftPressed && keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                        val ch = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                        swallowedKeyCodes.add(keyCode)
                        updateComposing(ch.toString())
                        return true
                    }
                    if (settings.chinesePunctuation) {
                        mapChinesePunctuation(keyCode, event.isShiftPressed)?.let { cnPunct ->
                            swallowedKeyCodes.add(keyCode)
                            commitDirectText(cnPunct)
                            if (!event.isShiftPressed && event.repeatCount == 0 && resolveLongPressSymbol(keyCode) != null) {
                                scheduleLongPress(keyCode)
                            }
                            return true
                        }
                    }
                }
                InputLanguage.JAPANESE -> {
                    if (!event.isShiftPressed && keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                        val ch = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                        swallowedKeyCodes.add(keyCode)
                        updateComposing(ch.toString())
                        return true
                    }
                    mapJapanesePunctuation(keyCode, event.isShiftPressed)?.let { jpPunct ->
                        swallowedKeyCodes.add(keyCode)
                        commitDirectText(jpPunct)
                        if (!event.isShiftPressed && event.repeatCount == 0 && resolveLongPressSymbol(keyCode) != null) {
                            scheduleLongPress(keyCode)
                        }
                        return true
                    }
                }
                InputLanguage.ENGLISH -> {
                    if (settings.enableEnglishPrediction &&
                        !isEnglishPreferredField(currentInputEditorInfo) &&
                        keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z
                    ) {
                        val base = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                        val ch = if (event.isShiftPressed || event.isCapsLockOn) base.uppercaseChar() else base
                        swallowedKeyCodes.add(keyCode)
                        updateComposing(ch.toString())
                        if (event.repeatCount == 0 && !event.isShiftPressed && resolveLongPressSymbol(keyCode) != null) {
                            scheduleLongPress(keyCode, fromComposing = true)
                        }
                        return true
                    }
                }
            }

            val idleState = _uiState.value
            if (keyCode == KeyEvent.KEYCODE_DEL && !event.isShiftPressed && event.repeatCount == 0 &&
                idleState.inputLanguage == InputLanguage.CHINESE && !idleState.isPasswordField
            ) {
                val handledDirectly = prepareIdleBackspaceCorrection(sendSoftDel = false)
                if (handledDirectly) {
                    swallowedKeyCodes.add(keyCode)
                    return true
                }
                return super.onKeyDown(keyCode, event)
            }
            if (idleState.candidates.isNotEmpty() &&
                (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_SPACE ||
                    keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
            ) {
                clearIdleSuggestions()
            }

            if (event.repeatCount == 0 && !event.isShiftPressed) {
                val secondary = resolveLongPressSymbol(keyCode)
                if (secondary != null) {
                    val normalChar = resolveNormalPrintable(event) ?: if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                        val base = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                        (if (event.isCapsLockOn) base.uppercaseChar() else base).toString()
                    } else null
                    if (normalChar != null) {
                        swallowedKeyCodes.add(keyCode)
                        commitDirectText(normalChar)
                        scheduleLongPress(keyCode, fromComposing = false)
                        return true
                    }
                }
            }
        }

        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            if (shiftAloneCandidate) {
                shiftAloneCandidate = false
                toggleChineseMode()
            }
            return super.onKeyUp(keyCode, event)
        }

        if (keyCode == pendingLongPressKey || keyCode == longPressTriggeredKey) {
            cancelLongPress()
            swallowedKeyCodes.remove(keyCode)
            return true
        }

        if (swallowedKeyCodes.remove(keyCode)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleComposingKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val state = _uiState.value

        if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK) {
            resetComposingOnly()
            return true
        }

        if (state.inputLanguage == InputLanguage.CHINESE &&
            ((event.isShiftPressed && (keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL)) ||
                (event.isCtrlPressed && !event.isAltPressed && keyCode == KeyEvent.KEYCODE_K))
        ) {
            val cand = state.candidates.getOrNull(state.selectedCandidateIndex)
            if (cand != null && cand.isFromUserDict) {
                PinyinEngine.forgetLearnedWordAsync(state.composingRaw, cand.commitText, serviceScope, database)
                updateComposing(state.composingRaw, state.composingCursor)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            if (cursor > 0) {
                val next = state.composingRaw.removeRange(cursor - 1, cursor)
                if (next.isEmpty()) resetComposingOnly() else updateComposing(next, cursor - 1)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_FORWARD_DEL) {
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            if (cursor < state.composingRaw.length) {
                val next = state.composingRaw.removeRange(cursor, cursor + 1)
                if (next.isEmpty()) resetComposingOnly() else updateComposing(next, cursor)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (state.inputLanguage == InputLanguage.JAPANESE) {
                val kana = RomajiConverter.toCommitHiragana(state.composingRaw)
                resetComposingOnly()
                if (kana.isNotEmpty()) commitDirectText(kana)
            } else {
                commitRawComposing()
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_TAB) {
            if (state.inputLanguage == InputLanguage.ENGLISH) {
                if (state.candidates.isNotEmpty()) {
                    val targetIdx = if (state.candidates.size >= 2 && state.candidates[0].text == state.composingRaw) 1 else 0
                    commitCandidateAt(targetIdx, trailingPunct = " ")
                } else {
                    commitRawComposing()
                    commitDirectText("\t")
                }
                return true
            }
            if (state.inputLanguage == InputLanguage.CHINESE &&
                !state.composingRaw.startsWith("u") &&
                !state.composingRaw.startsWith("v", ignoreCase = true) &&
                !PinyinEngine.isUrlOrEmailRaw(state.composingRaw)
            ) {
                val nextCursor = PinyinEngine.nextSyllableCursor(
                    raw = state.composingRaw,
                    cursor = state.composingCursor,
                    forward = !event.isShiftPressed
                )
                _uiState.update { it.copy(composingCursor = nextCursor) }
                return true
            }
        }

        if (keyCode == KeyEvent.KEYCODE_SPACE) {
            val suffix = if (state.inputLanguage == InputLanguage.ENGLISH) " " else null
            if (state.candidates.isNotEmpty()) {
                commitCandidateAt(state.selectedCandidateIndex, trailingPunct = suffix)
            } else {
                commitRawComposing()
                if (suffix != null) commitDirectText(suffix)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            _uiState.update { st ->
                st.copy(composingCursor = (st.composingCursor + 1).coerceAtMost(st.composingRaw.length))
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            _uiState.update { st ->
                st.copy(composingCursor = (st.composingCursor - 1).coerceAtLeast(0))
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MOVE_HOME) {
            _uiState.update { it.copy(composingCursor = 0) }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MOVE_END) {
            _uiState.update { st -> st.copy(composingCursor = st.composingRaw.length) }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            moveCandidateSelection(+1)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            moveCandidateSelection(-1)
            return true
        }

        if (state.inputLanguage == InputLanguage.ENGLISH && ChemFormulaEngine.isChemModeRaw(state.composingRaw)) {
            val printableCh = resolveNormalPrintable(event)?.firstOrNull()
            if (printableCh != null && ChemFormulaEngine.shouldAcceptChemChar(state.composingRaw, printableCh)) {
                if (state.composingRaw.length >= 48) return true
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + printableCh + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                return true
            }
        }

        if (state.inputLanguage == InputLanguage.CHINESE) {
            val printableCh = resolveNormalPrintable(event)?.firstOrNull()
            if (printableCh != null) {
                if (PinyinEngine.isUrlOrEmailRaw(state.composingRaw) && printableCh in URL_EMAIL_CHARS) {
                    if (state.composingRaw.length >= 48) return true
                    val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                    val next = state.composingRaw.substring(0, cursor) + printableCh + state.composingRaw.substring(cursor)
                    updateComposing(next, cursor + 1)
                    return true
                }
                if (VModeEngine.shouldAcceptDigitOrMathKey(state.composingRaw, printableCh)) {
                    if (state.composingRaw.length >= 48) return true
                    val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                    val next = state.composingRaw.substring(0, cursor) + printableCh + state.composingRaw.substring(cursor)
                    updateComposing(next, cursor + 1)
                    return true
                }
                if (!state.composingRaw.startsWith("u") && !state.composingRaw.startsWith("v", ignoreCase = true)) {
                    val isUrlDot = printableCh == '.' && PinyinEngine.isUrlTriggerPrefix(state.composingRaw)
                    if (printableCh == '@' || isUrlDot) {
                        if (state.composingRaw.length >= 48) return true
                        val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                        val next = state.composingRaw.substring(0, cursor) + printableCh + state.composingRaw.substring(cursor)
                        updateComposing(next, cursor + 1)
                        return true
                    }
                }
            }
        }

        if (keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 && !event.isShiftPressed) {
            val localSlot = keyCode - KeyEvent.KEYCODE_1
            val pages = CandidatePaginator.buildPages(state.candidates)
            val safePage = state.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            val pageRange = pages.getOrNull(safePage)
            if (pageRange != null) {
                val idx = pageRange.first + localSlot
                if (idx <= pageRange.last) {
                    commitCandidateAt(idx)
                }
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_MINUS && state.inputLanguage == InputLanguage.JAPANESE && !event.isShiftPressed) {
            if (state.composingRaw.length >= 48) return true
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            val next = state.composingRaw.substring(0, cursor) + '-' + state.composingRaw.substring(cursor)
            updateComposing(next, cursor + 1)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_MINUS || keyCode == KeyEvent.KEYCODE_LEFT_BRACKET || keyCode == KeyEvent.KEYCODE_PAGE_UP) {
            changeCandidatePage(-1)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_EQUALS || keyCode == KeyEvent.KEYCODE_RIGHT_BRACKET || keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
            changeCandidatePage(+1)
            return true
        }

        if (state.inputLanguage == InputLanguage.ENGLISH) {
            if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                if (state.composingRaw.length >= 48) return true
                val base = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                val ch = if (event.isShiftPressed || event.isCapsLockOn) base.uppercaseChar() else base
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + ch + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                if (event.repeatCount == 0 && !event.isShiftPressed && resolveLongPressSymbol(keyCode) != null) {
                    scheduleLongPress(keyCode, fromComposing = true)
                }
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_APOSTROPHE && !event.isShiftPressed) {
                if (state.composingRaw.length >= 48) return true
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + '\'' + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                return true
            }
        } else if (!event.isShiftPressed) {
            if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                if (state.composingRaw.length >= 48) return true
                val ch = ('a' + (keyCode - KeyEvent.KEYCODE_A))
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + ch + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                return true
            }
            if (state.inputLanguage == InputLanguage.CHINESE && keyCode == KeyEvent.KEYCODE_APOSTROPHE) {
                if (state.composingRaw.length >= 48) return true
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + '\'' + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                return true
            }
            if (state.inputLanguage == InputLanguage.CHINESE && state.composingRaw.startsWith("u") && keyCode in KeyEvent.KEYCODE_2..KeyEvent.KEYCODE_4) {
                if (state.composingRaw.length >= 48) return true
                val digit = ('0' + (keyCode - KeyEvent.KEYCODE_0))
                val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
                val next = state.composingRaw.substring(0, cursor) + digit + state.composingRaw.substring(cursor)
                updateComposing(next, cursor + 1)
                return true
            }
        }

        val punct = when (state.inputLanguage) {
            InputLanguage.CHINESE -> if (AppPrefs.settings.value.chinesePunctuation) {
                mapChinesePunctuation(keyCode, event.isShiftPressed) ?: resolveNormalPrintable(event)
            } else {
                resolveNormalPrintable(event)
            }
            InputLanguage.JAPANESE -> mapJapanesePunctuation(keyCode, event.isShiftPressed) ?: resolveNormalPrintable(event)
            InputLanguage.ENGLISH -> resolveNormalPrintable(event)
        }
        if (punct != null) {
            if (state.candidates.isNotEmpty()) {
                commitCandidateAt(state.selectedCandidateIndex, trailingPunct = punct)
            } else {
                commitRawComposing()
                commitDirectText(punct)
            }
            return true
        }

        return true
    }

    private fun handlePanelKeyDown(event: KeyEvent, mode: PanelMode): Boolean {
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
                        ?.let { togglePinClipById(it.id) }
                    return true
                }
                KeyEvent.KEYCODE_A -> {
                    _uiState.value.overlayState.clipboardItems
                        .getOrNull(_uiState.value.overlayState.selectedIndex)
                        ?.let { toggleQueueClipById(it.id) }
                    return true
                }
                KeyEvent.KEYCODE_Q -> {
                    if (pasteQueue.isNotEmpty()) pasteNextFromQueue()
                    return true
                }
                in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                    commitClipboardAt(keyCode - KeyEvent.KEYCODE_1, event.isShiftPressed)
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
            overlay.clipboardItems.getOrNull(overlay.selectedIndex)?.let { deleteClipById(it.id) }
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
                val catCount = SymbolRepository.categories.size
                val delta = if (event.isShiftPressed) -1 else +1
                val nextTab = ((overlay.activeTabIndex + delta) % catCount + catCount) % catCount
                updateSymbolFilter(overlay.query, nextTab)
            } else if (mode == PanelMode.CLIPBOARD) {
                selectClipboardTab(if (overlay.clipboardTabIndex == 0) 1 else 0)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (mode == PanelMode.CLIPBOARD) {
                commitClipboardAt(overlay.selectedIndex, event.isShiftPressed)
            } else {
                val sym = overlay.symbolItems.getOrNull(overlay.selectedIndex)?.symbol
                if (sym != null) {
                    recordSymbolUsageAsync(sym)
                    commitDirectText(sym)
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
            commitClipboardAt(keyCode - KeyEvent.KEYCODE_1, event.isShiftPressed)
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

    private fun updateComposing(
        raw: String,
        cursorPos: Int = raw.length,
        lockedT9Syllables: List<String>? = null
    ) {
        val currentState = _uiState.value
        val wasIdle = currentState.composingRaw.isEmpty()
        val settings = AppPrefs.settings.value
        val lang = currentState.inputLanguage
        val incomingLocks = lockedT9Syllables ?: currentState.t9LockedSyllables

        val candidates: List<ImeCandidate>
        val displayText: String
        val correctedHint: String
        var zhCloudQuery = ""
        var jaCloudQuery = ""
        var t9Options: List<String> = emptyList()
        var effectiveLockedT9List: List<String> = emptyList()

        when (lang) {
            InputLanguage.CHINESE -> {
                val ctxBefore = if (!currentState.isPasswordField) readContextBeforeCursor() else null
                val activeLayout = settings.effectiveChineseKeyLayout(isCurrentlyLandscape())
                val isT9Input = raw.isNotEmpty() && raw[0] in '2'..'9'
                val isCompactAlphaLayout = currentState.showSoftKeyboard &&
                    (activeLayout == ChineseKeyLayout.COMPACT_14 || activeLayout == ChineseKeyLayout.COMPACT_18) &&
                    raw.isNotEmpty() &&
                    !raw.startsWith("u") &&
                    !raw.startsWith("v", ignoreCase = true) &&
                    !PinyinEngine.isUrlOrEmailRaw(raw)
                if (isT9Input || isCompactAlphaLayout) {
                    val targetLayout = if (isT9Input) ChineseKeyLayout.T9_9 else activeLayout
                    val t9Res = T9PinyinEngine.queryForLayout(
                        rawKeys = raw,
                        layout = targetLayout,
                        lockedSyllables = incomingLocks,
                        settings = settings,
                        contextBeforeCursor = ctxBefore
                    )
                    candidates = t9Res.candidates
                    displayText = t9Res.displayPinyin
                    correctedHint = ""
                    t9Options = t9Res.syllableOptions
                    effectiveLockedT9List = t9Res.lockedSyllables
                    zhCloudQuery = t9Res.bestPinyin.replace("'", "")
                } else {
                    val res = PinyinEngine.queryAll(
                        rawInput = raw,
                        symbolUsage = cachedSymbolUsage,
                        settings = settings,
                        contextBeforeCursor = ctxBefore
                    )
                    val baseList = res.candidates
                    candidates = if (settings.enableMixedCnEnInput &&
                        raw.length >= 2 &&
                        raw.all { it in 'a'..'z' || it in 'A'..'Z' } &&
                        !raw.startsWith("u", ignoreCase = true) &&
                        !raw.startsWith("v", ignoreCase = true)
                    ) {
                        val brandWord = SmartInputHelper.resolveMixedBrandCasing(raw)
                        val exactEn: ImeCandidate? = if (brandWord != null) {
                            ImeCandidate(text = brandWord, commitText = brandWord, consumedLength = raw.length)
                        } else if (raw.length >= 3 && EnglishDictIndex.isExactWord(raw)) {
                            ImeCandidate(text = raw, commitText = raw, consumedLength = raw.length)
                        } else null
                        if (exactEn != null && baseList.none { it.commitText.equals(exactEn.commitText, ignoreCase = true) }) {
                            val merged = baseList.toMutableList()
                            val insertAt = if (merged.isNotEmpty()) 1 else 0
                            merged.add(insertAt, exactEn)
                            merged
                        } else {
                            baseList
                        }
                    } else {
                        baseList
                    }
                    displayText = res.displayInfo.displayText
                    correctedHint = res.displayInfo.correctedHint
                    zhCloudQuery = res.cloudQuery
                }
            }
            InputLanguage.ENGLISH -> {
                if (ChemFormulaEngine.isChemModeRaw(raw) && raw.length >= 3) {
                    val chemList = ChemFormulaEngine.query(raw)
                    val enRes = EnglishEngine.queryAll(raw)
                    val merged = ArrayList<ImeCandidate>(chemList.size + enRes.candidates.size)
                    val seenText = HashSet<String>()
                    chemList.forEach { if (seenText.add(it.text)) merged.add(it) }
                    enRes.candidates.forEach { if (seenText.add(it.text)) merged.add(it) }
                    candidates = merged
                    displayText = raw
                    correctedHint = ""
                } else {
                    val res = EnglishEngine.queryAll(raw)
                    candidates = res.candidates
                    displayText = res.displayInfo.displayText
                    correctedHint = res.displayInfo.correctedHint
                }
            }
            InputLanguage.JAPANESE -> {
                if (JapaneseDictIndex.loadedCount.value == 0) {
                    serviceScope.launch {
                        JapaneseDictIndex.ensureLoaded(applicationContext)
                        mainHandler.post {
                            val latest = _uiState.value
                            if (latest.inputLanguage == InputLanguage.JAPANESE && latest.composingRaw == raw) {
                                updateComposing(latest.composingRaw, latest.composingCursor)
                            }
                        }
                    }
                }
                val res = JapaneseEngine.queryAll(raw)
                candidates = res.candidates
                displayText = res.displayInfo.displayText
                correctedHint = res.displayInfo.correctedHint
                jaCloudQuery = res.cloudQuery
            }
        }

        _uiState.update {
            it.copy(
                composingRaw = raw,
                composingDisplay = displayText,
                composingHint = correctedHint,
                composingCursor = cursorPos.coerceIn(0, raw.length),
                candidates = candidates,
                candidateStripMode = CandidateStripMode.COMPOSING,
                t9SyllableOptions = t9Options,
                t9LockedSyllable = effectiveLockedT9List.firstOrNull(),
                t9LockedSyllables = effectiveLockedT9List,
                selectedCandidateIndex = 0,
                pageIndex = 0,
                isIdleExpanded = false
            )
        }
        if (wasIdle && raw.isNotEmpty()) {
            requestCursorTracking(true)
        }
        syncFloatingImeBar()

        cloudJob?.cancel()
        val shouldFetchZh = lang == InputLanguage.CHINESE &&
            settings.enableCloudPinyin &&
            zhCloudQuery.isNotEmpty() &&
            !raw.startsWith("u") &&
            !raw.startsWith("v", ignoreCase = true) &&
            !PinyinEngine.isUrlOrEmailRaw(raw) &&
            raw.length >= 4 &&
            !isEnglishPreferredField(currentInputEditorInfo)
        val shouldFetchJa = lang == InputLanguage.JAPANESE &&
            settings.enableCloudPinyin &&
            jaCloudQuery.length >= 3 &&
            !isEnglishPreferredField(currentInputEditorInfo)

        if (shouldFetchZh || shouldFetchJa) {
            cloudJob = serviceScope.launch {
                delay(130L)
                val cloudWords = if (shouldFetchJa) {
                    CloudPinyinClient.fetchJapaneseCandidates(jaCloudQuery)
                } else {
                    CloudPinyinClient.fetchCandidates(zhCloudQuery)
                }
                val topCloud = cloudWords.firstOrNull() ?: return@launch
                mainHandler.post {
                    val current = _uiState.value
                    if (current.inputLanguage == lang &&
                        current.composingRaw == raw &&
                        current.candidates.none { it.text == topCloud }
                    ) {
                        val cloudCandidate = ImeCandidate(
                            text = topCloud,
                            annotation = "☁",
                            consumedLength = raw.length,
                            isCloud = true
                        )
                        val updated = ArrayList<ImeCandidate>(current.candidates.size + 1).apply {
                            addAll(current.candidates)
                            val insertIdx = if (isNotEmpty()) 1 else 0
                            add(insertIdx, cloudCandidate)
                        }
                        _uiState.update { it.copy(candidates = updated) }
                    }
                }
            }
        }
    }

    private fun resetComposingOnly() {
        cloudJob?.cancel()
        pendingPhraseCode = ""
        pendingPhraseWord = ""
        _uiState.update {
            it.copy(
                composingRaw = "",
                composingDisplay = "",
                composingHint = "",
                composingCursor = 0,
                candidates = emptyList(),
                candidateStripMode = CandidateStripMode.COMPOSING,
                t9SyllableOptions = emptyList(),
                t9LockedSyllable = null,
                t9LockedSyllables = emptyList(),
                selectedCandidateIndex = 0,
                pageIndex = 0
            )
        }
        syncFloatingImeBar()
    }

    private fun handleT9Digit(ch: Char) {
        val state = _uiState.value
        if (state.inputLanguage != InputLanguage.CHINESE) return
        if (ch == '\'' && state.composingRaw.isEmpty()) return
        val cur = state.composingCursor.coerceIn(0, state.composingRaw.length)
        val next = StringBuilder(state.composingRaw).insert(cur, ch).toString()
        updateComposing(next, cur + 1)
    }

    private fun handleT9SelectSyllable(syl: String) {
        val state = _uiState.value
        if (state.composingRaw.isEmpty()) return
        val nextLocks = if (syl.startsWith("__unlock__:")) {
            val idx = syl.removePrefix("__unlock__:").toIntOrNull() ?: 0
            state.t9LockedSyllables.take(idx.coerceAtLeast(0))
        } else {
            state.t9LockedSyllables + syl
        }
        updateComposing(state.composingRaw, state.composingCursor, lockedT9Syllables = nextLocks)
    }

    private fun readContextBeforeCursor(maxChars: Int = 16): CharSequence? {
        return try {
            currentInputConnection?.getTextBeforeCursor(maxChars, 0)
        } catch (_: Exception) {
            null
        }
    }

    private fun clearIdleSuggestions() {
        val st = _uiState.value
        if (st.composingRaw.isEmpty() && st.candidates.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    candidates = emptyList(),
                    candidateStripMode = CandidateStripMode.COMPOSING,
                    selectedCandidateIndex = 0,
                    pageIndex = 0
                )
            }
            syncFloatingImeBar()
        }
    }

    private fun showNextWordPredictions(contextText: CharSequence?) {
        val st = _uiState.value
        val settings = AppPrefs.settings.value
        if (!settings.effectiveNextWordPrediction(isSoft = st.showSoftKeyboard) ||
            st.inputLanguage != InputLanguage.CHINESE ||
            st.isPasswordField ||
            st.composingRaw.isNotEmpty()
        ) {
            return
        }
        val preds = PinyinEngine.queryNextWordPredictions(contextText, limit = 14)
        if (preds.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    candidates = preds,
                    candidateStripMode = CandidateStripMode.PREDICTION,
                    selectedCandidateIndex = 0,
                    pageIndex = 0
                )
            }
            syncFloatingImeBar()
        }
    }

    /**
     * Handles idle Chinese backspace for both soft and hardware keyboards.
     * Returns `true` if this method already performed the text deletion directly (e.g., Scheme A
     * single-initial restore or RESTORE_PINYIN whole-word undo), so hardware `onKeyDown` should
     * consume `KEYCODE_DEL` instead of deleting a second time.
     */
    private fun prepareIdleBackspaceCorrection(sendSoftDel: Boolean): Boolean {
        val st = _uiState.value
        val settings = AppPrefs.settings.value
        val delMode = settings.effectivePostDeleteMode(isSoft = sendSoftDel)
        val before = if (!st.isPasswordField) readContextBeforeCursor(16) else null
        val now = System.currentTimeMillis()
        val isDeletingRecentCommit = lastCommittedWord.isNotEmpty() &&
            (now - lastCommittedAtMs) <= 8_000L &&
            before != null &&
            before.endsWith(lastCommittedWord)

        if (isDeletingRecentCommit) {
            PinyinEngine.recordBackspaceDemotion(lastCommittedPinyinCode, lastCommittedWord, now)
        }

        if (delMode == PostDeleteMode.OFF) {
            if (sendSoftDel) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            clearIdleSuggestions()
            return sendSoftDel
        }

        // Scheme A (RESTORE_PINYIN only): If user accidentally committed a single Chinese char from a
        // 1-letter initial (e.g. typed `l` and picked `乐`, actually wanted `lai`), restore `l` directly
        // into composingRaw. Under CANDIDATES_ONLY mode, delete normally and show initial+homophone candidates!
        if (delMode == PostDeleteMode.RESTORE_PINYIN &&
            isDeletingRecentCommit &&
            lastCommittedWord.length == 1 &&
            lastCommittedPinyinCode.length == 1 &&
            lastCommittedPinyinCode[0] in 'a'..'z' &&
            (now - lastCommittedAtMs) <= 4_500L &&
            st.inputLanguage == InputLanguage.CHINESE &&
            !st.isPasswordField
        ) {
            val restoreInitial = lastCommittedPinyinCode
            lastCommittedWord = ""
            lastCommittedPinyinCode = ""
            lastCommittedAtMs = 0L
            currentInputConnection?.deleteSurroundingText(1, 0)
            updateComposing(restoreInitial, restoreInitial.length)
            return true
        }

        // Explicit RESTORE_PINYIN mode: within 3.5s of committing a multi-char Chinese word,
        // undo the whole word back into composingRaw with the rejected word demoted.
        if (delMode == PostDeleteMode.RESTORE_PINYIN &&
            isDeletingRecentCommit &&
            lastCommittedWord.length >= 2 &&
            lastCommittedPinyinCode.isNotEmpty() &&
            (now - lastCommittedAtMs) <= 3_500L &&
            st.inputLanguage == InputLanguage.CHINESE &&
            !st.isPasswordField
        ) {
            val restoreCode = lastCommittedPinyinCode
            val wordLen = lastCommittedWord.length
            lastCommittedWord = ""
            lastCommittedPinyinCode = ""
            lastCommittedAtMs = 0L
            currentInputConnection?.deleteSurroundingText(wordLen, 0)
            updateComposing(restoreCode, restoreCode.length)
            return true
        }

        if (sendSoftDel) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }

        if (st.inputLanguage != InputLanguage.CHINESE ||
            st.isPasswordField ||
            before.isNullOrEmpty()
        ) {
            clearIdleSuggestions()
            return sendSoftDel
        }
        val deletedChar = before[before.length - 1]
        val isCjk = deletedChar.code in 0x4E00..0x9FFF || deletedChar.code in 0x3400..0x4DBF
        if (!isCjk) {
            clearIdleSuggestions()
            return sendSoftDel
        }
        val ctxBeforeDeleted = before.subSequence(0, before.length - 1)
        val corrections = PinyinEngine.queryPostDeleteCorrections(
            deletedChar = deletedChar,
            textBeforeCursor = ctxBeforeDeleted,
            limit = 18,
            recentWord = if (isDeletingRecentCommit) lastCommittedWord else "",
            recentPinyinCode = if (isDeletingRecentCommit) lastCommittedPinyinCode else "",
            settings = settings
        )
        if (corrections.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    candidates = corrections,
                    candidateStripMode = CandidateStripMode.DELETE_CORRECTION,
                    selectedCandidateIndex = 0,
                    pageIndex = 0
                )
            }
            syncFloatingImeBar()
        } else {
            clearIdleSuggestions()
        }
        return sendSoftDel
    }

    private fun commitRawComposing() {
        val raw = _uiState.value.composingRaw
        resetComposingOnly()
        if (raw.isNotEmpty()) {
            commitDirectText(raw)
        }
    }

    private fun commitCandidateAt(index: Int, trailingPunct: String? = null) {
        val state = _uiState.value
        val candidate = state.candidates.getOrNull(index) ?: return
        val raw = state.composingRaw
        val prevCtxWord = if (state.inputLanguage == InputLanguage.CHINESE && !state.isPasswordField) {
            PinyinBigramIndex.extractContextWord(readContextBeforeCursor(12))
        } else {
            ""
        }

        // Handle tapping a Next-Word Prediction or Post-Delete Correction chip when composing is empty
        if (raw.isEmpty()) {
            if (candidate.replaceBeforeCount > 0) {
                currentInputConnection?.deleteSurroundingText(candidate.replaceBeforeCount, 0)
            }
            val commitValue = candidate.commitText
            commitDirectText(commitValue)
            if (state.inputLanguage == InputLanguage.CHINESE && !state.isPasswordField) {
                if (prevCtxWord.isNotEmpty() && candidate.replaceBeforeCount == 0) {
                    PinyinBigramIndex.recordUserBigram(prevCtxWord, commitValue, serviceScope, database)
                }
                lastCommittedPinyinCode = ""
                lastCommittedWord = commitValue
                lastCommittedAtMs = System.currentTimeMillis()
                clearIdleSuggestions()
                if (trailingPunct != null) {
                    commitDirectText(trailingPunct)
                } else {
                    showNextWordPredictions(if (candidate.replaceBeforeCount > 0) commitValue else (prevCtxWord + commitValue))
                }
            } else {
                clearIdleSuggestions()
                if (trailingPunct != null) commitDirectText(trailingPunct)
            }
            return
        }

        val consumed = candidate.consumedLength.coerceIn(1, raw.length)
        val consumedCode = raw.substring(0, consumed)
        val remaining = raw.substring(consumed)
        val canonicalCode = resolveCanonicalPinyinCode(consumedCode, state, isFullComposing = remaining.isEmpty())
        val canLearn = !state.isPasswordField && state.inlineLexiconDraft == null

        val commitValue = candidate.commitText
        commitDirectText(commitValue)
        if (candidate.isRadical || candidate.isSymbol) {
            recordSymbolUsageAsync(commitValue)
        } else if (canLearn && state.inputLanguage == InputLanguage.CHINESE && !PinyinEngine.isUrlOrEmailRaw(consumedCode)) {
            if (canonicalCode.isNotEmpty()) {
                PinyinEngine.clearBackspaceDemotion(canonicalCode, commitValue)
                PinyinEngine.recordSelectionAsync(canonicalCode, commitValue, serviceScope, database)
            }
            if (prevCtxWord.isNotEmpty()) {
                PinyinBigramIndex.recordUserBigram(prevCtxWord, commitValue, serviceScope, database)
            }
        }

        if (remaining.isNotEmpty()) {
            if (canonicalCode.isNotEmpty()) {
                pendingPhraseCode += canonicalCode
                pendingPhraseWord += commitValue
            }
            if (trailingPunct != null) {
                commitDirectText(remaining + trailingPunct)
                resetComposingOnly()
            } else if (state.inputLanguage == InputLanguage.CHINESE &&
                (remaining[0] in '2'..'9' ||
                    (state.showSoftKeyboard &&
                        AppPrefs.settings.value.effectiveChineseKeyLayout(isCurrentlyLandscape()) in setOf(ChineseKeyLayout.COMPACT_14, ChineseKeyLayout.COMPACT_18)))
            ) {
                updateComposing(remaining, remaining.length, lockedT9Syllables = emptyList())
            } else {
                val (nextCands, nextDisplay, nextHint) = when (state.inputLanguage) {
                    InputLanguage.CHINESE -> {
                        val nr = PinyinEngine.queryAll(
                            rawInput = remaining,
                            symbolUsage = cachedSymbolUsage,
                            contextBeforeCursor = commitValue
                        )
                        Triple(nr.candidates, nr.displayInfo.displayText, nr.displayInfo.correctedHint)
                    }
                    InputLanguage.JAPANESE -> {
                        val nr = JapaneseEngine.queryAll(remaining)
                        Triple(nr.candidates, nr.displayInfo.displayText, nr.displayInfo.correctedHint)
                    }
                    InputLanguage.ENGLISH -> {
                        val nr = EnglishEngine.queryAll(remaining)
                        Triple(nr.candidates, nr.displayInfo.displayText, nr.displayInfo.correctedHint)
                    }
                }
                _uiState.update {
                    it.copy(
                        composingRaw = remaining,
                        composingDisplay = nextDisplay,
                        composingHint = nextHint,
                        composingCursor = remaining.length,
                        candidates = nextCands,
                        candidateStripMode = CandidateStripMode.COMPOSING,
                        selectedCandidateIndex = 0,
                        pageIndex = 0
                    )
                }
                syncFloatingImeBar()
            }
        } else {
            val fullCode = pendingPhraseCode + canonicalCode
            val fullWord = pendingPhraseWord + commitValue
            if (canLearn &&
                pendingPhraseWord.isNotEmpty() &&
                fullCode.isNotEmpty() &&
                !candidate.isRadical &&
                !candidate.isSymbol &&
                state.inputLanguage == InputLanguage.CHINESE &&
                !PinyinEngine.isUrlOrEmailRaw(raw)
            ) {
                if (fullWord.length in 2..6) {
                    PinyinEngine.recordSelectionAsync(fullCode, fullWord, serviceScope, database)
                }
            }
            val shouldPredictNext = trailingPunct == null &&
                canLearn &&
                state.inputLanguage == InputLanguage.CHINESE &&
                !candidate.isRadical &&
                !candidate.isSymbol &&
                !PinyinEngine.isUrlOrEmailRaw(raw)
            if (shouldPredictNext) {
                lastCommittedPinyinCode = fullCode
                lastCommittedWord = fullWord
                lastCommittedAtMs = System.currentTimeMillis()
            }
            resetComposingOnly()
            if (trailingPunct != null) {
                commitDirectText(trailingPunct)
            } else if (shouldPredictNext) {
                showNextWordPredictions(fullWord)
            }
        }
    }

    /**
     * Resolves canonical full pinyin code for user_words persistence so Shuangpin, T9, and 14/18-key
     * never pollute user_words with raw compact/shuangpin key codes.
     */
    private fun resolveCanonicalPinyinCode(rawSegment: String, state: ImeUiState, isFullComposing: Boolean): String {
        if (rawSegment.isEmpty() || PinyinEngine.isUrlOrEmailRaw(rawSegment)) return ""
        val lower = rawSegment.lowercase().replace("'", "")
        if (lower.isEmpty() || lower.startsWith("u") || lower.startsWith("v")) return ""
        val settings = AppPrefs.settings.value
        val isCompactOrT9 = lower.any { it in '2'..'9' } || (
            state.showSoftKeyboard &&
                settings.effectiveChineseKeyLayout(isCurrentlyLandscape()) != ChineseKeyLayout.QWERTY_26
            )
        if (isCompactOrT9) {
            if (!isFullComposing) return ""
            return state.composingDisplay.lowercase().filter { it in 'a'..'z' }
        }
        if (settings.shuangpinScheme != ShuangpinScheme.OFF) {
            val sp = ShuangpinEngine.decode(rawSegment, settings.shuangpinScheme)
            return sp.fullPinyin.lowercase().filter { it in 'a'..'z' }
        }
        return lower.filter { it in 'a'..'z' }
    }

    private fun moveCandidateSelection(delta: Int) {
        _uiState.update { state ->
            if (state.candidates.isEmpty()) return@update state
            val pages = CandidatePaginator.buildPages(state.candidates)
            val next = (state.selectedCandidateIndex + delta).coerceIn(0, state.candidates.size - 1)
            state.copy(
                selectedCandidateIndex = next,
                pageIndex = CandidatePaginator.pageIndexForItem(pages, next)
            )
        }
    }

    private fun changeCandidatePage(delta: Int) {
        _uiState.update { state ->
            if (state.candidates.isEmpty()) return@update state
            val pages = CandidatePaginator.buildPages(state.candidates)
            if (pages.isEmpty()) return@update state
            val nextPage = (state.pageIndex + delta).coerceIn(0, pages.lastIndex)
            state.copy(
                pageIndex = nextPage,
                selectedCandidateIndex = pages[nextPage].first
            )
        }
    }

    private fun toggleChineseMode() {
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty()) {
            commitRawComposing()
        }
        val next = when (state.inputLanguage) {
            InputLanguage.CHINESE -> InputLanguage.ENGLISH
            InputLanguage.ENGLISH -> InputLanguage.CHINESE
            InputLanguage.JAPANESE -> InputLanguage.CHINESE
        }
        _uiState.update { it.copy(inputLanguage = next) }
    }

    private fun toggleJapaneseMode() {
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty()) {
            commitRawComposing()
        }
        val next = if (state.inputLanguage == InputLanguage.JAPANESE) {
            InputLanguage.CHINESE
        } else {
            InputLanguage.JAPANESE
        }
        _uiState.update { it.copy(inputLanguage = next) }
    }

    private fun openOrSwitchPanel(targetMode: PanelMode, initialSymbolTab: Int = 0) {
        val keepChemComposing = targetMode == PanelMode.SYMBOL &&
            ChemFormulaEngine.isChemModeRaw(_uiState.value.composingRaw)
        if (_uiState.value.composingRaw.isNotEmpty() && !keepChemComposing) {
            commitRawComposing()
        }
        val settings = AppPrefs.settings.value
        val newOverlay = when (targetMode) {
            PanelMode.CLIPBOARD -> {
                captureLiveClipboardAsync(refreshUiIfClipboardOpen = true)
                OverlayUiState(
                    mode = PanelMode.CLIPBOARD,
                    query = "",
                    selectedIndex = 0,
                    clipboardTabIndex = 0,
                    clipboardItems = buildFilteredClipItems("", tabIndex = 0),
                    pasteQueueCount = pasteQueue.size,
                    clipboardHotkeyLabel = settings.clipboardHotkey.label,
                    symbolHotkeyLabel = settings.symbolHotkey.label,
                    overlayWidthDp = settings.overlayWidthDp,
                    overlayHeightDp = settings.overlayHeightDp,
                    canUndoClipboardPaste = lastClipboardCommitText.isNotEmpty()
                )
            }
            PanelMode.SYMBOL -> {
                val safeTab = initialSymbolTab.coerceIn(0, (SymbolRepository.categories.size - 1).coerceAtLeast(0))
                OverlayUiState(
                    mode = PanelMode.SYMBOL,
                    query = "",
                    selectedIndex = 0,
                    activeTabIndex = safeTab,
                    symbolItems = SymbolRepository.search("", safeTab, cachedSymbolUsage),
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

    private fun closePanel() {
        overlayWindowManager.hide()
        _uiState.update {
            it.copy(
                overlayState = OverlayUiState(),
                showInlineOverlay = false
            )
        }
        updateInputViewShown()
    }

    private fun selectClipboardTab(tabIndex: Int) {
        _uiState.update { state ->
            val ov = state.overlayState
            val updated = buildFilteredClipItems(ov.query, tabIndex)
            state.copy(
                overlayState = ov.copy(
                    clipboardTabIndex = tabIndex,
                    selectedIndex = 0,
                    clipboardItems = updated
                )
            )
        }
    }

    private fun movePanelSelection(delta: Int, count: Int) {
        if (count <= 0) return
        _uiState.update { state ->
            val next = (state.overlayState.selectedIndex + delta).coerceIn(0, count - 1)
            state.copy(overlayState = state.overlayState.copy(selectedIndex = next))
        }
    }

    private fun updatePanelQuery(mode: PanelMode, query: String, activeTabIndex: Int) {
        when (mode) {
            PanelMode.CLIPBOARD -> {
                _uiState.update { state ->
                    val ov = state.overlayState
                    state.copy(
                        overlayState = ov.copy(
                            query = query,
                            selectedIndex = 0,
                            clipboardItems = buildFilteredClipItems(query, ov.clipboardTabIndex)
                        )
                    )
                }
            }
            PanelMode.SYMBOL -> updateSymbolFilter(query, activeTabIndex)
            PanelMode.NONE -> Unit
        }
    }

    private fun updateSymbolFilter(query: String, activeTabIndex: Int) {
        _uiState.update { state ->
            state.copy(
                overlayState = state.overlayState.copy(
                    query = query,
                    activeTabIndex = activeTabIndex,
                    selectedIndex = 0,
                    symbolItems = SymbolRepository.search(query, activeTabIndex, cachedSymbolUsage),
                    pinnedSymbols = AppPrefs.settings.value.pinnedSymbols.toSet()
                )
            )
        }
    }

    private fun buildFilteredClipItems(query: String, tabIndex: Int): List<ClipPreviewItem> {
        val now = System.currentTimeMillis()
        val trimmed = query.trim()
        val base = if (tabIndex == 1) cachedClips.filter { it.isPinned } else cachedClips

        val matched = if (trimmed.isEmpty()) {
            base.sortedWith(
                compareByDescending<ClipEntity> { it.isPinned }
                    .thenByDescending { it.updatedAt }
            )
        } else {
            base.filter { it.text.contains(trimmed, ignoreCase = true) }
                .sortedWith(
                    compareByDescending<ClipEntity> { it.isPinned }
                        .thenByDescending { it.text.startsWith(trimmed, ignoreCase = true) }
                        .thenByDescending { SymbolRepository.frecencyScore(it.useCount, it.lastUsedAt, now) }
                        .thenByDescending { it.updatedAt }
                )
        }

        val queueIndexById = pasteQueue.mapIndexed { idx, entity -> entity.id to (idx + 1) }.toMap()
        return matched.map { entity ->
            ClipPreviewItem(
                id = entity.id,
                text = entity.text,
                isPinned = entity.isPinned,
                useCount = entity.useCount,
                queueOrder = queueIndexById[entity.id] ?: 0,
                timestampLabel = formatRelativeTime(entity.updatedAt, now)
            )
        }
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
        cachedClips = cachedClips.filterNot { it.id == id }
        pasteQueue.removeAll { it.id == id }
        refreshClipboardUi()
        serviceScope.launch {
            database.clipDao().deleteById(id)
            refreshCachesFromDb()
        }
    }

    private fun toggleQueueClipById(id: Long) {
        val existingIdx = pasteQueue.indexOfFirst { it.id == id }
        if (existingIdx >= 0) {
            pasteQueue.removeAt(existingIdx)
        } else {
            val entity = cachedClips.firstOrNull { it.id == id } ?: return
            pasteQueue.add(entity)
        }
        refreshClipboardUi()
    }

    private fun pasteNextFromQueue() {
        val nextRaw = pasteQueue.removeFirstOrNull() ?: return
        val nextItem = cachedClips.firstOrNull { it.id == nextRaw.id } ?: nextRaw
        recordClipUsageAsync(nextItem.id)
        val remaining = pasteQueue.size
        if (_uiState.value.inlineLexiconDraft == null) {
            lastClipboardCommitText = nextItem.text
        }
        commitDirectText(nextItem.text)
        closePanel()
        val msg = if (remaining > 0) "顺序粘贴完成，队列剩余 $remaining 项 (Alt+Q 继续)" else "顺序队列已全部粘贴完毕"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun refreshClipboardUi() {
        _uiState.update { state ->
            val ov = state.overlayState
            val updated = buildFilteredClipItems(ov.query, ov.clipboardTabIndex)
            state.copy(
                overlayState = ov.copy(
                    clipboardItems = updated,
                    pasteQueueCount = pasteQueue.size,
                    selectedIndex = ov.selectedIndex.coerceIn(0, (updated.size - 1).coerceAtLeast(0)),
                    canUndoClipboardPaste = lastClipboardCommitText.isNotEmpty()
                )
            )
        }
    }

    private fun copyTextToSystemClipboard(text: String, toastMsg: String) {
        if (text.isEmpty()) return
        try {
            lastInternalClipWriteAtMs = SystemClock.uptimeMillis()
            clipboardManager.setPrimaryClip(ClipData.newPlainText("ChisaKey", text))
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            lastInternalClipWriteAtMs = 0L
        }
    }

    private fun handleUndoClipboardPaste() {
        val text = lastClipboardCommitText
        if (text.isEmpty()) return
        val ic = currentInputConnection ?: return
        val before = try {
            ic.getTextBeforeCursor(text.length + 8, 0)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
        val normalizedText = text.replace("\r\n", "\n")
        val normalizedBefore = before.replace("\r\n", "\n")
        if (before.endsWith(text)) {
            ic.deleteSurroundingText(text.length, 0)
            lastClipboardCommitText = ""
            refreshClipboardUi()
            Toast.makeText(this, "已撤回上次剪贴板输出", Toast.LENGTH_SHORT).show()
        } else if (normalizedBefore.endsWith(normalizedText)) {
            ic.deleteSurroundingText(normalizedText.length, 0)
            lastClipboardCommitText = ""
            refreshClipboardUi()
            Toast.makeText(this, "已撤回上次剪贴板输出", Toast.LENGTH_SHORT).show()
        } else {
            // Never blindly delete mismatched host text when cursor moved or app switched!
            lastClipboardCommitText = ""
            refreshClipboardUi()
            Toast.makeText(this, "光标位置已变动，无法安全撤回上次输出", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleBatchCommitClips(ids: List<Long>) {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        val chosen = _uiState.value.overlayState.clipboardItems.filter { it.id in idSet }
        if (chosen.isEmpty()) return
        val joined = chosen.joinToString("\n") { it.text }
        chosen.forEach { recordClipUsageAsync(it.id) }
        if (_uiState.value.inlineLexiconDraft == null) {
            lastClipboardCommitText = joined
        }
        commitDirectText(joined, applySmartRules = false)
        closePanel()
    }

    private fun handleBatchPinClips(ids: List<Long>) {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        val now = System.currentTimeMillis()
        val targetPinned = cachedClips.filter { it.id in idSet }.any { !it.isPinned }
        cachedClips = cachedClips.map {
            if (it.id in idSet) it.copy(isPinned = targetPinned, updatedAt = now) else it
        }
        refreshClipboardUi()
        serviceScope.launch {
            ids.forEach { id -> database.clipDao().setPinned(id, targetPinned, now) }
            refreshCachesFromDb()
        }
        Toast.makeText(this, if (targetPinned) "已批量置顶 ${ids.size} 项" else "已批量取消置顶", Toast.LENGTH_SHORT).show()
    }

    private fun handleBatchDeleteClips(ids: List<Long>) {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        cachedClips = cachedClips.filterNot { it.id in idSet }
        pasteQueue.removeAll { it.id in idSet }
        refreshClipboardUi()
        serviceScope.launch {
            ids.forEach { id -> database.clipDao().deleteById(id) }
            refreshCachesFromDb()
        }
        Toast.makeText(this, "已删除 ${ids.size} 条剪贴板记录", Toast.LENGTH_SHORT).show()
    }

    private fun launchClipboardEditDialog(item: ClipPreviewItem) {
        closePanel()
        try {
            val intent = Intent(this, ClipboardEditActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(ClipboardEditActivity.EXTRA_CLIP_ID, item.id)
                putExtra(ClipboardEditActivity.EXTRA_CLIP_TEXT, item.text)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开编辑窗口：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun demoteSymbolCandidateAt(index: Int) {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        AppPrefs.demoteSuggestSymbol(cand.commitText)
        Toast.makeText(this, "已降低「${cand.text}」联想频率", Toast.LENGTH_SHORT).show()
        if (state.composingRaw.isNotEmpty()) {
            updateComposing(state.composingRaw, state.composingCursor)
        }
    }

    private fun blockSymbolCandidateAt(index: Int) {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        AppPrefs.blockSuggestSymbol(cand.commitText)
        Toast.makeText(this, "已屏蔽「${cand.text}」候选联想（可在通用设置恢复）", Toast.LENGTH_SHORT).show()
        if (state.composingRaw.isNotEmpty()) {
            updateComposing(state.composingRaw, state.composingCursor)
        }
    }

    private fun editSymbolCandidateAt(index: Int) {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        val sym = cand.commitText
        val existing = SymbolRepository.allSymbols.firstOrNull { it.symbol == sym }
            ?: SymbolAssetsIndex.lookupBySymbol(sym)
            ?: CustomLexiconStore.customSymbols.value.firstOrNull { it.symbol == sym }?.let {
                SymbolEntry(it.symbol, it.name, SymbolRepository.CAT_MATH, it.triggers)
            }
            ?: CustomLexiconStore.customKaomojis.value.firstOrNull { it.symbol == sym }?.let {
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

    private fun startInlineLexiconEdit(entry: SymbolEntry) {
        val cat = when (entry.category) {
            SymbolRepository.CAT_KAOMOJI -> InlineLexiconCategory.KAOMOJI
            else -> InlineLexiconCategory.SYMBOL
        }
        val isBuiltIn = if (cat == InlineLexiconCategory.KAOMOJI) {
            SymbolAssetsIndex.kaomojiEntries.any { it.symbol == entry.symbol }
        } else {
            true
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

    private fun startInlineLexiconNew(activeTabIndex: Int) {
        val cat = when (activeTabIndex) {
            SymbolRepository.CAT_KAOMOJI -> InlineLexiconCategory.KAOMOJI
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

    private fun deleteSymbolEntryFromOverlay(entry: SymbolEntry) {
        val isKaomoji = entry.category == SymbolRepository.CAT_KAOMOJI
        val removedFromVGroup = if (entry.category == SymbolRepository.CAT_CUSTOM) {
            var hit = false
            for (g in CustomLexiconStore.customVGroups.value) {
                if (g.items.any { it.content == entry.symbol }) {
                    CustomLexiconStore.removeVGroupItem(g.prefix, entry.symbol)
                    hit = true
                }
            }
            hit
        } else false

        if (isKaomoji) {
            val isBuiltIn = SymbolAssetsIndex.kaomojiEntries.any { it.symbol == entry.symbol }
            CustomLexiconStore.removeOrHideKaomoji(entry.symbol, isBuiltIn)
        } else if (!removedFromVGroup) {
            val isBuiltIn = SymbolRepository.allSymbols.any { it.symbol == entry.symbol }
            CustomLexiconStore.removeOrHideSymbol(entry.symbol, isBuiltIn = isBuiltIn)
            if (entry.category == SymbolRepository.CAT_CUSTOM) {
                val isBuiltInKm = SymbolAssetsIndex.kaomojiEntries.any { it.symbol == entry.symbol }
                CustomLexiconStore.removeOrHideKaomoji(entry.symbol, isBuiltIn = isBuiltInKm)
            }
        }
        val ov = _uiState.value.overlayState
        if (ov.mode == PanelMode.SYMBOL) {
            updateSymbolFilter(ov.query, ov.activeTabIndex)
        }
        Toast.makeText(this, "已移除「${entry.symbol.replace('\n', ' ').take(10)}」并同步", Toast.LENGTH_SHORT).show()
    }

    private fun cycleInlineLexiconCategory() {
        _uiState.update { st ->
            val d = st.inlineLexiconDraft ?: return@update st
            st.copy(inlineLexiconDraft = d.copy(category = d.category.next()))
        }
    }

    private fun selectInlineLexiconField(field: InlineLexiconField, cursorPos: Int?) {
        if (_uiState.value.composingRaw.isNotEmpty()) {
            commitRawComposing()
        }
        _uiState.update { st ->
            val d = st.inlineLexiconDraft ?: return@update st
            st.copy(inlineLexiconDraft = d.focusField(field, cursorPos))
        }
    }

    private fun cancelInlineLexiconDraft() {
        resetComposingOnly()
        _uiState.update { it.copy(inlineLexiconDraft = null) }
    }

    private fun saveInlineLexiconDraft() {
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
                InlineLexiconCategory.KAOMOJI -> CustomLexiconStore.removeOrHideKaomoji(origSym, draft.isBuiltIn)
                InlineLexiconCategory.SYMBOL -> CustomLexiconStore.removeOrHideSymbol(origSym, draft.isBuiltIn)
                InlineLexiconCategory.PHRASE -> Unit
            }
        }

        when (draft.category) {
            InlineLexiconCategory.KAOMOJI -> {
                val triggers = rawTriggers.ifEmpty { listOf("zdy${System.currentTimeMillis() % 10000}") }
                CustomLexiconStore.upsertCustomKaomoji(
                    CustomSymbolRecord(symbol = cleanBody, name = cleanNote, triggers = triggers)
                )
            }
            InlineLexiconCategory.SYMBOL -> {
                val triggers = rawTriggers.ifEmpty { listOf("zdy${System.currentTimeMillis() % 10000}") }
                CustomLexiconStore.upsertCustomSymbol(
                    CustomSymbolRecord(symbol = cleanBody, name = cleanNote, triggers = triggers)
                )
            }
            InlineLexiconCategory.PHRASE -> {
                val codes = rawTriggers.ifEmpty {
                    Toast.makeText(this, "自定义短语需要填写触发编码", Toast.LENGTH_SHORT).show()
                    return
                }
                serviceScope.launch(Dispatchers.IO) {
                    val entities = codes.map { code ->
                        UserWordEntity(
                            code = code,
                            word = cleanBody,
                            weight = 120_000,
                            useCount = 1,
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

    private fun forgetCandidateAt(index: Int) {
        val state = _uiState.value
        val cand = state.candidates.getOrNull(index) ?: return
        val raw = state.composingRaw
        if (raw.isEmpty()) return
        val canonical = resolveCanonicalPinyinCode(raw, state, isFullComposing = true)
            .ifEmpty { raw.lowercase().replace("'", "") }
        PinyinEngine.forgetLearnedWordAsync(canonical, cand.commitText, serviceScope, database)
        serviceScope.launch(Dispatchers.IO) {
            database.userWordDao().deleteExact(canonical, cand.commitText)
            val allWords = database.userWordDao().getAllWords()
            PinyinEngine.updateUserWords(allWords)
            withContext(Dispatchers.Main) {
                if (_uiState.value.composingRaw == raw) {
                    updateComposing(raw, _uiState.value.composingCursor)
                }
            }
        }
    }

    private fun pinCandidateTopAt(index: Int) {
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
            PinyinEngine.updateUserWords(allWords)
            withContext(Dispatchers.Main) {
                if (_uiState.value.composingRaw == raw) {
                    updateComposing(_uiState.value.composingRaw, _uiState.value.composingCursor)
                }
            }
        }
    }

    private fun commitClipboardAt(index: Int, cleanPaste: Boolean) {
        val item = _uiState.value.overlayState.clipboardItems.getOrNull(index) ?: return
        recordClipUsageAsync(item.id)
        val finalText = if (cleanPaste) {
            SmartInputHelper.cleanTextForPaste(item.text)
        } else {
            item.text
        }
        if (_uiState.value.inlineLexiconDraft == null) {
            lastClipboardCommitText = finalText
        }
        commitDirectText(finalText, applySmartRules = false)
        closePanel()
    }

    private fun commitDirectText(text: String, applySmartRules: Boolean = true) {
        if (text.isEmpty()) return
        val inlineDraft = _uiState.value.inlineLexiconDraft
        if (inlineDraft != null) {
            _uiState.update { st ->
                val d = st.inlineLexiconDraft ?: return@update st
                st.copy(inlineLexiconDraft = d.insertAtCursor(text))
            }
            return
        }
        val ic = currentInputConnection ?: return
        if (!applySmartRules) {
            ic.commitText(text, 1)
            return
        }
        val settings = AppPrefs.settings.value
        val before = if (settings.enableSmartDigitPunct || settings.enableAutoSpaceCjkLatin || settings.enableAutoSpaceMathOperators) {
            try {
                ic.getTextBeforeCursor(48, 0)
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        var out = SmartInputHelper.resolveSmartDigitPunctuation(
            textBeforeCursor = before,
            punct = text,
            enabled = settings.enableSmartDigitPunct
        )
        out = SmartInputHelper.applyAutoSpaceAroundMathOperators(
            textBeforeCursor = before,
            commitText = out,
            enabled = settings.enableAutoSpaceMathOperators
        )
        out = SmartInputHelper.applyAutoSpaceBetweenCjkAndLatin(
            textBeforeCursor = before,
            commitText = out,
            enabled = settings.enableAutoSpaceCjkLatin
        )
        ic.commitText(out, 1)
        if (_uiState.value.hasActiveSoftSelection) {
            editSelectionAnchor = -1
            _uiState.update { it.copy(hasActiveSoftSelection = false) }
        }
        if (lastDeletedUndoText.isNotEmpty()) {
            clearSoftUndo()
        }
    }

    private fun scheduleLongPress(keyCode: Int, fromComposing: Boolean = false) {
        cancelLongPress()
        pendingLongPressKey = keyCode
        longPressFromComposing = fromComposing
        mainHandler.postDelayed(longPressRunnable, LONG_PRESS_THRESHOLD_MS)
    }

    private fun cancelLongPress() {
        mainHandler.removeCallbacks(longPressRunnable)
        pendingLongPressKey = null
        longPressTriggeredKey = null
        longPressFromComposing = false
    }

    private fun resolveLongPressSymbol(keyCode: Int): String? {
        val settings = AppPrefs.settings.value
        if (settings.enableSymbolLongPress) {
            SYMBOL_LONG_PRESS_MAP[keyCode]?.let { return it }
        }
        if (settings.enableLetterLongPress && _uiState.value.inputLanguage == InputLanguage.ENGLISH) {
            if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                val letter = ('A'.code + (keyCode - KeyEvent.KEYCODE_A)).toChar()
                settings.letterLongPressMap[letter]?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return null
    }

    private fun resolveNormalPrintable(event: KeyEvent): String? {
        val u = event.unicodeChar
        if (u == 0) return null
        val ch = u.toChar()
        return if (!ch.isISOControl()) ch.toString() else null
    }

    private fun mapChinesePunctuation(keyCode: Int, isShift: Boolean): String? {
        return if (!isShift) {
            when (keyCode) {
                KeyEvent.KEYCODE_COMMA -> "，"
                KeyEvent.KEYCODE_PERIOD -> "。"
                KeyEvent.KEYCODE_SEMICOLON -> "；"
                KeyEvent.KEYCODE_SLASH -> "/"
                KeyEvent.KEYCODE_BACKSLASH -> "、"
                KeyEvent.KEYCODE_LEFT_BRACKET -> "【"
                KeyEvent.KEYCODE_RIGHT_BRACKET -> "】"
                KeyEvent.KEYCODE_APOSTROPHE -> {
                    val q = if (quoteOpenSingle) "‘" else "’"
                    quoteOpenSingle = !quoteOpenSingle
                    q
                }
                else -> null
            }
        } else {
            when (keyCode) {
                KeyEvent.KEYCODE_1 -> "！"
                KeyEvent.KEYCODE_4 -> "￥"
                KeyEvent.KEYCODE_6 -> "……"
                KeyEvent.KEYCODE_9 -> "（"
                KeyEvent.KEYCODE_0 -> "）"
                KeyEvent.KEYCODE_MINUS -> "——"
                KeyEvent.KEYCODE_SEMICOLON -> "："
                KeyEvent.KEYCODE_SLASH -> "？"
                KeyEvent.KEYCODE_COMMA -> "《"
                KeyEvent.KEYCODE_PERIOD -> "》"
                KeyEvent.KEYCODE_APOSTROPHE -> {
                    val q = if (quoteOpenDouble) "“" else "”"
                    quoteOpenDouble = !quoteOpenDouble
                    q
                }
                else -> null
            }
        }
    }

    private fun mapJapanesePunctuation(keyCode: Int, isShift: Boolean): String? {
        return if (!isShift) {
            when (keyCode) {
                KeyEvent.KEYCODE_COMMA -> "、"
                KeyEvent.KEYCODE_PERIOD -> "。"
                KeyEvent.KEYCODE_SLASH -> "・"
                KeyEvent.KEYCODE_LEFT_BRACKET -> "「"
                KeyEvent.KEYCODE_RIGHT_BRACKET -> "」"
                else -> null
            }
        } else {
            when (keyCode) {
                KeyEvent.KEYCODE_1 -> "！"
                KeyEvent.KEYCODE_9 -> "（"
                KeyEvent.KEYCODE_0 -> "）"
                KeyEvent.KEYCODE_SLASH -> "？"
                else -> null
            }
        }
    }

    private fun isNumericOnlyField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        return inputClass == InputType.TYPE_CLASS_NUMBER || inputClass == InputType.TYPE_CLASS_PHONE
    }

    private fun isPasswordField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (inputClass == InputType.TYPE_CLASS_NUMBER) {
            return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
    }

    private fun isEnglishPreferredField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        if (inputClass == InputType.TYPE_CLASS_NUMBER || inputClass == InputType.TYPE_CLASS_PHONE) {
            return true
        }
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_URI
    }

    private fun isSensitiveClip(clip: ClipData): Boolean {
        val extras = clip.description.extras ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)) return true
        }
        return extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
    }

    private fun extractSafeClipboardText(): String? {
        val settings = AppPrefs.settings.value
        val fgPkg = currentInputEditorInfo?.packageName
        if (fgPkg != null && fgPkg in settings.ignoredPackages) return null

        val clip = try {
            clipboardManager.primaryClip
        } catch (e: Exception) {
            Log.d(TAG, "Clipboard read skipped: ${e.message}")
            null
        } ?: return null

        if (settings.ignoreSensitiveClips && isSensitiveClip(clip)) return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0)
            ?.coerceToText(this)
            ?.toString()
            ?.takeIf { it.isNotBlank() }
    }

    private fun captureLiveClipboardAsync(
        refreshUiIfClipboardOpen: Boolean = false,
        showTopBarSuggestion: Boolean = false
    ) {
        val liveText = extractSafeClipboardText() ?: return
        if (showTopBarSuggestion && AppPrefs.settings.value.enableTopBarClipboardSuggestion) {
            mainHandler.removeCallbacks(clearRecentClipRunnable)
            val otp = SmartInputHelper.extractVerificationCode(liveText)
            val cleanUrl = if (otp == null) SmartInputHelper.extractCleanableUrl(liveText) else null
            val (displayPayload, kind) = when {
                otp != null -> otp to 1
                cleanUrl != null -> cleanUrl to 2
                else -> liveText to 0
            }
            _uiState.update { it.copy(recentClipSuggestion = displayPayload, recentClipKind = kind) }
            mainHandler.postDelayed(clearRecentClipRunnable, RECENT_CLIP_SUGGESTION_TTL_MS)
        }
        serviceScope.launch {
            saveClipboardText(liveText)
            refreshCachesFromDb()
            if (refreshUiIfClipboardOpen) {
                mainHandler.post {
                    if (_uiState.value.overlayState.mode == PanelMode.CLIPBOARD) {
                        refreshClipboardUi()
                    }
                }
            }
        }
    }

    private fun clearRecentClipSuggestion() {
        mainHandler.removeCallbacks(clearRecentClipRunnable)
        _uiState.update { it.copy(recentClipSuggestion = null, recentClipKind = 0) }
    }

    private fun handleCommitRecentClip() {
        val text = _uiState.value.recentClipSuggestion ?: return
        clearRecentClipSuggestion()
        commitDirectText(text, applySmartRules = false)
    }

    private suspend fun captureLiveClipboardInternal() {
        val liveText = extractSafeClipboardText() ?: return
        saveClipboardText(liveText)
        refreshCachesFromDb()
    }

    private suspend fun saveClipboardText(text: String) {
        val clipDao = database.clipDao()
        val now = System.currentTimeMillis()
        val existing = clipDao.findByExactText(text)
        if (existing != null) {
            clipDao.update(existing.copy(updatedAt = now))
        } else {
            clipDao.insert(
                ClipEntity(
                    text = text,
                    isPinned = false,
                    createdAt = now,
                    updatedAt = now
                )
            )
            val nonPinnedCount = clipDao.countNonPinned()
            if (nonPinnedCount > MAX_NON_PINNED_CLIPS) {
                clipDao.deleteLowestValueOverflow(nonPinnedCount - MAX_NON_PINNED_CLIPS)
            }
        }
    }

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

    private suspend fun seedDatabaseIfEmpty() {
        val clipDao = database.clipDao()
        if (clipDao.getAllClips().isEmpty()) {
            val now = System.currentTimeMillis()
            listOf(
                ClipEntity(text = "ChisaKey 输入法测试短语", isPinned = true, createdAt = now, updatedAt = now),
                ClipEntity(text = "https://github.com/iDvel/rime-ice", isPinned = false, createdAt = now - 60_000, updatedAt = now - 60_000)
            ).forEach { clipDao.insert(it) }
        }
    }

    private suspend fun refreshCachesFromDb() {
        cachedClips = database.clipDao().getAllClips()
        cachedSymbolUsage = database.symbolUsageDao().getAllUsage().associateBy { it.symbol }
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

    private fun isLikelyRealPhysicalKeyboard(dev: InputDevice): Boolean {
        if (dev.isVirtual) return false
        if (dev.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC) return false
        if ((dev.sources and InputDevice.SOURCE_KEYBOARD) != InputDevice.SOURCE_KEYBOARD) return false

        // Filter OEM ghost / virtual / multi-screen / sensor / headset devices
        // (e.g., MagicOS MagicRing virtual nodes or stale sensor/audio nodes; NEVER block real "Honor/Huawei Keyboard"!)
        val lowerName = (dev.name ?: "").lowercase()
        val ghostTokens = listOf(
            "virtual", "uinput", "magicring", "magic_link", "hw_virtual",
            "gpio", "fingerprint", "touchscreen", "sensor", "avrcp", "headset",
            "stylus", "pen", "mouse", "trackpad", "gamepad", "joystick",
            "audio", "button", "power", "volume"
        )
        if (ghostTokens.any { lowerName.contains(it) }) return false

        // Verify the device actually exposes core QWERTY keys
        val hasCoreKeys = runCatching {
            dev.hasKeys(
                KeyEvent.KEYCODE_Q,
                KeyEvent.KEYCODE_A,
                KeyEvent.KEYCODE_Z,
                KeyEvent.KEYCODE_SPACE,
                KeyEvent.KEYCODE_ENTER
            ).all { it }
        }.getOrDefault(false)
        if (!hasCoreKeys) return false

        // On Android 10+ (API 29+), prefer external hardware devices; allow non-external only on tablets
        // (for built-in pogo-pin magnetic cases that occasionally report isExternal == false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !dev.isExternal) {
            val isTablet = resources.configuration.smallestScreenWidthDp >= 600
            if (!isTablet) return false
        }
        return true
    }

    private fun hasPhysicalKeyboard(): Boolean {
        if (AppPrefs.settings.value.forceSoftKeyboardIgnoreHw) return false
        return try {
            inputManager.inputDeviceIds.any { id ->
                val dev = InputDevice.getDevice(id)
                dev != null && isLikelyRealPhysicalKeyboard(dev)
            }
        } catch (_: Exception) {
            val cfg = resources.configuration
            cfg.keyboard == Configuration.KEYBOARD_QWERTY &&
                cfg.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
        }
    }

    private var hwKeyboardActivelyTyping = false
    private var manualSoftSummoned = false
    private var lastHwKeyTimeMs = 0L

    private fun computeShouldShowSoftKeyboard(
        hasHwKb: Boolean,
        settings: com.padkeyext.data.prefs.PadKeySettings
    ): Boolean {
        if (!isEditableFieldActive) return false
        if (!hasHwKb) return !settings.autoSwitchImeWhenNoHardwareKeyboard
        if (manualSoftSummoned) return true
        return when (settings.hwSoftKeyboardPolicy) {
            HwSoftKeyboardPolicy.AUTO_HIDE -> false
            HwSoftKeyboardPolicy.SMART_ON_DEMAND -> !hwKeyboardActivelyTyping
            HwSoftKeyboardPolicy.ALWAYS_ALLOW -> true
        }
    }

    private fun summonSoftKeyboardFromHw() {
        manualSoftSummoned = true
        hwKeyboardActivelyTyping = false
        _uiState.update { it.copy(isIdleExpanded = false) }
        refreshHardwareKeyboardState()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            requestShowSelf(InputMethodManager.SHOW_FORCED)
        } else {
            updateInputViewShown()
        }
        // Safety fallback: if OEM Android refuses to display IME window while a mechanical keyboard is attached
        // (e.g. system "Show virtual keyboard" toggle is off), gracefully restore the HW floating pill instead of
        // leaving both soft keyboard and mechanical keyboard stuck in limbo!
        mainHandler.postDelayed({
            if (manualSoftSummoned && !isInputViewShown && isEditableFieldActive && hasPhysicalKeyboard()) {
                manualSoftSummoned = false
                refreshHardwareKeyboardState()
                syncFloatingImeBar()
                Toast.makeText(this, "系统已禁用外接键盘时弹出软键盘，已切回物理键盘浮标", Toast.LENGTH_SHORT).show()
            }
        }, 280L)
    }

    private fun refreshHardwareKeyboardState() {
        val settings = AppPrefs.settings.value
        val hasHwKb = hasPhysicalKeyboard()
        if (!hasHwKb && isEditableFieldActive && settings.autoSwitchImeWhenNoHardwareKeyboard) {
            if (trySwitchImeOnDetach()) return
        }
        val showSoft = computeShouldShowSoftKeyboard(hasHwKb, settings)
        if (_uiState.value.showSoftKeyboard != showSoft) {
            com.padkeyext.data.prefs.CrashGuard.logEvent(
                "HW",
                "refreshHw hasHw=$hasHwKb showSoft=$showSoft policy=${settings.hwSoftKeyboardPolicy.name}"
            )
            _uiState.update { it.copy(showSoftKeyboard = showSoft) }
            updateInputViewShown()
            syncImeWindowChrome()
            syncFloatingImeBar()
        }
    }

    private fun trySwitchImeOnDetach(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false
        }
        return try {
            if (switchToPreviousInputMethod()) {
                true
            } else {
                switchToNextInputMethod(false)
            }
        } catch (_: Exception) {
            try {
                switchToNextInputMethod(false)
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun insertComposingChar(ch: Char) {
        val state = _uiState.value
        if (state.composingRaw.length >= 48) return
        val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
        val next = state.composingRaw.substring(0, cursor) + ch + state.composingRaw.substring(cursor)
        updateComposing(next, cursor + 1)
    }

    private fun mapSoftPunctuation(ch: Char, language: InputLanguage): String {
        return when (language) {
            InputLanguage.CHINESE -> if (AppPrefs.settings.value.chinesePunctuation) {
                when (ch) {
                    ',' -> "，"
                    '.' -> "。"
                    '?' -> "？"
                    '!' -> "！"
                    ':' -> "："
                    ';' -> "；"
                    '(' -> "（"
                    ')' -> "）"
                    else -> ch.toString()
                }
            } else {
                ch.toString()
            }
            InputLanguage.JAPANESE -> when (ch) {
                ',' -> "、"
                '.' -> "。"
                '?' -> "？"
                '!' -> "！"
                '(' -> "（"
                ')' -> "）"
                else -> ch.toString()
            }
            InputLanguage.ENGLISH -> ch.toString()
        }
    }

    private fun handleSoftChar(ch: Char) {
        if (ch == ' ') {
            handleSoftSpace()
            return
        }
        val state = _uiState.value
        val activeDraft = state.inlineLexiconDraft
        if (activeDraft != null && activeDraft.activeField == InlineLexiconField.TRIGGER &&
            state.composingRaw.isEmpty() &&
            (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == ',' || ch == '_' || ch == '-')
        ) {
            commitDirectText(ch.lowercaseChar().toString(), applySmartRules = false)
            return
        }
        if (state.inputLanguage == InputLanguage.CHINESE) {
            if (PinyinEngine.isUrlOrEmailRaw(state.composingRaw) && ch in URL_EMAIL_CHARS) {
                insertComposingChar(ch)
                return
            }
            if (VModeEngine.shouldAcceptDigitOrMathKey(state.composingRaw, ch)) {
                insertComposingChar(ch)
                return
            }
            if (!state.composingRaw.startsWith("u") && !state.composingRaw.startsWith("v", ignoreCase = true)) {
                val isUrlDot = ch == '.' && PinyinEngine.isUrlTriggerPrefix(state.composingRaw)
                if (ch == '@' || isUrlDot) {
                    insertComposingChar(ch)
                    return
                }
            }
            if (state.composingRaw.startsWith("u") && ch in '2'..'4') {
                insertComposingChar(ch)
                return
            }
            if (ch in 'a'..'z' || (ch == '\'' && state.composingRaw.isNotEmpty())) {
                insertComposingChar(ch)
                return
            }
        } else if (state.inputLanguage == InputLanguage.JAPANESE) {
            if (ch in 'a'..'z' || (ch == '-' && state.composingRaw.isNotEmpty())) {
                insertComposingChar(ch)
                return
            }
        } else {
            val settings = AppPrefs.settings.value
            if (ChemFormulaEngine.isChemModeRaw(state.composingRaw) &&
                ChemFormulaEngine.shouldAcceptChemChar(state.composingRaw, ch)
            ) {
                insertComposingChar(ch)
                return
            }
            if (settings.enableEnglishPrediction &&
                !isEnglishPreferredField(currentInputEditorInfo) &&
                (ch in 'a'..'z' || ch in 'A'..'Z' || (ch == '\'' && state.composingRaw.isNotEmpty()))
            ) {
                insertComposingChar(ch)
                return
            }
            // English dictionary candidates disabled -> commit directly with zero candidate bar!
            if (state.composingRaw.isNotEmpty()) {
                commitRawComposing()
            }
            commitDirectText(ch.toString())
            return
        }

        val out = mapSoftPunctuation(ch, state.inputLanguage)
        if (state.composingRaw.isNotEmpty() && state.candidates.isNotEmpty()) {
            commitCandidateAt(state.selectedCandidateIndex, trailingPunct = out)
        } else {
            if (state.composingRaw.isNotEmpty()) {
                commitRawComposing()
            } else {
                clearIdleSuggestions()
            }
            commitDirectText(out)
        }
    }

    private fun handleSoftBackspace() {
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty()) {
            val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
            if (cursor > 0) {
                val next = state.composingRaw.removeRange(cursor - 1, cursor)
                if (next.isEmpty()) resetComposingOnly() else updateComposing(next, cursor - 1)
            }
            return
        }
        if (state.inlineLexiconDraft != null) {
            _uiState.update { st ->
                val d = st.inlineLexiconDraft ?: return@update st
                st.copy(inlineLexiconDraft = d.backspaceAtCursor())
            }
            return
        }
        val ic = currentInputConnection
        val selected = try {
            ic?.getSelectedText(0)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (selected.isNotEmpty() && ic != null) {
            if (!state.isPasswordField) rememberSoftUndo(selected)
            editSelectionAnchor = -1
            ic.commitText("", 1)
            clearIdleSuggestions()
            _uiState.update { it.copy(hasActiveSoftSelection = false) }
            return
        }
        prepareIdleBackspaceCorrection(sendSoftDel = true)
    }

    private fun handleSoftSpace() {
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty() && state.candidates.isNotEmpty()) {
            commitCandidateAt(state.selectedCandidateIndex)
        } else if (state.composingRaw.isNotEmpty()) {
            commitRawComposing()
        } else {
            clearIdleSuggestions()
            commitDirectText(" ")
        }
    }

    private fun resolveSoftEnterLabel(info: EditorInfo?): String {
        if (info == null) return "↵"
        val imeOptions = info.imeOptions
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val isMultiLine = (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        if (noEnterAction) return "↵"
        return when (imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEND -> "发送"
            EditorInfo.IME_ACTION_SEARCH -> "搜索"
            EditorInfo.IME_ACTION_GO -> "前往"
            EditorInfo.IME_ACTION_NEXT -> "下一项"
            EditorInfo.IME_ACTION_DONE -> if (isMultiLine) "↵" else "完成"
            else -> "↵"
        }
    }

    private fun handleSoftEnter() {
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty()) {
            commitRawComposing()
            return
        }
        val activeDraft = state.inlineLexiconDraft
        if (activeDraft != null) {
            when (activeDraft.activeField) {
                InlineLexiconField.TRIGGER -> selectInlineLexiconField(InlineLexiconField.BODY, null)
                InlineLexiconField.BODY -> selectInlineLexiconField(InlineLexiconField.NOTE, null)
                InlineLexiconField.NOTE -> saveInlineLexiconDraft()
            }
            return
        }
        clearIdleSuggestions()
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val imeOptions = info?.imeOptions ?: 0
        val actionId = imeOptions and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val isMultiLine = ((info?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

        if (!noEnterAction) {
            when (actionId) {
                EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_SEARCH,
                EditorInfo.IME_ACTION_GO,
                EditorInfo.IME_ACTION_NEXT,
                EditorInfo.IME_ACTION_PREVIOUS -> {
                    if (ic.performEditorAction(actionId)) return
                }
                EditorInfo.IME_ACTION_DONE -> {
                    if (!isMultiLine && ic.performEditorAction(actionId)) return
                }
            }
        }
        // Multi-line chat boxes (QQ/WeChat) or IME_FLAG_NO_ENTER_ACTION:
        // send KEYCODE_ENTER for newline (or app's Enter-to-send listener), never close IME.
        sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    private fun insertComposingText(text: String) {
        if (text.isEmpty()) return
        val state = _uiState.value
        if (state.composingRaw.length + text.length > 48) return
        val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
        val next = state.composingRaw.substring(0, cursor) + text + state.composingRaw.substring(cursor)
        updateComposing(next, cursor + text.length)
    }

    private fun handleSoftText(text: String) {
        if (text.isEmpty()) return
        val state = _uiState.value
        if (ChemFormulaEngine.isChemModeRaw(state.composingRaw)) {
            val chemNorm = ChemFormulaEngine.normalizeChemInputText(text)
            if (chemNorm != null) {
                insertComposingText(chemNorm)
                return
            }
        }
        if (state.composingRaw.equals("v", ignoreCase = true) && text.equals("c", ignoreCase = true)) {
            insertComposingText(text)
            return
        }
        if (state.composingRaw.isNotEmpty() && state.candidates.isNotEmpty()) {
            commitCandidateAt(state.selectedCandidateIndex, trailingPunct = text)
        } else {
            if (state.composingRaw.isNotEmpty()) {
                commitRawComposing()
            } else {
                clearIdleSuggestions()
            }
            commitDirectText(text)
        }
    }

    private fun handleSoftPairSymbol(symbol: String) {
        if (symbol.isEmpty()) return
        val pair = SmartInputHelper.resolveAutoPair(
            symbol = symbol,
            enabled = AppPrefs.settings.value.enableAutoPairBrackets
        )
        if (pair == null) {
            handleSoftText(symbol)
            return
        }
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty() && state.candidates.isNotEmpty()) {
            commitCandidateAt(state.selectedCandidateIndex)
        } else if (state.composingRaw.isNotEmpty()) {
            commitRawComposing()
        } else {
            clearIdleSuggestions()
        }
        if (state.inlineLexiconDraft != null) {
            _uiState.update { st ->
                val d = st.inlineLexiconDraft ?: return@update st
                val inserted = d.insertAtCursor(pair.text)
                val moved = if (pair.cursorBackOffset > 0) inserted.moveCursorHorizontal(-pair.cursorBackOffset) else inserted
                st.copy(inlineLexiconDraft = moved)
            }
            return
        }
        val ic = currentInputConnection ?: return
        ic.commitText(pair.text, 1)
        if (pair.cursorBackOffset > 0) {
            val extracted = try {
                ic.getExtractedText(ExtractedTextRequest(), 0)
            } catch (_: Exception) {
                null
            }
            if (extracted != null && extracted.selectionEnd >= pair.cursorBackOffset) {
                val target = extracted.selectionEnd - pair.cursorBackOffset
                ic.setSelection(target, target)
            } else {
                repeat(pair.cursorBackOffset) {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
                }
            }
        }
    }

    private fun handleSoftBackspaceSwipePreview(steps: Int) {
        val state = _uiState.value
        if (state.inlineLexiconDraft != null) return
        if (state.composingRaw.isNotEmpty()) {
            if (steps > 0) {
                resetComposingOnly()
                // Pause after clearing composing pinyin: require lifting finger & starting a fresh swipe
                // before deleting already-committed text in the host input box!
                swipeClearedComposingLock = true
            }
            return
        }
        if (swipeClearedComposingLock) return
        val ic = currentInputConnection ?: return
        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        } ?: return
        val text = extracted.text ?: return
        if (swipeDeleteAnchorEnd < 0) {
            swipeDeleteAnchorEnd = extracted.selectionEnd.coerceIn(0, text.length)
        }
        val anchor = swipeDeleteAnchorEnd.coerceIn(0, text.length)
        if (steps <= 0) {
            ic.setSelection(anchor, anchor)
            return
        }
        val span = SmartInputHelper.computeSwipeDeleteLength(text.subSequence(0, anchor), steps)
        val start = (anchor - span).coerceAtLeast(0)
        ic.setSelection(start, anchor)
    }

    private fun handleSoftBackspaceSwipeCommit(steps: Int) {
        if (swipeClearedComposingLock) {
            swipeClearedComposingLock = false
            swipeDeleteAnchorEnd = -1
            return
        }
        if (_uiState.value.inlineLexiconDraft != null) {
            swipeDeleteAnchorEnd = -1
            return
        }
        val ic = currentInputConnection
        val anchor = swipeDeleteAnchorEnd
        swipeDeleteAnchorEnd = -1
        if (ic == null) return

        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
        val text = extracted?.text
        if (steps <= 0) {
            if (anchor >= 0 && text != null) {
                val safe = anchor.coerceIn(0, text.length)
                ic.setSelection(safe, safe)
            }
            return
        }
        if (extracted != null && text != null) {
            val s = minOf(extracted.selectionStart, extracted.selectionEnd).coerceIn(0, text.length)
            val e = maxOf(extracted.selectionStart, extracted.selectionEnd).coerceIn(0, text.length)
            if (e > s) {
                val deleted = text.subSequence(s, e).toString()
                ic.commitText("", 1)
                rememberSoftUndo(deleted)
                return
            }
        }
        // Fallback when getExtractedText wasn't supported
        val before = ic.getTextBeforeCursor(32, 0) ?: return
        val span = SmartInputHelper.computeSwipeDeleteLength(before, steps)
        if (span > 0) {
            val deleted = before.subSequence(before.length - span, before.length).toString()
            ic.deleteSurroundingText(span, 0)
            rememberSoftUndo(deleted)
        }
    }

    private fun rememberSoftUndo(deleted: String) {
        if (deleted.isEmpty()) return
        val st = _uiState.value
        if (st.isPasswordField || st.inlineLexiconDraft != null) return
        lastDeletedUndoText = deleted
        _uiState.update { it.copy(canUndoSoftDelete = true) }
        mainHandler.removeCallbacks(clearUndoRunnable)
        mainHandler.postDelayed(clearUndoRunnable, 6500L)
    }

    private fun clearSoftUndo() {
        mainHandler.removeCallbacks(clearUndoRunnable)
        lastDeletedUndoText = ""
        if (_uiState.value.canUndoSoftDelete) {
            _uiState.update { it.copy(canUndoSoftDelete = false) }
        }
    }

    private fun handleSoftUndo() {
        val ic = currentInputConnection ?: return
        if (lastDeletedUndoText.isNotEmpty()) {
            val restore = lastDeletedUndoText
            clearSoftUndo()
            ic.commitText(restore, 1)
        } else {
            ic.performContextMenuAction(android.R.id.undo)
        }
    }

    private fun handleSetComposingCursor(pos: Int) {
        val state = _uiState.value
        if (state.composingRaw.isEmpty()) return
        val clamped = pos.coerceIn(0, state.composingRaw.length)
        if (clamped != state.composingCursor) {
            _uiState.update { it.copy(composingCursor = clamped) }
        }
    }

    private fun handleSoftCursorMove(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        val state = _uiState.value
        if (state.composingRaw.isNotEmpty()) {
            if (dx != 0) {
                val nextPos = (state.composingCursor + dx).coerceIn(0, state.composingRaw.length)
                _uiState.update { it.copy(composingCursor = nextPos) }
            }
            return
        }
        if (state.inlineLexiconDraft != null) {
            _uiState.update { st ->
                val d = st.inlineLexiconDraft ?: return@update st
                val updated = when {
                    dx != 0 -> d.moveCursorHorizontal(dx)
                    dy < 0 -> when (d.activeField) {
                        InlineLexiconField.NOTE -> d.focusField(InlineLexiconField.BODY)
                        InlineLexiconField.BODY -> d.focusField(InlineLexiconField.TRIGGER)
                        InlineLexiconField.TRIGGER -> d
                    }
                    dy > 0 -> when (d.activeField) {
                        InlineLexiconField.TRIGGER -> d.focusField(InlineLexiconField.BODY)
                        InlineLexiconField.BODY -> d.focusField(InlineLexiconField.NOTE)
                        InlineLexiconField.NOTE -> d
                    }
                    else -> d
                }
                st.copy(inlineLexiconDraft = updated)
            }
            return
        }
        val ic = currentInputConnection ?: return
        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
        val text = extracted?.text

        if (dy != 0) {
            if (extracted != null && text != null && extracted.selectionEnd >= 0) {
                val cur = extracted.selectionEnd.coerceIn(0, text.length)
                val logicalTarget = SmartInputHelper.computeLogicalVerticalCursor(text, cur, dy)
                if (logicalTarget != null) {
                    if (logicalTarget != cur) {
                        ic.setSelection(logicalTarget, logicalTarget)
                    }
                    return
                }
                // Soft-wrapped single paragraph without explicit '\n': only allow DPAD UP/DOWN
                // inside multi-line fields when safely away from top/bottom boundary to avoid focus escape.
                val isMultiLine = ((currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                if (isMultiLine && text.length > 24) {
                    val safeToMoveUp = dy < 0 && cur > 12
                    val safeToMoveDown = dy > 0 && cur < text.length - 12
                    if (safeToMoveUp || safeToMoveDown) {
                        val keyCode = if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                        sendDownUpKeyEvents(keyCode)
                    }
                }
            }
            return
        }

        // Horizontal movement (dx != 0), clamped strictly inside [0, text.length]
        if (extracted != null && text != null && extracted.selectionEnd >= 0) {
            var pos = extracted.selectionEnd.coerceIn(0, text.length)
            val step = if (dx > 0) 1 else -1
            repeat(kotlin.math.abs(dx)) {
                val next = pos + step
                if (next !in 0..text.length) return@repeat
                pos = next
                if (step < 0 && pos > 0 &&
                    Character.isLowSurrogate(text[pos]) && Character.isHighSurrogate(text[pos - 1])
                ) {
                    pos--
                } else if (step > 0 && pos < text.length &&
                    Character.isLowSurrogate(text[pos]) && Character.isHighSurrogate(text[pos - 1])
                ) {
                    pos++
                }
            }
            if (pos != extracted.selectionEnd) {
                ic.setSelection(pos, pos)
            }
            return
        }

        val step = if (dx > 0) 1 else -1
        val keyCode = if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(kotlin.math.abs(dx)) {
            val probe = if (step < 0) ic.getTextBeforeCursor(1, 0) else ic.getTextAfterCursor(1, 0)
            if (probe.isNullOrEmpty()) return
            sendDownUpKeyEvents(keyCode)
        }
    }

    private fun handleSoftSelectionDrag(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        if (_uiState.value.inlineLexiconDraft != null) return
        val ic = currentInputConnection ?: return
        if (_uiState.value.composingRaw.isNotEmpty()) {
            commitRawComposing()
        }
        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        } ?: return
        val text = extracted.text ?: return
        if (extracted.selectionEnd < 0) return

        val anchor = if (editSelectionAnchor in 0..text.length) {
            editSelectionAnchor
        } else {
            val start = extracted.selectionStart.coerceIn(0, text.length)
            editSelectionAnchor = start
            start
        }
        var focus = extracted.selectionEnd.coerceIn(0, text.length)
        if (dy != 0) {
            val vertical = SmartInputHelper.computeLogicalVerticalCursor(text, focus, dy)
            if (vertical != null) {
                focus = vertical
            } else {
                // Soft-wrapped single-line/multi-line fallback: step by ~16 chars per vertical tick within bounds
                focus = (focus + dy * 16).coerceIn(0, text.length)
                if (focus > 0 && focus < text.length &&
                    Character.isLowSurrogate(text[focus]) && Character.isHighSurrogate(text[focus - 1])
                ) {
                    focus--
                }
            }
        }
        if (dx != 0) {
            val step = if (dx > 0) 1 else -1
            repeat(kotlin.math.abs(dx)) {
                val next = focus + step
                if (next !in 0..text.length) return@repeat
                focus = next
                if (step < 0 && focus > 0 &&
                    Character.isLowSurrogate(text[focus]) && Character.isHighSurrogate(text[focus - 1])
                ) {
                    focus--
                } else if (step > 0 && focus < text.length &&
                    Character.isLowSurrogate(text[focus]) && Character.isHighSurrogate(text[focus - 1])
                ) {
                    focus++
                }
            }
        }
        ic.setSelection(anchor, focus)
        _uiState.update { it.copy(hasActiveSoftSelection = anchor != focus) }
    }

    private fun handleSoftSelectionDragEnd() {
        val ic = currentInputConnection ?: return
        val selected = try {
            ic.getSelectedText(0)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (selected.isEmpty()) {
            editSelectionAnchor = -1
            _uiState.update { it.copy(hasActiveSoftSelection = false) }
        } else {
            _uiState.update { it.copy(hasActiveSoftSelection = true) }
        }
    }

    private fun handleSoftEditAction(action: SoftEditAction, selecting: Boolean) {
        val ic = currentInputConnection ?: return
        val curState = _uiState.value
        if (curState.composingRaw.isEmpty() && curState.inlineLexiconDraft != null) {
            val d = curState.inlineLexiconDraft
            when (action) {
                SoftEditAction.LEFT -> _uiState.update { st -> st.copy(inlineLexiconDraft = st.inlineLexiconDraft?.moveCursorHorizontal(-1)) }
                SoftEditAction.RIGHT -> _uiState.update { st -> st.copy(inlineLexiconDraft = st.inlineLexiconDraft?.moveCursorHorizontal(+1)) }
                SoftEditAction.UP -> handleSoftCursorMove(0, -1)
                SoftEditAction.DOWN -> handleSoftCursorMove(0, +1)
                SoftEditAction.HOME -> _uiState.update { st -> st.copy(inlineLexiconDraft = st.inlineLexiconDraft?.copy(cursor = 0)) }
                SoftEditAction.END -> _uiState.update { st ->
                    val cur = st.inlineLexiconDraft ?: return@update st
                    st.copy(inlineLexiconDraft = cur.copy(cursor = cur.activeText().length))
                }
                SoftEditAction.DELETE -> handleSoftBackspace()
                SoftEditAction.COPY -> copyTextToSystemClipboard(d.activeText(), "已复制当前格内容")
                SoftEditAction.PASTE -> {
                    val clipTxt = try {
                        clipboardManager.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                    } catch (_: Exception) {
                        ""
                    }
                    if (clipTxt.isNotEmpty()) commitDirectText(clipTxt, applySmartRules = false)
                }
                else -> Unit
            }
            return
        }
        if (curState.composingRaw.isNotEmpty()) {
            when (action) {
                SoftEditAction.LEFT -> {
                    handleSetComposingCursor(curState.composingCursor - 1)
                    return
                }
                SoftEditAction.RIGHT -> {
                    handleSetComposingCursor(curState.composingCursor + 1)
                    return
                }
                SoftEditAction.HOME -> {
                    handleSetComposingCursor(0)
                    return
                }
                SoftEditAction.END -> {
                    handleSetComposingCursor(curState.composingRaw.length)
                    return
                }
                SoftEditAction.DELETE -> {
                    handleSoftBackspace()
                    return
                }
                else -> commitRawComposing()
            }
        }
        when (action) {
            SoftEditAction.SELECT_ALL -> {
                editSelectionAnchor = -1
                ic.performContextMenuAction(android.R.id.selectAll)
                _uiState.update { it.copy(hasActiveSoftSelection = true) }
                return
            }
            SoftEditAction.COPY -> {
                val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()
                val selEnd = extracted?.selectionEnd?.coerceAtLeast(0)
                editSelectionAnchor = -1
                ic.performContextMenuAction(android.R.id.copy)
                if (selEnd != null) {
                    ic.setSelection(selEnd, selEnd)
                }
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.CUT -> {
                val sel = ic.getSelectedText(0)?.toString().orEmpty()
                if (sel.isNotEmpty()) rememberSoftUndo(sel)
                editSelectionAnchor = -1
                ic.performContextMenuAction(android.R.id.cut)
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.DELETE -> {
                val sel = ic.getSelectedText(0)?.toString().orEmpty()
                if (sel.isNotEmpty()) {
                    rememberSoftUndo(sel)
                    ic.commitText("", 1)
                } else {
                    ic.deleteSurroundingText(1, 0)
                }
                editSelectionAnchor = -1
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.CLEAR_SELECTION -> {
                val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull()
                if (extracted != null && extracted.selectionEnd >= 0) {
                    val pos = extracted.selectionEnd.coerceIn(0, extracted.text?.length ?: 0)
                    ic.setSelection(pos, pos)
                }
                editSelectionAnchor = -1
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.PASTE -> {
                editSelectionAnchor = -1
                ic.performContextMenuAction(android.R.id.paste)
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            SoftEditAction.UNDO -> {
                editSelectionAnchor = -1
                handleSoftUndo()
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
                return
            }
            else -> Unit
        }

        val extracted = try {
            ic.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
        val text = extracted?.text
        if (extracted == null || text == null || extracted.selectionEnd < 0) {
            when (action) {
                SoftEditAction.LEFT -> handleSoftCursorMove(-1, 0)
                SoftEditAction.RIGHT -> handleSoftCursorMove(+1, 0)
                SoftEditAction.UP -> handleSoftCursorMove(0, -1)
                SoftEditAction.DOWN -> handleSoftCursorMove(0, +1)
                else -> Unit
            }
            return
        }

        val curFocus = extracted.selectionEnd.coerceIn(0, text.length)
        if (action == SoftEditAction.UP || action == SoftEditAction.DOWN) {
            // Delegate vertical movement to the host editor's real visual line layout via DPAD_UP/DOWN
            // so soft-wrapped multi-line paragraphs (without manual '\n') move accurately line-by-line!
            if (action == SoftEditAction.UP && curFocus <= 0) return
            if (action == SoftEditAction.DOWN && curFocus >= text.length) return
            val keyCode = if (action == SoftEditAction.UP) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            sendDpadVertical(ic, keyCode, selecting)
            if (selecting) {
                if (editSelectionAnchor !in 0..text.length) {
                    editSelectionAnchor = extracted.selectionStart.coerceIn(0, text.length)
                }
                _uiState.update { it.copy(hasActiveSoftSelection = true) }
            } else {
                editSelectionAnchor = -1
                _uiState.update { it.copy(hasActiveSoftSelection = false) }
            }
            return
        }

        val anchor = if (selecting) {
            if (editSelectionAnchor in 0..text.length) editSelectionAnchor else extracted.selectionStart.coerceIn(0, text.length)
        } else {
            -1
        }
        if (selecting) {
            editSelectionAnchor = anchor
        } else {
            editSelectionAnchor = -1
        }

        val nextPos = when (action) {
            SoftEditAction.LEFT -> {
                var p = (curFocus - 1).coerceAtLeast(0)
                if (p > 0 && Character.isLowSurrogate(text[p]) && Character.isHighSurrogate(text[p - 1])) p--
                p
            }
            SoftEditAction.RIGHT -> {
                var p = (curFocus + 1).coerceAtMost(text.length)
                if (p < text.length && Character.isLowSurrogate(text[p]) && Character.isHighSurrogate(text[p - 1])) p++
                p
            }
            SoftEditAction.HOME -> SmartInputHelper.findLineStart(text, curFocus)
            SoftEditAction.END -> SmartInputHelper.findLineEnd(text, curFocus)
            else -> curFocus
        }

        if (selecting) {
            ic.setSelection(anchor, nextPos)
        } else {
            ic.setSelection(nextPos, nextPos)
        }
    }

    private fun sendDpadVertical(ic: InputConnection, keyCode: Int, selecting: Boolean) {
        val now = SystemClock.uptimeMillis()
        val meta = if (selecting) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        if (selecting) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta))
        }
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta))
        if (selecting) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        }
    }

    private fun toggleSoftSplit() {
        val land = isCurrentlyLandscape()
        val next = !AppPrefs.settings.value.softProfile(land).splitEnabled
        AppPrefs.setSoftSplitEnabled(land, next)
        AppPrefs.setSoftFloating(land, false)
        _uiState.update { it.copy(softKeyboardSplitLandscape = next, softKeyboardFloating = false) }
        window?.window?.decorView?.requestLayout()
        syncImeWindowChrome()
    }

    private fun toggleSoftNumpadSide() {
        val land = isCurrentlyLandscape()
        val next = !AppPrefs.settings.value.softProfile(land).numpadLeft
        AppPrefs.setSoftNumpadLeft(land, next)
        _uiState.update { it.copy(softKeyboardNumpadLeft = next) }
    }

    private fun adjustSoftSplitWidth(deltaPercent: Int) {
        val land = isCurrentlyLandscape()
        val next = (AppPrefs.settings.value.softProfile(land).splitHalfPercent + deltaPercent)
            .coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT)
        AppPrefs.setSoftSplitHalfPercent(land, next)
        _uiState.update { it.copy(softKeyboardSplitHalfPercent = next) }
    }

    private fun toggleSoftFloating() {
        val land = isCurrentlyLandscape()
        val next = !AppPrefs.settings.value.softProfile(land).floating
        AppPrefs.setSoftFloating(land, next)
        _uiState.update { it.copy(softKeyboardFloating = next) }
        window?.window?.decorView?.requestLayout()
        syncImeWindowChrome()
    }

    private fun cycleSoftFloatingAlign() {
        val land = isCurrentlyLandscape()
        val next = (AppPrefs.settings.value.softProfile(land).floatingAlign + 1) % 3
        AppPrefs.setSoftFloatingAlign(land, next)
        _uiState.update { it.copy(softKeyboardFloatingAlign = next) }
    }

    private fun cycleSoftHeight() {
        val land = isCurrentlyLandscape()
        val next = (AppPrefs.settings.value.softProfile(land).heightLevel + 1) % 3
        AppPrefs.setSoftHeightLevel(land, next)
        _uiState.update { it.copy(softKeyboardHeightLevel = next) }
        window?.window?.decorView?.requestLayout()
        syncImeWindowChrome()
    }

    private fun handleSoftDismiss() {
        manualSoftSummoned = false
        closePanel()
        if (hasPhysicalKeyboard() && isEditableFieldActive) {
            hwKeyboardActivelyTyping = true
            refreshHardwareKeyboardState()
            requestHideSelf(0)
            syncFloatingImeBar()
        } else {
            requestHideSelf(0)
        }
    }

    override fun onDestroy() {
        isSessionActive = false
        _isImeRunning.value = false
        cancelLongPress()
        mainHandler.removeCallbacksAndMessages(null)
        floatingImeBarManager.hide()
        overlayWindowManager.hide()
        try {
            inputManager.unregisterInputDeviceListener(inputDeviceListener)
        } catch (_: Exception) {
        }
        try {
            clipboardManager.removePrimaryClipChangedListener(clipListener)
        } catch (_: Exception) {
        }
        lifecycleOwner.onDestroy()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PadKeyIme"
        private const val MAX_NON_PINNED_CLIPS = 200
        private const val LONG_PRESS_THRESHOLD_MS = 420L
        private const val RECENT_CLIP_SUGGESTION_TTL_MS = 120_000L
        private const val URL_EMAIL_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.@-_/:?=&%#+"

        @Volatile
        var isSessionActive: Boolean = false
            private set

        private val _isImeRunning = MutableStateFlow(false)
        val isImeRunning: StateFlow<Boolean> = _isImeRunning.asStateFlow()

        private val SYMBOL_LONG_PRESS_MAP = mapOf(
            KeyEvent.KEYCODE_1 to "！",
            KeyEvent.KEYCODE_2 to "@",
            KeyEvent.KEYCODE_3 to "#",
            KeyEvent.KEYCODE_4 to "￥",
            KeyEvent.KEYCODE_5 to "%",
            KeyEvent.KEYCODE_6 to "……",
            KeyEvent.KEYCODE_7 to "&",
            KeyEvent.KEYCODE_8 to "×",
            KeyEvent.KEYCODE_9 to "（",
            KeyEvent.KEYCODE_0 to "）",
            KeyEvent.KEYCODE_MINUS to "—",
            KeyEvent.KEYCODE_EQUALS to "≈",
            KeyEvent.KEYCODE_COMMA to "≤",
            KeyEvent.KEYCODE_PERIOD to "≥",
            KeyEvent.KEYCODE_SLASH to "÷",
            KeyEvent.KEYCODE_SEMICOLON to "℃",
            KeyEvent.KEYCODE_APOSTROPHE to "「」"
        )
    }
}
