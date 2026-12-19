package com.padkeyext.model

import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.symbol.SymbolEntry
import com.padkeyext.data.symbol.SymbolGroupKey
import com.padkeyext.data.symbol.SymbolRepository

enum class PanelMode {
    NONE,
    CLIPBOARD,
    SYMBOL
}

data class ClipPreviewItem(
    val id: Long,
    val text: String,
    val isPinned: Boolean = false,
    val useCount: Int = 0,
    val queueOrder: Int = 0,
    val timestampLabel: String = "刚刚"
)

data class OverlayUiState(
    val mode: PanelMode = PanelMode.NONE,
    val query: String = "",
    val selectedIndex: Int = 0,
    val clipboardTabIndex: Int = 0,
    val activeTabIndex: Int = 0,
    val activeGroupKey: String = SymbolGroupKey.builtIn(SymbolRepository.CAT_FREQUENT),
    val clipboardItems: List<ClipPreviewItem> = emptyList(),
    val symbolCategories: List<String> = SymbolRepository.categories,
    val symbolItems: List<SymbolEntry> = emptyList(),
    val pasteQueueCount: Int = 0,
    val clipboardHotkeyLabel: String = "Alt + V",
    val symbolHotkeyLabel: String = "Alt + S",
    val overlayWidthDp: Int = AppPrefs.DEFAULT_OVERLAY_WIDTH_DP,
    val overlayHeightDp: Int = AppPrefs.DEFAULT_OVERLAY_HEIGHT_DP,
    val symbolPanelLocked: Boolean = false,
    val pinnedSymbols: Set<String> = emptySet(),
    val canUndoClipboardPaste: Boolean = false
)

fun formatRelativeTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val diffSec = ((nowMs - timestampMs).coerceAtLeast(0L)) / 1000L
    return when {
        diffSec < 60 -> "刚刚"
        diffSec < 3600 -> "${diffSec / 60}分钟前"
        diffSec < 86400 -> "${diffSec / 3600}小时前"
        else -> "${diffSec / 86400}天前"
    }
}
