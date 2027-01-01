package com.padkeyext.ui

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.SymbolGroupDescriptor
import com.padkeyext.data.symbol.SymbolGroupKey
import com.padkeyext.data.symbol.SymbolGroupModel
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind

/**
 * SYMBOLS tab (Scheme B Unified Model):
 * 1) Unified Symbol Groups Overview (panel order drag-only with right-side ☰ handle,
 *    show/hide per group, candidate direct-suggest toggle, V-mode prefix badges)
 * 2) Unified Group Content & V-Mode Editor (颜文字 vy / Emoji vb / 直出符号 vf / custom v<prefix>)
 * 3) Symbol Panel Layout & Micro-Trackpad
 */
@Composable
fun SettingsSymbolsSection(
    settings: PadKeySettings,
    @Suppress("UNUSED_PARAMETER") database: AppDatabase
) {
    val config = LocalConfiguration.current
    val view = LocalView.current
    var editingLandscape by remember { mutableStateOf(config.orientation == Configuration.ORIENTATION_LANDSCAPE) }
    val activeProfile = settings.softProfile(editingLandscape)
    val isPhoneDevice = config.smallestScreenWidthDp < 600
    val showTrackpadOptions = editingLandscape || !isPhoneDevice || settings.symbolShowTrackpadOnPhone

    val customLexiconStore = remember { com.padkeyext.AppContainer.current.customLexiconStore }
    val customGroups by customLexiconStore.customVGroups.collectAsState()
    val allDescriptors = remember(settings.symbolGroupOrder, settings.symbolCategoryOrder, customGroups) {
        SymbolGroupModel.resolveAllDescriptors(
            orderKeys = settings.symbolGroupOrder,
            legacyIntOrder = settings.symbolCategoryOrder,
            customGroups = customGroups
        )
    }

    var selectedContentGroupKey by remember {
        mutableStateOf(SymbolGroupKey.builtIn(SymbolRepository.CAT_KAOMOJI))
    }
    var showCreateGroupDialog by remember { mutableStateOf(false) }

    var previewOrder by remember { mutableStateOf(allDescriptors) }
    var draggingGroupKey by remember { mutableStateOf<Any?>(null) }
    var expandedOrderList by remember { mutableStateOf(true) }

    LaunchedEffect(allDescriptors, draggingGroupKey) {
        if (draggingGroupKey == null) {
            previewOrder = allDescriptors
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ──────────────────── 1. 符号分组总览（顺序 · 显隐 · 联想 · V 模式） ────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "符号分组总览（面板顺序 · 显隐 · 联想 · V 模式）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "每个分组同时对应符号面板左侧分类、V 模式前缀与拼音联想权限；自定义分组会独立出现在符号面板左侧栏。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Master switches
                SettingSwitchRow(
                    title = "候选栏符号与颜文字联想总开关",
                    subtitle = "打 alpha/du/qidai 等拼音时靠后推荐；长按候选可直接「降频 / 屏蔽 / 改触发词」",
                    checked = settings.enableDirectSymbolSuggest,
                    onCheckedChange = { AppPrefs.setEnableDirectSymbolSuggest(it) }
                )
                SettingSwitchRow(
                    title = "拼音联想 Emoji",
                    subtitle = "打情绪或物品词时靠后附带表情",
                    checked = settings.enablePinyinEmoji,
                    onCheckedChange = { AppPrefs.setEnablePinyinEmoji(it) }
                )
                SettingSwitchRow(
                    title = "化学式与化合物快速输入（vc）",
                    subtitle = "打 liusuan/eryanghuatan 等拼音顺带出 H₂SO₄/CO₂；随时打 vc 进入万能化学式",
                    checked = settings.enableChemPinyinSuggest,
                    onCheckedChange = { AppPrefs.setEnableChemPinyinSuggest(it) }
                )
                if (settings.blockedSuggestSymbols.isNotEmpty() || settings.demotedSuggestSymbols.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "已屏蔽 ${settings.blockedSuggestSymbols.size} 个 · 已降频 ${settings.demotedSuggestSymbols.size} 个",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        TextButton(onClick = { AppPrefs.resetSymbolSuggestAdjustments() }) {
                            Text("全部恢复")
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp)

                // Header + live preview strip of visible panel groups
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expandedOrderList = !expandedOrderList },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "左侧分类预览（按住右侧 ☰ 拖动排序）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (expandedOrderList) "收起 ▴" else "展开 ▾",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                val visiblePreview = previewOrder.filter { !it.canHide || it.key !in settings.hiddenSymbolGroups }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    visiblePreview.forEachIndexed { idx, group ->
                        val isActive = group.key == draggingGroupKey
                        val chipBg by animateColorAsState(
                            targetValue = if (isActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            label = "grpPreviewBg"
                        )
                        val chipFg by animateColorAsState(
                            targetValue = if (isActive) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            label = "grpPreviewFg"
                        )
                        Surface(shape = RoundedCornerShape(999.dp), color = chipBg) {
                            Text(
                                text = buildString {
                                    append(idx + 1).append(". ").append(group.panelLabel)
                                    if (!group.vPrefix.isNullOrEmpty()) append("·").append(group.vPrefix)
                                },
                                fontSize = 11.sp,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                color = chipFg,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = expandedOrderList) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "点名称可跳转编辑内容 · 拖拽仅响应右侧 ☰",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(onClick = { showCreateGroupDialog = true }) {
                                    Text("+ 分组")
                                }
                                TextButton(onClick = {
                                    AppPrefs.resetSymbolGroupOrder()
                                    SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                                }) {
                                    Text("恢复默认")
                                }
                            }
                        }

                        DragReorderColumn(
                            items = allDescriptors,
                            keySelector = { it.key },
                            onDraggingKeyChanged = { draggingGroupKey = it },
                            onOrderPreviewChanged = { previewOrder = it },
                            onCommitOrder = { committed ->
                                AppPrefs.setSymbolGroupOrder(committed.map { it.key })
                            },
                            rowHeight = 50.dp,
                            rowGap = 6.dp
                        ) { idx, group: SymbolGroupDescriptor, isDragging, isHighlighted ->
                            val isVisible = !group.canHide || group.key !in settings.hiddenSymbolGroups
                            val customRecord = group.customPrefix?.let { p -> customGroups.firstOrNull { it.prefix == p } }
                            val suggestEnabled = when {
                                group.builtInCatId != null -> group.builtInCatId !in settings.disabledSymbolSuggestCategories
                                customRecord != null -> customRecord.allowDirectSuggest
                                else -> false
                            }

                            // Rank / Hidden pill
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        when {
                                            isDragging || isHighlighted -> MaterialTheme.colorScheme.primary
                                            !isVisible -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                                        }
                                    )
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isVisible) "${idx + 1}" else "隐",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDragging || isHighlighted) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }

                            // Name + optional V-mode prefix badge
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .then(
                                        if (group.isEditableContentGroup) {
                                            Modifier.clickable { selectedContentGroupKey = group.key }
                                        } else Modifier
                                    )
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = group.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isDragging || isHighlighted) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isVisible) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                    }
                                )
                                if (!group.vPrefix.isNullOrEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = if (group.customPrefix != null) {
                                            MaterialTheme.colorScheme.tertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)
                                        }
                                    ) {
                                        Text(
                                            text = group.vPrefix,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (group.customPrefix != null) {
                                                MaterialTheme.colorScheme.onTertiaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            },
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }

                            // Direct suggest toggle pill
                            if (group.supportsDirectSuggest) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (suggestEnabled) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                    },
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .clickable {
                                            if (group.builtInCatId != null) {
                                                AppPrefs.toggleSymbolSuggestCategory(group.builtInCatId)
                                            } else if (group.customPrefix != null) {
                                                customLexiconStore.setVGroupAllowDirectSuggest(group.customPrefix, !suggestEnabled)
                                            }
                                        }
                                ) {
                                    Text(
                                        text = "联想",
                                        fontSize = 11.sp,
                                        fontWeight = if (suggestEnabled) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (suggestEnabled) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                        },
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            // Panel visibility toggle pill
                            if (group.canHide) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isVisible) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                    },
                                    modifier = Modifier.clickable {
                                        AppPrefs.toggleSymbolGroupVisible(group.key)
                                    }
                                ) {
                                    Text(
                                        text = if (isVisible) "显" else "隐",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isVisible) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                        },
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ──────────────────── 2. Emoji 与符号扩展包（按需下载） ────────────────────
        SettingsSymbolPacksCard()

        // ──────────────────── 3. 分组内容与 V 模式管理（统一 4 字段） ────────────────────
        SettingsSymbolGroupContentCard(
            selectedGroupKey = selectedContentGroupKey,
            onSelectGroupKey = { selectedContentGroupKey = it },
            onRequestCreateGroup = { showCreateGroupDialog = true },
            onGroupDeleted = { deletedKey ->
                if (selectedContentGroupKey == deletedKey) {
                    selectedContentGroupKey = SymbolGroupKey.builtIn(SymbolRepository.CAT_KAOMOJI)
                }
                AppPrefs.setSymbolGroupVisible(deletedKey, visible = true)
            }
        )

        // ──────────────────── 3. 符号面板布局与微触控 ────────────────────
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "符号面板布局与微触控",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = !editingLandscape,
                            onClick = { editingLandscape = false },
                            label = { Text("竖屏") }
                        )
                        FilterChip(
                            selected = editingLandscape,
                            onClick = { editingLandscape = true },
                            label = { Text("横屏") }
                        )
                    }
                }

                Text(
                    text = "符号分类栏与 2D 拇指触控区的布局；下方开关与滑杆作用于${if (editingLandscape) "横屏" else "竖屏"}配置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${if (editingLandscape) "横屏" else "竖屏"}符号分类选项卡宽度",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${activeProfile.symbolSidebarWidthDp} dp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = activeProfile.symbolSidebarWidthDp.toFloat(),
                        onValueChange = { AppPrefs.setSymbolSidebarWidthDp(editingLandscape, it.toInt()) },
                        valueRange = AppPrefs.MIN_SYMBOL_SIDEBAR_WIDTH_DP.toFloat()..AppPrefs.MAX_SYMBOL_SIDEBAR_WIDTH_DP.toFloat()
                    )
                }

                if (isPhoneDevice || !editingLandscape) {
                    SettingSwitchRow(
                        title = "手机窄屏显示符号微触控区（横竖屏共用）",
                        subtitle = "默认关闭以释放手机全宽大符号网格；如需在手机上使用微触控可手动开启",
                        checked = settings.symbolShowTrackpadOnPhone,
                        onCheckedChange = { AppPrefs.setSymbolShowTrackpadOnPhone(it) }
                    )
                }

                AnimatedVisibility(visible = showTrackpadOptions) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingSwitchRow(
                            title = "符号触控区：松手即上屏（关闭则为滑停+轻点上屏）",
                            subtitle = "开启：小框内滑选并松手直接输出（上拖到取消条可撤回）；关闭：滑停后轻点或点「上屏」输出",
                            checked = activeProfile.symbolTrackpadReleaseToCommit,
                            onCheckedChange = { AppPrefs.setSymbolTrackpadReleaseToCommit(editingLandscape, it) }
                        )
                        SettingSwitchRow(
                            title = "符号面板：拇指触控区与分类栏同侧并排（横竖屏共用）",
                            subtitle = "开启：[分类 | 微触控 | 网格]（同侧单手操作）；关闭：分类与微触控分置两侧",
                            checked = settings.symbolTrackpadSameSideAsTabs,
                            onCheckedChange = { AppPrefs.setSymbolTrackpadSameSideAsTabs(it) }
                        )
                        SettingSwitchRow(
                            title = "符号面板：拇指触控区靠左（同侧或对侧均生效）",
                            subtitle = "控制触控区位于左侧或右侧；开启同侧模式时分类栏随触控区一起靠左/靠右",
                            checked = activeProfile.symbolTrackpadOnLeft,
                            onCheckedChange = { AppPrefs.setSymbolTrackpadOnLeft(editingLandscape, it) }
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${if (editingLandscape) "横屏" else "竖屏"}符号拇指触控区宽度",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${activeProfile.symbolTrackpadWidthDp} dp",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = activeProfile.symbolTrackpadWidthDp.toFloat(),
                                onValueChange = { AppPrefs.setSymbolTrackpadWidthDp(editingLandscape, it.toInt()) },
                                valueRange = AppPrefs.MIN_SYMBOL_TRACKPAD_WIDTH_DP.toFloat()..AppPrefs.MAX_SYMBOL_TRACKPAD_WIDTH_DP.toFloat()
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateGroupDialog) {
        var newPrefix by remember { mutableStateOf("") }
        var newTitle by remember { mutableStateOf("") }
        var newAllowSuggest by remember { mutableStateOf(true) }
        var errorMsg by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showCreateGroupDialog = false },
            title = { Text("新建自定义符号分组") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "创建后会独立出现在符号面板左侧栏，同时绑定 v<前缀> 快速检索。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("分组名称（如 常用语 / 公式）") }
                    )
                    OutlinedTextField(
                        value = newPrefix,
                        onValueChange = {
                            newPrefix = it
                            errorMsg = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        prefix = { Text("v") },
                        label = { Text("V 模式前缀（英文字母或数字，如 m / tex）") }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("允许候选栏拼音直出", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = newAllowSuggest, onCheckedChange = { newAllowSuggest = it })
                    }
                    if (errorMsg.isNotEmpty()) {
                        Text(errorMsg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val norm = CustomLexiconStore.normalizeVPrefix(newPrefix)
                    if (norm.isEmpty()) {
                        errorMsg = "请输入英文字母或数字前缀"
                    } else {
                        customLexiconStore.upsertVGroup(norm, newTitle, allowDirectSuggest = newAllowSuggest)
                        selectedContentGroupKey = SymbolGroupKey.custom(norm)
                        showCreateGroupDialog = false
                    }
                }) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateGroupDialog = false }) { Text("取消") }
            }
        )
    }
}
