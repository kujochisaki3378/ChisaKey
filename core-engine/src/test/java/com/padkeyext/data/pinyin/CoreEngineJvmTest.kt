package com.padkeyext.data.pinyin

import com.padkeyext.core.FileBinaryBufferSource
import com.padkeyext.data.input.DynamicKeyHitModel
import com.padkeyext.data.input.KeyHitBounds
import com.padkeyext.data.prefs.InputLanguage
import com.padkeyext.data.prefs.LearnedWordRecord
import com.padkeyext.data.sync.SyncConfig
import com.padkeyext.data.sync.SyncCustomWord
import com.padkeyext.data.sync.SyncDeviceFormFactor
import com.padkeyext.data.sync.SyncErrorCode
import com.padkeyext.data.sync.SyncLocalState
import com.padkeyext.data.sync.SyncMergeEngine
import com.padkeyext.data.sync.SyncPayloadCodec
import com.padkeyext.data.sync.SyncSharedSnapshot
import com.padkeyext.data.sync.SyncCodecException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM unit tests verifying every module migrated into `:core-engine` works with zero
 * Android SDK dependency.
 */
class CoreEngineJvmTest {

    @Test
    fun pinyinSegmenterAndFuzzyCorrectorRunInPureJvm() {
        assertEquals(listOf("ni", "hao", "shi", "jie"), PinyinSegmenter.segment("nihaoshijie"))
        assertTrue(PinyinSegmenter.isValidSyllable("xxzhongyy", 2, 7))
        assertFalse(PinyinSegmenter.isValidSyllable("xxzzzzyy", 2, 6))

        val corrected = PinyinFuzzyCorrector.correctRawInput("zhneg").map { it.first }
        assertTrue("Expected transposition fix 'zheng' in $corrected", "zheng" in corrected)

        val opt = DecoderOptions(fuzzyRetroflex = true, fuzzyNasal = true)
        val expanded = PinyinFuzzyCorrector.expandSyllable("zhan", opt).map { it.first }
        assertTrue("zan" in expanded)
        assertTrue("zhang" in expanded)
    }

    @Test
    fun decoderOptionsIdentityCacheIsAtomicAndThreadSafe() {
        data class DummySettings(val retro: Boolean, val nasal: Boolean)

        val cache = DecoderOptions.IdentityCache<DummySettings>()
        val s1 = DummySettings(retro = true, nasal = false)
        val s2 = DummySettings(retro = false, nasal = true)

        val o1 = cache.getOrBuild(s1) { DecoderOptions(fuzzyRetroflex = it.retro, fuzzyNasal = it.nasal) }
        val o1Again = cache.getOrBuild(s1) { DecoderOptions(fuzzyRetroflex = it.retro, fuzzyNasal = it.nasal) }
        val o2 = cache.getOrBuild(s2) { DecoderOptions(fuzzyRetroflex = it.retro, fuzzyNasal = it.nasal) }
        assertSame(o1, o1Again)
        assertNotSame(o1, o2)
        assertTrue(o1.fuzzyRetroflex && !o1.fuzzyNasal)
        assertTrue(!o2.fuzzyRetroflex && o2.fuzzyNasal)

        // Concurrent readers alternating s1 and s2 must NEVER observe mismatched retro/nasal flags
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = (0 until 4).map { tid ->
                pool.submit {
                    repeat(5_000) { i ->
                        val target = if ((tid + i) % 2 == 0) s1 else s2
                        val res = cache.getOrBuild(target) {
                            DecoderOptions(fuzzyRetroflex = it.retro, fuzzyNasal = it.nasal)
                        }
                        assertEquals(target.retro, res.fuzzyRetroflex)
                        assertEquals(target.nasal, res.fuzzyNasal)
                    }
                }
            }
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun chemFormulaVModePreEditDisplayFormatterAndHitModelRunInPureJvm() {
        assertEquals("H₂SO₄", ChemFormulaEngine.query("vch2so4").first().text)
        assertEquals("NaCl", ChemFormulaEngine.query("vcnacl").first().text)

        assertEquals(60.0, VModeEngine.evaluateExpression("(12+8)*3")!!, 1e-9)
        assertEquals("壹万贰仟叁佰肆拾伍", VModeEngine.intToChinese(12345L, upper = true))
        val vCalc = VModeEngine.query("v12+34", emptyMap(), provider = EmptyVModeDataProvider)
        assertEquals("46", vCalc.candidates.first().text)

        val buf = PreEditBuffer()
        buf.push("nihao", "nihao", "你好", "你好")
        assertEquals("今天你好", buf.buildQueryContext("今天"))
        assertEquals("nihao", buf.committedRawCode)

        val disp = PinyinDisplayFormatter.formatComposingDisplay("nihao", enablePinyinTypoCorrection = true)
        assertEquals("ni'hao", disp.displayText)
        assertEquals("ni" to "'hao", PinyinDisplayFormatter.splitDisplayAtCursor("nihao", "ni'hao", 2))
        assertEquals(2, PinyinDisplayFormatter.nextSyllableCursor("nihao", 0, forward = true))

        val keys = listOf(
            KeyHitBounds("a", 'a', 0f, 0f, 100f, 100f),
            KeyHitBounds("s", 's', 100f, 0f, 200f, 100f)
        )
        val weights = DynamicKeyHitModel.predictNextLetterWeights("zh", InputLanguage.CHINESE)
        assertTrue((weights['a'] ?: 0f) > 0.5f)
        val hit = DynamicKeyHitModel.resolveKeyHit(98f, 50f, keys, nextWeights = weights)
        assertEquals("a", hit?.id)
        val learned = DynamicKeyHitModel.updateLearnedOffset(null, 65f, 50f, keys[0])
        val serialized = DynamicKeyHitModel.serializeOffsets(mapOf('a' to learned))
        assertEquals(1, DynamicKeyHitModel.parseOffsets(serialized)['a']?.samples)
    }

    @Test
    fun syncPayloadCodecAndMergeEngineRunInPureJvm() {
        val snap = SyncSharedSnapshot(
            deviceId = "jvm-dev-1",
            deviceName = "JVM Test",
            formFactor = SyncDeviceFormFactor.PHONE,
            updatedAt = 1_000L,
            customWords = listOf(SyncCustomWord("ceshi", "测试词", 90_000, updatedAt = 1_000L)),
            learnedWords = listOf(LearnedWordRecord("nihao", "你好", 60_000, 3, 1_000L))
        )
        val encrypted = SyncPayloadCodec.encodeSharedSnapshot(snap, passphrase = "strong-passphrase-123")
        assertTrue(SyncPayloadCodec.isEncryptedEnvelope(encrypted))
        val decoded = SyncPayloadCodec.decodeSharedSnapshot(encrypted, passphrase = "strong-passphrase-123")
        assertEquals(snap.customWords, decoded.customWords)

        try {
            SyncPayloadCodec.decodeSharedSnapshot(encrypted, passphrase = "wrong-passphrase")
            fail("Expected SyncCodecException for wrong passphrase")
        } catch (e: SyncCodecException) {
            assertEquals(SyncErrorCode.WRONG_PASSPHRASE, e.code)
        }

        // Tombstone anti-resurrection check
        val local = SyncLocalState(
            deletedWords = mapOf("ceshi|测试词" to 2_000L)
        )
        val outcome = SyncMergeEngine.merge(
            local = local,
            remotes = listOf(snap),
            remoteLayout = null,
            config = SyncConfig("jvm-local", "Local", SyncDeviceFormFactor.PHONE),
            nowMs = 3_000L
        )
        assertTrue("Deleted word must stay suppressed by newer tombstone", outcome.mergedState.customWords.isEmpty())
    }

    @Test
    fun collocationLmAndLatticeDecoderRunInPureJvmWithMockBackend() {
        // 1. Validate pure ByteBuffer parseMappedGram rejects bad buffer & loads real asset into isolated LM instance
        val lm = PinyinCollocationLm()
        val badBuf = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(null, lm.parseMappedGram(badBuf))

        val assetLm = listOf(
            File("../app/src/main/assets/pinyin_lm.bin"),
            File("app/src/main/assets/pinyin_lm.bin")
        ).firstOrNull { it.isFile }
        if (assetLm != null) {
            assertTrue(lm.loadBuiltInFromSource(FileBinaryBufferSource(assetLm), forceReload = true))
            assertTrue(lm.isLoaded())
            assertTrue(lm.lookupScore("人工智能") > 15.0)
        }

        // 2. Pure JVM PinyinLatticeDecoder test with isolated decoder, in-memory mock backend + epoch invalidation
        val mockDict = mapOf(
            "ni" to listOf("你" to 50_000, "拟" to 10_000),
            "hao" to listOf("好" to 50_000),
            "nihao" to listOf("你好" to 80_000),
            "shijie" to listOf("世界" to 80_000),
            "shi" to listOf("世" to 30_000, "是" to 50_000),
            "jie" to listOf("界" to 30_000)
        )
        val mockBackend = object : LatticeLexiconBackend {
            override fun forEachFullWord(
                code: String,
                syllableLen: Int,
                visitor: (word: String, weight: Int) -> Boolean
            ) {
                val list = mockDict[code] ?: return
                for ((w, wt) in list) {
                    if (w.length == syllableLen && !visitor(w, wt)) break
                }
            }
        }

        val decoder = PinyinLatticeDecoder(defaultBackend = mockBackend, collocationLm = lm)
        val epochBefore = PinyinLexiconEpoch.current()
        decoder.invalidatePrefixCache()
        assertTrue(PinyinLexiconEpoch.current() > epochBefore)

        val res = decoder.composeLatticeSentencesDetailed(
            rawInput = "nihaoshijie",
            options = DecoderOptions(),
            now = 1_760_000_000_000L
        )
        assertTrue("Expected non-empty lattice decode output", res.isNotEmpty())
        assertEquals("你好世界", res.first().text)
    }
}
