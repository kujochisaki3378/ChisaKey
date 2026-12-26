package com.padkeyext.ime

import android.graphics.Rect
import com.padkeyext.data.input.KeyHitBounds
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftLetterLongPressMode
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp

/**
 * Stable, `@Immutable` bundles of IME callback actions.
 *
 * Wave A2: PadKeyImeService constructs these ONCE inside `setContent` (`remember`) and passes them
 * through `ImeRootView` / `ImeSoftKeyboard` into the keyboard subtree, instead of forwarding 40+
 * fresh lambdas per recomposition. Data classes are immutable containers of the original callbacks,
 * so behavior is 100% identical to the previous per-lambda parameters.
 */
@Immutable
data class ImeCandidateActions(
    val onSelectCandidate: (Int) -> Unit = {},
    val onDismissSuggestions: () -> Unit = {},
    val onForgetCandidate: (Int) -> Unit = {},
    val onPinCandidateTop: (Int) -> Unit = {},
    val onDemoteSymbolCandidate: (Int) -> Unit = {},
    val onBlockSymbolCandidate: (Int) -> Unit = {},
    val onEditSymbolCandidate: (Int) -> Unit = {},
    val onPrevPage: () -> Unit = {},
    val onNextPage: () -> Unit = {}
)

@Immutable
data class ImeSoftInputActions(
    val onChar: (Char) -> Unit = {},
    val onText: (String) -> Unit = {},
    val onPairSymbol: (String) -> Unit = {},
    val onBackspace: () -> Unit = {},
    val onBackspaceHoldChange: (Boolean) -> Unit = {},
    val onBackspaceSwipePreview: (Int) -> Unit = {},
    val onBackspaceSwipeCommit: (Int) -> Unit = {},
    val onUndo: () -> Unit = {},
    val onUndoClipboardPaste: () -> Unit = {},
    val onSpace: () -> Unit = {},
    val onEnter: () -> Unit = {},
    val onCursorMove: (Int, Int) -> Unit = { _, _ -> },
    val onSetComposingCursor: (Int) -> Unit = {},
    val onSetComposingRaw: (String) -> Unit = {},
    val onSet123Page: (Boolean) -> Unit = {},
    val onSelectionDrag: (Int, Int) -> Unit = { _, _ -> },
    val onSelectionDragEnd: () -> Unit = {},
    val onCommitRecentClip: () -> Unit = {},
    val onDismissRecentClip: () -> Unit = {},
    val onEditAction: (SoftEditAction, Boolean) -> Unit = { _, _ -> },
    val onT9Digit: (Char) -> Unit = {},
    val onT9SelectSyllable: (String) -> Unit = {},
    val onT9Clear: () -> Unit = {},
    val onToggleT9: () -> Unit = {}
)

@Immutable
data class ImeLayoutAndPanelActions(
    val onContentBoundsChanged: (Rect) -> Unit = {},
    val onToggleChineseMode: () -> Unit = {},
    val onToggleJapaneseMode: () -> Unit = {},
    val onOpenClipboard: () -> Unit = {},
    val onOpenSymbol: () -> Unit = {},
    val onOpenEmoji: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onSwitchIme: () -> Unit = {},
    val onToggleIdleExpanded: () -> Unit = {},
    val onTogglePositionMode: () -> Unit = {},
    val onSummonSoftKeyboard: () -> Unit = {},
    val onToggleSplit: () -> Unit = {},
    val onToggleNumpadSide: () -> Unit = {},
    val onAdjustSplitWidth: (Int) -> Unit = {},
    val onToggleFloating: () -> Unit = {},
    val onCycleFloatingAlign: () -> Unit = {},
    val onCycleHeight: () -> Unit = {},
    val onSoftFloatingSettled: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onFloatingDrag: (Float, Float) -> Unit = { _, _ -> },
    val onFloatingDragEnd: () -> Unit = {}
)

@Immutable
data class ImeInlineLexiconActions(
    val onCycleCategory: () -> Unit = {},
    val onSelectField: (InlineLexiconField, Int?) -> Unit = { _, _ -> },
    val onSaveDraft: () -> Unit = {},
    val onCancelDraft: () -> Unit = {}
)

// ---------------------------------------------------------------- supporting bundles
// Small `@Immutable` parameter groups used by the keyboard layout composables so that no
// composable signature exceeds 24 parameters (keyboard-local gesture callbacks, static layout
// config, and top-bar-local actions are not part of the 4 public action bundles above).

@Immutable
internal data class SoftTopBarLocalActions(
    val onToggleCandidateGrid: () -> Unit = {},
    val onQuickSelectionAction: (SoftEditAction) -> Unit = {},
    val onToggleEditPanel: () -> Unit = {},
    val onToggleQuickSettings: () -> Unit = {}
)

@Immutable
internal data class SoftAbcLayoutConfig(
    val palette: SoftKbPalette,
    val punct: SoftPunctPack,
    val shiftMode: SoftShiftMode,
    val keyHeight: Dp,
    val keyGap: Dp,
    val compact: Boolean,
    val isCompactPhone: Boolean,
    val enableFlick: Boolean,
    val letterLongPressMode: SoftLetterLongPressMode,
    val showNumberRow: Boolean,
    val customFlickMap: Map<String, String>,
    val bottomRowOrder: List<String>,
    val bottomRowHidden: Set<String>
)

@Immutable
internal data class SoftAbcGestureActions(
    val onLetterLongPressUpper: (Char) -> Unit = {},
    val onRecordTouchSample: (Char, Float, Float, KeyHitBounds) -> Unit = { _, _, _, _ -> },
    val onSubSymbol: (String, Boolean) -> Unit = { _, _ -> },
    val onShiftTap: () -> Unit = {},
    val onShiftLongPress: () -> Unit = {},
    val onShiftPressedChanged: (Boolean) -> Unit = {},
    val onBackspaceActiveChange: (Boolean) -> Unit = {},
    val onEnterVMode: () -> Unit = {},
    val onTo123: () -> Unit = {},
    val onSpaceLongPress: () -> Unit = {},
    val onSpacePressedChanged: (Boolean) -> Unit = {},
    val onLangLongPress: () -> Unit = {},
    val onLongPressStateChange: (Boolean) -> Unit = {},
    val onLeftSpaceLongPress: () -> Unit = {},
    val onRightSpaceLongPress: () -> Unit = {},
    val onLeftSpacePressedChanged: (Boolean) -> Unit = {},
    val onRightSpacePressedChanged: (Boolean) -> Unit = {}
)

@Immutable
internal data class SoftAbcSplitConfig(
    val halfPct: Int,
    val showExtraMidlineKeys: Boolean,
    val showNumberRow: Boolean,
    val enableSpatialGuard: Boolean,
    val palette: SoftKbPalette,
    val punct: SoftPunctPack,
    val inputLanguage: InputLanguage,
    val shiftMode: SoftShiftMode,
    val keyHeight: Dp,
    val keyGap: Dp,
    val enableFlick: Boolean,
    val letterLongPressMode: SoftLetterLongPressMode,
    val customFlickMap: Map<String, String>,
    val leftSpaceIsSelectRole: Boolean,
    val rightSpaceIsSelectRole: Boolean,
    val langLabel: String,
    val enterLabel: String
)

@Immutable
internal data class CompactAlphaLayoutConfig(
    val layout: ChineseKeyLayout,
    val palette: SoftKbPalette,
    val punct: SoftPunctPack,
    val shiftMode: SoftShiftMode,
    val keyHeight: Dp,
    val keyGap: Dp,
    val showNumberRow: Boolean,
    val showLeftSymbolRail: Boolean,
    val customFlickMap: Map<String, String>,
    val bottomRowOrder: List<String>,
    val bottomRowHidden: Set<String>,
    val enableFlick: Boolean,
    val enableLongPress: Boolean,
    val langLabel: String,
    val enterLabel: String
)

@Immutable
internal data class T9LayoutConfig(
    val palette: SoftKbPalette,
    val punct: SoftPunctPack,
    val keyHeight: Dp,
    val keyGap: Dp,
    val rowGap: Dp,
    val enableFlick: Boolean,
    val enableLongPress: Boolean,
    val customFlickMap: Map<String, String>,
    val langLabel: String,
    val enterLabel: String
)
