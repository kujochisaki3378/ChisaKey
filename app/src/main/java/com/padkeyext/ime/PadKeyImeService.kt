package com.padkeyext.ime


import android.content.ClipboardManager
import android.content.ComponentCallbacks2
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
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.english.EnglishBigramIndex
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.japanese.JapaneseDictIndex
import com.padkeyext.data.pinyin.ChineseScriptConverter
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.ensureLoaded
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinLatticeDecoder
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.CandidatePositionMode
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.RadicalDictIndex
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.model.PanelMode
import com.padkeyext.overlay.ComposeLifecycleOwner
import com.padkeyext.overlay.CursorRectF
import com.padkeyext.overlay.FloatingImeBarManager
import com.padkeyext.overlay.OverlayWindowManager
import com.padkeyext.ui.MainActivity
import com.padkeyext.ui.theme.PadKeyExtTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Full physical-keyboard Android system InputMethodService (Route A):
 * - Ultra-slim bottom composing bar + freely draggable/resizable floating overlay window.
 * - Typo corrector + Configurable Fuzzy Pinyin + DP sentence + Cloud Pinyin (google.cn).
 * - Inline 'u' radical-pinyin lookup + Custom dictionary + Long-press Scenario A & B.
 */
class PadKeyImeService : InputMethodService() {

    internal val mainHandler = Handler(Looper.getMainLooper())

    internal val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal val lifecycleOwner = ComposeLifecycleOwner()

    internal lateinit var clipboard: ImeClipboardController
    internal lateinit var hwRouter: ImeHardwareKeyboardRouter
    internal lateinit var softGesture: ImeSoftGestureEditController
    internal lateinit var inlineLexicon: ImeInlineLexiconController

    internal lateinit var overlayWindowManager: OverlayWindowManager

    internal lateinit var floatingImeBarManager: FloatingImeBarManager

    internal lateinit var clipboardManager: ClipboardManager

    internal lateinit var inputManager: InputManager

    internal lateinit var database: AppDatabase

    internal val _uiState = MutableStateFlow(ImeUiState())

    internal var cloudJob: Job? = null

    internal var inputRootView: View? = null

    internal val touchableRect = Rect()

    internal var isEditableFieldActive = false

    internal val cursorPts = FloatArray(4)

    @Volatile
    internal var radicalDictLoading = false

    @Volatile
    internal var activeInlineComposingText: String = ""

    internal lateinit var composingCoordinator: ImeComposingQueryCoordinator

    internal lateinit var session: ImeSessionController

    internal var pendingPhraseCode: String
        get() = session.pendingPhraseCode
        set(value) { session.pendingPhraseCode = value }
    internal var preEditBuffer: com.padkeyext.data.pinyin.PreEditBuffer
        get() = session.preEditBuffer
        set(value) { session.preEditBuffer = value }
    internal var pendingPhraseWord: String
        get() = session.pendingPhraseWord
        set(value) { session.pendingPhraseWord = value }
    internal var lastCommittedPinyinCode: String
        get() = session.lastCommittedPinyinCode
        set(value) { session.lastCommittedPinyinCode = value }
    internal var lastCommittedWord: String
        get() = session.lastCommittedWord
        set(value) { session.lastCommittedWord = value }
    internal var lastCommittedAtMs: Long
        get() = session.lastCommittedAtMs
        set(value) { session.lastCommittedAtMs = value }

    internal var returnTo123AfterOverlay = false

    override fun onCreate() {
        super.onCreate()
        _isImeRunning.value = true
        AppPrefs.init(applicationContext)
        ChineseScriptConverter.init(applicationContext)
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

        clipboard = ImeClipboardController(this)
        hwRouter = ImeHardwareKeyboardRouter(this)
        softGesture = ImeSoftGestureEditController(this)
        inlineLexicon = ImeInlineLexiconController(this)
        composingCoordinator = ImeComposingQueryCoordinator(
            scope = serviceScope,
            computeDispatcher = Dispatchers.Default,
            postToMain = { mainHandler.post(it) }
        )
        session = ImeSessionController(_uiState, createImeHostBridge())

        try {
            inputManager.registerInputDeviceListener(hwRouter.inputDeviceListener, mainHandler)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register input device listener", e)
        }
        try {
            clipboardManager.addPrimaryClipChangedListener(clipboard.clipListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register IME clip listener", e)
        }
        hwRouter.refreshHardwareKeyboardState()

        serviceScope.launch {
            coroutineScope {
                launch { PinyinDictIndex.ensureLoaded(applicationContext) }
                launch {
                    PinyinBigramIndex.ensureLoaded(applicationContext)
                    try {
                        PinyinBigramIndex.loadUserBigrams(database.userBigramDao().getRecentBigrams())
                    } catch (_: Exception) {
                    }
                }
                launch { PinyinCollocationLm.ensureLoaded(applicationContext) }
                launch { EnglishDictIndex.ensureLoaded(applicationContext) }
                launch { SymbolAssetsIndex.ensureLoaded(applicationContext) }
                launch { com.padkeyext.data.symbol.SymbolPackManager.init(applicationContext) }
                if (AppPrefs.settings.value.enableTraditionalChinese) {
                    launch { ChineseScriptConverter.ensureLoaded(applicationContext) }
                }
            }
            // JapaneseDictIndex (~280K entries) & RadicalDictIndex (u-mode 132K) load lazily on demand
            // and are released asynchronously under memory pressure in onTrimMemory().
            refreshCachesFromDb()
            clipboard.captureLiveClipboardInternal()
        }
        clipboard.observeAllClips()
        serviceScope.launch {
            database.userWordDao().observeAllWords().collect { words ->
                PinyinEngine.updateUserWords(words)
                EnglishEngine.updateUserWords(words)
            }
        }
        serviceScope.launch {
            var lastHwSig: String? = null
            var lastSettings: PadKeySettings? = null
            AppPrefs.settings.collect { s ->
                val prevSettings = lastSettings
                if (s.enableTraditionalChinese && !ChineseScriptConverter.isLoaded) {
                    serviceScope.launch(Dispatchers.IO) {
                        ChineseScriptConverter.ensureLoaded(applicationContext)
                    }
                } else if (prevSettings?.enableTraditionalChinese == true &&
                    !s.enableTraditionalChinese &&
                    ChineseScriptConverter.isLoaded
                ) {
                    serviceScope.launch(Dispatchers.IO) {
                        if (!AppPrefs.settings.value.enableTraditionalChinese) {
                            ChineseScriptConverter.release()
                        }
                    }
                }
                lastSettings = s
                val hwSig = "${s.forceSoftKeyboardIgnoreHw}|${s.hwSoftKeyboardPolicy}|${s.autoSwitchImeWhenNoHardwareKeyboard}"
                val hwChanged = lastHwSig != hwSig
                lastHwSig = hwSig
                // B10 throttle: only rebuild UI state / IME chrome when a field that actually affects
                // them changed. Persistence-only churn (e.g. keyTouchOffsetJson written silently after
                // every committed word) no longer wakes the main thread on each keystroke.
                if (prevSettings != null && !imeUiSettingsChanged(prevSettings, s) && !hwChanged) {
                    return@collect
                }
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
                        hwRouter.refreshHardwareKeyboardState()
                    }
                    syncImeWindowChrome()
                    if (isEditableFieldActive || _uiState.value.composingRaw.isNotEmpty()) {
                        inlineLexicon.syncFloatingImeBar()
                    }
                }
            }
        }
        Log.i(TAG, "PadKeyImeService created")
    }

    internal fun isCurrentlyLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /**
     * B10: true when [next] differs from [prev] in any PadKeySettings field that can affect the IME
     * UI or window chrome. Persistence-only fields (learned key-hit offsets, hotword sync timestamp,
     * saved overlay/pill positions, launcher icon style, onboarding flag) are ignored so writing them
     * never triggers a redundant main-thread `_uiState` rebuild + chrome sync.
     */

    internal fun imeUiSettingsChanged(prev: PadKeySettings, next: PadKeySettings): Boolean {
        if (prev == next) return false
        val prevWithPersistedOnlyFieldsMerged = prev.copy(
            keyTouchOffsetJson = next.keyTouchOffsetJson,
            lastHotwordSyncTime = next.lastHotwordSyncTime,
            overlayPosX = next.overlayPosX,
            overlayPosY = next.overlayPosY,
            idlePillPosX = next.idlePillPosX,
            idlePillPosY = next.idlePillPosY,
            launcherIconStyle = next.launcherIconStyle,
            onboardingPlaygroundCompleted = next.onboardingPlaygroundCompleted
        )
        return prevWithPersistedOnlyFieldsMerged != next
    }

    internal fun syncOrientationSoftProfile(isLandscape: Boolean) {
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
        hwRouter.refreshHardwareKeyboardState()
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
    internal fun applyTransparentImeWindow() {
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
    internal fun syncImeWindowChrome() {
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
                // Wave A2: build the immutable action bundles ONCE. Each bundle only calls service
                // methods (no composition-local captures), so it never needs to be re-created.
                val candidateActions = remember {
                    ImeCandidateActions(
                        onSelectCandidate = { idx -> commitCandidateAt(idx) },
                        onDismissSuggestions = { clearIdleSuggestions() },
                        onForgetCandidate = { idx -> inlineLexicon.forgetCandidateAt(idx) },
                        onPinCandidateTop = { idx -> inlineLexicon.pinCandidateTopAt(idx) },
                        onDemoteSymbolCandidate = { idx -> inlineLexicon.demoteSymbolCandidateAt(idx) },
                        onBlockSymbolCandidate = { idx -> inlineLexicon.blockSymbolCandidateAt(idx) },
                        onEditSymbolCandidate = { idx -> inlineLexicon.editSymbolCandidateAt(idx) },
                        onPrevPage = { changeCandidatePage(-1) },
                        onNextPage = { changeCandidatePage(+1) }
                    )
                }
                val softInputActions = remember {
                    ImeSoftInputActions(
                        onChar = { ch -> softGesture.handleSoftChar(ch) },
                        onText = { text -> softGesture.handleSoftText(text) },
                        onPairSymbol = { sym -> softGesture.handleSoftPairSymbol(sym) },
                        onBackspace = { softGesture.handleSoftBackspace() },
                        onBackspaceHoldChange = { active -> softGesture.handleSoftBackspaceHoldChange(active) },
                        onBackspaceSwipePreview = { steps -> softGesture.handleSoftBackspaceSwipePreview(steps) },
                        onBackspaceSwipeCommit = { steps -> softGesture.handleSoftBackspaceSwipeCommit(steps) },
                        onUndo = { softGesture.handleSoftUndo() },
                        onUndoClipboardPaste = { clipboard.handleUndoClipboardPaste() },
                        onSpace = { softGesture.handleSoftSpace() },
                        onEnter = { softGesture.handleSoftEnter() },
                        onCursorMove = { dx, dy -> softGesture.handleSoftCursorMove(dx, dy) },
                        onSetComposingCursor = { pos -> softGesture.handleSetComposingCursor(pos) },
                        onSetComposingRaw = { nextRaw ->
                            if (nextRaw.isEmpty()) {
                                resetComposingOnly()
                            } else {
                                if (nextRaw.startsWith("v", ignoreCase = true)) {
                                    _uiState.update { it.copy(explicitVMode = true) }
                                }
                                updateComposing(nextRaw, nextRaw.length)
                            }
                        },
                        onSet123Page = { is123 -> _uiState.update { it.copy(isSoft123Page = is123) } },
                        onSelectionDrag = { dx, dy -> softGesture.handleSoftSelectionDrag(dx, dy) },
                        onSelectionDragEnd = { softGesture.handleSoftSelectionDragEnd() },
                        onCommitRecentClip = { clipboard.handleCommitRecentClip() },
                        onDismissRecentClip = { clipboard.clearRecentClipSuggestion() },
                        onEditAction = { action, selecting -> softGesture.handleSoftEditAction(action, selecting) },
                        onT9Digit = { ch -> softGesture.handleT9Digit(ch) },
                        onT9SelectSyllable = { syl -> softGesture.handleT9SelectSyllable(syl) },
                        onT9Clear = { resetComposingOnly() },
                        onToggleT9 = {
                            resetComposingOnly()
                            AppPrefs.cycleChineseKeyLayout(isCurrentlyLandscape())
                        }
                    )
                }
                val layoutPanelActions = remember {
                    ImeLayoutAndPanelActions(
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
                        onOpenClipboard = {
                            if (_uiState.value.overlayState.mode == PanelMode.CLIPBOARD) {
                                inlineLexicon.closePanel()
                            } else {
                                inlineLexicon.openOrSwitchPanel(PanelMode.CLIPBOARD)
                            }
                        },
                        onOpenSymbol = {
                            if (_uiState.value.overlayState.mode == PanelMode.SYMBOL) {
                                val restore123 = returnTo123AfterOverlay
                                returnTo123AfterOverlay = false
                                _uiState.update { it.copy(isSoft123Page = restore123) }
                                inlineLexicon.closePanel()
                            } else {
                                returnTo123AfterOverlay = _uiState.value.isSoft123Page
                                inlineLexicon.openOrSwitchPanel(PanelMode.SYMBOL)
                            }
                        },
                        onOpenEmoji = {
                            if (_uiState.value.overlayState.mode == PanelMode.SYMBOL &&
                                _uiState.value.overlayState.activeTabIndex == SymbolRepository.CAT_EMOJI
                            ) {
                                inlineLexicon.closePanel()
                            } else {
                                inlineLexicon.openOrSwitchPanel(PanelMode.SYMBOL, initialSymbolTab = SymbolRepository.CAT_EMOJI)
                            }
                        },
                        onOpenSettings = {
                            try {
                                val intent = Intent(this@PadKeyImeService, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                startActivity(intent)
                            } catch (_: Exception) {
                            }
                        },
                        onSwitchIme = {
                            val imm = getSystemService(InputMethodManager::class.java)
                            imm?.showInputMethodPicker()
                        },
                        onToggleIdleExpanded = { toggleIdleExpanded() },
                        onTogglePositionMode = { togglePositionMode() },
                        onSummonSoftKeyboard = { hwRouter.summonSoftKeyboardFromHw() },
                        onToggleSplit = { toggleSoftSplit() },
                        onToggleNumpadSide = { toggleSoftNumpadSide() },
                        onAdjustSplitWidth = { delta -> adjustSoftSplitWidth(delta) },
                        onToggleFloating = { toggleSoftFloating() },
                        onCycleFloatingAlign = { cycleSoftFloatingAlign() },
                        onCycleHeight = { cycleSoftHeight() },
                        onSoftFloatingSettled = { window?.window?.decorView?.requestLayout() },
                        onDismiss = { hwRouter.handleSoftDismiss() }
                    )
                }
                val inlineLexiconActions = remember {
                    ImeInlineLexiconActions(
                        onCycleCategory = { inlineLexicon.cycleInlineLexiconCategory() },
                        onSelectField = { field, pos -> inlineLexicon.selectInlineLexiconField(field, pos) },
                        onSaveDraft = { inlineLexicon.saveInlineLexiconDraft() },
                        onCancelDraft = { inlineLexicon.cancelInlineLexiconDraft() }
                    )
                }
                PadKeyExtTheme {
                    ImeRootView(
                        state = state,
                        overlayCallbacks = inlineLexicon.overlayCallbacks,
                        candidateActions = candidateActions,
                        softInputActions = softInputActions,
                        layoutPanelActions = layoutPanelActions,
                        inlineLexiconActions = inlineLexiconActions
                    )
                }
            }
        }
    }

    internal fun isEditableEditor(attribute: EditorInfo?, fromStartInputView: Boolean): Boolean {
        if (attribute == null) return false
        if (attribute.inputType != InputType.TYPE_NULL) return true
        if (fromStartInputView) return true
        if (attribute.packageName == "com.termux") return true
        val action = attribute.imeOptions and EditorInfo.IME_MASK_ACTION
        return action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        isSessionActive = true
        isEditableFieldActive = isEditableEditor(attribute, fromStartInputView = false)
        floatingImeBarManager.clearCursor()
        resetComposingOnly()
        activeInlineComposingText = ""
        inlineLexicon.closePanel()
        hwRouter.cancelLongPress()
        softGesture.clearCrossSessionTransientState()
        session.clearRecentCommits()
        _uiState.update { it.copy(hasActiveSoftSelection = false, inlineLexiconDraft = null) }
        softGesture.clearSoftUndo()

        val settings = AppPrefs.settings.value
        val hasHwKb = hwRouter.hasPhysicalKeyboard()
        if (!hasHwKb && isEditableFieldActive && settings.autoSwitchImeWhenNoHardwareKeyboard) {
            if (hwRouter.trySwitchImeOnDetach()) return
        }
        val nowMs = System.currentTimeMillis()
        if (!restarting && (nowMs - hwRouter.lastHwKeyTimeMs) > 4_000L) {
            hwRouter.hwKeyboardActivelyTyping = false
            hwRouter.manualSoftSummoned = false
        }
        val showSoft = hwRouter.computeShouldShowSoftKeyboard(hasHwKb, settings)
        com.padkeyext.data.prefs.CrashGuard.logEvent(
            "IME",
            "onStartInput restart=$restarting editable=$isEditableFieldActive hasHw=$hasHwKb showSoft=$showSoft"
        )
        val autoEnglish = isEnglishPreferredField(attribute)
        val isNumeric = isNumericOnlyField(attribute)
        val isPassword = isPasswordField(attribute)
        val isIncognito = isIncognitoField(attribute)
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
                softEnterLabel = softGesture.resolveSoftEnterLabel(attribute),
                isNumericField = isNumeric,
                isSoft123Page = isNumeric,
                isPasswordField = isPassword,
                isIncognitoField = isIncognito,
                inputSessionId = it.inputSessionId + 1
            )
        }
        updateInputViewShown()
        if (isEditableFieldActive) {
            requestCursorTracking(true)
            inlineLexicon.syncFloatingImeBar()
            refreshEnglishAutoCap()
            if (_uiState.value.inputLanguage == InputLanguage.ENGLISH) ensureEnglishDictLoadedAsync()
        } else {
            requestCursorTracking(false)
            inlineLexicon.hideFloatingImeBar()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        isEditableFieldActive = isEditableEditor(info, fromStartInputView = true)
        hwRouter.refreshHardwareKeyboardState()
        com.padkeyext.data.prefs.CrashGuard.logEvent(
            "IME",
            "onStartInputView restart=$restarting editable=$isEditableFieldActive showSoft=${_uiState.value.showSoftKeyboard}"
        )
        if (isEditableFieldActive) {
            requestCursorTracking(true)
            inlineLexicon.syncFloatingImeBar()
        } else {
            inlineLexicon.hideFloatingImeBar()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        val hasHw = hwRouter.hasPhysicalKeyboard()
        com.padkeyext.data.prefs.CrashGuard.logEvent(
            "IME",
            "onFinishInputView finishing=$finishingInput editable=$isEditableFieldActive hasHw=$hasHw"
        )
        if (hwRouter.manualSoftSummoned && hasHw) {
            hwRouter.manualSoftSummoned = false
        }
        if (finishingInput || !isEditableFieldActive || !hasHw) {
            requestCursorTracking(false)
            inlineLexicon.hideFloatingImeBar()
        } else {
            // Soft keyboard was hidden while mechanical/BT keyboard is still connected to an active input box:
            // immediately switch back to hardware floating bar mode so mechanical keyboard never goes dead!
            hwRouter.refreshHardwareKeyboardState()
            inlineLexicon.syncFloatingImeBar()
        }
        super.onFinishInputView(finishingInput)
        com.padkeyext.data.sync.CloudSyncManager.triggerAutoSyncIfDue(applicationContext, database)
    }

    override fun onFinishInput() {
        isSessionActive = false
        isEditableFieldActive = false
        requestCursorTracking(false)
        inlineLexicon.hideFloatingImeBar()
        resetComposingOnly()
        activeInlineComposingText = ""
        inlineLexicon.closePanel()
        hwRouter.cancelLongPress()
        softGesture.clearCrossSessionTransientState()
        session.clearRecentCommits()
        _uiState.update { it.copy(hasActiveSoftSelection = false, inlineLexiconDraft = null) }
        softGesture.clearSoftUndo()
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (::composingCoordinator.isInitialized) {
            composingCoordinator.invalidateContextCache()
        }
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

    internal fun requestCursorTracking(enable: Boolean) {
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

    internal fun toggleIdleExpanded() {
        _uiState.update { it.copy(isIdleExpanded = !it.isIdleExpanded) }
        inlineLexicon.syncFloatingImeBar()
    }

    internal fun togglePositionMode() {
        val next = if (AppPrefs.settings.value.candidatePositionMode == CandidatePositionMode.SMART_FOLLOW) {
            CandidatePositionMode.FIXED_BOTTOM
        } else {
            CandidatePositionMode.SMART_FOLLOW
        }
        AppPrefs.setCandidatePositionMode(next)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val handled = hwRouter.onKeyDown(keyCode, event)
        return handled ?: super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val handled = hwRouter.onKeyUp(keyCode, event)
        return handled ?: super.onKeyUp(keyCode, event)
    }

    internal fun updateComposing(
        raw: String,
        cursorPos: Int = raw.length,
        lockedT9Syllables: List<String>? = null
    ) = session.updateComposing(raw, cursorPos, lockedT9Syllables)

    internal fun resetComposingOnly() = session.resetComposingOnly()

    internal fun resolveEnglishAutoCapMode(
        info: EditorInfo?,
        settings: PadKeySettings = AppPrefs.settings.value
    ): EnglishEngine.AutoCapMode {
        val st = _uiState.value
        if (st.isPasswordField || st.isNumericField || isEnglishPreferredField(info)) {
            return EnglishEngine.AutoCapMode.NONE
        }
        val inputType = info?.inputType ?: 0
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (cls == InputType.TYPE_CLASS_TEXT) {
            if ((inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) {
                return EnglishEngine.AutoCapMode.ALL_CHARS
            }
            if ((inputType and InputType.TYPE_TEXT_FLAG_CAP_WORDS) != 0) {
                return EnglishEngine.AutoCapMode.WORDS
            }
        }
        return if (settings.enableEnglishAutoCap) EnglishEngine.AutoCapMode.SENTENCE else EnglishEngine.AutoCapMode.NONE
    }

    internal fun computeEnglishAutoCapFlags(lang: InputLanguage, composingRaw: String): Pair<Boolean, Boolean> {
        val isEn = lang == InputLanguage.ENGLISH
        if (!isEn) return false to false
        val mode = resolveEnglishAutoCapMode(currentInputEditorInfo, AppPrefs.settings.value)
        val shouldCapsLock = mode == EnglishEngine.AutoCapMode.ALL_CHARS
        val shouldCap = composingRaw.isEmpty() && mode != EnglishEngine.AutoCapMode.NONE &&
            EnglishEngine.shouldAutoCapitalize(readContextBeforeCursor(16), mode)
        return shouldCap to shouldCapsLock
    }

    internal fun refreshEnglishAutoCap() {
        val st = _uiState.value
        val (shouldCap, shouldCapsLock) = computeEnglishAutoCapFlags(st.inputLanguage, st.composingRaw)
        if (st.englishAutoCapRequested != shouldCap || st.englishAutoCapCapsLock != shouldCapsLock) {
            _uiState.update { it.copy(englishAutoCapRequested = shouldCap, englishAutoCapCapsLock = shouldCapsLock) }
        }
    }

    internal fun showEmailDomainSuggestionsIfApplicable() {
        val st = _uiState.value
        if (st.isPasswordField || st.composingRaw.isNotEmpty()) return
        val before = readContextBeforeCursor(32)?.toString().orEmpty()
        if (!before.endsWith("@")) return
        val prefix = before.dropLast(1).takeLastWhile { it in URL_EMAIL_CHARS && it != '@' }
        if (prefix.isEmpty()) return
        val preds = EnglishEngine.EMAIL_DOMAINS.map { domain ->
            ImeCandidate(text = "@$domain", commitText = domain, annotation = "邮箱", consumedLength = 0)
        }
        hwRouter.idleSuggestionNavigated = false
        _uiState.update {
            it.copy(
                candidates = preds,
                candidateStripMode = CandidateStripMode.PREDICTION,
                selectedCandidateIndex = 0,
                pageIndex = 0
            )
        }
        inlineLexicon.syncFloatingImeBar()
    }

    internal fun canUseInlineComposing(
        info: EditorInfo? = currentInputEditorInfo,
        settings: PadKeySettings = AppPrefs.settings.value
    ): Boolean {
        if (!settings.enableInlineComposing) return false
        val state = _uiState.value
        if (state.isPasswordField || state.isNoLearningField || state.inlineLexiconDraft != null) return false
        if (info == null || info.inputType == InputType.TYPE_NULL) return false
        if (isPasswordField(info) || isIncognitoField(info)) return false
        if (ImeSessionHelpers.isInlineComposingBlockedPackage(info.packageName, settings.ignoredPackages)) return false
        return true
    }

    internal fun readContextBeforeCursor(maxChars: Int = 16): CharSequence? {
        val activeInline = activeInlineComposingText
        val fetchChars = maxChars + activeInline.length
        val raw = try {
            currentInputConnection?.getTextBeforeCursor(fetchChars, 0)
        } catch (_: Exception) {
            null
        } ?: return null
        return ImeSessionHelpers.stripActiveInlineComposing(raw, activeInline, maxChars)
    }

    internal fun clearIdleSuggestions() = session.clearIdleSuggestions()

    internal fun showNextWordPredictions(contextText: CharSequence?) =
        session.showNextWordPredictions(contextText)

    internal fun prepareIdleBackspaceCorrection(sendSoftDel: Boolean): Boolean =
        session.prepareIdleBackspaceCorrection(sendSoftDel)

    internal fun handleBackspaceInPreEdit(cursor: Int, raw: String): Boolean =
        session.handleBackspaceInPreEdit(cursor, raw)

    internal fun commitRawComposing() = session.commitRawComposing()

    internal fun commitCandidateAt(index: Int, trailingPunct: String? = null) =
        session.commitCandidateAt(index, trailingPunct)

    internal fun resolveCanonicalPinyinCode(rawSegment: String, state: ImeUiState, isFullComposing: Boolean): String =
        session.resolveCanonicalPinyinCode(rawSegment, state, isFullComposing)

    internal fun moveCandidateSelection(delta: Int) {
        session.ensureComposingQuerySettled()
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

    internal fun changeCandidatePage(delta: Int) {
        session.ensureComposingQuerySettled()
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

    private fun switchLanguageAtomically(next: InputLanguage) {
        if (_uiState.value.composingRaw.isNotEmpty()) commitRawComposing()
        if (next == InputLanguage.ENGLISH) ensureEnglishDictLoadedAsync()
        val (shouldCap, shouldCapsLock) = computeEnglishAutoCapFlags(next, "")
        _uiState.update {
            it.copy(inputLanguage = next, englishAutoCapRequested = shouldCap, englishAutoCapCapsLock = shouldCapsLock)
        }
    }

    internal fun toggleChineseMode() = switchLanguageAtomically(
        when (_uiState.value.inputLanguage) {
            InputLanguage.CHINESE -> InputLanguage.ENGLISH
            InputLanguage.ENGLISH, InputLanguage.JAPANESE -> InputLanguage.CHINESE
        }
    )

    internal fun toggleJapaneseMode() = switchLanguageAtomically(
        if (_uiState.value.inputLanguage == InputLanguage.JAPANESE) InputLanguage.CHINESE else InputLanguage.JAPANESE
    )

    internal fun toggleTraditionalChineseMode() {
        val next = !AppPrefs.settings.value.enableTraditionalChinese
        AppPrefs.setEnableTraditionalChinese(next)
        if (next && !ChineseScriptConverter.isLoaded) {
            serviceScope.launch(Dispatchers.IO) {
                ChineseScriptConverter.ensureLoaded(applicationContext)
                mainHandler.post {
                    val st = _uiState.value
                    if (st.inputLanguage == InputLanguage.CHINESE && st.composingRaw.isNotEmpty()) {
                        updateComposing(st.composingRaw, st.composingCursor)
                    }
                }
            }
        } else {
            val st = _uiState.value
            if (st.inputLanguage == InputLanguage.CHINESE && st.composingRaw.isNotEmpty()) {
                updateComposing(st.composingRaw, st.composingCursor)
            }
        }
        android.widget.Toast.makeText(
            this,
            if (next) "已切换为繁体中文输出" else "已切换为简体中文输出",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    internal fun isNumericOnlyField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        return inputClass == InputType.TYPE_CLASS_NUMBER || inputClass == InputType.TYPE_CLASS_PHONE
    }

    internal fun isPasswordField(info: EditorInfo?): Boolean {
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

    /** Incognito editor (e.g. private browsing / no-personalization fields): never learn or predict. */
    internal fun isIncognitoField(info: EditorInfo?): Boolean {
        if (info == null) return false
        return (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
    }

    internal fun isEmailField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
    }

    internal fun isEnglishPreferredField(info: EditorInfo?): Boolean {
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

    internal suspend fun refreshCachesFromDb() {
        clipboard.refreshFromDb()
        inlineLexicon.refreshSymbolUsageFromDb()
    }

    internal fun ensureRadicalDictLoadedAsync(refreshComposing: Boolean, refreshSymbols: Boolean) {
        if (RadicalDictIndex.loadedCount.value > 0 || radicalDictLoading) return
        radicalDictLoading = true
        serviceScope.launch(Dispatchers.IO) {
            RadicalDictIndex.ensureLoaded(applicationContext)
            radicalDictLoading = false
            if (RadicalDictIndex.loadedCount.value == 0) return@launch
            mainHandler.post {
                if (refreshComposing) {
                    val latest = _uiState.value
                    if (latest.inputLanguage == InputLanguage.CHINESE &&
                        latest.composingRaw.length >= 2 &&
                        latest.composingRaw.startsWith("u")
                    ) {
                        updateComposing(latest.composingRaw, latest.composingCursor)
                    }
                }
                if (refreshSymbols) {
                    val latest = _uiState.value
                    if (latest.overlayState.mode == PanelMode.SYMBOL) {
                        inlineLexicon.updateSymbolFilter(latest.overlayState.query, latest.overlayState.activeTabIndex)
                    }
                }
            }
        }
    }

    internal fun insertComposingChar(ch: Char) {
        val state = _uiState.value
        if (state.composingRaw.length >= 48) return
        val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
        if (ch == '\'' && (cursor == 0 || state.composingRaw[cursor - 1] == '\'')) return
        softGesture.clearSoftUndo()
        val next = state.composingRaw.substring(0, cursor) + ch + state.composingRaw.substring(cursor)
        updateComposing(next, cursor + 1)
    }

    internal fun insertComposingText(text: String) {
        if (text.isEmpty()) return
        val state = _uiState.value
        if (state.composingRaw.length + text.length > 48) return
        softGesture.clearSoftUndo()
        val cursor = state.composingCursor.coerceIn(0, state.composingRaw.length)
        val next = state.composingRaw.substring(0, cursor) + text + state.composingRaw.substring(cursor)
        updateComposing(next, cursor + text.length)
    }

    internal fun toggleSoftSplit() {
        val land = isCurrentlyLandscape()
        val next = !AppPrefs.settings.value.softProfile(land).splitEnabled
        AppPrefs.setSoftSplitEnabled(land, next)
        AppPrefs.setSoftFloating(land, false)
        _uiState.update { it.copy(softKeyboardSplitLandscape = next, softKeyboardFloating = false) }
        window?.window?.decorView?.requestLayout()
        syncImeWindowChrome()
    }

    internal fun toggleSoftNumpadSide() {
        val land = isCurrentlyLandscape()
        val next = !AppPrefs.settings.value.softProfile(land).numpadLeft
        AppPrefs.setSoftNumpadLeft(land, next)
        _uiState.update { it.copy(softKeyboardNumpadLeft = next) }
    }

    internal fun adjustSoftSplitWidth(deltaPercent: Int) {
        val land = isCurrentlyLandscape()
        val next = (AppPrefs.settings.value.softProfile(land).splitHalfPercent + deltaPercent)
            .coerceIn(AppPrefs.MIN_SPLIT_HALF_PERCENT, AppPrefs.MAX_SPLIT_HALF_PERCENT)
        AppPrefs.setSoftSplitHalfPercent(land, next)
        _uiState.update { it.copy(softKeyboardSplitHalfPercent = next) }
    }

    internal fun toggleSoftFloating() {
        val land = isCurrentlyLandscape()
        val next = !AppPrefs.settings.value.softProfile(land).floating
        AppPrefs.setSoftFloating(land, next)
        _uiState.update { it.copy(softKeyboardFloating = next) }
        window?.window?.decorView?.requestLayout()
        syncImeWindowChrome()
    }

    internal fun cycleSoftFloatingAlign() {
        val land = isCurrentlyLandscape()
        val next = (AppPrefs.settings.value.softProfile(land).floatingAlign + 1) % 3
        AppPrefs.setSoftFloatingAlign(land, next)
        _uiState.update { it.copy(softKeyboardFloatingAlign = next) }
    }

    internal fun cycleSoftHeight() {
        val land = isCurrentlyLandscape()
        val next = (AppPrefs.settings.value.softProfile(land).heightLevel + 1) % 3
        AppPrefs.setSoftHeightLevel(land, next)
        _uiState.update { it.copy(softKeyboardHeightLevel = next) }
        window?.window?.decorView?.requestLayout()
        syncImeWindowChrome()
    }

    private fun isUsingRadicalIndex(state: ImeUiState): Boolean =
        radicalDictLoading ||
            (state.inputLanguage == InputLanguage.CHINESE && state.composingRaw.startsWith("u", ignoreCase = true)) ||
            (state.overlayState.mode == PanelMode.SYMBOL && state.overlayState.activeTabIndex == SymbolRepository.CAT_RADICAL)

    internal fun ensureEnglishDictLoadedAsync() {
        if (EnglishDictIndex.isLoaded() && EnglishBigramIndex.isLoaded()) return
        serviceScope.launch(Dispatchers.IO) {
            if (!EnglishDictIndex.isLoaded()) EnglishDictIndex.ensureLoaded(applicationContext)
            if (!EnglishBigramIndex.isLoaded()) EnglishBigramIndex.ensureLoaded(applicationContext)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) return
        EnglishDictIndex.clearPrefixCache()
        PinyinLatticeDecoder.clearPrefixCache()
        val st = _uiState.value
        val s = AppPrefs.settings.value
        val trimEnDict = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        val needWork = (st.inputLanguage != InputLanguage.JAPANESE && JapaneseDictIndex.loadedCount.value > 0) ||
            (!isUsingRadicalIndex(st) && RadicalDictIndex.loadedCount.value > 0) ||
            (!s.enableTraditionalChinese && ChineseScriptConverter.isLoaded) ||
            (st.inputLanguage != InputLanguage.ENGLISH && EnglishBigramIndex.isLoaded()) ||
            (trimEnDict && st.inputLanguage != InputLanguage.ENGLISH && !s.enableMixedCnEnInput && EnglishDictIndex.isLoaded())
        if (!needWork) return
        serviceScope.launch(Dispatchers.IO) {
            val latest = _uiState.value
            val latestSettings = AppPrefs.settings.value
            if (latest.inputLanguage != InputLanguage.JAPANESE && JapaneseDictIndex.loadedCount.value > 0) JapaneseDictIndex.release()
            if (!isUsingRadicalIndex(latest) && RadicalDictIndex.loadedCount.value > 0) RadicalDictIndex.release()
            if (!latestSettings.enableTraditionalChinese && ChineseScriptConverter.isLoaded) ChineseScriptConverter.release()
            if (latest.inputLanguage != InputLanguage.ENGLISH && EnglishBigramIndex.isLoaded()) EnglishBigramIndex.release()
            if (trimEnDict && latest.inputLanguage != InputLanguage.ENGLISH && !latestSettings.enableMixedCnEnInput && EnglishDictIndex.isLoaded()) {
                EnglishDictIndex.release()
            }
        }
    }

    override fun onDestroy() {
        isSessionActive = false
        _isImeRunning.value = false
        hwRouter.cancelLongPress()
        mainHandler.removeCallbacksAndMessages(null)
        floatingImeBarManager.hide()
        overlayWindowManager.hide()
        try {
            inputManager.unregisterInputDeviceListener(hwRouter.inputDeviceListener)
        } catch (_: Exception) {
        }
        try {
            clipboardManager.removePrimaryClipChangedListener(clipboard.clipListener)
        } catch (_: Exception) {
        }
        clipboard.destroy()
        hwRouter.destroy()
        softGesture.destroy()
        inlineLexicon.destroy()
        composingCoordinator.destroy()
        lifecycleOwner.onDestroy()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        internal const val TAG = "PadKeyIme"
        internal const val MAX_NON_PINNED_CLIPS = 200
        internal const val LONG_PRESS_THRESHOLD_MS = 420L
        internal const val RECENT_CLIP_SUGGESTION_TTL_MS = 120_000L
        internal const val URL_EMAIL_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.@-_/:?=&%#+"

        @Volatile
        var isSessionActive: Boolean = false
            private set

        private val _isImeRunning = MutableStateFlow(false)
        val isImeRunning: StateFlow<Boolean> = _isImeRunning.asStateFlow()


    }
}
