package com.padkeyext.ui.overlay

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import com.padkeyext.R
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.SymbolEntry
import com.padkeyext.data.symbol.SymbolGroupKey
import com.padkeyext.data.symbol.SymbolGroupModel
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.ime.ResolvedKeyboardPalette
import com.padkeyext.model.OverlayUiState

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SymbolGridContent(
    state: OverlayUiState,
    callbacks: OverlayCallbacks,
    overrideWidthDp: Int? = null,
    isDockedSoft: Boolean = false,
    palette: ResolvedKeyboardPalette? = null,
    categoryOrder: List<Int> = AppPrefs.DEFAULT_SYMBOL_CATEGORY_ORDER,
    symbolGroupOrder: List<String> = emptyList(),
    hiddenSymbolGroups: Set<String> = emptySet(),
    releaseToCommit: Boolean = true,
    trackpadOnLeft: Boolean = false,
    trackpadSameSideAsTabs: Boolean = false,
    showTrackpadOnPhone: Boolean = false,
    dockedSidebarWidthDp: Int = AppPrefs.DEFAULT_SYMBOL_SIDEBAR_WIDTH_DP,
    dockedTrackpadWidthDp: Int = AppPrefs.DEFAULT_SYMBOL_TRACKPAD_WIDTH_DP,
    dockedKeyHeight: Dp = 48.dp,
    highlightedIndex: Int = state.selectedIndex,
    onHighlightIndexChanged: (Int) -> Unit = {},
    onHighlightedEntryChanged: (SymbolEntry?) -> Unit = {},
    isEditMode: Boolean = false,
    editTargetLocked: Boolean = false,
    onLockEditTarget: () -> Unit = {},
    onUnlockEditTarget: () -> Unit = {},
    onExitEditMode: () -> Unit = {}
) {
    val isCustomGroupTab = state.query.isEmpty() && SymbolGroupKey.customPrefixOf(state.activeGroupKey) != null
    val isKaomojiTab = state.query.isEmpty() && !isCustomGroupTab && state.activeGroupKey == SymbolGroupKey.builtIn(SymbolRepository.CAT_KAOMOJI)
    val isEmojiTab = state.query.isEmpty() && !isCustomGroupTab && state.activeGroupKey == SymbolGroupKey.builtIn(SymbolRepository.CAT_EMOJI)
    val customLexiconStore = remember { com.padkeyext.AppContainer.current.customLexiconStore }
    val customKaomojis by customLexiconStore.customKaomojis.collectAsState()
    val customKaomojiSet = remember(customKaomojis) { customKaomojis.map { it.symbol }.toHashSet() }
    val customEmojis by customLexiconStore.customEmojis.collectAsState()
    val customEmojiSet = remember(customEmojis) { customEmojis.map { it.symbol }.toHashSet() }
    val customGroups by customLexiconStore.customVGroups.collectAsState()

    val baseKaomojiSubTabs = remember { listOf("全部", "常用", "开心", "卖萌", "委屈", "无语", "动作", "自定义") }
    val kaomojiSubTabs = remember(state.symbolItems, isKaomojiTab) {
        if (!isKaomojiTab) baseKaomojiSubTabs
        else {
            val extra = state.symbolItems.map { it.subGroup.trim() }
                .filter { it.isNotEmpty() && it !in baseKaomojiSubTabs }
                .distinct()
            baseKaomojiSubTabs + extra
        }
    }
    val baseEmojiSubTabs = remember {
        listOf(
            "全部" to "",
            "常用" to "__pinned__",
            "笑脸" to "smileys",
            "人物" to "people",
            "动物" to "animals",
            "美食" to "food",
            "旅行" to "travel",
            "活动" to "activities",
            "物品" to "objects",
            "符号" to "symbols",
            "自定义" to "__custom__"
        )
    }
    val emojiSubTabs = remember(state.symbolItems, isEmojiTab) {
        if (!isEmojiTab) baseEmojiSubTabs
        else {
            val existingLabels = baseEmojiSubTabs.map { it.first }.toHashSet()
            val extra = state.symbolItems.map { it.subGroup.trim() }
                .filter { it.isNotEmpty() && it !in existingLabels }
                .distinct()
                .map { it to "sub:$it" }
            baseEmojiSubTabs + extra
        }
    }
    val genericSubTabs = remember(state.symbolItems, isKaomojiTab, isEmojiTab, state.query) {
        if (state.query.isNotEmpty() || isKaomojiTab || isEmojiTab) emptyList()
        else {
            val distinct = state.symbolItems.map { it.subGroup.trim() }.filter { it.isNotEmpty() }.distinct()
            if (distinct.isEmpty()) emptyList() else listOf("全部") + distinct
        }
    }
    var kaomojiSubIdx by remember(state.activeGroupKey, state.query) { mutableIntStateOf(0) }
    var emojiSubIdx by remember(state.activeGroupKey, state.query) { mutableIntStateOf(0) }
    var genericSubIdx by remember(state.activeGroupKey, state.query) { mutableIntStateOf(0) }

    val items = remember(
        state.symbolItems,
        isKaomojiTab,
        kaomojiSubIdx,
        kaomojiSubTabs,
        isEmojiTab,
        emojiSubIdx,
        emojiSubTabs,
        genericSubTabs,
        genericSubIdx,
        state.pinnedSymbols,
        customKaomojiSet,
        customEmojiSet
    ) {
        if (isEmojiTab && emojiSubIdx > 0) {
            val all = state.symbolItems
            when (val key = emojiSubTabs.getOrNull(emojiSubIdx)?.second.orEmpty()) {
                "__pinned__" -> all.filter { it.symbol in state.pinnedSymbols }.ifEmpty { all.take(40) }
                "__custom__" -> all.filter { it.symbol in customEmojiSet }
                else -> if (key.startsWith("sub:")) {
                    val sg = key.removePrefix("sub:")
                    all.filter { it.subGroup.trim() == sg }
                } else {
                    val label = emojiSubTabs.getOrNull(emojiSubIdx)?.first.orEmpty()
                    all.filter { it.emojiGroup == key || (label.isNotEmpty() && it.subGroup.trim() == label) }
                }
            }
        } else if (isKaomojiTab && kaomojiSubIdx > 0) {
            val all = state.symbolItems
            val selectedLabel = kaomojiSubTabs.getOrNull(kaomojiSubIdx).orEmpty()
            when (kaomojiSubIdx) {
                1 -> all.filter { it.symbol in state.pinnedSymbols }.ifEmpty { all.take(28) }
                2 -> all.filter { e -> e.subGroup.trim() == "开心" || matchesKaomojiGroup(e, listOf("开心", "笑", "喜", "乐", "欢", "赞", "棒", "耶", "嘿", "哈", "happy", "smile", "joy", "yay", "haha", "kaixin", "xiao")) }
                3 -> all.filter { e -> e.subGroup.trim() == "卖萌" || matchesKaomojiGroup(e, listOf("萌", "猫", "兔", "熊", "爱", "亲", "抱", "害羞", "星星", "乖", "cute", "love", "cat", "kiss", "hug", "shy", "meng", "mao", "ai")) }
                4 -> all.filter { e -> e.subGroup.trim() == "委屈" || matchesKaomojiGroup(e, listOf("哭", "委屈", "难过", "伤心", "泪", "痛", "怕", "呜", "悲", "cry", "sad", "tear", "ku", "wei")) }
                5 -> all.filter { e -> e.subGroup.trim() == "无语" || matchesKaomojiGroup(e, listOf("无语", "汗", "晕", "呆", "惊", "怒", "气", "翻桌", "鄙视", "冷", "尴尬", "wtf", "angry", "sweat", "shock", "wuyu", "han", "nu")) }
                6 -> all.filter { e -> e.subGroup.trim() == "动作" || matchesKaomojiGroup(e, listOf("跑", "走", "挥手", "拜", "加油", "干杯", "睡", "吃", "拍", "扔", "逃", "伸手", "dance", "run", "wave", "sleep", "eat", "fight", "pa", "shen")) }
                7 -> all.filter { it.symbol in customKaomojiSet }
                else -> all.filter { it.subGroup.trim() == selectedLabel }
            }
        } else if (genericSubTabs.isNotEmpty() && genericSubIdx > 0) {
            val selectedLabel = genericSubTabs.getOrNull(genericSubIdx).orEmpty()
            state.symbolItems.filter { it.subGroup.trim() == selectedLabel }
        } else {
            state.symbolItems
        }
    }

    val visibleGroups = remember(symbolGroupOrder, categoryOrder, hiddenSymbolGroups, customGroups) {
        SymbolGroupModel.resolveVisibleDescriptors(
            orderKeys = symbolGroupOrder,
            legacyIntOrder = categoryOrder,
            hiddenGroupKeys = hiddenSymbolGroups,
            customGroups = customGroups
        )
    }
    val hasWideCustomItems = remember(isCustomGroupTab, items) {
        isCustomGroupTab && items.any { it.symbol.length > 5 || it.symbol.contains('\n') }
    }
    val totalW = overrideWidthDp ?: 800
    val isPhoneCompact = isDockedSoft && overrideWidthDp != null && overrideWidthDp < 600
    val showTrackpad = isDockedSoft && (!isPhoneCompact || showTrackpadOnPhone)
    val sidebarWidthDp = if (isDockedSoft) {
        val baseW = if (isPhoneCompact) dockedSidebarWidthDp.coerceAtMost(76) else dockedSidebarWidthDp
        baseW.coerceIn(AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP, (totalW * 0.24f).toInt().coerceAtLeast(AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP))
    } else 46
    val trackpadWidthDp = if (showTrackpad) {
        val maxTrackpad = (totalW - sidebarWidthDp - 190).coerceAtLeast(AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP)
        dockedTrackpadWidthDp.coerceIn(AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP, maxTrackpad)
    } else 0

    val columns = if (overrideWidthDp != null) {
        val gridW = (overrideWidthDp - sidebarWidthDp - trackpadWidthDp - 16).coerceAtLeast(180)
        if (isKaomojiTab || hasWideCustomItems) {
            if (isPhoneCompact) 2 else (gridW / 112).coerceIn(3, 6)
        } else if (isPhoneCompact) {
            4
        } else {
            (gridW / 58).coerceIn(4, 12)
        }
    } else {
        computeSymbolColumns(
            widthDp = state.overlayWidthDp,
            activeTabIndex = state.activeTabIndex,
            isQueryEmpty = state.query.isEmpty()
        )
    }
    val sidebarState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val effectiveSelectedIdx = (if (isDockedSoft) highlightedIndex else state.selectedIndex)
        .coerceIn(0, (items.size - 1).coerceAtLeast(0))

    LaunchedEffect(items, effectiveSelectedIdx) {
        onHighlightedEntryChanged(items.getOrNull(effectiveSelectedIdx))
    }

    LaunchedEffect(state.activeGroupKey, state.query.isEmpty(), visibleGroups) {
        val displayIdx = visibleGroups.indexOfFirst { it.key == state.activeGroupKey }
        if (state.query.isEmpty() && displayIdx >= 0) {
            val visibleInfo = sidebarState.layoutInfo.visibleItemsInfo
            val targetItem = visibleInfo.firstOrNull { it.index == displayIdx }
            val viewportEnd = sidebarState.layoutInfo.viewportEndOffset
            if (targetItem == null || targetItem.offset < 0 || targetItem.offset + targetItem.size > viewportEnd) {
                sidebarState.animateScrollToItem(displayIdx)
            }
        }
    }

    LaunchedEffect(state.activeGroupKey, state.query, kaomojiSubIdx, emojiSubIdx, genericSubIdx) {
        if (!isDockedSoft && state.selectedIndex in items.indices) {
            gridState.scrollToItem(state.selectedIndex)
        } else if (isDockedSoft) {
            gridState.scrollToItem(0)
            onHighlightIndexChanged(0)
        } else {
            gridState.scrollToItem(0)
        }
    }

    val categorySidebar: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .width(sidebarWidthDp.dp)
                .fillMaxHeight()
                .background(
                    palette?.fnBg?.copy(alpha = 0.55f)
                        ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                )
                .padding(horizontal = if (isDockedSoft) 4.dp else 4.dp, vertical = if (isDockedSoft) 2.dp else 5.dp),
            verticalArrangement = Arrangement.spacedBy(if (isDockedSoft) 5.dp else 3.dp)
        ) {
            LazyColumn(
                state = sidebarState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(if (isDockedSoft) 4.dp else 3.dp)
            ) {
                items(visibleGroups, key = { it.key }) { group ->
                    val isActive = state.query.isEmpty() && state.activeGroupKey == group.key
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(if (isDockedSoft) 8.dp else 6.dp))
                            .background(
                                if (isActive) (palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                else Color.Transparent
                            )
                            .clickable {
                                callbacks.onSelectSymbolGroup(group.key)
                            }
                            .padding(
                                vertical = if (isDockedSoft) 9.dp else 5.dp,
                                horizontal = if (isDockedSoft) 4.dp else 2.dp
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = group.panelLabel,
                            fontSize = if (isDockedSoft) 13.5.sp else 10.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isActive) (palette?.accentText ?: MaterialTheme.colorScheme.primary)
                            else (palette?.keyText?.copy(alpha = 0.78f) ?: MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    }
                }
            }

            // Fig 5 style bottom-left sidebar controls: Lock + Return pinned right in the `符` key slot!
            if (isDockedSoft && palette != null) {
                val cornerShape = RoundedCornerShape(palette.keyCornerDp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((dockedKeyHeight * 0.76f).coerceIn(34.dp, 44.dp))
                        .clip(cornerShape)
                        .background(if (state.symbolPanelLocked) palette.enterBg else palette.keyBg)
                        .clickable(onClick = callbacks.onToggleSymbolLock),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (state.symbolPanelLocked) "已锁" else "锁定",
                        fontSize = 12.sp,
                        fontWeight = if (state.symbolPanelLocked) FontWeight.Bold else FontWeight.Medium,
                        color = if (state.symbolPanelLocked) palette.enterText else palette.keyText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(dockedKeyHeight)
                        .clip(cornerShape)
                        .background(palette.fnBg)
                        .border(0.6.dp, palette.borderColor, cornerShape)
                        .clickable(onClick = callbacks.onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "返回",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.keyText,
                        maxLines = 1,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }

    val trackpadSidebar: @Composable () -> Unit = {
        if (isDockedSoft && palette != null) {
            ThumbSymbolTrackpad(
                widthDp = trackpadWidthDp,
                items = items,
                columns = columns,
                gridState = gridState,
                palette = palette,
                releaseToCommit = releaseToCommit,
                highlightedIndex = effectiveSelectedIdx,
                pinnedSymbols = state.pinnedSymbols,
                isEditMode = isEditMode,
                editTargetLocked = editTargetLocked,
                onHighlightIndexChanged = onHighlightIndexChanged,
                onCommitSymbol = callbacks.onSelectSymbol,
                onLockEditTarget = onLockEditTarget,
                onUnlockEditTarget = onUnlockEditTarget,
                onPinEntry = { entry -> callbacks.onTogglePinSymbol(entry.symbol) },
                onEditEntry = { entry ->
                    onExitEditMode()
                    callbacks.onEditSymbolEntry(entry)
                },
                onCopyEntry = { entry -> callbacks.onCopySymbol(entry.symbol) },
                onNewEntry = {
                    onExitEditMode()
                    callbacks.onNewSymbolEntry(state.activeTabIndex)
                },
                onDeleteEntry = { entry ->
                    callbacks.onDeleteSymbolEntry(entry)
                    onUnlockEditTarget()
                },
                onCancelEdit = onExitEditMode
            )
        }
    }

    val symDividerColor = palette?.borderColor ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Row(modifier = Modifier.fillMaxSize()) {
        if (showTrackpad) {
            if (trackpadSameSideAsTabs) {
                if (trackpadOnLeft) {
                    categorySidebar()
                    VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                    trackpadSidebar()
                    VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                }
            } else if (trackpadOnLeft) {
                trackpadSidebar()
                VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
            } else {
                categorySidebar()
                VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
            }
        } else {
            categorySidebar()
            VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
        }

        // Center / Main grid area (with optional compact kaomoji sub-tabs + phone edit action strip)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            if (isEmojiTab) {
                val activeBg = palette?.enterBg ?: MaterialTheme.colorScheme.primary
                val activeText = palette?.enterText ?: MaterialTheme.colorScheme.onPrimary
                val idleBg = palette?.fnBg?.copy(alpha = 0.7f) ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                val idleText = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    itemsIndexed(emojiSubTabs) { sIdx, (label, _) ->
                        val active = emojiSubIdx == sIdx
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) activeText else idleText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) activeBg else idleBg)
                                .clickable {
                                    emojiSubIdx = sIdx
                                    onHighlightIndexChanged(0)
                                }
                                .padding(horizontal = 8.dp, vertical = 3.5.dp)
                        )
                    }
                }
            } else if (isKaomojiTab && isDockedSoft && palette != null) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    itemsIndexed(kaomojiSubTabs) { sIdx, label ->
                        val active = kaomojiSubIdx == sIdx
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) palette.enterText else palette.subText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) palette.enterBg else palette.fnBg.copy(alpha = 0.7f))
                                .clickable {
                                    kaomojiSubIdx = sIdx
                                    onHighlightIndexChanged(0)
                                }
                                .padding(horizontal = 8.dp, vertical = 3.5.dp)
                        )
                    }
                }
            } else if (genericSubTabs.isNotEmpty()) {
                val activeBg = palette?.enterBg ?: MaterialTheme.colorScheme.primary
                val activeText = palette?.enterText ?: MaterialTheme.colorScheme.onPrimary
                val idleBg = palette?.fnBg?.copy(alpha = 0.7f) ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                val idleText = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    itemsIndexed(genericSubTabs) { sIdx, label ->
                        val active = genericSubIdx == sIdx
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) activeText else idleText,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) activeBg else idleBg)
                                .clickable {
                                    genericSubIdx = sIdx
                                    onHighlightIndexChanged(0)
                                }
                                .padding(horizontal = 8.dp, vertical = 3.5.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            if (items.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.chisa_mascot_sleep),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(if (isDockedSoft) 48.dp else 40.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Text(
                            text = if (isKaomojiTab && kaomojiSubIdx == 7) "暂无自定义颜文字，点右上角「编辑」可新增" else "没有匹配的符号、假名或拆字",
                            fontSize = 12.sp,
                            color = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = if (isPhoneCompact) 5.dp else 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (isPhoneCompact) 5.dp else 3.5.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isPhoneCompact) 5.dp else 3.5.dp)
                ) {
                    gridItemsIndexed(items) { index, entry ->
                        val isSelected = index == effectiveSelectedIdx
                        val isPinned = entry.symbol in state.pinnedSymbols
                        val subLabel = entry.name.substringAfter('·', entry.name)
                        val tileMainColor = palette?.keyText ?: MaterialTheme.colorScheme.onSurface
                        val tileSubColor = palette?.subText ?: MaterialTheme.colorScheme.onSurfaceVariant
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(if (isPhoneCompact) 8.dp else 6.dp))
                                .background(
                                    when {
                                        isSelected -> palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        isPinned -> (palette?.accentBg ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)).copy(alpha = 0.55f)
                                        else -> palette?.keyBg ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                    }
                                )
                                .border(
                                    width = if (isSelected || isPinned) 1.dp else 0.5.dp,
                                    color = when {
                                        isSelected -> palette?.enterBg ?: MaterialTheme.colorScheme.primary
                                        isPinned -> (palette?.enterBg ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.55f)
                                        else -> palette?.borderColor ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    },
                                    shape = RoundedCornerShape(if (isPhoneCompact) 8.dp else 6.dp)
                                )
                                .combinedClickable(
                                    onClick = {
                                        if (isEditMode) {
                                            onHighlightIndexChanged(index)
                                            onLockEditTarget()
                                        } else {
                                            callbacks.onSelectSymbol(entry.symbol)
                                        }
                                    },
                                    onLongClick = {
                                        if (isEditMode) {
                                            onHighlightIndexChanged(index)
                                            onLockEditTarget()
                                        } else {
                                            callbacks.onTogglePinSymbol(entry.symbol)
                                        }
                                    }
                                )
                        ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    vertical = when {
                                        isPhoneCompact && entry.category == SymbolRepository.CAT_KAOMOJI -> 7.dp
                                        isPhoneCompact -> 8.dp
                                        entry.category == SymbolRepository.CAT_KAOMOJI -> 3.dp
                                        else -> 2.5.dp
                                    },
                                    horizontal = if (entry.category == SymbolRepository.CAT_KAOMOJI) 4.dp else 3.dp
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            when {
                                entry.symbol.contains('\n') -> {
                                    Text(
                                        text = entry.name,
                                        fontSize = if (isPhoneCompact) 13.sp else 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileMainColor
                                    )
                                    Text(
                                        text = "多行字符画",
                                        fontSize = if (isPhoneCompact) 9.5.sp else 8.sp,
                                        maxLines = 1,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = palette?.accentText ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                    )
                                }
                                entry.category == SymbolRepository.CAT_KAOMOJI || hasWideCustomItems -> {
                                    Text(
                                        text = entry.symbol,
                                        fontSize = if (isPhoneCompact) 14.sp else 11.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileMainColor
                                    )
                                    if (entry.name != entry.symbol) {
                                        Text(
                                            text = entry.name,
                                            fontSize = if (isPhoneCompact) 9.5.sp else 8.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = tileSubColor
                                        )
                                    }
                                }
                                entry.category == SymbolRepository.CAT_EMOJI -> {
                                    Text(
                                        text = entry.symbol,
                                        fontSize = if (isPhoneCompact) 22.sp else 16.sp,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileMainColor
                                    )
                                    Text(
                                        text = entry.name,
                                        fontSize = if (isPhoneCompact) 9.5.sp else 8.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileSubColor
                                    )
                                }
                                else -> {
                                    Text(
                                        text = entry.symbol,
                                        fontSize = if (isPhoneCompact) 19.sp else 13.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                        color = tileMainColor
                                    )
                                    if (entry.pinyin.isNotEmpty()) {
                                        Text(
                                            text = entry.pinyin,
                                            fontSize = if (isPhoneCompact) 9.5.sp else 8.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = palette?.accentText ?: MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = subLabel,
                                            fontSize = if (isPhoneCompact) 9.sp else 8.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = tileSubColor
                                        )
                                    } else {
                                        Text(
                                            text = entry.name,
                                            fontSize = if (isPhoneCompact) 9.5.sp else 8.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                            color = tileSubColor
                                        )
                                    }
                                }
                            }
                        }
                        if (isPinned) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(palette?.enterBg ?: MaterialTheme.colorScheme.primary)
                            )
                        }
                        }
                    }
                }
            }
            } // end Box

            // Compact phone without trackpad: show 6-button Edit Action Strip at the bottom in edit mode
            if (!showTrackpad && isEditMode && isDockedSoft && palette != null) {
                val targetEntry = items.getOrNull(effectiveSelectedIdx)
                val targetPinned = targetEntry != null && targetEntry.symbol in state.pinnedSymbols
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.fnBg.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DockedClipActionChip(
                        label = if (targetPinned) "取顶" else "置顶",
                        bg = palette.keyBg,
                        fg = palette.keyText,
                        bold = false,
                        modifier = Modifier.weight(1f)
                    ) { if (targetEntry != null) callbacks.onTogglePinSymbol(targetEntry.symbol) }
                    DockedClipActionChip(
                        label = "编辑",
                        bg = palette.enterBg,
                        fg = palette.enterText,
                        bold = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (targetEntry != null) {
                            onExitEditMode()
                            callbacks.onEditSymbolEntry(targetEntry)
                        }
                    }
                    DockedClipActionChip(
                        label = "复制",
                        bg = palette.keyBg,
                        fg = palette.keyText,
                        bold = false,
                        modifier = Modifier.weight(1f)
                    ) { if (targetEntry != null) callbacks.onCopySymbol(targetEntry.symbol) }
                    DockedClipActionChip(
                        label = "新增",
                        bg = palette.accentBg,
                        fg = palette.accentText,
                        bold = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        onExitEditMode()
                        callbacks.onNewSymbolEntry(state.activeTabIndex)
                    }
                    DockedClipActionChip(
                        label = "删除",
                        bg = palette.dangerBg,
                        fg = palette.dangerText,
                        bold = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (targetEntry != null) callbacks.onDeleteSymbolEntry(targetEntry)
                    }
                    DockedClipActionChip(
                        label = "取消",
                        bg = palette.fnBg,
                        fg = palette.subText,
                        bold = false,
                        modifier = Modifier.weight(1f)
                    ) { onExitEditMode() }
                }
            }
        } // end Column

        if (showTrackpad) {
            if (trackpadSameSideAsTabs) {
                if (!trackpadOnLeft) {
                    VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                    trackpadSidebar()
                    VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                    categorySidebar()
                }
            } else {
                VerticalDivider(thickness = 0.5.dp, color = symDividerColor)
                if (trackpadOnLeft) {
                    categorySidebar()
                } else {
                    trackpadSidebar()
                }
            }
        }
    }
}

private fun matchesKaomojiGroup(entry: SymbolEntry, keywords: List<String>): Boolean {
    val nameLower = entry.name.lowercase()
    return keywords.any { kw ->
        nameLower.contains(kw) || entry.aliases.any { it.lowercase().contains(kw) }
    }
}


@Composable
internal fun FastScrollStrip(
    label: String,
    active: Boolean,
    palette: ResolvedKeyboardPalette,
    onStepScroll: () -> Unit,
    onHoldTick: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var pressed by remember { mutableStateOf(false) }
    val latestStep by rememberUpdatedState(onStepScroll)
    val latestHold by rememberUpdatedState(onHoldTick)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (pressed || active) palette.accentBg else palette.pillBg)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        pressed = true
                        SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                        var held = false
                        val job = scope.launch {
                            delay(220L)
                            held = true
                            while (pressed) {
                                latestHold()
                                delay(50L)
                            }
                        }
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed) break
                        }
                        job.cancel()
                        pressed = false
                        if (!held) {
                            latestStep()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = if (pressed || active) palette.accentText else palette.subText,
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}
