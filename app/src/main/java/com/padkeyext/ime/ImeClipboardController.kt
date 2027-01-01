package com.padkeyext.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.widget.Toast
import com.padkeyext.data.db.ClipEntity
import com.padkeyext.data.db.ClipboardRepository
import com.padkeyext.data.input.SmartInputHelper
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.ui.ClipboardEditActivity
import com.padkeyext.model.ClipPreviewItem
import com.padkeyext.model.PanelMode
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * ImeClipboardController: extracted from PadKeyImeService (Wave 2 modularization).
 * All logic is delegated to the IME service receiver via `service.run { }`, preserving behavior 1:1.
 */
internal class ImeClipboardController(private val service: PadKeyImeService) {

    internal val pasteQueue = mutableListOf<ClipEntity>()

    internal var lastClipboardCommitText = ""

    internal val clearClipboardUndoRunnable = service.run {
        Runnable {
        clearClipboardPasteUndo()
    }
    }

    @Volatile
    internal var cachedClips: List<ClipEntity> = emptyList()

    @Volatile
    internal var suppressedSystemClipTexts: Set<String> = emptySet()

    internal val clearRecentClipRunnable = service.run {
        Runnable {
        _uiState.update { it.copy(recentClipSuggestion = null) }
    }
    }

    internal val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        captureLiveClipboardAsync(
            showTopBarSuggestion = true,
            fromClipChangedEvent = true
        )
    }

    private fun suppressDeletedSystemClips(deletedTexts: Collection<String>) = service.run {
        val nonBlank = deletedTexts.filter { it.isNotBlank() }.toSet()
        if (nonBlank.isEmpty()) return@run
        com.padkeyext.AppContainer.current.clipboardRepository.invalidateRecentSavedTexts(nonBlank)
        suppressedSystemClipTexts = (suppressedSystemClipTexts + nonBlank).toList().takeLast(16).toSet()
        val live = extractSafeClipboardText()
        if (live != null && live in nonBlank) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { clipboardManager.clearPrimaryClip() }
            }
        }
    }
    fun selectClipboardTab(tabIndex: Int) : Unit = service.run {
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

    fun buildFilteredClipItems(query: String, tabIndex: Int): List<ClipPreviewItem> = service.run {
        val queueOrderById = pasteQueue.mapIndexed { idx, entity -> entity.id to (idx + 1) }.toMap()
        ClipboardRepository.buildFilteredClipItems(
            cachedClips = cachedClips,
            query = query,
            tabIndex = tabIndex,
            pasteQueueOrderById = queueOrderById
        )
    }

    fun togglePinClipById(id: Long) : Unit = service.run {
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

    fun deleteClipById(id: Long) : Unit = service.run {
        val deletedText = cachedClips.firstOrNull { it.id == id }?.text
        cachedClips = cachedClips.filterNot { it.id == id }
        pasteQueue.removeAll { it.id == id }
        if (deletedText != null) {
            suppressDeletedSystemClips(listOf(deletedText))
            if (_uiState.value.recentClipSuggestion == deletedText) {
                clearRecentClipSuggestion()
            }
        }
        refreshClipboardUi()
        serviceScope.launch {
            database.clipDao().deleteById(id)
            refreshCachesFromDb()
        }
    }

    fun toggleQueueClipById(id: Long) : Unit = service.run {
        val existingIdx = pasteQueue.indexOfFirst { it.id == id }
        if (existingIdx >= 0) {
            pasteQueue.removeAt(existingIdx)
        } else {
            val entity = cachedClips.firstOrNull { it.id == id } ?: return
            pasteQueue.add(entity)
        }
        refreshClipboardUi()
    }

    fun pasteNextFromQueue() : Unit = service.run {
        val nextRaw = pasteQueue.removeFirstOrNull() ?: return
        val nextItem = cachedClips.firstOrNull { it.id == nextRaw.id } ?: nextRaw
        recordClipUsageAsync(nextItem.id)
        val remaining = pasteQueue.size
        markClipboardPasteUndoable(nextItem.text)
        service.softGesture.commitDirectText(nextItem.text)
        service.inlineLexicon.closePanel()
        val msg = if (remaining > 0) "顺序粘贴完成，队列剩余 $remaining 项 (Alt+Q 继续)" else "顺序队列已全部粘贴完毕"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    fun refreshClipboardUi() : Unit = service.run {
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

    fun copyTextToSystemClipboard(text: String, toastMsg: String) : Unit = service.run {
        if (text.isEmpty()) return
        try {
            com.padkeyext.AppContainer.current.clipboardRepository.recordInternalWrite(text)
            clipboardManager.setPrimaryClip(ClipData.newPlainText("ChisaKey", text))
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            com.padkeyext.AppContainer.current.clipboardRepository.clearInternalWriteRecord(text)
        }
    }

    fun markClipboardPasteUndoable(text: String) : Unit = service.run {
        val st = _uiState.value
        if (text.isEmpty() || st.inlineLexiconDraft != null || st.isNoLearningField) return
        lastClipboardCommitText = text
        _uiState.update { state ->
            state.copy(
                canUndoClipboardPaste = true,
                overlayState = state.overlayState.copy(canUndoClipboardPaste = true)
            )
        }
        mainHandler.removeCallbacks(clearClipboardUndoRunnable)
        mainHandler.postDelayed(clearClipboardUndoRunnable, 8_500L)
    }

    fun clearClipboardPasteUndo() : Unit = service.run {
        mainHandler.removeCallbacks(clearClipboardUndoRunnable)
        lastClipboardCommitText = ""
        val cur = _uiState.value
        if (cur.canUndoClipboardPaste || cur.overlayState.canUndoClipboardPaste) {
            _uiState.update { state ->
                state.copy(
                    canUndoClipboardPaste = false,
                    overlayState = state.overlayState.copy(canUndoClipboardPaste = false)
                )
            }
        }
    }

    fun handleUndoClipboardPaste() : Unit = service.run {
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
            clearClipboardPasteUndo()
            refreshClipboardUi()
            Toast.makeText(this, "已撤回上次输出", Toast.LENGTH_SHORT).show()
        } else if (normalizedBefore.endsWith(normalizedText)) {
            ic.deleteSurroundingText(normalizedText.length, 0)
            clearClipboardPasteUndo()
            refreshClipboardUi()
            Toast.makeText(this, "已撤回上次输出", Toast.LENGTH_SHORT).show()
        } else {
            // Never blindly delete mismatched host text when cursor moved or app switched!
            clearClipboardPasteUndo()
            refreshClipboardUi()
            Toast.makeText(this, "光标位置已变动，无法安全撤回上次输出", Toast.LENGTH_SHORT).show()
        }
    }

    fun handleBatchCommitClips(ids: List<Long>) : Unit = service.run {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        val chosen = _uiState.value.overlayState.clipboardItems.filter { it.id in idSet }
        if (chosen.isEmpty()) return
        val joined = chosen.joinToString("\n") { it.text }
        chosen.forEach { recordClipUsageAsync(it.id) }
        markClipboardPasteUndoable(joined)
        service.softGesture.commitDirectText(joined, applySmartRules = false)
        service.inlineLexicon.closePanel()
    }

    fun handleBatchPinClips(ids: List<Long>) : Unit = service.run {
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

    fun handleBatchDeleteClips(ids: List<Long>) : Unit = service.run {
        if (ids.isEmpty()) return
        val idSet = ids.toSet()
        val deletedTexts = cachedClips.filter { it.id in idSet }.map { it.text }
        cachedClips = cachedClips.filterNot { it.id in idSet }
        pasteQueue.removeAll { it.id in idSet }
        if (deletedTexts.isNotEmpty()) {
            suppressDeletedSystemClips(deletedTexts)
            if (_uiState.value.recentClipSuggestion in deletedTexts) {
                clearRecentClipSuggestion()
            }
        }
        refreshClipboardUi()
        serviceScope.launch {
            ids.forEach { id -> database.clipDao().deleteById(id) }
            refreshCachesFromDb()
        }
        Toast.makeText(this, "已删除 ${ids.size} 条剪贴板记录", Toast.LENGTH_SHORT).show()
    }

    fun launchClipboardEditDialog(item: ClipPreviewItem) : Unit = service.run {
        service.inlineLexicon.closePanel()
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

    fun commitClipboardAt(index: Int, cleanPaste: Boolean) : Unit = service.run {
        val item = _uiState.value.overlayState.clipboardItems.getOrNull(index) ?: return
        recordClipUsageAsync(item.id)
        val finalText = if (cleanPaste) {
            SmartInputHelper.cleanTextForPaste(item.text)
        } else {
            item.text
        }
        markClipboardPasteUndoable(finalText)
        service.softGesture.commitDirectText(finalText, applySmartRules = false)
        service.inlineLexicon.closePanel()
    }

    fun extractSafeClipboardText(): String? = service.run {
        com.padkeyext.AppContainer.current.clipboardRepository.extractSafeClipboardText(
            context = this,
            clipboardManager = clipboardManager,
            foregroundPackage = currentInputEditorInfo?.packageName
        )
    }

    fun captureLiveClipboardAsync(
        refreshUiIfClipboardOpen: Boolean = false,
        showTopBarSuggestion: Boolean = false,
        fromClipChangedEvent: Boolean = false
    ) : Unit = service.run {
        val liveText = extractSafeClipboardText() ?: return
        if (com.padkeyext.AppContainer.current.clipboardRepository.shouldSkipInternalWriteEcho(liveText)) return
        if (fromClipChangedEvent) {
            // A fresh external user copy lifts any prior delete-suppression so re-copying the same text works.
            suppressedSystemClipTexts = emptySet()
        } else if (liveText in suppressedSystemClipTexts) {
            return
        }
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
            mainHandler.postDelayed(clearRecentClipRunnable, PadKeyImeService.RECENT_CLIP_SUGGESTION_TTL_MS)
        }
        serviceScope.launch {
            val saved = saveClipboardText(liveText)
            if (saved || refreshUiIfClipboardOpen) {
                refreshCachesFromDb()
            }
            if (refreshUiIfClipboardOpen) {
                mainHandler.post {
                    if (_uiState.value.overlayState.mode == PanelMode.CLIPBOARD) {
                        refreshClipboardUi()
                    }
                }
            }
        }
    }

    fun clearRecentClipSuggestion() : Unit = service.run {
        mainHandler.removeCallbacks(clearRecentClipRunnable)
        _uiState.update { it.copy(recentClipSuggestion = null, recentClipKind = 0) }
    }

    fun handleCommitRecentClip() : Unit = service.run {
        val text = _uiState.value.recentClipSuggestion ?: return
        clearRecentClipSuggestion()
        markClipboardPasteUndoable(text)
        service.softGesture.commitDirectText(text, applySmartRules = false)
    }

    suspend fun captureLiveClipboardInternal() : Unit = service.run {
        val liveText = extractSafeClipboardText() ?: return
        if (com.padkeyext.AppContainer.current.clipboardRepository.shouldSkipInternalWriteEcho(liveText)) return
        if (liveText in suppressedSystemClipTexts) return
        if (saveClipboardText(liveText)) {
            refreshCachesFromDb()
        }
    }

    suspend fun saveClipboardText(text: String): Boolean = service.run {
        com.padkeyext.AppContainer.current.clipboardRepository.saveClipboardText(database.clipDao(), text)
    }

    fun recordClipUsageAsync(id: Long) : Unit = service.run {
        val now = System.currentTimeMillis()
        cachedClips = cachedClips.map {
            if (it.id == id) it.copy(useCount = it.useCount + 1, lastUsedAt = now, updatedAt = now) else it
        }
        serviceScope.launch {
            database.clipDao().recordUse(id, now)
            refreshCachesFromDb()
        }
    }

    fun observeAllClips() = service.run {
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
    }

    suspend fun refreshFromDb() = service.run {
        cachedClips = database.clipDao().getAllClips()
    }

    fun destroy() = service.run {
        mainHandler.removeCallbacks(clearRecentClipRunnable)
        mainHandler.removeCallbacks(clearClipboardUndoRunnable)
    }

}
