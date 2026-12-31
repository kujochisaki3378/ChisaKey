package com.padkeyext.data.sync

import com.padkeyext.data.prefs.LearnedWordRecord
import com.padkeyext.data.prefs.SymbolUsageRecord
import com.padkeyext.data.prefs.UserBigramRecord
import com.padkeyext.data.symbol.CustomVGroupItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pure-JVM unit tests for [SyncRollbackStore]:
 * - Full SyncLocalState save/load round-trip & privacy sanitization
 * - 10-snapshot rolling retention with physical file + index eviction
 * - Corrupted index / missing file / damaged payload fault tolerance
 * - Change summary formatting
 * - Post-rollback timestamp refresh & tombstone cleanup preventing immediate cloud overwrite
 */
class SyncRollbackStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryTransport : SyncTransport {
        private val files = LinkedHashMap<String, ByteArray>()
        override suspend fun testConnection(): Result<Unit> = Result.success(Unit)
        override suspend fun ensureDirectory(relativeDir: String): Result<Unit> = Result.success(Unit)
        override suspend fun listFiles(relativeDir: String): Result<List<SyncRemoteFile>> {
            val prefix = SyncPaths.normalizeRelativePath(relativeDir).trimEnd('/')
            return Result.success(
                files.entries
                    .filter { (p, _) -> p.substringBeforeLast('/', "") == prefix }
                    .map { (p, b) -> SyncRemoteFile(p, b.size.toLong(), 0L) }
            )
        }
        override suspend fun getFile(relativePath: String): Result<ByteArray?> =
            Result.success(files[SyncPaths.normalizeRelativePath(relativePath)]?.copyOf())
        override suspend fun putFile(relativePath: String, bytes: ByteArray): Result<Unit> {
            files[SyncPaths.normalizeRelativePath(relativePath)] = bytes.copyOf()
            return Result.success(Unit)
        }
    }

    @Test
    fun saveAndLoadSnapshotRoundTripsAllFieldsAndStripsSensitiveKeys() {
        val dir = File(tempFolder.root, SyncRollbackStore.ROLLBACK_DIR_NAME)
        val original = SyncLocalState(
            customWords = listOf(
                SyncCustomWord("ck", "ChisaKey", 92_000, updatedAt = 10_000L),
                SyncCustomWord("oil", "油藏模拟", 85_000, updatedAt = 11_000L)
            ),
            learnedWords = listOf(
                LearnedWordRecord("shiyou", "石油工程", 68_000, 7, 12_000L)
            ),
            userBigrams = listOf(
                UserBigramRecord("今天", "吃什么", 5, 12_500L)
            ),
            symbolUsage = listOf(
                SymbolUsageRecord("😅", 11, 12_600L)
            ),
            customNextWordRules = mapOf("呢" to listOf("？", "呀")),
            customPersonNames = listOf("林千纱"),
            customKaomojis = listOf(
                SyncCustomSymbol("(\u3000^ω^)", "阴阳人", listOf("yygq"), subGroup = "常用", updatedAt = 10_000L)
            ),
            hiddenKaomojis = setOf("(T_T)"),
            customEmojis = listOf(
                SyncCustomSymbol("🍉", "吃瓜", listOf("cg"), updatedAt = 10_000L)
            ),
            hiddenEmojis = setOf("🤡"),
            customSymbols = listOf(
                SyncCustomSymbol("φ", "孔隙度", listOf("phi"), updatedAt = 10_000L)
            ),
            hiddenSymbols = setOf("§"),
            customVGroups = listOf(
                SyncCustomVGroup(
                    prefix = "oil",
                    title = "油藏常用",
                    items = listOf(CustomVGroupItem("φ", "孔隙度", "phi", listOf("phi"))),
                    allowDirectSuggest = true,
                    updatedAt = 10_000L
                )
            ),
            hiddenSymbolLww = mapOf("kaomoji:(T_T)" to SyncHiddenState(hidden = true, updatedAt = 9_000L)),
            generalSettings = mapOf(
                "kbThemeId" to "pink",
                "keyTouchOffsetJson" to "{\"a\":[0.2,-0.1]}",
                "clipboardItems" to listOf("otp-123456"),
                "webdavPassword" to "secret-pwd",
                "passphrase" to "secret-pass"
            ),
            generalSettingsUpdatedAt = 15_000L,
            layoutSettings = mapOf(
                "chineseKeyLayout" to "t9_9",
                "portraitHeightLevel" to 2L,
                "keyTouchOffsetJson" to "{\"k\":[0.1,0.1]}"
            ),
            layoutSettingsUpdatedAt = 16_000L,
            deletedWords = mapOf(SyncKeys.wordKey("old", "旧词") to 8_000L),
            deletedSymbols = mapOf(SyncKeys.symbolKey("¤") to 8_500L)
        )

        val saved = SyncRollbackStore.saveSnapshot(
            dir = dir,
            localState = original,
            reason = SyncRollbackStore.REASON_BEFORE_SYNC,
            changeSummary = "自造词 +2 · 通用设置更新",
            nowMs = 20_000L
        )
        assertNotNull(saved)
        assertTrue(saved!!.sizeBytes > 0L)
        assertEquals(SyncRollbackStore.REASON_BEFORE_SYNC, saved.reason)
        assertEquals("自造词 +2 · 通用设置更新", saved.changeSummary)

        val diskFile = File(dir, saved.fileName)
        assertTrue(diskFile.isFile)
        val rawBytes = diskFile.readBytes()
        assertFalse("Local rollback snapshot must be unencrypted GZIP CKSY", SyncPayloadCodec.isEncryptedEnvelope(rawBytes))

        val loaded = SyncRollbackStore.loadSnapshot(dir, saved.id)
        assertNotNull(loaded)
        assertEquals(original.customWords, loaded!!.customWords)
        assertEquals(original.learnedWords, loaded.learnedWords)
        assertEquals(original.userBigrams, loaded.userBigrams)
        assertEquals(original.symbolUsage, loaded.symbolUsage)
        assertEquals(original.customNextWordRules, loaded.customNextWordRules)
        assertEquals(original.customPersonNames, loaded.customPersonNames)
        assertEquals(original.customKaomojis, loaded.customKaomojis)
        assertEquals(original.hiddenKaomojis, loaded.hiddenKaomojis)
        assertEquals(original.customEmojis, loaded.customEmojis)
        assertEquals(original.hiddenEmojis, loaded.hiddenEmojis)
        assertEquals(original.customSymbols, loaded.customSymbols)
        assertEquals(original.hiddenSymbols, loaded.hiddenSymbols)
        assertEquals(original.customVGroups, loaded.customVGroups)
        assertEquals(original.hiddenSymbolLww, loaded.hiddenSymbolLww)
        assertEquals("pink", loaded.generalSettings["kbThemeId"])
        assertEquals("t9_9", loaded.layoutSettings["chineseKeyLayout"])
        assertEquals(15_000L, loaded.generalSettingsUpdatedAt)
        assertEquals(16_000L, loaded.layoutSettingsUpdatedAt)
        assertEquals(original.deletedWords, loaded.deletedWords)
        assertEquals(original.deletedSymbols, loaded.deletedSymbols)

        // Sensitive keys must never survive into rollback snapshots
        assertFalse(loaded.generalSettings.containsKey("keyTouchOffsetJson"))
        assertFalse(loaded.generalSettings.containsKey("clipboardItems"))
        assertFalse(loaded.generalSettings.containsKey("webdavPassword"))
        assertFalse(loaded.generalSettings.containsKey("passphrase"))
        assertFalse(loaded.layoutSettings.containsKey("keyTouchOffsetJson"))
    }

    @Test
    fun exceedingMaxSnapshotsEvictsOldestFilesAndIndexEntries() {
        val dir = File(tempFolder.root, "rolling")
        val savedEntries = mutableListOf<SyncRollbackEntry>()
        for (i in 1..13) {
            val state = SyncLocalState(
                customWords = listOf(SyncCustomWord("w$i", "词$i", 80_000, updatedAt = i * 1_000L))
            )
            val entry = SyncRollbackStore.saveSnapshot(
                dir = dir,
                localState = state,
                reason = SyncRollbackStore.REASON_BEFORE_SYNC,
                changeSummary = "第 $i 次变更",
                nowMs = 100_000L + i * 1_000L
            )
            assertNotNull(entry)
            savedEntries.add(entry!!)
        }

        val listed = SyncRollbackStore.listSnapshots(dir)
        assertEquals(SyncRollbackStore.MAX_SNAPSHOTS, listed.size)
        // Newest-first order: entries 13 down to 4
        assertEquals("第 13 次变更", listed.first().changeSummary)
        assertEquals("第 4 次变更", listed.last().changeSummary)

        // Oldest 3 snapshot files must be physically deleted from disk
        for (idx in 0 until 3) {
            val evicted = savedEntries[idx]
            assertFalse("Evicted file ${evicted.fileName} should be deleted", File(dir, evicted.fileName).exists())
            assertNull(SyncRollbackStore.loadSnapshot(dir, evicted.id))
        }
        // Remaining 10 snapshot files must exist and load properly
        for (idx in 3 until 13) {
            val kept = savedEntries[idx]
            assertTrue("Kept file ${kept.fileName} should exist", File(dir, kept.fileName).exists())
            val loaded = SyncRollbackStore.loadSnapshot(dir, kept.id)
            assertNotNull(loaded)
            assertEquals("词${idx + 1}", loaded!!.customWords.single().word)
        }

        // Delete a single snapshot & clearAll
        val toDelete = listed[2]
        assertTrue(SyncRollbackStore.deleteSnapshot(dir, toDelete.id))
        assertFalse(File(dir, toDelete.fileName).exists())
        assertEquals(9, SyncRollbackStore.listSnapshots(dir).size)

        SyncRollbackStore.clearAll(dir)
        assertTrue(SyncRollbackStore.listSnapshots(dir).isEmpty())
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".cksy") })
    }

    @Test
    fun corruptIndexMissingFilesAndDamagedSnapshotsDegradeSafely() {
        val dir = File(tempFolder.root, "corrupt_test")
        dir.mkdirs()

        // 1. Corrupt index.json -> empty list, no crash
        File(dir, SyncRollbackStore.INDEX_FILE_NAME).writeText("{ broken json !!!", Charsets.UTF_8)
        assertTrue(SyncRollbackStore.listSnapshots(dir).isEmpty())
        assertNull(SyncRollbackStore.loadSnapshot(dir, "any-id"))

        // 2. Valid snapshot + missing file entry + path traversal entry
        val valid = SyncRollbackStore.saveSnapshot(
            dir = dir,
            localState = SyncLocalState(customWords = listOf(SyncCustomWord("ok", "正常词", 80_000, 1_000L))),
            reason = SyncRollbackStore.REASON_BEFORE_SYNC,
            changeSummary = "自造词 +1",
            nowMs = 50_000L
        )!!
        val tamperedIndex = """
            {
              "schemaVersion": 1,
              "entries": [
                {"id":"${valid.id}","createdAtMs":50000,"reason":"同步前自动备份","changeSummary":"自造词 +1","sizeBytes":${valid.sizeBytes},"fileName":"${valid.fileName}"},
                {"id":"missing-1","createdAtMs":49000,"reason":"同步前自动备份","changeSummary":"缺失","sizeBytes":100,"fileName":"does_not_exist.cksy"},
                {"id":"evil-1","createdAtMs":48000,"reason":"同步前自动备份","changeSummary":"穿越","sizeBytes":100,"fileName":"../escape.cksy"}
              ]
            }
        """.trimIndent()
        File(dir, SyncRollbackStore.INDEX_FILE_NAME).writeText(tamperedIndex, Charsets.UTF_8)

        val listed = SyncRollbackStore.listSnapshots(dir)
        assertEquals(1, listed.size)
        assertEquals(valid.id, listed.single().id)
        assertNull(SyncRollbackStore.loadSnapshot(dir, "missing-1"))
        assertNull(SyncRollbackStore.loadSnapshot(dir, "evil-1"))

        // 3. Corrupted .cksy payload -> loadSnapshot returns null instead of throwing
        File(dir, valid.fileName).writeBytes("NOT_A_CKSY_FILE".toByteArray())
        assertNull(SyncRollbackStore.loadSnapshot(dir, valid.id))
    }

    @Test
    fun changeSummaryAndSubstantialChangeDetectionFormatAccurately() {
        val emptyOutcome = SyncMergeOutcome(mergedState = SyncLocalState())
        assertFalse(SyncRollbackStore.hasSubstantialChanges(emptyOutcome))

        val richOutcome = SyncMergeOutcome(
            mergedState = SyncLocalState(),
            wordsAdded = 3,
            wordsDeleted = 1,
            learnedWordsMerged = 5,
            symbolsAdded = 2,
            generalSettingsApplied = true
        )
        assertTrue(SyncRollbackStore.hasSubstantialChanges(richOutcome))
        assertEquals(
            "自造词 +3/-1 · 学习词 +5 · 符号 +2 · 通用设置更新",
            SyncRollbackStore.formatChangeSummary(richOutcome)
        )

        val layoutOnly = SyncMergeOutcome(mergedState = SyncLocalState(), layoutApplied = true)
        assertTrue(SyncRollbackStore.hasSubstantialChanges(layoutOnly))
        assertEquals("布局设置更新", SyncRollbackStore.formatChangeSummary(layoutOnly))
    }

    @Test
    fun rolledBackSnapshotResistsImmediateOverwriteByOlderCloudSnapshot() = runBlocking {
        val dir = File(tempFolder.root, "rollback_resync")
        val transport = InMemoryTransport()
        val scope = SyncScopeSelection(
            includeCustomWords = true,
            includeSymbolsAndKaomoji = true,
            includeLearningHabits = true,
            includeGeneralSettings = true,
            includeSameFormFactorLayout = true
        )
        val cfgA = SyncConfig("phone-a", "Phone A", SyncDeviceFormFactor.PHONE, scope = scope)
        val cfgB = SyncConfig("phone-b", "Phone B", SyncDeviceFormFactor.PHONE, scope = scope)

        val t1000 = 1_700_000_000_000L
        val t1005 = t1000 + 5 * 60_000L
        val t1006 = t1000 + 6 * 60_000L
        val t1010 = t1000 + 10 * 60_000L
        val t1011 = t1000 + 11 * 60_000L
        val t1012 = t1000 + 12 * 60_000L

        // 10:00 Device A starts with cherished word, kaomoji, and theme=pink
        var stateA = SyncLocalState(
            customWords = listOf(SyncCustomWord("keep", "珍贵自造词", 90_000, updatedAt = t1000)),
            customKaomojis = listOf(SyncCustomSymbol("(　^ω^)", "阴阳人", listOf("yygq"), updatedAt = t1000)),
            generalSettings = mapOf("kbThemeId" to "pink"),
            generalSettingsUpdatedAt = t1000,
            layoutSettings = mapOf("chineseKeyLayout" to "t9_9"),
            layoutSettingsUpdatedAt = t1000
        )
        assertTrue(SyncCoordinator.syncOnce(transport, { stateA }, { stateA = it }, cfgA, nowMs = t1000).success)

        // 10:05 Device B deletes the word & kaomoji (with tombstones), adds an unwanted word, and changes settings
        var stateB = SyncLocalState(
            customWords = listOf(SyncCustomWord("bad", "误增词", 80_000, updatedAt = t1005)),
            generalSettings = mapOf("kbThemeId" to "dark"),
            generalSettingsUpdatedAt = t1005,
            layoutSettings = mapOf("chineseKeyLayout" to "qwerty_26"),
            layoutSettingsUpdatedAt = t1005,
            deletedWords = mapOf(SyncKeys.wordKey("keep", "珍贵自造词") to t1005),
            deletedSymbols = mapOf(SyncKeys.kaomojiKey("(　^ω^)") to t1005)
        )
        assertTrue(SyncCoordinator.syncOnce(transport, { stateB }, { stateB = it }, cfgB, nowMs = t1005).success)

        // 10:06 Device A syncs and pulls Device B's destructive changes, auto-saving pre-sync snapshot first
        var savedEntry: SyncRollbackEntry? = null
        val syncPull = SyncCoordinator.syncOnce(
            transport = transport,
            localStateProvider = { stateA },
            localStateApplier = { stateA = it },
            config = cfgA,
            nowMs = t1006,
            onBeforeApply = { localBeforeSync, outcome ->
                if (SyncRollbackStore.hasSubstantialChanges(outcome)) {
                    savedEntry = SyncRollbackStore.saveSnapshot(
                        dir = dir,
                        localState = localBeforeSync,
                        reason = SyncRollbackStore.REASON_BEFORE_SYNC,
                        changeSummary = SyncRollbackStore.formatChangeSummary(outcome),
                        nowMs = t1006
                    )
                }
            }
        )
        assertTrue(syncPull.success)
        assertNotNull("Pre-sync rollback snapshot must be saved when changes occur", savedEntry)
        assertFalse(stateA.customWords.any { it.word == "珍贵自造词" })
        assertTrue(stateA.customKaomojis.isEmpty())
        assertEquals("dark", stateA.generalSettings["kbThemeId"])
        assertEquals("qwerty_26", stateA.layoutSettings["chineseKeyLayout"])

        // 10:10 User rolls back Device A to the 10:06 pre-sync snapshot
        val loadedTarget = SyncRollbackStore.loadSnapshot(dir, savedEntry!!.id)!!
        stateA = SyncRollbackStore.prepareStateForRollback(
            target = loadedTarget,
            currentState = stateA,
            nowMs = t1010
        )
        assertEquals(t1010, stateA.generalSettingsUpdatedAt)
        assertEquals(t1010, stateA.layoutSettingsUpdatedAt)
        assertFalse(SyncKeys.wordKey("keep", "珍贵自造词") in stateA.deletedWords)
        assertFalse(SyncKeys.kaomojiKey("(　^ω^)") in stateA.deletedSymbols)

        // 10:11 Device A clicks "立即同步" against the cloud (which still holds Device B's 10:05 snapshot!)
        val resyncA = SyncCoordinator.syncOnce(transport, { stateA }, { stateA = it }, cfgA, nowMs = t1011)
        assertTrue(resyncA.success)
        assertFalse("Old cloud settings must NOT overwrite rollback", resyncA.generalSettingsApplied)
        assertFalse("Old cloud layout must NOT overwrite rollback", resyncA.layoutApplied)
        assertTrue("Restored custom word must survive re-sync", stateA.customWords.any { it.word == "珍贵自造词" })
        assertFalse("Unwanted synced word must stay removed", stateA.customWords.any { it.word == "误增词" })
        assertTrue("Restored kaomoji must survive re-sync", stateA.customKaomojis.any { it.symbol == "(　^ω^)" })
        assertEquals("pink", stateA.generalSettings["kbThemeId"])
        assertEquals("t9_9", stateA.layoutSettings["chineseKeyLayout"])

        // 10:12 Device B syncs -> converges to Device A's rolled-back state
        val resyncB = SyncCoordinator.syncOnce(transport, { stateB }, { stateB = it }, cfgB, nowMs = t1012)
        assertTrue(resyncB.success)
        assertTrue(stateB.customWords.any { it.word == "珍贵自造词" })
        assertFalse(stateB.customWords.any { it.word == "误增词" })
        assertTrue(stateB.customKaomojis.any { it.symbol == "(　^ω^)" })
        assertEquals("pink", stateB.generalSettings["kbThemeId"])
        assertEquals("t9_9", stateB.layoutSettings["chineseKeyLayout"])
    }
}
