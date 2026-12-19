package com.padkeyext.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.padkeyext.ime.SoftHapticFeedback
import com.padkeyext.ime.SoftHapticKind
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Shared vertical drag-to-reorder column with a right-side `☰` drag handle and zero arrow buttons.
 * Drag gestures are isolated strictly to the handle box so page scrolling never conflicts.
 */
@Composable
internal fun <T : Any> DragReorderColumn(
    items: List<T>,
    keySelector: (T) -> Any,
    onCommitOrder: (List<T>) -> Unit,
    modifier: Modifier = Modifier,
    rowHeight: Dp = 48.dp,
    rowGap: Dp = 6.dp,
    onDraggingKeyChanged: ((Any?) -> Unit)? = null,
    onOrderPreviewChanged: ((List<T>) -> Unit)? = null,
    rowContent: @Composable RowScope.(index: Int, item: T, isDragging: Boolean, isHighlighted: Boolean) -> Unit
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val stepPx = with(density) { (rowHeight + rowGap).toPx() }

    val orderState = remember { mutableStateOf(items) }
    var draggingKey by remember { mutableStateOf<Any?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var highlightedKey by remember { mutableStateOf<Any?>(null) }

    LaunchedEffect(items, draggingKey) {
        if (draggingKey == null) {
            orderState.value = items
        }
    }

    LaunchedEffect(highlightedKey) {
        if (highlightedKey != null) {
            delay(550L)
            highlightedKey = null
        }
    }

    val currentOrder = orderState.value
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(rowGap)
    ) {
        currentOrder.forEachIndexed { idx, item ->
            val itemKey = keySelector(item)
            key(itemKey) {
                val isDragging = draggingKey == itemKey
                val isHighlighted = highlightedKey == itemKey
                val rowBg by animateColorAsState(
                    targetValue = when {
                        isDragging || isHighlighted -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.surface
                    },
                    label = "dragRowBg"
                )
                val borderColor by animateColorAsState(
                    targetValue = when {
                        isDragging || isHighlighted -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    },
                    label = "dragRowBorder"
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = rowBg,
                    border = BorderStroke(if (isDragging || isHighlighted) 1.5.dp else 0.7.dp, borderColor),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeight)
                        .zIndex(if (isDragging) 10f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragging) dragOffsetY else 0f
                            scaleX = if (isDragging) 1.02f else 1f
                            scaleY = if (isDragging) 1.02f else 1f
                            shadowElevation = if (isDragging) 12f else 0f
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        rowContent(idx, item, isDragging, isHighlighted)

                        // Dedicated right-side drag handle (thumb-friendly, never covers text on the left)
                        Box(
                            modifier = Modifier
                                .width(44.dp)
                                .fillMaxHeight()
                                .pointerInput(itemKey) {
                                    detectDragGestures(
                                        onDragStart = {
                                            draggingKey = itemKey
                                            dragOffsetY = 0f
                                            highlightedKey = itemKey
                                            onDraggingKeyChanged?.invoke(itemKey)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.CHAR_TAP)
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetY += dragAmount.y
                                            while (abs(dragOffsetY) > stepPx * 0.5f) {
                                                val list = orderState.value
                                                val curIdx = list.indexOfFirst { keySelector(it) == itemKey }
                                                if (curIdx < 0) break
                                                val targetIdx = if (dragOffsetY > 0f) curIdx + 1 else curIdx - 1
                                                if (targetIdx !in list.indices) {
                                                    dragOffsetY = dragOffsetY.coerceIn(-stepPx * 0.35f, stepPx * 0.35f)
                                                    break
                                                }
                                                val next = list.toMutableList()
                                                val moved = next.removeAt(curIdx)
                                                next.add(targetIdx, moved)
                                                orderState.value = next
                                                onOrderPreviewChanged?.invoke(next)
                                                dragOffsetY += if (targetIdx > curIdx) -stepPx else stepPx
                                                SoftHapticFeedback.perform(view, SoftHapticKind.GLIDE_STEP)
                                            }
                                        },
                                        onDragEnd = {
                                            val committed = orderState.value
                                            onCommitOrder(committed)
                                            highlightedKey = itemKey
                                            draggingKey = null
                                            dragOffsetY = 0f
                                            onDraggingKeyChanged?.invoke(null)
                                            SoftHapticFeedback.perform(view, SoftHapticKind.CANDIDATE_COMMIT)
                                        },
                                        onDragCancel = {
                                            onCommitOrder(orderState.value)
                                            draggingKey = null
                                            dragOffsetY = 0f
                                            onDraggingKeyChanged?.invoke(null)
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "☰",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDragging) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
