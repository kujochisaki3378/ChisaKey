package com.padkeyext.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.prefs.InputLanguage

/**
 * Optional dedicated pinned pinyin row displayed above the candidate strip (independent per orientation).
 * Extracted from [ImeSoftKeyboard] to keep the root composable concise and easy to follow.
 */
@Composable
internal fun SoftPinnedPinyinRow(
    state: SoftKeyboardComposingState,
    palette: ResolvedKeyboardPalette,
    shuangpinScheme: ShuangpinScheme,
    shuangpinDisplayRawKeys: Boolean,
    isGlidingCursor: Boolean,
    onSetComposingCursor: (Int) -> Unit
) {
    val rawDisplay = state.composingDisplay.ifEmpty { state.composingRaw }
    val isJapanese = state.inputLanguage == InputLanguage.JAPANESE
    val caretOffset = SmartInputHelper.mapRawCursorToDisplayIndex(
        display = rawDisplay,
        rawCursor = state.composingCursor,
        rawInput = state.composingRaw,
        shuangpinScheme = shuangpinScheme,
        shuangpinShowRawKeys = shuangpinDisplayRawKeys,
        isJapanese = isJapanese
    ).coerceIn(0, rawDisplay.length)
    val delStartRaw = (state.composingCursor - state.composingSwipeDeleteCount).coerceAtLeast(0)
    val delStartDisp = if (state.composingSwipeDeleteCount > 0) {
        SmartInputHelper.mapRawCursorToDisplayIndex(
            display = rawDisplay,
            rawCursor = delStartRaw,
            rawInput = state.composingRaw,
            shuangpinScheme = shuangpinScheme,
            shuangpinShowRawKeys = shuangpinDisplayRawKeys,
            isJapanese = isJapanese
        ).coerceIn(0, caretOffset)
    } else -1
    var pinnedPinyinEditing by remember(state.composingRaw.isEmpty()) { mutableStateOf(false) }
    val isSwipeDelPinyin = state.composingSwipeDeleteCount > 0
    val isEditingPinned = pinnedPinyinEditing || isGlidingCursor || isSwipeDelPinyin || state.composingCursor < state.composingRaw.length
    val pinnedShape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isEditingPinned) 44.dp else 34.dp)
            .clip(pinnedShape)
            .background(
                when {
                    isSwipeDelPinyin -> palette.dangerBg.copy(alpha = 0.45f)
                    isEditingPinned -> palette.accentBg.copy(alpha = 0.55f)
                    else -> palette.fnBg.copy(alpha = 0.62f)
                }
            )
            .then(
                if (isEditingPinned) {
                    Modifier.border(1.2.dp, if (isSwipeDelPinyin) palette.dangerText else palette.enterBg, pinnedShape)
                } else Modifier
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (state.preEditCommittedText.isNotEmpty()) {
            Text(
                text = state.preEditCommittedText,
                fontSize = if (isEditingPinned) 25.sp else 19.sp,
                fontWeight = FontWeight.Medium,
                color = palette.keyText,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        }
        BlinkingComposingText(
            rawDisplay = rawDisplay,
            composingRawLength = state.composingRaw.length,
            caretOffset = caretOffset,
            fontSize = if (isEditingPinned) 25.sp else 19.sp,
            letterSpacing = if (isEditingPinned) 3.2.sp else 1.2.sp,
            textColor = palette.accentText,
            caretColor = palette.enterBg,
            deleteHighlightStartDisplay = delStartDisp,
            deleteHighlightEndDisplay = if (isSwipeDelPinyin) caretOffset else -1,
            dangerBg = palette.dangerBg,
            dangerText = palette.dangerText,
            touchPadHorizontal = 8.dp,
            composingRaw = state.composingRaw,
            shuangpinScheme = shuangpinScheme,
            shuangpinShowRawKeys = shuangpinDisplayRawKeys,
            isJapanese = isJapanese,
            modifier = Modifier.fillMaxHeight(),
            onSetComposingCursor = { pos ->
                pinnedPinyinEditing = pos < state.composingRaw.length
                onSetComposingCursor(pos)
            }
        )
        // Full trailing blank area clickable to jump cursor straight back to end of pinyin
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clickable {
                    pinnedPinyinEditing = false
                    onSetComposingCursor(state.composingRaw.length)
                },
            contentAlignment = Alignment.CenterEnd
        ) {
            when {
                isSwipeDelPinyin -> Text(
                    text = "松手删 ${state.composingSwipeDeleteCount} 字 · 右滑微调",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.dangerText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                isGlidingCursor -> Text(
                    text = "◀▶ 滑移中",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accentText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                state.composingCursor < state.composingRaw.length -> Text(
                    text = "点此回末尾 ⇥",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.accentText.copy(alpha = 0.88f),
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                state.composingHint.isNotEmpty() -> Text(
                    text = "→${state.composingHint}",
                    fontSize = 11.5.sp,
                    color = palette.subText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                state.cloudStatusHint.isNotEmpty() -> Text(
                    text = "☁ ${state.cloudStatusHint}",
                    fontSize = 11.sp,
                    color = palette.dangerText,
                    maxLines = 1,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}
