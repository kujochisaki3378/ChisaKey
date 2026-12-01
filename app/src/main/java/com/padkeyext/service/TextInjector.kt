package com.padkeyext.service

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.ArrayDeque

enum class InjectionResult {
    SET_TEXT_SUCCESS,
    PASTE_ACTION_SUCCESS,
    COPIED_FALLBACK
}

/**
 * Dual-channel text injection engine:
 * 1) Walks host containers (like AndroidComposeView) down to the actual focused/editable EditText node.
 * 2) Prefers ACTION_SET_TEXT + ACTION_SET_SELECTION at cursor bounds.
 * 3) Falls back to clipboard + ACTION_PASTE, or clipboard copy only.
 */
object TextInjector {

    private const val TAG = "PadKeyExtInjector"
    private const val MAX_BFS_NODES = 300

    fun isDirectlyEditable(node: AccessibilityNodeInfo): Boolean {
        return node.isEditable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
    }

    private fun findEditableInTree(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var fallbackEditable: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty() && visited < MAX_BFS_NODES) {
            val node = queue.removeFirst()
            visited++

            val directlyEditable = isDirectlyEditable(node)
            if (directlyEditable && node.isFocused) {
                return node
            }
            if (fallbackEditable == null && node.isVisibleToUser &&
                (node.isEditable || node.className == "android.widget.EditText")
            ) {
                fallbackEditable = node
            }

            val count = node.childCount
            for (i in 0 until count) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return fallbackEditable
    }

    fun findActiveInputNode(service: AccessibilityService): AccessibilityNodeInfo? {
        val rawFocus = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (rawFocus != null) {
            if (isDirectlyEditable(rawFocus)) {
                return rawFocus
            }
            findEditableInTree(rawFocus)?.let { return it }
        }

        findEditableInTree(service.rootInActiveWindow)?.let { return it }

        val appWindows = service.windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { if (it.isFocused || it.isActive) 1 else 0 }

        for (window in appWindows) {
            val winRoot = window.root ?: continue
            val winFocus = winRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (winFocus != null) {
                if (isDirectlyEditable(winFocus)) {
                    return winFocus
                }
                findEditableInTree(winFocus)?.let { return it }
            }
            findEditableInTree(winRoot)?.let { return it }
        }
        return null
    }

    fun inject(
        service: AccessibilityService,
        cachedNode: AccessibilityNodeInfo?,
        text: String,
        writeClipboard: (String) -> Unit
    ): InjectionResult {
        val liveNode = findActiveInputNode(service)
        val targetNode = when {
            liveNode != null -> liveNode
            cachedNode != null -> {
                cachedNode.refresh()
                if (isDirectlyEditable(cachedNode)) cachedNode else findEditableInTree(cachedNode) ?: cachedNode
            }
            else -> null
        }

        if (targetNode == null) {
            Log.w(TAG, "No target input node found; falling back to clipboard copy only")
            writeClipboard(text)
            return InjectionResult.COPIED_FALLBACK
        }

        targetNode.refresh()
        val actionIds = targetNode.actionList.map { it.id }
        Log.d(
            TAG,
            "Target node: class=${targetNode.className}, editable=${targetNode.isEditable}, " +
                "focused=${targetNode.isFocused}, actions=$actionIds"
        )

        val supportsSetText = targetNode.actionList.any {
            it.id == AccessibilityNodeInfo.ACTION_SET_TEXT
        }

        if (targetNode.isEditable || supportsSetText) {
            val currentText = if (targetNode.isShowingHintText) {
                ""
            } else {
                targetNode.text?.toString() ?: ""
            }
            val rawStart = targetNode.textSelectionStart.takeIf { it >= 0 } ?: currentText.length
            val rawEnd = targetNode.textSelectionEnd.takeIf { it >= 0 } ?: rawStart
            val start = minOf(rawStart, rawEnd).coerceIn(0, currentText.length)
            val end = maxOf(rawStart, rawEnd).coerceIn(0, currentText.length)

            val newText = buildString(currentText.length + text.length) {
                append(currentText, 0, start)
                append(text)
                append(currentText, end, currentText.length)
            }

            val setArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
            }
            if (targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) {
                val cursorPos = start + text.length
                val selArgs = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursorPos)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursorPos)
                }
                targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
                Log.d(TAG, "Injected via ACTION_SET_TEXT (len=${text.length})")
                return InjectionResult.SET_TEXT_SUCCESS
            }
        }

        writeClipboard(text)
        if (targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            Log.d(TAG, "Injected via ACTION_PASTE fallback")
            return InjectionResult.PASTE_ACTION_SUCCESS
        }

        Log.w(TAG, "ACTION_PASTE unsupported on target node; copied to clipboard")
        return InjectionResult.COPIED_FALLBACK
    }
}
