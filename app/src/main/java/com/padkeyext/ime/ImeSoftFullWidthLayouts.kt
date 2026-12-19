package com.padkeyext.ime

import com.padkeyext.data.input.DynamicKeyHitModel
import com.padkeyext.data.input.KeyHitBounds
import com.padkeyext.data.input.LearnedKeyOffset
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.pinyin.CompactKeySpec
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.SoftBottomKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
private fun SoftNumberTopRow(
    palette: SoftKbPalette,
    keyHeight: Dp,
    keyGap: Dp,
    onText: (String) -> Unit
) {
    val numRowHeight = (keyHeight * 0.72f).coerceAtLeast(32.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").forEach { digit ->
            SoftKeyCap(
                label = digit,
                height = numRowHeight,
                weight = 1f,
                kind = SoftKeyKind.CHAR,
                palette = palette,
                onTap = { onText(digit) }
            )
        }
    }
}

@Composable
private fun SoftCustomBottomRow(
    orderIds: List<String>,
    hiddenIds: Set<String>,
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    customFlickMap: Map<String, String>,
    inputLanguage: InputLanguage,
    keyHeight: Dp,
    keyGap: Dp,
    enableFlick: Boolean,
    enableLongPress: Boolean = true,
    langLabel: String,
    enterLabel: String,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onOpenSymbol: () -> Unit,
    onEnterVMode: () -> Unit = {},
    onTo123: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onSpacePressedChanged: (Boolean) -> Unit,
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    val visibleIds = SoftBottomKey.normalizeOrder(orderIds).filterNot { it in hiddenIds }
    val hiddenWeight = hiddenIds.sumOf {
        when (it) {
            SoftBottomKey.COMMA.id, SoftBottomKey.PERIOD.id -> 0.80
            else -> 0.0
        }
    }.toFloat()
    val commaSub = resolveSoftSub(",", punct.commaSub, customFlickMap)
    val periodSub = resolveSoftSub(".", punct.periodSub, customFlickMap)

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        visibleIds.forEach { keyId ->
            when (keyId) {
                SoftBottomKey.SYMBOL.id -> SoftKeyCap(
                    label = "符",
                    subTop = if (inputLanguage == InputLanguage.CHINESE || inputLanguage == InputLanguage.ENGLISH) "V" else "",
                    height = keyHeight,
                    weight = 1.20f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    onTap = onOpenSymbol,
                    onLongPress = if (inputLanguage == InputLanguage.CHINESE || inputLanguage == InputLanguage.ENGLISH) onEnterVMode else null,
                    onLongPressStateChange = onLongPressStateChange
                )
                SoftBottomKey.NUM123.id -> SoftKeyCap(
                    label = "123",
                    height = keyHeight,
                    weight = 1.35f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    onTap = onTo123
                )
                SoftBottomKey.COMMA.id -> SoftKeyCap(
                    label = punct.comma,
                    subTop = formatSubLabelDisplay(commaSub),
                    height = keyHeight,
                    weight = 0.80f,
                    palette = palette,
                    enableFlickUp = enableFlick && commaSub.isNotEmpty(),
                    onTap = { onText(punct.comma) },
                    onLongPress = if (enableLongPress && commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, false) }) else null,
                    onFlickUp = if (commaSub.isNotEmpty()) ({ onSubSymbol(commaSub, true) }) else null,
                    onLongPressStateChange = onLongPressStateChange
                )
                SoftBottomKey.SPACE.id -> SoftKeyCap(
                    label = if (inputLanguage == InputLanguage.ENGLISH) "space" else "空格",
                    height = keyHeight,
                    weight = 3.20f + hiddenWeight,
                    palette = palette,
                    isSpaceKey = true,
                    longPressMs = 260L,
                    onTap = onSpace,
                    onLongPress = onSpaceLongPress,
                    onPressedChanged = onSpacePressedChanged
                )
                SoftBottomKey.PERIOD.id -> SoftKeyCap(
                    label = punct.period,
                    subTop = formatSubLabelDisplay(periodSub),
                    height = keyHeight,
                    weight = 0.80f,
                    palette = palette,
                    enableFlickUp = enableFlick && periodSub.isNotEmpty(),
                    onTap = { onText(punct.period) },
                    onLongPress = if (enableLongPress && periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, false) }) else null,
                    onFlickUp = if (periodSub.isNotEmpty()) ({ onSubSymbol(periodSub, true) }) else null,
                    onLongPressStateChange = onLongPressStateChange
                )
                SoftBottomKey.LANG.id -> SoftKeyCap(
                    label = langLabel,
                    height = keyHeight,
                    weight = 1.30f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    onTap = onToggleChineseMode,
                    onLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
                SoftBottomKey.ENTER.id -> SoftKeyCap(
                    label = enterLabel,
                    height = keyHeight,
                    weight = 1.35f,
                    kind = SoftKeyKind.ENTER,
                    palette = palette,
                    onTap = onEnter
                )
            }
        }
    }
}

@Composable
internal fun FullWidthAbcRows(
    config: SoftAbcLayoutConfig,
    composingRaw: String,
    inputLanguage: InputLanguage,
    isNoLearningField: Boolean,
    enableDynamicHitTarget: Boolean,
    enableDynamicAutoLearn: Boolean,
    learnedOffsetsProvider: () -> Map<Char, LearnedKeyOffset>,
    isParentTrackpadActive: Boolean,
    langLabel: String,
    enterLabel: String,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases: body below is byte-identical to the previous lambda-parameter version.
    val palette = config.palette
    val punct = config.punct
    val shiftMode = config.shiftMode
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val compact = config.compact
    val isCompactPhone = config.isCompactPhone
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val longPressUppercase = config.longPressUppercase
    val showNumberRow = config.showNumberRow
    val customFlickMap = config.customFlickMap
    val bottomRowOrder = config.bottomRowOrder
    val bottomRowHidden = config.bottomRowHidden
    val onLetterLongPressUpper = gestureActions.onLetterLongPressUpper
    val onRecordTouchSample = gestureActions.onRecordTouchSample
    val onSubSymbol = gestureActions.onSubSymbol
    val onShiftTap = gestureActions.onShiftTap
    val onShiftLongPress = gestureActions.onShiftLongPress
    val onShiftPressedChanged = gestureActions.onShiftPressedChanged
    val onBackspaceActiveChange = gestureActions.onBackspaceActiveChange
    val onEnterVMode = gestureActions.onEnterVMode
    val onTo123 = gestureActions.onTo123
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onLangLongPress = gestureActions.onLangLongPress
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val onLetterTap = softInputActions.onChar
    val onText = softInputActions.onText
    val onBackspace = softInputActions.onBackspace
    val onBackspaceSwipeSteps = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onSpace = softInputActions.onSpace
    val onEnter = softInputActions.onEnter
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
    val isUpper = inputLanguage == InputLanguage.CHINESE || shiftMode != SoftShiftMode.OFF
    val shiftIcon = when (shiftMode) {
        SoftShiftMode.OFF -> "⇧"
        SoftShiftMode.SINGLE -> "⬆"
        SoftShiftMode.LOCKED -> "⇪"
    }

    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val hapticEnabled by rememberUpdatedState(LocalSoftHapticEnabled.current)
    val popupEnabled = LocalSoftKeyPopupEnabled.current
    // Runtime soft-key long-press/flick trigger delay (PadKeySettings.softLongPressDelayMs, default 320 ms).
    val softLongPressDelayMs = rememberSoftLongPressDelayMs()
    val latestSoftLongPressDelayMs by rememberUpdatedState(softLongPressDelayMs)
    val flickUpPx = with(density) { 26.dp.toPx() }

    val row1Specs = remember {
        listOf('q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5", 'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0")
    }
    val row2Chars = remember(inputLanguage) {
        if (inputLanguage == InputLanguage.JAPANESE) {
            listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l', 'ー')
        } else {
            listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l')
        }
    }
    val row3Chars = remember { listOf('z', 'x', 'c', 'v', 'b', 'n', 'm') }
    val subByChar = remember(punct, customFlickMap, inputLanguage) {
        buildMap<Char, String> {
            row1Specs.forEach { (c, s) -> put(c, resolveSoftSub(c.toString(), s, customFlickMap)) }
            row2Chars.forEachIndexed { idx, c ->
                put(c, if (c == 'ー') "" else resolveSoftSub(c.toString(), punct.abcR2[idx], customFlickMap))
            }
            row3Chars.forEachIndexed { idx, c -> put(c, resolveSoftSub(c.toString(), punct.abcR3[idx], customFlickMap)) }
        }
    }

    // Measured bounds of all 26 letters + Shift/Backspace exclusions in the 3-row letter grid container
    var gridOriginInRoot by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val keyBoundsMap = remember { HashMap<String, KeyHitBounds>(32) }
    LaunchedEffect(inputLanguage) {
        if (inputLanguage != InputLanguage.JAPANESE) {
            keyBoundsMap.remove("ch_ー")
        }
    }
    val pressedLetters = remember { mutableStateMapOf<Char, Boolean>() }

    val nextWeights = remember(composingRaw, inputLanguage, enableDynamicHitTarget, isNoLearningField) {
        if (enableDynamicHitTarget && !isNoLearningField) {
            DynamicKeyHitModel.predictNextLetterWeights(
                composingRaw = composingRaw,
                language = inputLanguage,
                userLearnedPinyins = PinyinEngine.learnedPinyinCodes()
            )
        } else {
            emptyMap()
        }
    }

    val latestNextWeights by rememberUpdatedState(nextWeights)
    val latestLearnedOffsetsProvider by rememberUpdatedState(learnedOffsetsProvider)
    val latestEnableDynamic by rememberUpdatedState(enableDynamicHitTarget && !isNoLearningField)
    val latestEnableAutoLearn by rememberUpdatedState(enableDynamicAutoLearn && !isNoLearningField)
    val latestEnableFlick by rememberUpdatedState(enableFlick)
    val latestEnableLongPress by rememberUpdatedState(enableLongPress)
    val latestLongPressUppercase by rememberUpdatedState(longPressUppercase)
    val latestOnLetterLongPressUpper by rememberUpdatedState(onLetterLongPressUpper)
    val latestSubByChar by rememberUpdatedState(subByChar)
    val latestOnLetterTap by rememberUpdatedState(onLetterTap)
    val latestOnRecordSample by rememberUpdatedState(onRecordTouchSample)
    val latestOnSubSymbol by rememberUpdatedState(onSubSymbol)
    val latestOnLongState by rememberUpdatedState(onLongPressStateChange)
    val latestParentTrackpad by rememberUpdatedState(isParentTrackpadActive)

    fun registerBounds(id: String, ch: Char?, coords: LayoutCoordinates) {
        val pos = coords.positionInRoot()
        keyBoundsMap[id] = KeyHitBounds(
            id = id,
            char = ch,
            left = pos.x,
            top = pos.y,
            right = pos.x + coords.size.width.toFloat(),
            bottom = pos.y + coords.size.height.toFloat()
        )
    }

    data class ActiveLetterPointer(
        val ch: Char,
        val bounds: KeyHitBounds,
        val downX: Float,
        val downY: Float,
        var altFired: Boolean = false,
        var cancelled: Boolean = false,
        var longJob: Job? = null
    )

    if (showNumberRow) {
        SoftNumberTopRow(palette = palette, keyHeight = keyHeight, keyGap = keyGap, onText = onText)
    }

    // Unified zero-gap, true multi-touch rollover container for rows 1..3 (all 26 letters!)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { gridOriginInRoot = it.positionInRoot() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    val active = HashMap<PointerId, ActiveLetterPointer>(4)
                    val ignoredPointers = HashSet<PointerId>(4)
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        if (latestParentTrackpad && active.isNotEmpty()) {
                            active.values.forEach { st ->
                                st.longJob?.cancel()
                                st.cancelled = true
                                pressedLetters.remove(st.ch)
                            }
                            active.clear()
                        }

                        for (change in ev.changes) {
                            val pid = change.id
                            if (pid in ignoredPointers) {
                                if (!change.pressed) ignoredPointers.remove(pid)
                                continue
                            }
                            if (change.pressed && pid !in active) {
                                if (change.isConsumed || latestParentTrackpad) {
                                    ignoredPointers.add(pid)
                                    continue
                                }
                                val px = change.position.x
                                val py = change.position.y
                                val rootX = px + gridOriginInRoot.x
                                val rootY = py + gridOriginInRoot.y
                                // Do not hijack direct touches on Shift or Backspace — ignore this pointer
                                // for its entire lifetime so swiping UP off Backspace NEVER bleeds into L/M!
                                val shiftB = keyBoundsMap["fn_shift"]
                                val bkspB = keyBoundsMap["fn_bksp"]
                                if ((shiftB != null && shiftB.contains(rootX, rootY)) ||
                                    (bkspB != null && bkspB.contains(rootX, rootY))
                                ) {
                                    ignoredPointers.add(pid)
                                    continue
                                }
                                val letterKeys = keyBoundsMap.values.filter { it.char != null }
                                val hit = DynamicKeyHitModel.resolveKeyHit(
                                    x = rootX,
                                    y = rootY,
                                    keys = letterKeys,
                                    nextWeights = latestNextWeights,
                                    learnedOffsets = latestLearnedOffsetsProvider(),
                                    enablePredictive = latestEnableDynamic,
                                    enableAutoLearn = latestEnableAutoLearn
                                )
                                val ch = hit?.char ?: continue
                                pressedLetters[ch] = true
                                SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                                val ptrState = ActiveLetterPointer(ch = ch, bounds = hit, downX = rootX, downY = rootY)
                                val sub = latestSubByChar[ch].orEmpty()
                                if (latestLongPressUppercase && ch in 'a'..'z') {
                                    ptrState.longJob = scope.launch {
                                        delay(latestSoftLongPressDelayMs)
                                        if (!ptrState.altFired && !ptrState.cancelled && active[pid] === ptrState) {
                                            ptrState.altFired = true
                                            latestOnLongState(true)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                            latestOnLetterLongPressUpper(ch)
                                        }
                                    }
                                } else if (latestEnableLongPress && sub.isNotEmpty()) {
                                    ptrState.longJob = scope.launch {
                                        delay(latestSoftLongPressDelayMs)
                                        if (!ptrState.altFired && !ptrState.cancelled && active[pid] === ptrState) {
                                            ptrState.altFired = true
                                            latestOnLongState(true)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                            latestOnSubSymbol(sub, false)
                                        }
                                    }
                                }
                                active[pid] = ptrState
                                change.consume()
                            } else if (pid in active) {
                                val ptrState = active[pid]!!
                                if (change.isConsumed || latestParentTrackpad) {
                                    ptrState.longJob?.cancel()
                                    ptrState.cancelled = true
                                    pressedLetters.remove(ptrState.ch)
                                    active.remove(pid)
                                    continue
                                }
                                if (change.pressed) {
                                    val sub = latestSubByChar[ptrState.ch].orEmpty()
                                    if (!ptrState.altFired && latestEnableFlick && sub.isNotEmpty()) {
                                        val curRootX = change.position.x + gridOriginInRoot.x
                                        val curRootY = change.position.y + gridOriginInRoot.y
                                        val upDist = ptrState.downY - curRootY
                                        val dx = abs(curRootX - ptrState.downX)
                                        if (upDist >= flickUpPx && upDist > dx * 1.45f) {
                                            ptrState.altFired = true
                                            ptrState.longJob?.cancel()
                                            SoftHapticFeedback.perform(view, SoftHapticKind.LONG_PRESS_OR_FLICK)
                                            latestOnSubSymbol(sub, true)
                                            change.consume()
                                        }
                                    }
                                } else {
                                    ptrState.longJob?.cancel()
                                    active.remove(pid)
                                    if (active.values.none { it.ch == ptrState.ch }) {
                                        pressedLetters.remove(ptrState.ch)
                                    }
                                    if (ptrState.altFired) {
                                        latestOnLongState(false)
                                    } else if (!ptrState.cancelled) {
                                        latestOnLetterTap(ptrState.ch)
                                        latestOnRecordSample(ptrState.ch, ptrState.downX, ptrState.downY, ptrState.bounds)
                                    }
                                    change.consume()
                                }
                            }
                        }
                    }
                }
            },
        verticalArrangement = Arrangement.spacedBy(if (isCompactPhone) 5.dp else 6.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
            row1Specs.forEach { (ch, _) ->
                val sub = subByChar[ch].orEmpty()
                val lbl = if (isUpper) ch.uppercaseChar().toString() else ch.toString()
                SoftVisualLetterKeyCap(
                    label = lbl,
                    subTop = formatSubLabelDisplay(sub),
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    pressedProvider = { pressedLetters[ch] == true },
                    popupEnabled = popupEnabled,
                    onPositioned = { coords -> registerBounds("ch_$ch", ch, coords) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (inputLanguage == InputLanguage.JAPANESE) 0.dp else if (isCompactPhone) 14.dp else if (compact) 10.dp else 18.dp),
            horizontalArrangement = Arrangement.spacedBy(keyGap)
        ) {
            row2Chars.forEach { ch ->
                val sub = subByChar[ch].orEmpty()
                val lbl = if (ch == 'ー') "ー" else if (isUpper) ch.uppercaseChar().toString() else ch.toString()
                SoftVisualLetterKeyCap(
                    label = lbl,
                    subTop = formatSubLabelDisplay(sub),
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    pressedProvider = { pressedLetters[ch] == true },
                    popupEnabled = popupEnabled,
                    onPositioned = { coords -> registerBounds("ch_$ch", ch, coords) }
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
            SoftKeyCap(
                label = shiftIcon,
                height = keyHeight,
                weight = if (isCompactPhone) 1.35f else 1.4f,
                kind = if (shiftMode != SoftShiftMode.OFF) SoftKeyKind.ENTER else SoftKeyKind.FN,
                palette = palette,
                onTap = onShiftTap,
                onLongPress = onShiftLongPress,
                onLongPressStateChange = onLongPressStateChange,
                onPressedChanged = onShiftPressedChanged,
                onPositioned = { coords -> registerBounds("fn_shift", null, coords) }
            )
            row3Chars.forEach { ch ->
                val sub = subByChar[ch].orEmpty()
                val lbl = if (isUpper) ch.uppercaseChar().toString() else ch.toString()
                SoftVisualLetterKeyCap(
                    label = lbl,
                    subTop = formatSubLabelDisplay(sub),
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    pressedProvider = { pressedLetters[ch] == true },
                    popupEnabled = popupEnabled,
                    onPositioned = { coords -> registerBounds("ch_$ch", ch, coords) }
                )
            }
            SoftBackspaceKey(
                height = keyHeight,
                weight = if (isCompactPhone) 1.45f else 1.6f,
                palette = palette,
                onBackspace = onBackspace,
                onActiveChange = onBackspaceActiveChange,
                onSwipeSteps = onBackspaceSwipeSteps,
                onSwipeCommit = onBackspaceSwipeCommit,
                onPositioned = { coords -> registerBounds("fn_bksp", null, coords) }
            )
        }
    }

    SoftCustomBottomRow(
        orderIds = bottomRowOrder,
        hiddenIds = bottomRowHidden,
        palette = palette,
        punct = punct,
        customFlickMap = customFlickMap,
        inputLanguage = inputLanguage,
        keyHeight = keyHeight,
        keyGap = keyGap,
        enableFlick = enableFlick,
        enableLongPress = enableLongPress,
        langLabel = langLabel,
        enterLabel = enterLabel,
        onText = onText,
        onSubSymbol = onSubSymbol,
        onOpenSymbol = onOpenSymbol,
        onEnterVMode = onEnterVMode,
        onTo123 = onTo123,
        onSpace = onSpace,
        onSpaceLongPress = onSpaceLongPress,
        onSpacePressedChanged = onSpacePressedChanged,
        onToggleChineseMode = onToggleChineseMode,
        onLangLongPress = onLangLongPress,
        onEnter = onEnter,
        onLongPressStateChange = onLongPressStateChange
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpandedCandidateGridPanel(
    candidates: List<ImeCandidate>,
    selectedIndex: Int,
    height: Dp,
    palette: SoftKbPalette,
    onSelectCandidate: (Int) -> Unit,
    onCollapse: () -> Unit
) {
    val shape = RoundedCornerShape(palette.keyCornerDp)
    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(8.dp))
            .background(palette.fnBg.copy(alpha = 0.45f))
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Dynamic-width FlowRow inside verticalScroll so long multi-char sentences NEVER truncate
        // to "藤..." while single chars pack densely side-by-side!
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                candidates.forEachIndexed { idx, cand ->
                    val isSelected = idx == selectedIndex
                    val minW = when {
                        cand.text.length <= 1 -> 46.dp
                        cand.text.length == 2 -> 64.dp
                        else -> 76.dp
                    }
                    Box(
                        modifier = Modifier
                            .widthIn(min = minW)
                            .height(38.dp)
                            .clip(shape)
                            .background(if (isSelected) palette.accentBg else palette.keyBg)
                            .border(
                                width = if (isSelected) 1.dp else 0.5.dp,
                                color = if (isSelected) palette.enterBg else palette.borderColor,
                                shape = shape
                            )
                            .clickable { onSelectCandidate(idx) }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = cand.text,
                            fontSize = if (cand.text.length <= 2) 15.5.sp else 14.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) palette.accentText else palette.keyText,
                            maxLines = 1,
                            softWrap = false,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SoftToolbarPill("⌃ 返回", palette, accent = true, onClick = onCollapse)
        }
    }
}

/**
 * Chinese 14-key & 18-key compact QWERTY Pinyin layouts:
 * - Spacious multi-letter keys in exact QWERTY muscle-memory order
 * - Live clickable syllable filter chips strip when composing
 * - Optional top number row, custom flick-up outputs, and custom bottom row
 */
@Composable
internal fun ChineseCompactAlphaRows(
    config: CompactAlphaLayoutConfig,
    composingRaw: String,
    syllableOptions: List<String>,
    lockedSyllables: List<String>,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases: body below is byte-identical to the previous lambda-parameter version.
    val layout = config.layout
    val palette = config.palette
    val punct = config.punct
    val shiftMode = config.shiftMode
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val showNumberRow = config.showNumberRow
    val showLeftSymbolRail = config.showLeftSymbolRail
    val customFlickMap = config.customFlickMap
    val bottomRowOrder = config.bottomRowOrder
    val bottomRowHidden = config.bottomRowHidden
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val langLabel = config.langLabel
    val enterLabel = config.enterLabel
    val onKeyTap = softInputActions.onChar
    val onShiftTap = gestureActions.onShiftTap
    val onShiftLongPress = gestureActions.onShiftLongPress
    val onShiftPressedChanged = gestureActions.onShiftPressedChanged
    val onSelectSyllable = softInputActions.onT9SelectSyllable
    val onText = softInputActions.onText
    val onPairSymbol = softInputActions.onPairSymbol
    val onSubSymbol = gestureActions.onSubSymbol
    val onBackspace = softInputActions.onBackspace
    val onBackspaceActiveChange = gestureActions.onBackspaceActiveChange
    val onBackspaceSwipeSteps = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onEnterVMode = gestureActions.onEnterVMode
    val onTo123 = gestureActions.onTo123
    val onSpace = softInputActions.onSpace
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
    val onLangLongPress = gestureActions.onLangLongPress
    val onEnter = softInputActions.onEnter
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val rows: List<List<CompactKeySpec>> = if (layout == ChineseKeyLayout.COMPACT_14) {
        T9PinyinEngine.layout14Rows
    } else {
        T9PinyinEngine.layout18Rows
    }

    if (composingRaw.isNotEmpty() && (lockedSyllables.isNotEmpty() || syllableOptions.size > 1)) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(lockedSyllables) { idx, syl ->
                Text(
                    text = "✓ $syl",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.enterText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.enterBg)
                        .clickable { onSelectSyllable("__unlock__:$idx") }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
            items(syllableOptions) { syl ->
                Text(
                    text = syl,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accentText,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.accentBg)
                        .clickable { onSelectSyllable(syl) }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }
    } else if (showNumberRow) {
        SoftNumberTopRow(palette = palette, keyHeight = keyHeight, keyGap = keyGap, onText = onText)
    }

    val compactRailSymbols = remember {
        listOf("，", "。", "？", "！", "、", "：", "；", "……", "（）", "“”", "《》", "【】", "@", "#", "-", "/", "~")
    }
    val threeRowsHeight = keyHeight * 3 + 12.dp

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(keyGap),
        verticalAlignment = Alignment.Top
    ) {
        if (showLeftSymbolRail) {
            LazyColumn(
                modifier = Modifier
                    .width(40.dp)
                    .height(threeRowsHeight)
                    .clip(RoundedCornerShape(palette.keyCornerDp))
                    .background(palette.fnBg.copy(alpha = 0.85f)),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                items(compactRailSymbols) { sym ->
                    val isPair = sym.length == 2 && sym != "……"
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clickable {
                                if (isPair) onPairSymbol(sym) else onText(sym)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sym,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.fnText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Row 1
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                rows[0].forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }

            // Row 2
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                rows[1].forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }

            // Row 3: separator `'` (when composing) / Shift (when idle, unlocks Shift+2D selection!) + compact letters + Backspace
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                val shiftIcon = when (shiftMode) {
                    SoftShiftMode.OFF -> "⇧"
                    SoftShiftMode.SINGLE -> "⬆"
                    SoftShiftMode.LOCKED -> "⇪"
                }
                SoftKeyCap(
                    label = if (composingRaw.isNotEmpty()) "分词" else shiftIcon,
                    height = keyHeight,
                    weight = if (layout == ChineseKeyLayout.COMPACT_14) 0.95f else 1.0f,
                    kind = if (composingRaw.isEmpty() && shiftMode != SoftShiftMode.OFF) SoftKeyKind.ENTER else SoftKeyKind.FN,
                    palette = palette,
                    onTap = { if (composingRaw.isNotEmpty()) onKeyTap('\'') else onShiftTap() },
                    onLongPress = if (composingRaw.isEmpty()) onShiftLongPress else null,
                    onLongPressStateChange = onLongPressStateChange,
                    onPressedChanged = { held -> if (composingRaw.isEmpty()) onShiftPressedChanged(held) else if (!held) onShiftPressedChanged(false) }
                )
                rows[2].forEach { spec ->
                    val sub = resolveSoftSub(spec.keyChar.toString(), spec.defaultSub, customFlickMap)
                    SoftKeyCap(
                        label = spec.label,
                        subTop = formatSubLabelDisplay(sub),
                        height = keyHeight,
                        weight = 1f,
                        palette = palette,
                        enableFlickUp = enableFlick && sub.isNotEmpty(),
                        onTap = { onKeyTap(spec.keyChar) },
                        onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                        onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
                SoftBackspaceKey(
                    height = keyHeight,
                    weight = if (layout == ChineseKeyLayout.COMPACT_14) 1.25f else 1.35f,
                    palette = palette,
                    onBackspace = onBackspace,
                    onActiveChange = onBackspaceActiveChange,
                    onSwipeSteps = onBackspaceSwipeSteps,
                    onSwipeCommit = onBackspaceSwipeCommit
                )
            }
        }
    }

    SoftCustomBottomRow(
        orderIds = bottomRowOrder,
        hiddenIds = bottomRowHidden,
        palette = palette,
        punct = punct,
        customFlickMap = customFlickMap,
        inputLanguage = InputLanguage.CHINESE,
        keyHeight = keyHeight,
        keyGap = keyGap,
        enableFlick = enableFlick,
        enableLongPress = enableLongPress,
        langLabel = langLabel,
        enterLabel = enterLabel,
        onText = onText,
        onSubSymbol = onSubSymbol,
        onOpenSymbol = onOpenSymbol,
        onEnterVMode = onEnterVMode,
        onTo123 = onTo123,
        onSpace = onSpace,
        onSpaceLongPress = onSpaceLongPress,
        onSpacePressedChanged = onSpacePressedChanged,
        onToggleChineseMode = onToggleChineseMode,
        onLangLongPress = onLangLongPress,
        onEnter = onEnter,
        onLongPressStateChange = onLongPressStateChange
    )
}

/**
 * Chinese T9 9-key Pinyin layout:
 * - Left sidebar: quick punctuation when idle, live clickable T9 syllable filter chips when composing
 * - Center 3x3 grid: 1(分词/'), 2(ABC)..9(WXYZ), flick-up / long-press enters digits 1..9 directly
 * - Right column: Backspace, Clear/Space, Comma/Question
 * - Bottom row: exact 1.20f / 1.35f out of 10.0f bottom-left slot alignment with 26-key & 123!
 */
@Composable
internal fun ChineseT9Rows(
    config: T9LayoutConfig,
    composingRaw: String,
    syllableOptions: List<String>,
    lockedSyllables: List<String>,
    softInputActions: ImeSoftInputActions,
    layoutPanelActions: ImeLayoutAndPanelActions,
    gestureActions: SoftAbcGestureActions
) {
    // Wave A2 aliases: body below is byte-identical to the previous lambda-parameter version.
    val palette = config.palette
    val punct = config.punct
    val keyHeight = config.keyHeight
    val keyGap = config.keyGap
    val rowGap = config.rowGap
    val enableFlick = config.enableFlick
    val enableLongPress = config.enableLongPress
    val customFlickMap = config.customFlickMap
    val langLabel = config.langLabel
    val enterLabel = config.enterLabel
    val onT9Digit = softInputActions.onT9Digit
    val onT9SelectSyllable = softInputActions.onT9SelectSyllable
    val onT9Clear = softInputActions.onT9Clear
    val onText = softInputActions.onText
    val onSubSymbol = gestureActions.onSubSymbol
    val onBackspace = softInputActions.onBackspace
    val onBackspaceActiveChange = gestureActions.onBackspaceActiveChange
    val onBackspaceSwipeSteps = softInputActions.onBackspaceSwipePreview
    val onBackspaceSwipeCommit = softInputActions.onBackspaceSwipeCommit
    val onOpenSymbol = layoutPanelActions.onOpenSymbol
    val onEnterVMode = gestureActions.onEnterVMode
    val onTo123 = gestureActions.onTo123
    val onSpace = softInputActions.onSpace
    val onSpaceLongPress = gestureActions.onSpaceLongPress
    val onSpacePressedChanged = gestureActions.onSpacePressedChanged
    val onToggleChineseMode = layoutPanelActions.onToggleChineseMode
    val onLangLongPress = gestureActions.onLangLongPress
    val onEnter = softInputActions.onEnter
    val onLongPressStateChange = gestureActions.onLongPressStateChange
    val top3Height = keyHeight * 3 + rowGap * 2
    val quickPuncts = remember { listOf("，", "。", "？", "！", "、", "：", "~", "…") }
    val shape = RoundedCornerShape(palette.keyCornerDp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(top3Height),
        horizontalArrangement = Arrangement.spacedBy(keyGap)
    ) {
        // Left vertical column: T9 syllable filter chips when composing, quick punctuation when idle
        LazyColumn(
            modifier = Modifier
                .weight(1.55f)
                .fillMaxHeight()
                .clip(shape)
                .background(palette.fnBg.copy(alpha = 0.85f))
                .padding(3.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (composingRaw.isNotEmpty() && (lockedSyllables.isNotEmpty() || syllableOptions.isNotEmpty())) {
                itemsIndexed(lockedSyllables) { idx, syl ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.enterBg)
                            .clickable { onT9SelectSyllable("__unlock__:$idx") },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "✓ $syl",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.enterText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
                items(syllableOptions) { syl ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.keyBg.copy(alpha = 0.72f))
                            .clickable { onT9SelectSyllable(syl) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = syl,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.keyText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            } else {
                items(quickPuncts) { sym ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.keyBg.copy(alpha = 0.65f))
                            .clickable { onText(sym) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sym,
                            fontSize = 15.sp,
                            color = palette.keyText,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }

        // Center 3x3 T9 keypad (supports per-key custom flick/long-press overrides via "t9_1".."t9_9"!)
        val t9GridRows = remember {
            listOf(
                listOf(Triple('1', "@ /", "1"), Triple('2', "ABC", "2"), Triple('3', "DEF", "3")),
                listOf(Triple('4', "GHI", "4"), Triple('5', "JKL", "5"), Triple('6', "MNO", "6")),
                listOf(Triple('7', "PQRS", "7"), Triple('8', "TUV", "8"), Triple('9', "WXYZ", "9"))
            )
        }
        Column(
            modifier = Modifier
                .weight(6.45f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            t9GridRows.forEach { rowSpecs ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
                    rowSpecs.forEach { (digitCh, defLbl, defSub) ->
                        val sub = resolveSoftSub("t9_$digitCh", defSub, customFlickMap)
                        SoftKeyCap(
                            label = if (digitCh == '1') (if (composingRaw.isNotEmpty()) "分词" else defLbl) else defLbl,
                            subTop = formatSubLabelDisplay(sub),
                            height = keyHeight,
                            weight = 1f,
                            kind = if (digitCh == '1') SoftKeyKind.FN else SoftKeyKind.CHAR,
                            palette = palette,
                            enableFlickUp = enableFlick && sub.isNotEmpty(),
                            onTap = {
                                if (digitCh == '1') {
                                    if (composingRaw.isNotEmpty()) onT9Digit('\'') else onText("@")
                                } else {
                                    onT9Digit(digitCh)
                                }
                            },
                            onLongPress = if (enableLongPress && sub.isNotEmpty()) ({ onSubSymbol(sub, false) }) else null,
                            onFlickUp = if (sub.isNotEmpty()) ({ onSubSymbol(sub, true) }) else null,
                            onLongPressStateChange = onLongPressStateChange
                        )
                    }
                }
            }
        }

        // Right column: Backspace, Clear/Space, Comma/Period
        Column(
            modifier = Modifier
                .weight(2.00f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            Row(Modifier.fillMaxWidth()) {
                SoftBackspaceKey(
                    height = keyHeight,
                    weight = 1f,
                    palette = palette,
                    onBackspace = onBackspace,
                    onActiveChange = onBackspaceActiveChange,
                    onSwipeSteps = onBackspaceSwipeSteps,
                    onSwipeCommit = onBackspaceSwipeCommit
                )
            }
            Row(Modifier.fillMaxWidth()) {
                if (composingRaw.isNotEmpty()) {
                    SoftKeyCap("重输", height = keyHeight, weight = 1f, kind = SoftKeyKind.FN, palette = palette, onTap = onT9Clear)
                } else {
                    SoftKeyCap(
                        label = punct.comma,
                        subTop = "？",
                        height = keyHeight,
                        weight = 1f,
                        kind = SoftKeyKind.FN,
                        palette = palette,
                        enableFlickUp = enableFlick,
                        onTap = { onText(punct.comma) },
                        onLongPress = { onSubSymbol("？", false) },
                        onFlickUp = { onSubSymbol("？", true) },
                        onLongPressStateChange = onLongPressStateChange
                    )
                }
            }
            Row(Modifier.fillMaxWidth()) {
                SoftKeyCap(
                    label = punct.period,
                    subTop = "！",
                    height = keyHeight,
                    weight = 1f,
                    kind = SoftKeyKind.FN,
                    palette = palette,
                    enableFlickUp = enableFlick,
                    onTap = { onText(punct.period) },
                    onLongPress = { onSubSymbol("！", false) },
                    onFlickUp = { onSubSymbol("！", true) },
                    onLongPressStateChange = onLongPressStateChange
                )
            }
        }
    }

    // Bottom row: exact 1.20f / 1.35f out of 10.0f matching 26-key & 123!
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap(
            label = "符",
            subTop = "V",
            height = keyHeight,
            weight = 1.20f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onOpenSymbol,
            onLongPress = onEnterVMode,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap("123", height = keyHeight, weight = 1.35f, kind = SoftKeyKind.FN, palette = palette, onTap = onTo123)
        SoftKeyCap(
            label = "空格",
            height = keyHeight,
            weight = 3.20f,
            palette = palette,
            isSpaceKey = true,
            longPressMs = 260L,
            onTap = onSpace,
            onLongPress = onSpaceLongPress,
            onPressedChanged = onSpacePressedChanged
        )
        SoftKeyCap(
            label = langLabel,
            height = keyHeight,
            weight = 1.90f,
            kind = SoftKeyKind.FN,
            palette = palette,
            onTap = onToggleChineseMode,
            onLongPress = onLangLongPress,
            onLongPressStateChange = onLongPressStateChange
        )
        SoftKeyCap(enterLabel, height = keyHeight, weight = 2.35f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
    }
}

/**
 * Dedicated spacious phone T9 calculator-style 123 numpad (fixes cramped split spacebar on narrow phone screens).
 */
@Composable
internal fun PhoneCompact123Rows(
    palette: SoftKbPalette,
    keyHeight: Dp,
    keyGap: Dp,
    enterLabel: String,
    enableFlick: Boolean,
    onText: (String) -> Unit,
    onSubSymbol: (String, Boolean) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onToAbc: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("+", subTop = "=", height = keyHeight, weight = 1.55f, kind = SoftKeyKind.FN, palette = palette, enableFlickUp = enableFlick, onTap = { onText("+") }, onLongPress = { onSubSymbol("=", false) }, onFlickUp = { onSubSymbol("=", true) }, onLongPressStateChange = onLongPressStateChange)
        SoftKeyCap("1", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("1") })
        SoftKeyCap("2", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("2") })
        SoftKeyCap("3", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("3") })
        SoftBackspaceKey(
            height = keyHeight,
            weight = 2.00f,
            palette = palette,
            onBackspace = onBackspace,
            onActiveChange = onBackspaceActiveChange,
            onSwipeSteps = onBackspaceSwipeSteps,
            onSwipeCommit = onBackspaceSwipeCommit
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("-", subTop = "_", height = keyHeight, weight = 1.55f, kind = SoftKeyKind.FN, palette = palette, enableFlickUp = enableFlick, onTap = { onText("-") }, onLongPress = { onSubSymbol("_", false) }, onFlickUp = { onSubSymbol("_", true) }, onLongPressStateChange = onLongPressStateChange)
        SoftKeyCap("4", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("4") })
        SoftKeyCap("5", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("5") })
        SoftKeyCap("6", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("6") })
        SoftKeyCap("空格", height = keyHeight, weight = 2.00f, kind = SoftKeyKind.FN, palette = palette, isSpaceKey = true, longPressMs = 260L, onTap = onSpace, onLongPress = onSpaceLongPress)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        SoftKeyCap("*", subTop = "×", height = keyHeight, weight = 1.55f, kind = SoftKeyKind.FN, palette = palette, enableFlickUp = enableFlick, onTap = { onText("*") }, onLongPress = { onSubSymbol("×", false) }, onFlickUp = { onSubSymbol("×", true) }, onLongPressStateChange = onLongPressStateChange)
        SoftKeyCap("7", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("7") })
        SoftKeyCap("8", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("8") })
        SoftKeyCap("9", height = keyHeight, weight = 2.15f, palette = palette, onTap = { onText("9") })
        SoftKeyCap("/", subTop = "@", height = keyHeight, weight = 2.00f, kind = SoftKeyKind.FN, palette = palette, enableFlickUp = enableFlick, onTap = { onText("/") }, onLongPress = { onSubSymbol("@", false) }, onFlickUp = { onSubSymbol("@", true) }, onLongPressStateChange = onLongPressStateChange)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(keyGap)) {
        // Exact 1.20f / 1.35f out of 10.0f matching Main ABC's 符 / 123 left-edge positions 1:1!
        SoftKeyCap("符", height = keyHeight, weight = 1.20f, kind = SoftKeyKind.FN, palette = palette, onTap = onOpenSymbol)
        SoftKeyCap("返回", height = keyHeight, weight = 1.35f, kind = SoftKeyKind.FN, palette = palette, onTap = onToAbc)
        SoftKeyCap("0", height = keyHeight, weight = 3.20f, palette = palette, onTap = { onText("0") })
        SoftKeyCap(".", subTop = ":", height = keyHeight, weight = 1.90f, palette = palette, enableFlickUp = enableFlick, onTap = { onText(".") }, onLongPress = { onSubSymbol(":", false) }, onFlickUp = { onSubSymbol(":", true) }, onLongPressStateChange = onLongPressStateChange)
        SoftKeyCap(enterLabel, height = keyHeight, weight = 2.35f, kind = SoftKeyKind.ENTER, palette = palette, onTap = onEnter)
    }
}

@Composable
internal fun FullWidth123Rows(
    palette: SoftKbPalette,
    punct: SoftPunctPack,
    numpadLeft: Boolean,
    keyHeight: Dp,
    keyGap: Dp,
    langLabel: String,
    enterLabel: String,
    onText: (String) -> Unit,
    onPairSymbol: (String) -> Unit,
    onBackspace: () -> Unit,
    onBackspaceActiveChange: (Boolean) -> Unit,
    onBackspaceSwipeSteps: (Int) -> Unit,
    onBackspaceSwipeCommit: (Int) -> Unit,
    onOpenSymbol: () -> Unit,
    onToAbc: () -> Unit,
    onSpace: () -> Unit,
    onSpaceLongPress: () -> Unit,
    onToggleChineseMode: () -> Unit,
    onLangLongPress: () -> Unit,
    onEnter: () -> Unit,
    onLongPressStateChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (numpadLeft) {
                Split123NumpadHalf(
                    isLeft = true, palette = palette, keyHeight = keyHeight, keyGap = keyGap, langLabel = langLabel, enterLabel = enterLabel,
                    onText = onText, onBackspace = onBackspace, onBackspaceActiveChange = onBackspaceActiveChange,
                    onBackspaceSwipeSteps = onBackspaceSwipeSteps, onBackspaceSwipeCommit = onBackspaceSwipeCommit,
                    onOpenSymbol = onOpenSymbol, onToAbc = onToAbc, onSpace = onSpace, onSpaceLongPress = onSpaceLongPress,
                    onEnter = onEnter, onToggleChineseMode = onToggleChineseMode, onLangLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
            } else {
                Split123PunctHalf(
                    isLeft = true, palette = palette, punct = punct, keyHeight = keyHeight, keyGap = keyGap, langLabel = langLabel, enterLabel = enterLabel,
                    onText = onText, onPairSymbol = onPairSymbol, onOpenSymbol = onOpenSymbol, onToAbc = onToAbc,
                    onSpace = onSpace, onSpaceLongPress = onSpaceLongPress, onEnter = onEnter,
                    onToggleChineseMode = onToggleChineseMode, onLangLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (numpadLeft) {
                Split123PunctHalf(
                    isLeft = false, palette = palette, punct = punct, keyHeight = keyHeight, keyGap = keyGap, langLabel = langLabel, enterLabel = enterLabel,
                    onText = onText, onPairSymbol = onPairSymbol, onOpenSymbol = onOpenSymbol, onToAbc = onToAbc,
                    onSpace = onSpace, onSpaceLongPress = onSpaceLongPress, onEnter = onEnter,
                    onToggleChineseMode = onToggleChineseMode, onLangLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
            } else {
                Split123NumpadHalf(
                    isLeft = false, palette = palette, keyHeight = keyHeight, keyGap = keyGap, langLabel = langLabel, enterLabel = enterLabel,
                    onText = onText, onBackspace = onBackspace, onBackspaceActiveChange = onBackspaceActiveChange,
                    onBackspaceSwipeSteps = onBackspaceSwipeSteps, onBackspaceSwipeCommit = onBackspaceSwipeCommit,
                    onOpenSymbol = onOpenSymbol, onToAbc = onToAbc, onSpace = onSpace, onSpaceLongPress = onSpaceLongPress,
                    onEnter = onEnter, onToggleChineseMode = onToggleChineseMode, onLangLongPress = onLangLongPress,
                    onLongPressStateChange = onLongPressStateChange
                )
            }
        }
    }
}
