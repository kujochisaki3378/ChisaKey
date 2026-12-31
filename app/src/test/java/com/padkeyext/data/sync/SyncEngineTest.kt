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
import org.junit.Test
import java.io.IOException

/**
 * Pure-JVM unit tests for ChisaKey's cloud sync core engine (`data/sync/`).
 * Simulates real multi-round Phone + Tablet sync over an in-memory [SyncTransport]
 * without any Android runtime or `org.json` dependency.
 */
class SyncEngineTest {

    private class InMemorySyncTransport : SyncTransport {
        private val dirs = LinkedHashSet<String>()
        private val files = LinkedHashMap<String, ByteArray>()
        private val modifiedAt = LinkedHashMap<String, Long>()
        val failingReadPaths = HashSet<String>()
        val readLog = mutableListOf<String>()
        val writeLog = mutableListOf<String>()
        var nowClock: Long = 1_000_000L

        fun putRaw(relativePath: String, bytes: ByteArray) {
            val norm = SyncPaths.normalizeRelativePath(relativePath)
            files[norm] = bytes.copyOf()
            modifiedAt[norm] = nowClock
        }

        fun getRaw(relativePath: String): ByteArray? =
            files[SyncPaths.normalizeRelativePath(relativePath)]?.copyOf()

        fun allPaths(): Set<String> = files.keys.toSet()

        override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

        override suspend fun ensureDirectory(relativeDir: String): Result<Unit> {
            dirs.add(SyncPaths.normalizeRelativePath(relativeDir))
            return Result.success(Unit)
        }

        override suspend fun listFiles(relativeDir: String): Result<List<SyncRemoteFile>> {
            val prefix = SyncPaths.normalizeRelativePath(relativeDir).trimEnd('/')
            val out = files.entries
                .filter { (path, _) ->
                    val parent = path.substringBeforeLast('/', missingDelimiterValue = "")
                    parent == prefix
                }
                .map { (path, bytes) ->
                    SyncRemoteFile(
                        path = path,
                        sizeBytes = bytes.size.toLong(),
                        lastModifiedMs = modifiedAt[path] ?: 0L,
                        etag = "etag-${bytes.contentHashCode()}"
                    )
                }
            return Result.success(out)
        }

        override suspend fun getFile(relativePath: String): Result<ByteArray?> {
            val norm = SyncPaths.normalizeRelativePath(relativePath)
            readLog.add(norm)
            if (norm in failingReadPaths) {
                return Result.failure(IOException("Simulated network timeout on $norm"))
            }
            return Result.success(files[norm]?.copyOf())
        }

        override suspend fun putFile(relativePath: String, bytes: ByteArray): Result<Unit> {
            val norm = SyncPaths.normalizeRelativePath(relativePath)
            writeLog.add(norm)
            files[norm] = bytes.copyOf()
            modifiedAt[norm] = nowClock
            return Result.success(Unit)
        }
    }

    @Test
    fun phoneAndTabletConvergeAndStayIdempotentAcrossThreeRepeatRounds() = runBlocking {
        val transport = InMemorySyncTransport()

        var phoneState = SyncLocalState(
            customWords = listOf(
                SyncCustomWord(code = "ck", word = "ChisaKey", weight = 88_000, updatedAt = 10_000L),
                SyncCustomWord(code = "shared", word = "共通词", weight = 80_000, updatedAt = 10_000L)
            ),
            learnedWords = listOf(
                LearnedWordRecord(code = "shiyou", word = "石油工程", weight = 60_000, useCount = 6, lastUsedAt = 10_000L),
                LearnedWordRecord(code = "shouji", word = "手机热词", weight = 55_000, useCount = 3, lastUsedAt = 10_500L)
            ),
            userBigrams = listOf(
                UserBigramRecord(prevWord = "今天", nextWord = "吃什么", useCount = 4, lastUsedAt = 10_000L)
            ),
            symbolUsage = listOf(
                SymbolUsageRecord(symbol = "😅", useCount = 9, lastUsedAt = 10_000L)
            ),
            customNextWordRules = mapOf("呢" to listOf("？", "吧")),
            customPersonNames = listOf("林千纱"),
            customKaomojis = listOf(
                SyncCustomSymbol(
                    symbol = "(\u3000^ω^)",
                    name = "阴阳人",
                    triggers = listOf("yygq", "yyr"),
                    updatedAt = 10_000L
                )
            ),
            hiddenKaomojis = setOf("(T_T)"),
            customEmojis = listOf(
                SyncCustomSymbol(symbol = "🍉", name = "吃瓜", triggers = listOf("cg"), updatedAt = 10_000L)
            ),
            customVGroups = listOf(
                SyncCustomVGroup(
                    prefix = "oil",
                    title = "油藏常用",
                    items = listOf(CustomVGroupItem(content = "φ", label = "孔隙度", key = "phi", triggers = listOf("phi"))),
                    updatedAt = 10_000L
                )
            )
        )

        var tabletState = SyncLocalState(
            customWords = listOf(
                SyncCustomWord(code = "pb", word = "平板双拼", weight = 90_000, updatedAt = 11_000L),
                SyncCustomWord(code = "shared", word = "共通词", weight = 92_000, updatedAt = 12_000L)
            ),
            learnedWords = listOf(
                LearnedWordRecord(code = "shiyou", word = "石油工程", weight = 72_000, useCount = 10, lastUsedAt = 12_000L),
                LearnedWordRecord(code = "pingban", word = "平板热词", weight = 58_000, useCount = 5, lastUsedAt = 11_500L)
            ),
            userBigrams = listOf(
                UserBigramRecord(prevWord = "今天", nextWord = "吃什么", useCount = 7, lastUsedAt = 12_000L),
                UserBigramRecord(prevWord = "早上", nextWord = "好呀", useCount = 2, lastUsedAt = 11_000L)
            ),
            symbolUsage = listOf(
                SymbolUsageRecord(symbol = "😅", useCount = 15, lastUsedAt = 12_000L),
                SymbolUsageRecord(symbol = "Ω", useCount = 4, lastUsedAt = 11_000L)
            ),
            customNextWordRules = mapOf("呢" to listOf("呀"), "啊" to listOf("！")),
            customPersonNames = listOf("千纱酱"),
            customKaomojis = listOf(
                SyncCustomSymbol(
                    symbol = "(<ゝω・) ☆",
                    name = "Ciallo",
                    triggers = listOf("cl", "ciallo"),
                    updatedAt = 11_000L
                )
            ),
            customSymbols = listOf(
                SyncCustomSymbol(symbol = "Ω", name = "欧姆", triggers = listOf("ohm"), updatedAt = 11_000L)
            ),
            hiddenSymbols = setOf("§")
        )

        val phoneCfg = SyncConfig(
            deviceId = "phone-pixel-9",
            deviceName = "我的手机",
            formFactor = SyncDeviceFormFactor.PHONE
        )
        val tabletCfg = SyncConfig(
            deviceId = "tablet-pad-pro",
            deviceName = "我的平板",
            formFactor = SyncDeviceFormFactor.TABLET
        )

        // Round 1: Phone uploads first
        val r1 = SyncCoordinator.syncOnce(transport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 20_000L)
        assertTrue(r1.success)
        assertEquals(1, r1.discoveredDevices)
        assertEquals(0, r1.remoteSnapshotsMerged)

        // Round 2: Tablet pulls phone & uploads tablet
        val r2 = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = 21_000L)
        assertTrue(r2.success)
        assertEquals(2, r2.discoveredDevices)
        assertEquals(1, r2.remoteSnapshotsMerged)
        assertEquals(1, r2.wordsAdded) // "ck" added to tablet

        // Round 3: Phone pulls tablet & converges
        val r3 = SyncCoordinator.syncOnce(transport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 22_000L)
        assertTrue(r3.success)
        assertEquals(2, r3.discoveredDevices)
        assertEquals(1, r3.remoteSnapshotsMerged)
        assertEquals(1, r3.wordsAdded) // "pb" added to phone
        assertEquals(1, r3.wordsUpdated) // "shared" updated weight 80_000 -> 92_000

        // Verify full convergence between phone and tablet
        assertEquals(phoneState.customWords, tabletState.customWords)
        assertEquals(phoneState.learnedWords, tabletState.learnedWords)
        assertEquals(phoneState.userBigrams, tabletState.userBigrams)
        assertEquals(phoneState.symbolUsage, tabletState.symbolUsage)
        assertEquals(phoneState.customKaomojis, tabletState.customKaomojis)
        assertEquals(phoneState.customEmojis, tabletState.customEmojis)
        assertEquals(phoneState.customSymbols, tabletState.customSymbols)
        assertEquals(phoneState.customVGroups, tabletState.customVGroups)
        assertEquals(phoneState.hiddenKaomojis, tabletState.hiddenKaomojis)
        assertEquals(phoneState.hiddenSymbols, tabletState.hiddenSymbols)
        assertEquals(setOf("林千纱", "千纱酱"), phoneState.customPersonNames.toSet())
        assertEquals(setOf("林千纱", "千纱酱"), tabletState.customPersonNames.toSet())
        assertEquals(setOf("？", "吧", "呀"), phoneState.customNextWordRules["呢"]?.toSet())
        assertEquals(setOf("？", "吧", "呀"), tabletState.customNextWordRules["呢"]?.toSet())

        // Verify max-merge (no double counting!)
        val shiyou = phoneState.learnedWords.single { it.code == "shiyou" }
        assertEquals(10, shiyou.useCount)
        assertEquals(72_000, shiyou.weight)
        val bigram = phoneState.userBigrams.single { it.prevWord == "今天" && it.nextWord == "吃什么" }
        assertEquals(7, bigram.useCount)
        val emojiUse = phoneState.symbolUsage.single { it.symbol == "😅" }
        assertEquals(15, emojiUse.useCount)

        // Snapshot counts before 3 extra repeat rounds
        val snapshotPhone = phoneState
        val snapshotTablet = tabletState

        // Repeat 3 full rounds on both devices: verify strict idempotency
        for (round in 1..3) {
            val baseTs = 30_000L + round * 1_000L
            val rt = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = baseTs)
            val rp = SyncCoordinator.syncOnce(transport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = baseTs + 500L)
            assertTrue(rt.success)
            assertTrue(rp.success)
            assertEquals(0, rt.wordsAdded)
            assertEquals(0, rt.wordsUpdated)
            assertEquals(0, rt.wordsDeleted)
            assertEquals(0, rt.learnedWordsMerged)
            assertEquals(0, rt.bigramsMerged)
            assertEquals(0, rt.symbolsAdded)
            assertEquals(0, rp.wordsAdded)
            assertEquals(0, rp.wordsUpdated)
            assertEquals(0, rp.wordsDeleted)
            assertEquals(0, rp.learnedWordsMerged)
            assertEquals(0, rp.bigramsMerged)
            assertEquals(0, rp.symbolsAdded)
        }

        // Counts must never double after repeated syncs
        assertEquals(snapshotPhone.learnedWords, phoneState.learnedWords)
        assertEquals(snapshotTablet.userBigrams, tabletState.userBigrams)
        assertEquals(snapshotPhone.symbolUsage, phoneState.symbolUsage)
        assertEquals(10, phoneState.learnedWords.single { it.code == "shiyou" }.useCount)
        assertEquals(15, phoneState.symbolUsage.single { it.symbol == "😅" }.useCount)

        // Verify per-device snapshot path isolation & manifest content
        assertTrue("shared/dev-phone-pixel-9.cksy" in transport.allPaths())
        assertTrue("shared/dev-tablet-pad-pro.cksy" in transport.allPaths())
        val manifestBytes = transport.getRaw(SyncPaths.MANIFEST_PATH)
        assertNotNull(manifestBytes)
        val manifest = SyncPayloadCodec.decodeManifest(manifestBytes!!)
        assertEquals(2, manifest.devices.size)
    }

    @Test
    fun tombstonePreventsResurrectionAllowsReAddAndExpiresAfter90Days() = runBlocking {
        val transport = InMemorySyncTransport()
        val initialWord = SyncCustomWord(code = "tmp", word = "临时短语", weight = 85_000, updatedAt = 1_000L)
        val initialLearned = LearnedWordRecord(code = "cuo", word = "误学词", weight = 52_000, useCount = 3, lastUsedAt = 1_000L)
        val initialKao = SyncCustomSymbol(symbol = "(ﾟ∀。)", name = "哈哈", triggers = listOf("hh"), updatedAt = 1_000L)

        var phoneState = SyncLocalState(
            customWords = listOf(initialWord),
            learnedWords = listOf(initialLearned),
            customKaomojis = listOf(initialKao)
        )
        var tabletState = SyncLocalState(
            customWords = listOf(initialWord),
            learnedWords = listOf(initialLearned),
            customKaomojis = listOf(initialKao)
        )

        val phoneCfg = SyncConfig("phone-1", "Phone", SyncDeviceFormFactor.PHONE)
        val tabletCfg = SyncConfig("tablet-1", "Tablet", SyncDeviceFormFactor.TABLET)

        // Baseline sync
        assertTrue(SyncCoordinator.syncOnce(transport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 1_500L).success)
        assertTrue(SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = 1_600L).success)

        // Phone deletes custom word, forgets learned word, and removes custom kaomoji at t=2_000L
        val wordKey = SyncKeys.wordKey("tmp", "临时短语")
        val learnedKey = SyncKeys.wordKey("cuo", "误学词")
        val kaoKey = SyncKeys.kaomojiKey("(ﾟ∀。)")
        phoneState = phoneState.copy(
            customWords = emptyList(),
            learnedWords = emptyList(),
            customKaomojis = emptyList(),
            deletedWords = mapOf(wordKey to 2_000L, learnedKey to 2_000L),
            deletedSymbols = mapOf(kaoKey to 2_000L)
        )

        // Phone syncs deletion -> Tablet (which still holds old copies) syncs
        val pDel = SyncCoordinator.syncOnce(transport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 2_500L)
        assertTrue(pDel.success)
        assertTrue("Deleted word must not resurrect on phone", phoneState.customWords.isEmpty())
        assertTrue("Forgotten learned word must not resurrect on phone", phoneState.learnedWords.isEmpty())
        assertTrue("Deleted kaomoji must not resurrect on phone", phoneState.customKaomojis.isEmpty())

        val tDel = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = 3_000L)
        assertTrue(tDel.success)
        assertEquals(1, tDel.wordsDeleted)
        assertEquals(1, tDel.symbolsDeleted)
        assertTrue("Tablet must also remove tombstoned custom word", tabletState.customWords.isEmpty())
        assertTrue("Tablet must also remove forgotten learned word", tabletState.learnedWords.isEmpty())
        assertTrue("Tablet must also remove tombstoned kaomoji", tabletState.customKaomojis.isEmpty())
        assertEquals(2_000L, tabletState.deletedWords[wordKey])
        assertEquals(2_000L, tabletState.deletedSymbols[kaoKey])

        // Tablet re-adds the custom word with a newer timestamp (t=5_000L)
        val reAdded = SyncCustomWord(code = "tmp", word = "临时短语", weight = 96_000, updatedAt = 5_000L)
        tabletState = tabletState.copy(customWords = listOf(reAdded))

        val tReAdd = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = 5_500L)
        assertTrue(tReAdd.success)
        assertEquals(1, tabletState.customWords.size)
        assertNull("Re-added word should clear old tombstone on tablet", tabletState.deletedWords[wordKey])

        val pReAdd = SyncCoordinator.syncOnce(transport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 6_000L)
        assertTrue(pReAdd.success)
        assertEquals(1, pReAdd.wordsAdded)
        assertEquals(1, phoneState.customWords.size)
        assertEquals(96_000, phoneState.customWords.single().weight)
        assertNull("Re-added word should clear old tombstone on phone", phoneState.deletedWords[wordKey])

        // Remaining tombstones (learnedKey, kaoKey at t=2_000L) expire after > 90 days
        val after91Days = 2_000L + 91L * 24L * 60L * 60L * 1000L
        assertTrue(SyncCoordinator.syncOnce(transport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = after91Days).success)
        assertTrue(SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = after91Days + 100L).success)
        assertTrue("Expired word tombstones should be pruned", phoneState.deletedWords.isEmpty())
        assertTrue("Expired symbol tombstones should be pruned", phoneState.deletedSymbols.isEmpty())
        assertTrue(tabletState.deletedWords.isEmpty())
        assertTrue(tabletState.deletedSymbols.isEmpty())
    }

    @Test
    fun phoneAndTabletLayoutsStayStrictlyIsolatedAndStripSensitiveKeys() = runBlocking {
        val transport = InMemorySyncTransport()
        val layoutScope = SyncScopeSelection(
            includeCustomWords = true,
            includeSymbolsAndKaomoji = true,
            includeLearningHabits = true,
            includeGeneralSettings = true,
            includeSameFormFactorLayout = true
        )

        var phone1State = SyncLocalState(
            generalSettings = mapOf(
                "kbThemeId" to "pink",
                "keyTouchOffsetJson" to "{\"a\":[0.2,-0.1]}",
                "clipboardItems" to listOf("123456"),
                "webdavPassword" to "super-secret"
            ),
            generalSettingsUpdatedAt = 1_000L,
            layoutSettings = mapOf(
                "chineseKeyLayout" to "t9_9",
                "portraitHeightLevel" to 1L,
                "keyTouchOffsetJson" to "{\"k\":[0.3,0.3]}",
                "clipboard" to "otp-9999"
            ),
            layoutSettingsUpdatedAt = 2_000L
        )

        var tabletState = SyncLocalState(
            layoutSettings = mapOf(
                "chineseKeyLayout" to "qwerty_26",
                "splitEnabled" to true,
                "landscapeHeightLevel" to 3L,
                "keyTouchOffsetJson" to "{\"z\":[0.4,0.4]}"
            ),
            layoutSettingsUpdatedAt = 5_000L
        )

        var phone2State = SyncLocalState(
            layoutSettings = mapOf(
                "chineseKeyLayout" to "compact_14",
                "portraitHeightLevel" to 0L
            ),
            layoutSettingsUpdatedAt = 1_000L
        )

        val phone1Cfg = SyncConfig("phone-1", "Phone 1", SyncDeviceFormFactor.PHONE, scope = layoutScope)
        val tabletCfg = SyncConfig("tablet-1", "Tablet 1", SyncDeviceFormFactor.TABLET, scope = layoutScope)
        val phone2Cfg = SyncConfig("phone-2", "Phone 2", SyncDeviceFormFactor.PHONE, scope = layoutScope)

        // Phone 1 syncs -> uploads layout/phone.cksy
        val rPhone1 = SyncCoordinator.syncOnce(transport, { phone1State }, { phone1State = it }, phone1Cfg, nowMs = 10_000L)
        assertTrue(rPhone1.success)
        assertTrue(rPhone1.layoutUploaded)
        assertFalse("Phone must never read layout/tablet.cksy", SyncPaths.layoutSnapshotPath(SyncDeviceFormFactor.TABLET) in transport.readLog)

        // Tablet syncs -> uploads layout/tablet.cksy, never reads layout/phone.cksy
        transport.readLog.clear()
        val rTablet = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = 11_000L)
        assertTrue(rTablet.success)
        assertTrue(rTablet.layoutUploaded)
        assertFalse("Tablet must never read layout/phone.cksy", SyncPaths.layoutSnapshotPath(SyncDeviceFormFactor.PHONE) in transport.readLog)
        assertEquals("qwerty_26", tabletState.layoutSettings["chineseKeyLayout"])
        assertEquals("pink", tabletState.generalSettings["kbThemeId"])

        // Phone 1 syncs again -> still keeps phone layout even though tablet layout has newer timestamp (5000 > 2000)
        transport.readLog.clear()
        val rPhone1Again = SyncCoordinator.syncOnce(transport, { phone1State }, { phone1State = it }, phone1Cfg, nowMs = 12_000L)
        assertTrue(rPhone1Again.success)
        assertFalse(rPhone1Again.layoutApplied)
        assertFalse(SyncPaths.layoutSnapshotPath(SyncDeviceFormFactor.TABLET) in transport.readLog)
        assertEquals("t9_9", phone1State.layoutSettings["chineseKeyLayout"])

        // Phone 2 (same form factor, older layout ts=1000) syncs -> receives Phone 1's layout (ts=2000)
        val rPhone2 = SyncCoordinator.syncOnce(transport, { phone2State }, { phone2State = it }, phone2Cfg, nowMs = 13_000L)
        assertTrue(rPhone2.success)
        assertTrue(rPhone2.layoutApplied)
        assertEquals("t9_9", phone2State.layoutSettings["chineseKeyLayout"])
        assertEquals(1L, phone2State.layoutSettings["portraitHeightLevel"])

        // Privacy sanitization: clipboard, touch offset, and credentials must be stripped everywhere
        assertFalse(phone1State.generalSettings.containsKey("keyTouchOffsetJson"))
        assertFalse(phone1State.generalSettings.containsKey("clipboardItems"))
        assertFalse(phone1State.generalSettings.containsKey("webdavPassword"))
        assertFalse(phone1State.layoutSettings.containsKey("keyTouchOffsetJson"))
        assertFalse(phone1State.layoutSettings.containsKey("clipboard"))
        assertFalse(tabletState.layoutSettings.containsKey("keyTouchOffsetJson"))

        // Even if layout/phone.cksy is tampered with a TABLET-tagged snapshot, Phone refuses to apply it
        val mismatched = SyncPayloadCodec.encodeLayoutSnapshot(
            SyncLayoutSnapshot(
                deviceId = "rogue-tab",
                deviceName = "Rogue",
                formFactor = SyncDeviceFormFactor.TABLET,
                updatedAt = 99_999L,
                layoutSettings = mapOf("chineseKeyLayout" to "hijacked_layout")
            )
        )
        transport.putRaw(SyncPaths.layoutSnapshotPath(SyncDeviceFormFactor.PHONE), mismatched)
        val rPhoneTamper = SyncCoordinator.syncOnce(transport, { phone1State }, { phone1State = it }, phone1Cfg, nowMs = 14_000L)
        assertTrue(rPhoneTamper.success)
        assertFalse(rPhoneTamper.layoutApplied)
        assertEquals("t9_9", phone1State.layoutSettings["chineseKeyLayout"])
        assertTrue(SyncPaths.layoutSnapshotPath(SyncDeviceFormFactor.PHONE) in rPhoneTamper.skippedCorruptFiles)
    }

    @Test
    fun encryptedEnvelopeHidesPlaintextAndRejectsMissingOrWrongPassphrase() = runBlocking {
        val transport = InMemorySyncTransport()
        val secretPhrase = "ChisaKey-E2EE-Pass#2026!"

        var phoneState = SyncLocalState(
            customWords = listOf(
                SyncCustomWord(code = "jm", word = "机密油藏参数XYZ999", weight = 91_000, updatedAt = 5_000L)
            ),
            customKaomojis = listOf(
                SyncCustomSymbol(symbol = "(secret_kaomoji_token)", name = "SecretTag", triggers = listOf("sec"), updatedAt = 5_000L)
            )
        )
        val tabletOriginal = SyncLocalState(
            customWords = listOf(
                SyncCustomWord(code = "bd", word = "本地保留词", weight = 80_000, updatedAt = 1_000L)
            )
        )
        var tabletState = tabletOriginal

        val phoneCfg = SyncConfig("phone-sec", "Phone", SyncDeviceFormFactor.PHONE, passphrase = secretPhrase)

        // Upload encrypted snapshot
        val uploadRes = SyncCoordinator.syncOnce(transport, { phoneState }, { phoneState = it }, phoneCfg, nowMs = 10_000L)
        assertTrue(uploadRes.success)

        val rawCipher = transport.getRaw("shared/dev-phone-sec.cksy")
        assertNotNull(rawCipher)
        assertTrue(SyncPayloadCodec.isEncryptedEnvelope(rawCipher!!))
        assertEquals('C'.code.toByte(), rawCipher[0])
        assertEquals('K'.code.toByte(), rawCipher[1])
        assertEquals('S'.code.toByte(), rawCipher[2])
        assertEquals('Y'.code.toByte(), rawCipher[3])
        assertEquals(SyncPayloadCodec.ENVELOPE_VERSION, rawCipher[4])
        assertEquals(SyncPayloadCodec.FLAG_ENCRYPTED_AES_GCM, rawCipher[5])

        // Ciphertext must not leak any plaintext keywords
        val asLatin1 = String(rawCipher, Charsets.ISO_8859_1)
        val asUtf8 = String(rawCipher, Charsets.UTF_8)
        for (secret in listOf("机密油藏参数XYZ999", "XYZ999", "secret_kaomoji_token", "SecretTag", "customWords")) {
            assertFalse("Ciphertext leaked '$secret'", asLatin1.contains(secret) || asUtf8.contains(secret))
        }

        // Empty passphrase -> clear error & local tablet data untouched
        val tabletNoPassCfg = SyncConfig("tablet-sec", "Tablet", SyncDeviceFormFactor.TABLET, passphrase = null)
        val noPassRes = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletNoPassCfg, nowMs = 11_000L)
        assertFalse(noPassRes.success)
        assertEquals(SyncErrorCode.AUTH_OR_PASSPHRASE_REQUIRED, noPassRes.errorCode)
        assertTrue(noPassRes.errorMessage.orEmpty().contains("加密") && noPassRes.errorMessage.orEmpty().contains("口令"))
        assertEquals(tabletOriginal, tabletState)

        // Wrong passphrase -> clear error & local tablet data untouched
        val tabletWrongPassCfg = SyncConfig("tablet-sec", "Tablet", SyncDeviceFormFactor.TABLET, passphrase = "WrongPassword!")
        val wrongPassRes = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletWrongPassCfg, nowMs = 12_000L)
        assertFalse(wrongPassRes.success)
        assertEquals(SyncErrorCode.WRONG_PASSPHRASE, wrongPassRes.errorCode)
        assertTrue(wrongPassRes.errorMessage.orEmpty().contains("口令"))
        assertEquals(tabletOriginal, tabletState)

        // Correct passphrase -> succeeds and merges encrypted data
        val tabletRightPassCfg = SyncConfig("tablet-sec", "Tablet", SyncDeviceFormFactor.TABLET, passphrase = secretPhrase)
        val okRes = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletRightPassCfg, nowMs = 13_000L)
        assertTrue(okRes.success)
        assertEquals(1, okRes.wordsAdded)
        assertTrue(tabletState.customWords.any { it.word == "机密油藏参数XYZ999" })
        assertTrue(tabletState.customWords.any { it.word == "本地保留词" })
        assertTrue(tabletState.customKaomojis.any { it.symbol == "(secret_kaomoji_token)" })
    }

    @Test
    fun corruptSnapshotsAndPartialReadFailuresNeverDamageLocalData() = runBlocking {
        val transport = InMemorySyncTransport()

        val goodPhoneSnap = SyncSharedSnapshot(
            deviceId = "good-phone",
            deviceName = "Good Phone",
            formFactor = SyncDeviceFormFactor.PHONE,
            updatedAt = 8_000L,
            customWords = listOf(SyncCustomWord(code = "ok", word = "正常同步词", weight = 85_000, updatedAt = 8_000L))
        )
        transport.putRaw("shared/dev-good-phone.cksy", SyncPayloadCodec.encodeSharedSnapshot(goodPhoneSnap))
        transport.putRaw("shared/dev-corrupt.cksy", "NOT_A_VALID_CKSY_FILE".toByteArray(Charsets.UTF_8))
        transport.putRaw("shared/dev-truncated.cksy", byteArrayOf('C'.code.toByte(), 'K'.code.toByte(), 'S'.code.toByte(), 'Y'.code.toByte(), 1, 0, 1, 2, 3))
        transport.putRaw("shared/dev-iofail.cksy", SyncPayloadCodec.encodeSharedSnapshot(goodPhoneSnap))
        transport.failingReadPaths.add("shared/dev-iofail.cksy")

        var tabletState = SyncLocalState(
            customWords = listOf(SyncCustomWord(code = "keep", word = "绝不丢失", weight = 88_000, updatedAt = 5_000L)),
            customSymbols = listOf(SyncCustomSymbol(symbol = "Δ", name = "增量", triggers = listOf("delta"), updatedAt = 5_000L))
        )
        val tabletCfg = SyncConfig("tablet-safe", "Tablet", SyncDeviceFormFactor.TABLET)

        val res = SyncCoordinator.syncOnce(transport, { tabletState }, { tabletState = it }, tabletCfg, nowMs = 20_000L)
        assertTrue(res.success)
        assertEquals(1, res.remoteSnapshotsMerged)
        assertEquals(1, res.wordsAdded)
        assertEquals(
            setOf("shared/dev-corrupt.cksy", "shared/dev-truncated.cksy", "shared/dev-iofail.cksy"),
            res.skippedCorruptFiles.toSet()
        )
        // Local data preserved + valid peer merged
        assertTrue(tabletState.customWords.any { it.word == "绝不丢失" })
        assertTrue(tabletState.customWords.any { it.word == "正常同步词" })
        assertEquals(1, tabletState.customSymbols.size)
        assertEquals("Δ", tabletState.customSymbols.single().symbol)
    }

    @Test
    fun mergedBigramsAreTrimmedTo512LatestEntries() {
        val localBigrams = (1..300).map { i ->
            UserBigramRecord(prevWord = "词$i", nextWord = "后$i", useCount = 2, lastUsedAt = i.toLong() * 10L)
        }
        val remoteBigrams = (201..600).map { i ->
            UserBigramRecord(prevWord = "词$i", nextWord = "后$i", useCount = 5, lastUsedAt = i.toLong() * 10L)
        }
        val local = SyncLocalState(userBigrams = localBigrams)
        val remote = SyncSharedSnapshot(
            deviceId = "peer-1",
            deviceName = "Peer",
            formFactor = SyncDeviceFormFactor.PHONE,
            updatedAt = 10_000L,
            userBigrams = remoteBigrams
        )
        val outcome = SyncMergeEngine.merge(
            local = local,
            remotes = listOf(remote),
            remoteLayout = null,
            config = SyncConfig("self-1", "Self", SyncDeviceFormFactor.TABLET),
            nowMs = 20_000L
        )
        assertEquals(SyncMergeEngine.MAX_USER_BIGRAMS, outcome.mergedState.userBigrams.size)
        assertEquals(6_000L, outcome.mergedState.userBigrams.first().lastUsedAt)
        assertEquals(890L, outcome.mergedState.userBigrams.last().lastUsedAt)
    }

    @Test
    fun newDeviceJoiningLaterPullsExistingDeviceSettingsWithoutOverwritingAndCanLaterPushEdits() = runBlocking {
        val transport = InMemorySyncTransport()
        val scope = SyncScopeSelection(
            includeCustomWords = true,
            includeSymbolsAndKaomoji = true,
            includeLearningHabits = true,
            includeGeneralSettings = true,
            includeSameFormFactorLayout = true
        )

        val t1000 = 1_700_000_000_000L
        val t1005 = t1000 + 5 * 60_000L
        val t1006 = t1000 + 6 * 60_000L
        val t1010 = t1000 + 10 * 60_000L
        val t1011 = t1000 + 11 * 60_000L

        val cfgA = SyncConfig("phone-a", "Device A", SyncDeviceFormFactor.PHONE, scope = scope)
        val cfgB = SyncConfig("phone-b", "Device B", SyncDeviceFormFactor.PHONE, scope = scope)

        // 10:00 Device A (first device seeding cloud) starts with sentinel initial timestamp 1L
        var stateA = SyncLocalState(
            generalSettings = mapOf("kbThemeId" to "ocean", "fuzzyRetroflex" to true),
            generalSettingsUpdatedAt = 1L,
            layoutSettings = mapOf("chineseKeyLayout" to "t9_9", "portraitHeightLevel" to 2L),
            layoutSettingsUpdatedAt = 1L
        )
        val resA1 = SyncCoordinator.syncOnce(transport, { stateA }, { stateA = it }, cfgA, nowMs = t1000)
        assertTrue(resA1.success)
        assertFalse(resA1.generalSettingsApplied)
        assertFalse(resA1.layoutApplied)
        assertTrue(resA1.layoutUploaded)
        // Seed promotion: Device A's timestamps must be promoted from 1L to t1000 locally and in cloud
        assertEquals(t1000, stateA.generalSettingsUpdatedAt)
        assertEquals(t1000, stateA.layoutSettingsUpdatedAt)

        // 10:05 Brand-new Device B joins with default settings (sentinel timestamp 1L, NOT t1005)
        var stateB = SyncLocalState(
            generalSettings = mapOf("kbThemeId" to "default", "fuzzyRetroflex" to false),
            generalSettingsUpdatedAt = 1L,
            layoutSettings = mapOf("chineseKeyLayout" to "qwerty_26", "portraitHeightLevel" to 0L),
            layoutSettingsUpdatedAt = 1L
        )
        val resB1 = SyncCoordinator.syncOnce(transport, { stateB }, { stateB = it }, cfgB, nowMs = t1005)
        assertTrue(resB1.success)
        assertTrue("Brand-new Device B must pull Device A's general settings", resB1.generalSettingsApplied)
        assertTrue("Brand-new Device B must pull Device A's same-form-factor layout", resB1.layoutApplied)
        assertEquals("ocean", stateB.generalSettings["kbThemeId"])
        assertEquals(true, stateB.generalSettings["fuzzyRetroflex"])
        assertEquals("t9_9", stateB.layoutSettings["chineseKeyLayout"])
        assertEquals(2L, stateB.layoutSettings["portraitHeightLevel"])
        assertEquals(t1000, stateB.generalSettingsUpdatedAt)
        assertEquals(t1000, stateB.layoutSettingsUpdatedAt)

        // 10:06 Device A syncs again -> Device B must NEVER have overwritten Device A
        val resA2 = SyncCoordinator.syncOnce(transport, { stateA }, { stateA = it }, cfgA, nowMs = t1006)
        assertTrue(resA2.success)
        assertFalse(resA2.generalSettingsApplied)
        assertFalse(resA2.layoutApplied)
        assertEquals("ocean", stateA.generalSettings["kbThemeId"])
        assertEquals("t9_9", stateA.layoutSettings["chineseKeyLayout"])

        // 10:10 Device B intentionally edits its settings (timestamp bumps to t1010) and syncs
        stateB = stateB.copy(
            generalSettings = mapOf("kbThemeId" to "sakura", "fuzzyRetroflex" to false),
            generalSettingsUpdatedAt = t1010,
            layoutSettings = mapOf("chineseKeyLayout" to "compact_14", "portraitHeightLevel" to 3L),
            layoutSettingsUpdatedAt = t1010
        )
        val resB2 = SyncCoordinator.syncOnce(transport, { stateB }, { stateB = it }, cfgB, nowMs = t1010)
        assertTrue(resB2.success)
        assertFalse(resB2.generalSettingsApplied)
        assertTrue(resB2.layoutUploaded)

        // 10:11 Device A syncs -> cleanly pulls Device B's intentional 10:10 edits
        val resA3 = SyncCoordinator.syncOnce(transport, { stateA }, { stateA = it }, cfgA, nowMs = t1011)
        assertTrue(resA3.success)
        assertTrue(resA3.generalSettingsApplied)
        assertTrue(resA3.layoutApplied)
        assertEquals("sakura", stateA.generalSettings["kbThemeId"])
        assertEquals(false, stateA.generalSettings["fuzzyRetroflex"])
        assertEquals("compact_14", stateA.layoutSettings["chineseKeyLayout"])
        assertEquals(3L, stateA.layoutSettings["portraitHeightLevel"])
        assertEquals(t1010, stateA.generalSettingsUpdatedAt)
        assertEquals(t1010, stateA.layoutSettingsUpdatedAt)
    }
}
