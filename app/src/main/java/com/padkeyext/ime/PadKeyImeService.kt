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
import androidx.compose.runtime.remember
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
import com.padkeyext.data.pinyin.PinyinCollocationLm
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
import com.padkeyext.data.prefs.PadKeySettings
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

    internal var pendingPhraseCode = ""
    internal var preEditBuffer = com.padkeyext.data.pinyin.PreEditBuffer()

    internal var pendingPhraseWord = ""

    internal var lastCommittedPinyinCode = ""

    internal var lastCommittedWord = ""

    internal var lastCommittedAtMs = 0L

    internal var returnTo123AfterOverlay = false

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

        clipboard = ImeClipboardController(this)
        hwRouter = ImeHardwareKeyboardRouter(this)
        softGesture = ImeSoftGestureEditController(this)
        inlineLexicon = ImeInlineLexiconController(this)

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
            PinyinDictIndex.ensureLoaded(applicationContext)
            PinyinBigramIndex.ensureLoaded(applicationContext)
            PinyinCollocationLm.ensureLoaded(applicationContext)
            EnglishDictIndex.ensureLoaded(applicationContext)
            SymbolAssetsIndex.ensureLoaded(applicationContext)
            // JapaneseDictIndex (~280K entries) is loaded lazily only when user switches to Japanese,
            // saving ~100 MB of JVM heap and preventing OOM/lag on phones!
            // RadicalDictIndex (u-mode 132K char lookup) is loaded lazily on first u-mode / radical search.
            refreshCachesFromDb()
            try {
                PinyinBigramIndex.loadUserBigrams(database.userBigramDao().getRecentBigrams())
            } catch (_: Exception) {
            }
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
        inlineLexicon.closePanel()
        hwRouter.cancelLongPress()
        softGesture.clearCrossSessionTransientState()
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
    }

    override fun onFinishInput() {
        isSessionActive = false
        isEditableFieldActive = false
        requestCursorTracking(false)
        inlineLexicon.hideFloatingImeBar()
        resetComposingOnly()
        inlineLexicon.closePanel()
        hwRouter.cancelLongPress()
        softGesture.clearCrossSessionTransientState()
        _uiState.update { it.copy(hasActiveSoftSelection = false, inlineLexiconDraft = null) }
        softGesture.clearSoftUndo()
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
                if (raw.length >= 2 && raw.startsWith("u") && RadicalDictIndex.loadedCount.value == 0) {
                    ensureRadicalDictLoadedAsync(refreshComposing = true, refreshSymbols = false)
                }
                val ctxBefore = if (!currentState.isNoLearningField) {
                    preEditBuffer.buildQueryContext(readContextBeforeCursor())
                } else null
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
                        symbolUsage = inlineLexicon.cachedSymbolUsage,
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
                if (currentState.explicitVMode && raw.startsWith("v", ignoreCase = true)) {
                    val vRes = VModeEngine.query(raw, inlineLexicon.cachedSymbolUsage)
                    candidates = vRes.candidates
                    displayText = vRes.displayInfo.displayText
                    correctedHint = vRes.displayInfo.correctedHint
                } else if (ChemFormulaEngine.isChemModeRaw(raw) && raw.length >= 3) {
                    val chemList = ChemFormulaEngine.query(raw)
                    val enRes = EnglishEngine.queryAll(raw, settings.enableEnglishAutoCorrect)
                    val merged = ArrayList<ImeCandidate>(chemList.size + enRes.candidates.size)
                    val seenText = HashSet<String>()
                    chemList.forEach { if (seenText.add(it.text)) merged.add(it) }
                    enRes.candidates.forEach { if (seenText.add(it.text)) merged.add(it) }
                    candidates = merged
                    displayText = raw
                    correctedHint = ""
                } else {
                    val res = EnglishEngine.queryAll(raw, settings.enableEnglishAutoCorrect)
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
                preEditCommittedText = preEditBuffer.committedText,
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
        inlineLexicon.syncFloatingImeBar()

        cloudJob?.cancel()
        val shouldFetchZh = lang == InputLanguage.CHINESE &&
            settings.enableCloudPinyin &&
            !currentState.isNoLearningField &&
            zhCloudQuery.isNotEmpty() &&
            !raw.startsWith("u") &&
            !raw.startsWith("v", ignoreCase = true) &&
            !PinyinEngine.isUrlOrEmailRaw(raw) &&
            raw.length >= 4 &&
            !isEnglishPreferredField(currentInputEditorInfo)
        val shouldFetchJa = lang == InputLanguage.JAPANESE &&
            settings.enableCloudPinyin &&
            !currentState.isNoLearningField &&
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

    internal fun resetComposingOnly() {
        cloudJob?.cancel()
        pendingPhraseCode = ""
        pendingPhraseWord = ""
        preEditBuffer.clear()
        _uiState.update {
            it.copy(
                composingRaw = "",
                composingDisplay = "",
                composingHint = "",
                composingCursor = 0,
                composingSwipeDeleteCount = 0,
                preEditCommittedText = "",
                candidates = emptyList(),
                candidateStripMode = CandidateStripMode.COMPOSING,
                t9SyllableOptions = emptyList(),
                t9LockedSyllable = null,
                t9LockedSyllables = emptyList(),
                selectedCandidateIndex = 0,
                pageIndex = 0,
                explicitVMode = false
            )
        }
        inlineLexicon.syncFloatingImeBar()
    }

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

    internal fun refreshEnglishAutoCap() {
        val st = _uiState.value
        val settings = AppPrefs.settings.value
        val mode = resolveEnglishAutoCapMode(currentInputEditorInfo, settings)
        val isEn = st.inputLanguage == InputLanguage.ENGLISH
        val shouldCapsLock = isEn && mode == EnglishEngine.AutoCapMode.ALL_CHARS
        val shouldCap = isEn &&
            st.composingRaw.isEmpty() &&
            mode != EnglishEngine.AutoCapMode.NONE &&
            EnglishEngine.shouldAutoCapitalize(readContextBeforeCursor(16), mode)
        if (st.englishAutoCapRequested != shouldCap || st.englishAutoCapCapsLock != shouldCapsLock) {
            _uiState.update {
                it.copy(
                    englishAutoCapRequested = shouldCap,
                    englishAutoCapCapsLock = shouldCapsLock
                )
            }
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

    internal fun readContextBeforeCursor(maxChars: Int = 16): CharSequence? {
        return try {
            currentInputConnection?.getTextBeforeCursor(maxChars, 0)
        } catch (_: Exception) {
            null
        }
    }

    internal fun clearIdleSuggestions() {
        hwRouter.idleSuggestionNavigated = false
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
            inlineLexicon.syncFloatingImeBar()
        }
    }

    internal fun showNextWordPredictions(contextText: CharSequence?) {
        val st = _uiState.value
        val settings = AppPrefs.settings.value
        if (!settings.effectiveNextWordPrediction(isSoft = st.showSoftKeyboard) ||
            st.isNoLearningField ||
            st.composingRaw.isNotEmpty()
        ) {
            return
        }
        val preds: List<ImeCandidate> = when (st.inputLanguage) {
            InputLanguage.CHINESE -> {
                val customWords = AppPrefs.resolveCustomNextWordCandidates(contextText, settings.customNextWordRules)
                val enginePreds = PinyinEngine.queryNextWordPredictions(contextText, limit = 14)
                if (customWords.isEmpty()) {
                    enginePreds
                } else {
                    val seen = HashSet<String>(customWords.size + enginePreds.size)
                    buildList {
                        for (w in customWords) {
                            if (seen.add(w)) {
                                add(ImeCandidate(text = w, commitText = w, consumedLength = 0))
                            }
                        }
                        for (c in enginePreds) {
                            if (seen.add(c.commitText)) {
                                add(c)
                            }
                        }
                    }.take(16)
                }
            }
            InputLanguage.ENGLISH -> {
                if (!settings.enableEnglishPrediction || isEnglishPreferredField(currentInputEditorInfo)) {
                    emptyList()
                } else {
                    EnglishEngine.queryNextWordPredictions(contextText, limit = 10)
                }
            }
            InputLanguage.JAPANESE -> emptyList()
        }
        if (preds.isNotEmpty()) {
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
    }

    /**
     * Handles idle Chinese backspace for both soft and hardware keyboards.
     * Returns `true` if this method already performed the text deletion directly (e.g., Scheme A
     * single-initial restore or RESTORE_PINYIN whole-word undo), so hardware `hwRouter.onKeyDown` should
     * consume `KEYCODE_DEL` instead of deleting a second time.
     */

    internal fun prepareIdleBackspaceCorrection(sendSoftDel: Boolean): Boolean {
        val st = _uiState.value
        val settings = AppPrefs.settings.value
        val delMode = settings.effectivePostDeleteMode(isSoft = sendSoftDel)
        val before = if (!st.isNoLearningField) readContextBeforeCursor(16) else null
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
            !st.isNoLearningField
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
            !st.isNoLearningField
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
            st.isNoLearningField ||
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
            hwRouter.idleSuggestionNavigated = false
            _uiState.update {
                it.copy(
                    candidates = corrections,
                    candidateStripMode = CandidateStripMode.DELETE_CORRECTION,
                    selectedCandidateIndex = 0,
                    pageIndex = 0
                )
            }
            inlineLexicon.syncFloatingImeBar()
        } else {
            clearIdleSuggestions()
        }
        return sendSoftDel
    }

    /**
     * Handles Backspace when segmented pre-edit text (e.g. `自动` in `自动da'xiao'xie`) is staged:
     * - Cursor at 0, or deleting the final remaining pinyin char, pops the last staged segment
     *   back into editable composing pinyin (`zi'dong`) so the user can re-select seamlessly.
     */
    internal fun handleBackspaceInPreEdit(cursor: Int, raw: String): Boolean {
        if (preEditBuffer.isEmpty) return false
        if (cursor == 0) {
            val popped = preEditBuffer.popLast() ?: return false
            pendingPhraseCode = preEditBuffer.committedCanonicalCode
            pendingPhraseWord = preEditBuffer.committedText
            val restored = popped.rawCode + raw
            updateComposing(restored, popped.rawCode.length)
            return true
        }
        val next = raw.removeRange(cursor - 1, cursor)
        if (next.isEmpty()) {
            val popped = preEditBuffer.popLast() ?: return false
            pendingPhraseCode = preEditBuffer.committedCanonicalCode
            pendingPhraseWord = preEditBuffer.committedText
            updateComposing(popped.rawCode, popped.rawCode.length)
            return true
        }
        return false
    }

    internal fun commitRawComposing() {
        val raw = _uiState.value.composingRaw
        val combined = preEditBuffer.combineForRawCommit(raw)
        resetComposingOnly()
        if (combined.isNotEmpty()) {
            softGesture.commitDirectText(combined)
        }
    }

    internal fun commitCandidateAt(index: Int, trailingPunct: String? = null) {
        val state = _uiState.value
        val candidate = state.candidates.getOrNull(index) ?: return
        val raw = state.composingRaw
        val prevCtxWord = if (state.inputLanguage == InputLanguage.CHINESE && !state.isNoLearningField) {
            PinyinBigramIndex.extractContextWord(preEditBuffer.buildQueryContext(readContextBeforeCursor(12)))
        } else {
            ""
        }
        val prevEnglishWord = if (state.inputLanguage == InputLanguage.ENGLISH && !state.isNoLearningField) {
            EnglishEngine.extractLastEnglishWord(readContextBeforeCursor(32))
        } else {
            ""
        }

        // Handle tapping a Next-Word Prediction or Post-Delete Correction chip when composing is empty
        if (raw.isEmpty()) {
            if (candidate.replaceBeforeCount > 0) {
                currentInputConnection?.deleteSurroundingText(candidate.replaceBeforeCount, 0)
            }
            val commitValue = candidate.commitText
            val isEmailDomainChip = candidate.annotation == "邮箱"
            val appendEnSpace = state.inputLanguage == InputLanguage.ENGLISH &&
                !isEmailDomainChip &&
                trailingPunct == null &&
                AppPrefs.settings.value.enableEnglishAutoSpace &&
                EnglishEngine.isAsciiEnglishWord(commitValue)
            if (appendEnSpace) {
                softGesture.commitDirectText("$commitValue ", applySmartRules = false)
                softGesture.lastEnglishAutoSpaceAtMs = android.os.SystemClock.uptimeMillis()
            } else {
                softGesture.commitDirectText(commitValue, applySmartRules = !isEmailDomainChip)
            }
            if (state.inputLanguage == InputLanguage.CHINESE && !state.isNoLearningField) {
                if (prevCtxWord.isNotEmpty() && candidate.replaceBeforeCount == 0 && !isEmailDomainChip) {
                    PinyinBigramIndex.recordUserBigram(prevCtxWord, commitValue, serviceScope, database)
                }
                lastCommittedPinyinCode = ""
                lastCommittedWord = commitValue
                lastCommittedAtMs = System.currentTimeMillis()
                clearIdleSuggestions()
                if (trailingPunct != null) {
                    softGesture.commitDirectText(trailingPunct)
                } else if (!isEmailDomainChip) {
                    showNextWordPredictions(if (candidate.replaceBeforeCount > 0) commitValue else (prevCtxWord + commitValue))
                }
            } else if (state.inputLanguage == InputLanguage.ENGLISH && !state.isNoLearningField && !isEmailDomainChip) {
                EnglishEngine.recordSelectionAsync(commitValue, prevEnglishWord, serviceScope, database)
                clearIdleSuggestions()
                if (trailingPunct != null) {
                    softGesture.commitDirectText(trailingPunct)
                } else {
                    showNextWordPredictions(commitValue)
                }
                refreshEnglishAutoCap()
            } else {
                clearIdleSuggestions()
                if (trailingPunct != null) softGesture.commitDirectText(trailingPunct)
                refreshEnglishAutoCap()
            }
            return
        }

        val consumed = candidate.consumedLength.coerceIn(1, raw.length)
        val consumedCode = raw.substring(0, consumed)
        val remaining = raw.substring(consumed)
        val canonicalCode = resolveCanonicalPinyinCode(consumedCode, state, isFullComposing = remaining.isEmpty())
        val canLearn = !state.isNoLearningField && state.inlineLexiconDraft == null
        val settingsNow = AppPrefs.settings.value

        val commitValue = candidate.commitText
        val stageAsPreEdit = remaining.isNotEmpty() &&
            trailingPunct == null &&
            state.inputLanguage == InputLanguage.CHINESE
        val shouldAppendEnglishAutoSpace = state.inputLanguage == InputLanguage.ENGLISH &&
            remaining.isEmpty() &&
            trailingPunct == null &&
            settingsNow.enableEnglishAutoSpace &&
            !candidate.isSymbol &&
            !state.explicitVMode &&
            candidate.annotation != "邮箱" &&
            '@' !in commitValue &&
            !PinyinEngine.isUrlOrEmailRaw(commitValue) &&
            EnglishEngine.isAsciiEnglishWord(commitValue)

        val atomicCommitValue = if (stageAsPreEdit) commitValue else preEditBuffer.combineForFinalCommit(commitValue)
        if (!stageAsPreEdit) {
            if (candidate.isSymbol && preEditBuffer.isEmpty && trailingPunct == null && remaining.isEmpty()) {
                if (commitValue.contains('\n') || commitValue.length >= 4) {
                    clipboard.markClipboardPasteUndoable(commitValue)
                }
                softGesture.commitDirectSymbolOrPair(commitValue)
            } else if (shouldAppendEnglishAutoSpace) {
                softGesture.commitDirectText("$atomicCommitValue ", applySmartRules = false)
                softGesture.lastEnglishAutoSpaceAtMs = android.os.SystemClock.uptimeMillis()
            } else {
                if (atomicCommitValue.contains('\n')) {
                    clipboard.markClipboardPasteUndoable(atomicCommitValue)
                }
                softGesture.commitDirectText(atomicCommitValue, applySmartRules = '@' !in atomicCommitValue && candidate.annotation != "邮箱")
            }
        }

        if (state.inputLanguage == InputLanguage.ENGLISH && remaining.isEmpty() && !candidate.isSymbol && !state.explicitVMode) {
            if (commitValue != raw && raw.isNotEmpty() && candidate.annotation != "邮箱") {
                softGesture.lastEnglishAutoCorrectRaw = raw
                softGesture.lastEnglishAutoCorrectCommitted = if (shouldAppendEnglishAutoSpace) "$commitValue " else commitValue
                softGesture.lastEnglishAutoCorrectAtMs = android.os.SystemClock.uptimeMillis()
            } else {
                softGesture.lastEnglishAutoCorrectRaw = ""
                softGesture.lastEnglishAutoCorrectCommitted = ""
            }
        }

        if (candidate.isRadical || candidate.isSymbol) {
            inlineLexicon.recordSymbolUsageAsync(commitValue)
        } else if (canLearn && state.inputLanguage == InputLanguage.CHINESE && !PinyinEngine.isUrlOrEmailRaw(consumedCode)) {
            if (canonicalCode.isNotEmpty()) {
                PinyinEngine.clearBackspaceDemotion(canonicalCode, commitValue)
                PinyinEngine.recordSelectionAsync(canonicalCode, commitValue, serviceScope, database)
            }
            if (prevCtxWord.isNotEmpty()) {
                PinyinBigramIndex.recordUserBigram(prevCtxWord, commitValue, serviceScope, database)
            }
        } else if (canLearn && state.inputLanguage == InputLanguage.ENGLISH && !state.explicitVMode &&
            '@' !in commitValue && EnglishEngine.isAsciiEnglishWord(commitValue)
        ) {
            EnglishEngine.recordSelectionAsync(commitValue, prevEnglishWord, serviceScope, database)
        }

        if (remaining.isNotEmpty()) {
            if (stageAsPreEdit) {
                preEditBuffer.push(rawCode = consumedCode, canonicalCode = canonicalCode, word = commitValue)
                pendingPhraseCode = preEditBuffer.committedCanonicalCode
                pendingPhraseWord = preEditBuffer.committedText
            } else if (canonicalCode.isNotEmpty()) {
                pendingPhraseCode += canonicalCode
                pendingPhraseWord += commitValue
            }
            if (trailingPunct != null) {
                softGesture.commitDirectText(remaining + trailingPunct)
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
                        val nextCtx = if (!state.isNoLearningField) {
                            preEditBuffer.buildQueryContext(readContextBeforeCursor(12))
                        } else commitValue
                        val nr = PinyinEngine.queryAll(
                            rawInput = remaining,
                            symbolUsage = inlineLexicon.cachedSymbolUsage,
                            contextBeforeCursor = nextCtx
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
                        preEditCommittedText = preEditBuffer.committedText,
                        candidates = nextCands,
                        candidateStripMode = CandidateStripMode.COMPOSING,
                        selectedCandidateIndex = 0,
                        pageIndex = 0
                    )
                }
                inlineLexicon.syncFloatingImeBar()
            }
        } else {
            val fullCode = (if (preEditBuffer.isNotEmpty) preEditBuffer.committedCanonicalCode else pendingPhraseCode) + canonicalCode
            val fullWord = if (preEditBuffer.isNotEmpty) preEditBuffer.combineForFinalCommit(commitValue) else (pendingPhraseWord + commitValue)
            val hadPrefixPhrase = preEditBuffer.isNotEmpty || pendingPhraseWord.isNotEmpty()
            if (canLearn &&
                hadPrefixPhrase &&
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
                (state.inputLanguage == InputLanguage.CHINESE ||
                    (state.inputLanguage == InputLanguage.ENGLISH && !state.explicitVMode && '@' !in commitValue)) &&
                !candidate.isRadical &&
                !candidate.isSymbol &&
                !PinyinEngine.isUrlOrEmailRaw(raw)
            if (shouldPredictNext && state.inputLanguage == InputLanguage.CHINESE) {
                lastCommittedPinyinCode = fullCode
                lastCommittedWord = fullWord
                lastCommittedAtMs = System.currentTimeMillis()
            }
            resetComposingOnly()
            if (trailingPunct != null) {
                softGesture.commitDirectText(trailingPunct)
            } else if (shouldPredictNext) {
                showNextWordPredictions(if (state.inputLanguage == InputLanguage.ENGLISH) commitValue else fullWord)
            }
            refreshEnglishAutoCap()
        }
    }

    /**
     * Resolves canonical full pinyin code for user_words persistence so Shuangpin, T9, and 14/18-key
     * never pollute user_words with raw compact/shuangpin key codes.
     */

    internal fun resolveCanonicalPinyinCode(rawSegment: String, state: ImeUiState, isFullComposing: Boolean): String {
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

    internal fun moveCandidateSelection(delta: Int) {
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

    internal fun toggleChineseMode() {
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
        refreshEnglishAutoCap()
    }

    internal fun toggleJapaneseMode() {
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
        refreshEnglishAutoCap()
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
        val next = state.composingRaw.substring(0, cursor) + ch + state.composingRaw.substring(cursor)
        updateComposing(next, cursor + 1)
    }

    internal fun insertComposingText(text: String) {
        if (text.isEmpty()) return
        val state = _uiState.value
        if (state.composingRaw.length + text.length > 48) return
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
