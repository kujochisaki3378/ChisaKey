package com.padkeyext.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Stable section keys used to auto-expand and locate folded items when navigated from Home search.
 */
internal object SettingsSectionKeys {
    const val PINYIN_FUZZY_PAIRS = "pinyin_fuzzy_pairs"
    const val PINYIN_CUSTOM_NEXT_WORD = "pinyin_custom_next_word"
    const val PINYIN_PERSON_NAMES = "pinyin_person_names"

    const val LAYOUT_CHIN_TUNE = "layout_chin_tune"
    const val LAYOUT_TRACKPAD_WIDTH = "layout_trackpad_width"

    const val GESTURES_LONG_PRESS_DELAY = "gestures_long_press_delay"
    const val GESTURES_HAPTIC_SCENES = "gestures_haptic_scenes"
    const val GESTURES_TOUCH_CALIBRATION = "gestures_touch_calibration"

    const val HARDWARE_LETTER_LONG_PRESS = "hardware_letter_long_press"
    const val HARDWARE_PASSTHROUGH_APPS = "hardware_passthrough_apps"
}

/**
 * One-shot search navigation target delivered via [LocalSettingsSectionHighlight].
 * [nonce] increments on every search click so clicking the same target repeatedly still scrolls.
 */
internal data class SettingsSectionHighlight(
    val sectionKey: String,
    val nonce: Int
)

internal val LocalSettingsSectionHighlight = compositionLocalOf<SettingsSectionHighlight?> { null }

/**
 * Reusable collapsible card for low-frequency fine-tuning settings ("进阶微调").
 *
 * - Collapsed by default ([defaultExpanded] = false) with a concise summary in [subtitle].
 * - Smoothly expands/collapses via vertical + fade animation.
 * - Automatically expands, highlights, and scrolls into view when Home global search lands on
 *   any key in [matchKeys].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CollapsibleAdvancedSection(
    title: String = "进阶微调",
    subtitle: String,
    modifier: Modifier = Modifier,
    defaultExpanded: Boolean = false,
    matchKeys: Set<String> = emptySet(),
    badge: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val highlight = LocalSettingsSectionHighlight.current
    val isSearchMatched = highlight != null && highlight.sectionKey in matchKeys
    var expanded by remember { mutableStateOf(defaultExpanded || isSearchMatched) }
    val bringIntoViewRequester = remember { BringIntoViewRequester() }

    LaunchedEffect(highlight) {
        if (highlight != null && highlight.sectionKey in matchKeys) {
            expanded = true
            delay(240)
            bringIntoViewRequester.bringIntoView()
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoViewRequester),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(
                alpha = if (isSearchMatched) 0.62f else 0.45f
            )
        ),
        border = if (isSearchMatched) {
            BorderStroke(1.25.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
        } else {
            BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        }
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val activeBadge = when {
                            isSearchMatched -> "搜索定位"
                            !badge.isNullOrEmpty() -> badge
                            else -> null
                        }
                        if (activeBadge != null) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (isSearchMatched) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                }
                            ) {
                                Text(
                                    text = activeBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSearchMatched) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = if (expanded) "收起 ▴" else "展开 ▾",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = tween(220)) + fadeIn(animationSpec = tween(180)),
                exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(animationSpec = tween(140))
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(thickness = 0.5.dp)
                    content()
                }
            }
        }
    }
}

/**
 * Sub-block inside a [CollapsibleAdvancedSection] that highlights itself and scrolls into view
 * when its exact [sectionKey] was matched by Home global search.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CollapsibleAdvancedItemBlock(
    sectionKey: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val highlight = LocalSettingsSectionHighlight.current
    val isMatched = highlight?.sectionKey == sectionKey
    val bringIntoViewRequester = remember { BringIntoViewRequester() }

    LaunchedEffect(highlight) {
        if (highlight?.sectionKey == sectionKey) {
            delay(280)
            bringIntoViewRequester.bringIntoView()
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoViewRequester),
        shape = RoundedCornerShape(10.dp),
        color = if (isMatched) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = if (isMatched) {
            BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.75f))
        } else {
            BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}
