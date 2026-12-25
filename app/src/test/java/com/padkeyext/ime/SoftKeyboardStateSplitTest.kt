package com.padkeyext.ime

import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.prefs.InputLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Verifies the high-frequency composing/candidate state split from the low-frequency keyboard
 * layout state so typing recomposes only top-bar/candidate slots and skips the main key grid.
 */
class SoftKeyboardStateSplitTest {

    @Test
    fun highFrequencyTypingUpdatesKeepLayoutStateEqual() {
        val base = ImeUiState(
            inputLanguage = InputLanguage.CHINESE,
            composingRaw = "",
            composingDisplay = "",
            candidates = emptyList(),
            pageIndex = 0,
            selectedCandidateIndex = 0
        )

        val typingStep1 = base.copy(
            composingRaw = "n",
            composingDisplay = "n",
            composingHint = "你",
            composingCursor = 1,
            candidates = listOf(ImeCandidate(text = "你", commitText = "你", consumedLength = 1)),
            selectedCandidateIndex = 0,
            pageIndex = 0,
            t9SyllableOptions = listOf("ni", "na")
        )

        val typingStep2 = typingStep1.copy(
            composingRaw = "nihao",
            composingDisplay = "ni'hao",
            composingHint = "你好",
            composingCursor = 5,
            composingSwipeDeleteCount = 1,
            candidates = listOf(
                ImeCandidate(text = "你好", commitText = "你好", consumedLength = 5),
                ImeCandidate(text = "拟好", commitText = "拟好", consumedLength = 5)
            ),
            selectedCandidateIndex = 1,
            pageIndex = 2,
            canUndoSoftDelete = true,
            canUndoClipboardPaste = true,
            hasActiveSoftSelection = true,
            recentClipSuggestion = "123456",
            recentClipKind = 1,
            t9LockedSyllables = listOf("ni"),
            preEditCommittedText = "我"
        )

        assertEquals(base.toSoftKeyboardLayoutState(), typingStep1.toSoftKeyboardLayoutState())
        assertEquals(typingStep1.toSoftKeyboardLayoutState(), typingStep2.toSoftKeyboardLayoutState())
        assertNotEquals(base.toSoftKeyboardComposingState(), typingStep1.toSoftKeyboardComposingState())
        assertNotEquals(typingStep1.toSoftKeyboardComposingState(), typingStep2.toSoftKeyboardComposingState())
    }

    @Test
    fun lowFrequencyLayoutOrSessionChangesUpdateLayoutState() {
        val base = ImeUiState()
        assertNotEquals(
            base.toSoftKeyboardLayoutState(),
            base.copy(inputLanguage = InputLanguage.ENGLISH).toSoftKeyboardLayoutState()
        )
        assertNotEquals(
            base.toSoftKeyboardLayoutState(),
            base.copy(softKeyboardSplitLandscape = !base.softKeyboardSplitLandscape).toSoftKeyboardLayoutState()
        )
        assertNotEquals(
            base.toSoftKeyboardLayoutState(),
            base.copy(softKeyboardHeightLevel = 2).toSoftKeyboardLayoutState()
        )
        assertNotEquals(
            base.toSoftKeyboardLayoutState(),
            base.copy(isSoft123Page = true).toSoftKeyboardLayoutState()
        )
        assertNotEquals(
            base.toSoftKeyboardLayoutState(),
            base.copy(englishAutoCapRequested = true).toSoftKeyboardLayoutState()
        )
        assertNotEquals(
            base.toSoftKeyboardLayoutState(),
            base.copy(isPasswordField = true).toSoftKeyboardLayoutState()
        )
    }
}
