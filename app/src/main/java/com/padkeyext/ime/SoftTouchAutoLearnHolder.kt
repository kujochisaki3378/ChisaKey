package com.padkeyext.ime

import com.padkeyext.data.input.DynamicKeyHitModel
import com.padkeyext.data.input.KeyHitBounds
import com.padkeyext.data.input.LearnedKeyOffset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.padkeyext.data.prefs.AppPrefs
import java.util.concurrent.atomic.AtomicReference

internal data class PendingTouchSample(
    val ch: Char,
    val x: Float,
    val y: Float,
    val bounds: KeyHitBounds,
    val timeMs: Long
)

/**
 * Non-Compose holder for personal finger touch-offset auto-learning.
 * Syncs `AppPrefs.keyTouchOffsetJsonFlow` into an [AtomicReference] via [LaunchedEffect] so
 * silent learned-offset writes after committing words NEVER recompose the soft keyboard tree.
 */
internal class SoftTouchAutoLearnHolder(
    private val learnedOffsetsRef: AtomicReference<Map<Char, LearnedKeyOffset>>,
    private val lastWrittenOffsetJsonRef: AtomicReference<String?>,
    private val pendingWordSamples: ArrayList<PendingTouchSample>,
    private val onRecordDeletedSample: (PendingTouchSample, Long) -> Unit,
    private val consumeDeletedSample: () -> Pair<PendingTouchSample?, Long>,
    private var isNoLearningField: Boolean,
    private var enableAutoLearn: Boolean
) {
    fun updateFlags(noLearning: Boolean, autoLearn: Boolean) {
        isNoLearningField = noLearning
        enableAutoLearn = autoLearn
    }

    fun currentOffsets(): Map<Char, LearnedKeyOffset> = learnedOffsetsRef.get()

    fun commitPendingSamples() {
        if (!isNoLearningField && enableAutoLearn && pendingWordSamples.isNotEmpty()) {
            val updated = HashMap(learnedOffsetsRef.get())
            for (s in pendingWordSamples) {
                updated[s.ch] = DynamicKeyHitModel.updateLearnedOffset(
                    current = updated[s.ch],
                    touchX = s.x,
                    touchY = s.y,
                    bounds = s.bounds,
                    isCorrection = false
                )
            }
            learnedOffsetsRef.set(updated)
            val serialized = DynamicKeyHitModel.serializeOffsets(updated)
            lastWrittenOffsetJsonRef.set(serialized)
            AppPrefs.setKeyTouchOffsetJsonSilent(serialized)
        }
        pendingWordSamples.clear()
    }

    fun recordLetterTouchSample(ch: Char, tx: Float, ty: Float, b: KeyHitBounds) {
        if (!isNoLearningField && enableAutoLearn) {
            val now = System.currentTimeMillis()
            val (del, delAtMs) = consumeDeletedSample()
            if (del != null && (now - delAtMs) <= 1300L && del.ch != ch) {
                // User just deleted an adjacent mistaken key and tapped `ch`: strong corrective sample!
                val updated = HashMap(learnedOffsetsRef.get())
                updated[ch] = DynamicKeyHitModel.updateLearnedOffset(
                    current = updated[ch],
                    touchX = del.x,
                    touchY = del.y,
                    bounds = b,
                    isCorrection = true
                )
                learnedOffsetsRef.set(updated)
                val serialized = DynamicKeyHitModel.serializeOffsets(updated)
                lastWrittenOffsetJsonRef.set(serialized)
                AppPrefs.setKeyTouchOffsetJsonSilent(serialized)
            }
            if (pendingWordSamples.size < 24) {
                pendingWordSamples.add(PendingTouchSample(ch, tx, ty, b, now))
            }
        }
    }

    fun onBackspacePressed() {
        if (pendingWordSamples.isNotEmpty()) {
            val removed = pendingWordSamples.removeAt(pendingWordSamples.lastIndex)
            onRecordDeletedSample(removed, System.currentTimeMillis())
        }
    }
}

@Composable
internal fun rememberSoftTouchAutoLearnHolder(
    isComposingActiveState: State<Boolean>,
    isNoLearningField: Boolean,
    enableAutoLearn: Boolean
): SoftTouchAutoLearnHolder {
    val learnedOffsetsRef = remember { AtomicReference<Map<Char, LearnedKeyOffset>>(emptyMap()) }
    val lastWrittenOffsetJsonRef = remember { AtomicReference<String?>(null) }
    val pendingWordSamples = remember { ArrayList<PendingTouchSample>(16) }
    var lastDeletedSample by remember { mutableStateOf<PendingTouchSample?>(null) }
    var lastDeletedAtMs by remember { mutableStateOf(0L) }

    val holder = remember {
        SoftTouchAutoLearnHolder(
            learnedOffsetsRef = learnedOffsetsRef,
            lastWrittenOffsetJsonRef = lastWrittenOffsetJsonRef,
            pendingWordSamples = pendingWordSamples,
            onRecordDeletedSample = { sample, atMs ->
                lastDeletedSample = sample
                lastDeletedAtMs = atMs
            },
            consumeDeletedSample = {
                val sample = lastDeletedSample
                val atMs = lastDeletedAtMs
                if (sample != null) {
                    lastDeletedSample = null
                }
                sample to atMs
            },
            isNoLearningField = isNoLearningField,
            enableAutoLearn = enableAutoLearn
        )
    }
    holder.updateFlags(isNoLearningField, enableAutoLearn)

    LaunchedEffect(Unit) {
        AppPrefs.keyTouchOffsetJsonFlow.collect { json ->
            if (json != lastWrittenOffsetJsonRef.get()) {
                learnedOffsetsRef.set(DynamicKeyHitModel.parseOffsets(json))
            }
        }
    }

    LaunchedEffect(isComposingActiveState) {
        var prevActive = false
        snapshotFlow { isComposingActiveState.value }.collect { active ->
            if (prevActive && !active) {
                holder.commitPendingSamples()
            }
            prevActive = active
        }
    }

    return holder
}
