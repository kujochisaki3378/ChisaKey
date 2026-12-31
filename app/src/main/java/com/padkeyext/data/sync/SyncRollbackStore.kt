package com.padkeyext.data.sync

import com.padkeyext.data.prefs.SimpleJson
import java.io.File
import java.util.UUID

/**
 * Metadata for a single local cloud-sync rollback snapshot.
 */
data class SyncRollbackEntry(
    val id: String,
    val createdAtMs: Long,
    val reason: String,
    val changeSummary: String,
    val sizeBytes: Long,
    val fileName: String
)

/**
 * Pure-Kotlin local rollback snapshot store (`File(context.filesDir, "sync_rollback")`).
 *
 * Guarantees:
 * - Stores unencrypted GZIP `CKSY` envelopes via [SyncPayloadCodec.encodeLocalState] (strictly
 *   sanitized: never writes passwords, passphrases, clipboard payloads, or touch heatmaps).
 * - Keeps at most [MAX_SNAPSHOTS] (10) rolling snapshots; automatically prunes oldest snapshot
 *   files and index entries on overflow.
 * - Uses pure-Kotlin JSON ([SimpleJson] + [SyncPayloadCodec.toJsonString]) for `index.json` so
 *   all logic runs identically on Android and pure JVM unit tests.
 * - Tolerates corrupted `index.json` or missing/damaged snapshot files without throwing.
 */
object SyncRollbackStore {

    const val ROLLBACK_DIR_NAME = "sync_rollback"
    const val INDEX_FILE_NAME = "index.json"
    const val MAX_SNAPSHOTS = 10

    const val REASON_BEFORE_SYNC = "同步前自动备份"
    const val REASON_BEFORE_ROLLBACK = "回滚前自动备份"

    private const val INDEX_SCHEMA_VERSION = 1
    private val storeLock = Any()

    fun saveSnapshot(
        dir: File,
        localState: SyncLocalState,
        reason: String,
        changeSummary: String,
        nowMs: Long = System.currentTimeMillis()
    ): SyncRollbackEntry? = synchronized(storeLock) {
        runCatching {
            if (!dir.exists() && !dir.mkdirs()) return null
            val safeNow = nowMs.coerceAtLeast(1L)
            val id = "rb-$safeNow-${UUID.randomUUID().toString().replace("-", "").take(6)}"
            val fileName = "$id${SyncPaths.SNAPSHOT_EXTENSION}"
            val payloadBytes = SyncPayloadCodec.encodeLocalState(localState)
            val targetFile = File(dir, fileName)
            writeBytesSafely(targetFile, payloadBytes)

            val entry = SyncRollbackEntry(
                id = id,
                createdAtMs = safeNow,
                reason = reason.trim().ifEmpty { REASON_BEFORE_SYNC },
                changeSummary = changeSummary.trim().ifEmpty { "数据变更" },
                sizeBytes = payloadBytes.size.toLong(),
                fileName = fileName
            )

            val existing = readIndexEntriesInternal(dir)
            val merged = (existing.filterNot { it.id == id } + entry)
                .sortedWith(compareByDescending<SyncRollbackEntry> { it.createdAtMs }.thenByDescending { it.id })

            val kept = merged.take(MAX_SNAPSHOTS)
            val evicted = merged.drop(MAX_SNAPSHOTS)
            for (old in evicted) {
                if (isSafeSnapshotFileName(old.fileName)) {
                    runCatching { File(dir, old.fileName).delete() }
                }
            }
            writeIndexInternal(dir, kept)
            entry
        }.getOrNull()
    }

    fun listSnapshots(dir: File): List<SyncRollbackEntry> = synchronized(storeLock) {
        readIndexEntriesInternal(dir)
            .sortedWith(compareByDescending<SyncRollbackEntry> { it.createdAtMs }.thenByDescending { it.id })
    }

    fun loadSnapshot(dir: File, id: String): SyncLocalState? = synchronized(storeLock) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return null
        val entry = readIndexEntriesInternal(dir).firstOrNull { it.id == cleanId } ?: return null
        if (!isSafeSnapshotFileName(entry.fileName)) return null
        val file = File(dir, entry.fileName)
        if (!file.isFile) return null
        runCatching {
            SyncPayloadCodec.decodeLocalState(file.readBytes())
        }.getOrNull()
    }

    fun deleteSnapshot(dir: File, id: String): Boolean = synchronized(storeLock) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return false
        val existing = readIndexEntriesInternal(dir)
        val target = existing.firstOrNull { it.id == cleanId } ?: return false
        if (isSafeSnapshotFileName(target.fileName)) {
            runCatching { File(dir, target.fileName).delete() }
        }
        val remaining = existing.filterNot { it.id == cleanId }
        writeIndexInternal(dir, remaining)
        true
    }

    fun clearAll(dir: File) {
        synchronized(storeLock) {
            if (!dir.exists()) return
            runCatching {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name == INDEX_FILE_NAME || f.name.endsWith(SyncPaths.SNAPSHOT_EXTENSION) || f.name.endsWith(".tmp"))) {
                        runCatching { f.delete() }
                    }
                }
            }
        }
    }

    // ---- Pure-Kotlin Diff & Rollback Helpers ----

    fun hasSubstantialChanges(outcome: SyncMergeOutcome): Boolean =
        outcome.wordsAdded > 0 ||
            outcome.wordsUpdated > 0 ||
            outcome.wordsDeleted > 0 ||
            outcome.learnedWordsMerged > 0 ||
            outcome.bigramsMerged > 0 ||
            outcome.symbolsAdded > 0 ||
            outcome.symbolsUpdated > 0 ||
            outcome.symbolsDeleted > 0 ||
            outcome.generalSettingsApplied ||
            outcome.layoutApplied

    fun formatChangeSummary(outcome: SyncMergeOutcome): String {
        val parts = ArrayList<String>(6)
        if (outcome.wordsAdded > 0 || outcome.wordsUpdated > 0 || outcome.wordsDeleted > 0) {
            val wordDeltas = ArrayList<String>(3)
            if (outcome.wordsAdded > 0) wordDeltas.add("+${outcome.wordsAdded}")
            if (outcome.wordsUpdated > 0) wordDeltas.add("~${outcome.wordsUpdated}")
            if (outcome.wordsDeleted > 0) wordDeltas.add("-${outcome.wordsDeleted}")
            parts.add("自造词 ${wordDeltas.joinToString("/")}")
        }
        if (outcome.learnedWordsMerged > 0) {
            parts.add("学习词 +${outcome.learnedWordsMerged}")
        }
        if (outcome.bigramsMerged > 0) {
            parts.add("联想 +${outcome.bigramsMerged}")
        }
        val symChanged = outcome.symbolsAdded + outcome.symbolsUpdated
        if (symChanged > 0 || outcome.symbolsDeleted > 0) {
            val symDeltas = ArrayList<String>(2)
            if (symChanged > 0) symDeltas.add("+$symChanged")
            if (outcome.symbolsDeleted > 0) symDeltas.add("-${outcome.symbolsDeleted}")
            parts.add("符号 ${symDeltas.joinToString("/")}")
        }
        if (outcome.generalSettingsApplied) {
            parts.add("通用设置更新")
        }
        if (outcome.layoutApplied) {
            parts.add("布局设置更新")
        }
        return if (parts.isEmpty()) "数据变更" else parts.joinToString(" · ")
    }

    /**
     * Prepares a loaded rollback [target] snapshot for local restoration so that the next cloud
     * sync will NOT immediately overwrite the rolled-back state with older remote snapshots:
     * - Refreshes restored custom words, learned words, custom symbols/V-groups, and general/layout
     *   settings timestamps to [nowMs].
     * - Clears tombstones for all restored words and symbols.
     * - When [currentState] is supplied, tombstones custom words/symbols that existed right before
     *   rollback but are absent from [target], preventing unwanted synced entries from resurrecting.
     */
    fun prepareStateForRollback(
        target: SyncLocalState,
        currentState: SyncLocalState? = null,
        nowMs: Long = System.currentTimeMillis()
    ): SyncLocalState {
        val safeNow = nowMs.coerceAtLeast(1L)

        val restoredCustomWords = target.customWords.map { w ->
            w.copy(updatedAt = maxOf(w.updatedAt, safeNow))
        }
        val restoredLearnedWords = target.learnedWords.map { lw ->
            lw.copy(lastUsedAt = maxOf(lw.lastUsedAt, safeNow))
        }
        val restoredKaomojis = target.customKaomojis.map { it.copy(updatedAt = maxOf(it.updatedAt, safeNow)) }
        val restoredEmojis = target.customEmojis.map { it.copy(updatedAt = maxOf(it.updatedAt, safeNow)) }
        val restoredSymbols = target.customSymbols.map { it.copy(updatedAt = maxOf(it.updatedAt, safeNow)) }
        val restoredVGroups = target.customVGroups.map { it.copy(updatedAt = maxOf(it.updatedAt, safeNow)) }

        val targetCustomWordKeys = restoredCustomWords.mapTo(HashSet()) { it.key() }
        val targetLearnedWordKeys = restoredLearnedWords.mapTo(HashSet()) { SyncKeys.wordKey(it.code, it.word) }

        val wordTombstones = LinkedHashMap<String, Long>()
        mergeTombstoneMax(wordTombstones, currentState?.deletedWords.orEmpty())
        mergeTombstoneMax(wordTombstones, target.deletedWords)
        if (currentState != null) {
            for (cw in currentState.customWords) {
                val k = cw.key()
                if (k !in targetCustomWordKeys) wordTombstones[k] = safeNow
            }
            for (lw in currentState.learnedWords) {
                val k = SyncKeys.wordKey(lw.code, lw.word)
                if (k !in targetLearnedWordKeys && k !in targetCustomWordKeys) {
                    wordTombstones[k] = safeNow
                }
            }
        }
        for (k in targetCustomWordKeys) wordTombstones.remove(k)
        for (k in targetLearnedWordKeys) wordTombstones.remove(k)

        val targetKaomojiKeys = restoredKaomojis.mapTo(HashSet()) { SyncKeys.kaomojiKey(it.symbol) }
        val targetEmojiKeys = restoredEmojis.mapTo(HashSet()) { SyncKeys.emojiKey(it.symbol) }
        val targetSymbolKeys = restoredSymbols.mapTo(HashSet()) { SyncKeys.symbolKey(it.symbol) }
        val targetVGroupKeys = restoredVGroups.mapTo(HashSet()) { SyncKeys.vGroupKey(it.prefix) }

        val symbolTombstones = LinkedHashMap<String, Long>()
        mergeTombstoneMax(symbolTombstones, currentState?.deletedSymbols.orEmpty())
        mergeTombstoneMax(symbolTombstones, target.deletedSymbols)
        if (currentState != null) {
            for (k in currentState.customKaomojis) {
                val key = SyncKeys.kaomojiKey(k.symbol)
                if (key !in targetKaomojiKeys) symbolTombstones[key] = safeNow
            }
            for (e in currentState.customEmojis) {
                val key = SyncKeys.emojiKey(e.symbol)
                if (key !in targetEmojiKeys) symbolTombstones[key] = safeNow
            }
            for (s in currentState.customSymbols) {
                val key = SyncKeys.symbolKey(s.symbol)
                if (key !in targetSymbolKeys) symbolTombstones[key] = safeNow
            }
            for (g in currentState.customVGroups) {
                val key = SyncKeys.vGroupKey(g.prefix)
                if (key !in targetVGroupKeys) symbolTombstones[key] = safeNow
            }
        }
        for (k in restoredKaomojis) {
            symbolTombstones.remove(SyncKeys.kaomojiKey(k.symbol))
            symbolTombstones.remove(SyncKeys.normalizeSymbolContent(k.symbol))
        }
        for (e in restoredEmojis) {
            symbolTombstones.remove(SyncKeys.emojiKey(e.symbol))
            symbolTombstones.remove(e.symbol.trim())
        }
        for (s in restoredSymbols) {
            symbolTombstones.remove(SyncKeys.symbolKey(s.symbol))
            symbolTombstones.remove(s.symbol.trim())
        }
        for (g in restoredVGroups) {
            symbolTombstones.remove(SyncKeys.vGroupKey(g.prefix))
            symbolTombstones.remove(g.prefix.trim().lowercase())
        }

        val sanitizedGeneral = SyncSettingsSanitizer.sanitizeGeneralSettings(target.generalSettings)
        val sanitizedLayout = SyncSettingsSanitizer.sanitizeLayoutSettings(target.layoutSettings)

        return target.copy(
            customWords = restoredCustomWords,
            learnedWords = restoredLearnedWords,
            customKaomojis = restoredKaomojis,
            customEmojis = restoredEmojis,
            customSymbols = restoredSymbols,
            customVGroups = restoredVGroups,
            generalSettings = sanitizedGeneral,
            generalSettingsUpdatedAt = if (sanitizedGeneral.isNotEmpty()) {
                maxOf(target.generalSettingsUpdatedAt, safeNow)
            } else {
                target.generalSettingsUpdatedAt
            },
            layoutSettings = sanitizedLayout,
            layoutSettingsUpdatedAt = if (sanitizedLayout.isNotEmpty()) {
                maxOf(target.layoutSettingsUpdatedAt, safeNow)
            } else {
                target.layoutSettingsUpdatedAt
            },
            deletedWords = SyncMergeEngine.pruneExpiredTombstones(wordTombstones, safeNow),
            deletedSymbols = SyncMergeEngine.pruneExpiredTombstones(symbolTombstones, safeNow)
        )
    }

    // ---- Internal Index I/O ----

    @Suppress("UNCHECKED_CAST")
    private fun readIndexEntriesInternal(dir: File): List<SyncRollbackEntry> {
        val indexFile = File(dir, INDEX_FILE_NAME)
        if (!indexFile.isFile) return emptyList()
        val raw = runCatching { indexFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty().trim()
        if (raw.isEmpty()) return emptyList()
        val obj = runCatching { SimpleJson.parseObject(raw) }.getOrNull() ?: return emptyList()
        val arr = obj["entries"] as? List<*> ?: return emptyList()
        val out = ArrayList<SyncRollbackEntry>(arr.size)
        val seenIds = HashSet<String>()
        for (el in arr) {
            val m = el as? Map<String, Any?> ?: continue
            val id = (m["id"] as? String).orEmpty().trim()
            val fileName = (m["fileName"] as? String).orEmpty().trim()
            if (id.isEmpty() || !seenIds.add(id) || !isSafeSnapshotFileName(fileName)) continue
            val snapshotFile = File(dir, fileName)
            if (!snapshotFile.isFile) continue
            val createdAtMs = ((m["createdAtMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            val reason = (m["reason"] as? String).orEmpty().trim().ifEmpty { REASON_BEFORE_SYNC }
            val changeSummary = (m["changeSummary"] as? String).orEmpty().trim().ifEmpty { "数据变更" }
            val storedSize = ((m["sizeBytes"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            val actualSize = if (storedSize > 0L) storedSize else snapshotFile.length()
            out.add(
                SyncRollbackEntry(
                    id = id,
                    createdAtMs = createdAtMs,
                    reason = reason,
                    changeSummary = changeSummary,
                    sizeBytes = actualSize,
                    fileName = fileName
                )
            )
        }
        return out
    }

    private fun writeIndexInternal(dir: File, entries: List<SyncRollbackEntry>) {
        if (!dir.exists()) dir.mkdirs()
        val root = linkedMapOf<String, Any?>(
            "schemaVersion" to INDEX_SCHEMA_VERSION,
            "entries" to entries.map { e ->
                linkedMapOf<String, Any?>(
                    "id" to e.id,
                    "createdAtMs" to e.createdAtMs,
                    "reason" to e.reason,
                    "changeSummary" to e.changeSummary,
                    "sizeBytes" to e.sizeBytes,
                    "fileName" to e.fileName
                )
            }
        )
        val jsonBytes = SyncPayloadCodec.toJsonString(root).toByteArray(Charsets.UTF_8)
        writeBytesSafely(File(dir, INDEX_FILE_NAME), jsonBytes)
    }

    private fun writeBytesSafely(target: File, bytes: ByteArray) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            runCatching { tmp.delete() }
        }
    }

    private fun isSafeSnapshotFileName(fileName: String): Boolean =
        fileName.isNotEmpty() &&
            '/' !in fileName &&
            '\\' !in fileName &&
            ".." !in fileName &&
            fileName.endsWith(SyncPaths.SNAPSHOT_EXTENSION)

    private fun mergeTombstoneMax(target: MutableMap<String, Long>, src: Map<String, Long>) {
        for ((k, ts) in src) {
            val clean = k.trim()
            if (clean.isEmpty() || ts <= 0L) continue
            val prev = target[clean]
            if (prev == null || ts > prev) target[clean] = ts
        }
    }
}
