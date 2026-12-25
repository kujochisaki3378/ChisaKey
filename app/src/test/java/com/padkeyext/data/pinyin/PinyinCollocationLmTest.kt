package com.padkeyext.data.pinyin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class PinyinCollocationLmTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun loadLm() {
            val lmFile = listOf(
                File("src/main/assets/pinyin_lm.bin"),
                File("app/src/main/assets/pinyin_lm.bin"),
                File("../app/src/main/assets/pinyin_lm.bin")
            ).firstOrNull { it.isFile }
                ?: error("Cannot locate pinyin_lm.bin from ${File("").absolutePath}")
            PinyinCollocationLm.loadFromFileForTest(lmFile)
        }
    }

    @Test
    fun lmLoadsAndMatchesConcatLookup() {
        assertTrue(PinyinCollocationLm.isLoaded())
        val full = PinyinCollocationLm.lookupScore("前门大街")
        val concat = PinyinCollocationLm.lookupConcatScore("我来到前门", 3, 5, "大街上", 0, 2, false)
        assertTrue("Expected 前门大街 to be present in CKLM, got $full", full > 14.0)
        assertEquals(full, concat, 1e-9)

        val endFull = PinyinCollocationLm.lookupScore("的$")
        val endConcat = PinyinCollocationLm.lookupConcatScore("", 0, 0, "好看的", 2, 3, true)
        assertTrue("Expected 的$ to be present in CKLM, got $endFull", endFull > 12.0)
        assertEquals(endFull, endConcat, 1e-9)
    }

    @Test
    fun collocationsDiscriminateCorrectPhrasesOverHomophones() {
        val pairs = listOf(
            "海淀区" to "海淀去",
            "前门大街" to "前门大姐",
            "分级分类" to "分机分类",
            "一道风景" to "一到风景",
            "好看的" to "好看得"
        )
        for ((good, bad) in pairs) {
            val goodSc = PinyinCollocationLm.lookupScore(good)
            val badSc = PinyinCollocationLm.lookupScore(bad)
            assertTrue(
                "Expected $good ($goodSc) > $bad ($badSc)",
                goodSc > badSc && goodSc > 10.0
            )
        }
        assertTrue(
            "Expected 的$ > 得$",
            PinyinCollocationLm.lookupScore("的$") > PinyinCollocationLm.lookupScore("得$")
        )
    }

    @Test
    fun transitionBonusRewardsCrossBoundaryAndSentenceEnd() {
        val goodBonus = PinyinCollocationLm.transitionBonus("海淀", "区", isSentenceEnd = true)
        val badBonus = PinyinCollocationLm.transitionBonus("海淀", "去", isSentenceEnd = true)
        assertTrue("Expected 海淀|区 ($goodBonus) > 海淀|去 ($badBonus)", goodBonus > badBonus)

        val endGood = PinyinCollocationLm.transitionBonus("好看", "的", isSentenceEnd = true)
        val endBad = PinyinCollocationLm.transitionBonus("好看", "得", isSentenceEnd = true)
        assertTrue("Expected 好看|的$ ($endGood) > 好看|得$ ($endBad)", endGood > endBad)

        for (particle in listOf("吗", "呢", "吧")) {
            val bonus = PinyinCollocationLm.transitionBonus("", particle, isSentenceEnd = true)
            assertTrue("Expected positive sentence-end bonus for $particle$, got $bonus", bonus > 0.0)
        }
    }

    @Test
    fun bigramBonusFastMatchesSlowPathAndPrefixCacheMatchesColdDecode() {
        val dictFile = listOf(
            File("src/main/assets/pinyin_dict.bin"),
            File("app/src/main/assets/pinyin_dict.bin"),
            File("../app/src/main/assets/pinyin_dict.bin")
        ).first { it.isFile }
        val bigramFile = listOf(
            File("src/main/assets/pinyin_bigram.bin"),
            File("app/src/main/assets/pinyin_bigram.bin"),
            File("../app/src/main/assets/pinyin_bigram.bin")
        ).first { it.isFile }
        PinyinDictIndex.loadFromFileForTest(dictFile)
        PinyinBigramIndex.loadFromFileForTest(bigramFile)

        val pairs = listOf(
            "我们" to "的",
            "我要去" to "北京",
            "好看" to "得",
            "高兴" to "地",
            "方案" to "是",
            "天安门" to "广场",
            "不存在" to "词"
        )
        for ((p, n) in pairs) {
            val slow = PinyinBigramIndex.bigramBonus(p, n)
            val fast = PinyinBigramIndex.bigramBonusFast(
                p,
                PinyinBigramIndex.resolveWordId(p),
                PinyinBigramIndex.resolveLastCharId(p),
                n,
                PinyinBigramIndex.resolveWordId(n)
            )
            assertEquals("Mismatch for ($p -> $n)", slow, fast, 1e-12)
        }

        // Incremental prefix cache must produce bit-identical results to cold decode
        val settings = com.padkeyext.data.prefs.PadKeySettings()
        val sample = "kaizhanwangluoyunxingrengongzhineng"
        PinyinLatticeDecoder.invalidatePrefixCache()
        val cold = PinyinLatticeDecoder.composeLatticeSentences(sample, settings, now = 1_760_000_000_000L)

        PinyinLatticeDecoder.invalidatePrefixCache()
        for (len in listOf(8, 12, 18, 26, sample.length)) {
            PinyinLatticeDecoder.composeLatticeSentences(sample.substring(0, len), settings, now = 1_760_000_000_000L)
        }
        val warm = PinyinLatticeDecoder.composeLatticeSentences(sample, settings, now = 1_760_000_000_000L)
        assertEquals("Incremental prefix cache diverged from cold decode", cold, warm)

        // Trailing incomplete syllable must not fabricate multi-syllable tail words (`anqua` -> `安全`, not `安全部`)
        val anqua = PinyinEngine.queryAll("anqua", emptyMap(), settings, now = 1_760_000_000_000L).candidates.map { it.text }
        val idxSafe = anqua.indexOf("安全")
        val idxDept = anqua.indexOf("安全部")
        assertTrue("Expected 安全 in top 3 for anqua, got ${anqua.take(8)}", idxSafe in 0..2)
        assertTrue("Expected 安全 before 安全部 for anqua, got ${anqua.take(8)}", idxDept < 0 || idxSafe < idxDept)
    }

    @Test
    fun prefixCacheInvalidatesWhenFuzzyDisabledPairsChanges() {
        val dictFile = listOf(
            File("src/main/assets/pinyin_dict.bin"),
            File("app/src/main/assets/pinyin_dict.bin"),
            File("../app/src/main/assets/pinyin_dict.bin")
        ).first { it.isFile }
        val bigramFile = listOf(
            File("src/main/assets/pinyin_bigram.bin"),
            File("app/src/main/assets/pinyin_bigram.bin"),
            File("../app/src/main/assets/pinyin_bigram.bin")
        ).first { it.isFile }
        PinyinDictIndex.loadFromFileForTest(dictFile)
        PinyinBigramIndex.loadFromFileForTest(bigramFile)

        // Prefix: "danwei..." where fuzzy an_ang maps "dan" -> "dang" (党/当)
        val prefix = "danweigongzuo"
        val extended = "danweigongzuode"
        val withAnAng = com.padkeyext.data.prefs.PadKeySettings(
            fuzzyNasal = true,
            fuzzyDisabledPairs = emptySet()
        )
        val withoutAnAng = com.padkeyext.data.prefs.PadKeySettings(
            fuzzyNasal = true,
            fuzzyDisabledPairs = setOf("an_ang")
        )

        // Cold decode with an_ang disabled
        PinyinLatticeDecoder.invalidatePrefixCache()
        val coldDisabled = PinyinLatticeDecoder.composeLatticeSentences(
            extended, withoutAnAng, now = 1_760_000_000_000L
        )

        // Warm cache with an_ang enabled, then decode extended with an_ang disabled
        PinyinLatticeDecoder.invalidatePrefixCache()
        PinyinLatticeDecoder.composeLatticeSentences(
            prefix, withAnAng, now = 1_760_000_000_000L
        )
        val warmAfterDisable = PinyinLatticeDecoder.composeLatticeSentences(
            extended, withoutAnAng, now = 1_760_000_000_000L
        )
        assertEquals(
            "Prefix cache must miss when fuzzyDisabledPairs changes",
            0,
            PinyinLatticeDecoder.lastReusedPrefixPositionsForTest
        )
        assertEquals(
            "Prefix cache must not leak stale fuzzy edges when fuzzyDisabledPairs changes",
            coldDisabled,
            warmAfterDisable
        )
    }

    @Test
    fun prefixCacheReusesShuangpinApostrophePrefixesAndMatchesColdDecode() {
        val dictFile = listOf(
            File("src/main/assets/pinyin_dict.bin"),
            File("app/src/main/assets/pinyin_dict.bin"),
            File("../app/src/main/assets/pinyin_dict.bin")
        ).first { it.isFile }
        val bigramFile = listOf(
            File("src/main/assets/pinyin_bigram.bin"),
            File("app/src/main/assets/pinyin_bigram.bin"),
            File("../app/src/main/assets/pinyin_bigram.bin")
        ).first { it.isFile }
        PinyinDictIndex.loadFromFileForTest(dictFile)
        PinyinBigramIndex.loadFromFileForTest(bigramFile)

        val settings = com.padkeyext.data.prefs.PadKeySettings()
        val steps = listOf(
            "kai'zhan'wang'luo",
            "kai'zhan'wang'luo'yun'xing",
            "kai'zhan'wang'luo'yun'xing'ren'gong",
            "kai'zhan'wang'luo'yun'xing'ren'gong'zhi'neng"
        )
        val fullSample = steps.last()

        PinyinLatticeDecoder.invalidatePrefixCache()
        val cold = PinyinLatticeDecoder.composeLatticeSentences(
            fullSample, settings, now = 1_760_000_000_000L
        )

        PinyinLatticeDecoder.invalidatePrefixCache()
        for (step in steps) {
            PinyinLatticeDecoder.composeLatticeSentences(
                step, settings, now = 1_760_000_000_000L
            )
        }
        val reusedOnFinalStep = PinyinLatticeDecoder.lastReusedPrefixPositionsForTest
        assertTrue(
            "Shuangpin apostrophe-delimited input must reuse prefix cache positions, got $reusedOnFinalStep",
            reusedOnFinalStep > 0
        )

        // Compare warm decode on the final step directly against cold decode
        PinyinLatticeDecoder.invalidatePrefixCache()
        for (step in steps.dropLast(1)) {
            PinyinLatticeDecoder.composeLatticeSentences(step, settings, now = 1_760_000_000_000L)
        }
        val warm = PinyinLatticeDecoder.composeLatticeSentences(
            fullSample, settings, now = 1_760_000_000_000L
        )
        assertTrue(PinyinLatticeDecoder.lastReusedPrefixPositionsForTest > 0)
        assertEquals("Warm Shuangpin prefix cache diverged from cold decode", cold, warm)

        // Apostrophe boundary change at the start must never leak mismatched edges
        val withSep = "xi'an'zhong'guo'ren'min'da'xue"
        val withoutSep = "xian'zhong'guo'ren'min'da'xue"
        PinyinLatticeDecoder.invalidatePrefixCache()
        val coldNoSep = PinyinLatticeDecoder.composeLatticeSentences(
            withoutSep, settings, now = 1_760_000_000_000L
        )
        PinyinLatticeDecoder.invalidatePrefixCache()
        PinyinLatticeDecoder.composeLatticeSentences(withSep, settings, now = 1_760_000_000_000L)
        val warmNoSep = PinyinLatticeDecoder.composeLatticeSentences(
            withoutSep, settings, now = 1_760_000_000_000L
        )
        assertEquals(0, PinyinLatticeDecoder.lastReusedPrefixPositionsForTest)
        assertEquals(coldNoSep, warmNoSep)
    }

    @Test
    fun malformedCkbfHeadersAreRejectedBeforeLookupCanThrow() {
        fun buildSyntheticCkbf(
            entryCount: Int = 10,
            arrayLength: Int = 16,
            segmentLength: Int = 4,
            segmentCount: Int = 2,
            segmentCountLength: Int = 8,
            dataOff: Int = 96,
            payloadShorts: Int = arrayLength
        ): File {
            val f = File.createTempFile("ckbf_test_", ".ckbf")
            f.deleteOnExit()
            val totalSize = dataOff + payloadShorts * 2
            val buf = java.nio.ByteBuffer.allocate(maxOf(96, totalSize)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            buf.putInt(0, 0x46424B43) // "CKBF"
            buf.putInt(4, 1) // version 1
            buf.putInt(8, entryCount)
            buf.putInt(12, arrayLength)
            buf.putLong(16, 0x123456789ABCDEF0L)
            buf.putInt(24, segmentLength)
            buf.putInt(28, segmentCount)
            buf.putInt(32, segmentCountLength)
            buf.putInt(36, 4)
            buf.putInt(40, dataOff)
            f.writeBytes(buf.array())
            return f
        }

        val malformedFiles = listOf(
            "zero segmentCountLength" to buildSyntheticCkbf(
                arrayLength = 16, segmentLength = 4, segmentCountLength = 0
            ),
            "negative segmentCountLength" to buildSyntheticCkbf(
                arrayLength = 16, segmentLength = 4, segmentCountLength = -8
            ),
            "segmentCountLength + 2*segmentLength > arrayLength" to buildSyntheticCkbf(
                arrayLength = 16, segmentLength = 4, segmentCountLength = 12
            ),
            "segmentCountLength not multiple of segmentLength (xor overflow)" to buildSyntheticCkbf(
                arrayLength = 13, segmentLength = 4, segmentCountLength = 5
            ),
            "segmentLength*2 int overflow" to buildSyntheticCkbf(
                arrayLength = 16, segmentLength = 1 shl 30, segmentCountLength = 1 shl 30
            )
        )

        try {
            for ((label, badFile) in malformedFiles) {
                org.junit.Assert.assertNull(
                    "validateExternalLmFile must reject malformed CKBF ($label)",
                    PinyinCollocationLm.validateExternalLmFile(badFile)
                )
                org.junit.Assert.assertFalse(
                    "loadExternalGram must reject malformed CKBF ($label)",
                    PinyinCollocationLm.loadExternalGram(badFile)
                )
            }

            // Positive control: valid synthetic CKBF mounts and looks up safely
            val validFile = buildSyntheticCkbf(
                entryCount = 10, arrayLength = 16, segmentLength = 4, segmentCount = 2, segmentCountLength = 8
            )
            assertEquals(10, PinyinCollocationLm.validateExternalLmFile(validFile))
            assertTrue(PinyinCollocationLm.loadExternalGram(validFile))
            assertEquals(0.0, PinyinCollocationLm.lookupScore("测试词组"), 1e-9)
        } finally {
            PinyinCollocationLm.clearExternalGram()
        }
    }
}
