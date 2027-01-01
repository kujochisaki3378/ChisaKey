package com.padkeyext.data.pinyin

import com.padkeyext.AppContainer
import com.padkeyext.data.prefs.PadKeySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Allocation, correctness, and latency verification for P1-4 ([DecoderOptions], zero-slice
 * [PinyinSegmenter.isValidSyllable], streaming dictionary scan, and parent-pointer `BeamState`).
 */
class PinyinLatticeDecoderAllocationTest {

    companion object {
        private val SENTENCES_15PLUS = listOf(
            "jintiantianqihao",     // 16 chars
            "woxiangqubeijing",     // 16 chars
            "zhongguorenminha",     // 16 chars
            "mingtianyiqichifan",   // 18 chars
            "xianzaigongzuomang"    // 18 chars
        )

        private const val FIXED_NOW = 1_760_000_000_000L

        /** Recorded pre-P1-4 baseline on this exact 15+ char suite: 1,402,523 B (~1369.7 KB/decode). */
        private const val LEGACY_BASELINE_BYTES_PER_DECODE = 1_402_523.0

        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun setUpDicts() {
            AppContainer.install(container)
            fun findAsset(name: String): File = listOf(
                File("src/main/assets/$name"),
                File("app/src/main/assets/$name"),
                File("../app/src/main/assets/$name")
            ).first { it.isFile }

            container.pinyinDictIndex.loadFromFile(findAsset("pinyin_dict.bin"))
            container.pinyinBigramIndex.loadFromFile(findAsset("pinyin_bigram.bin"))
            container.collocationLm.loadBuiltInFromFile(findAsset("pinyin_lm.bin"))
        }

        private val threadBean: Any by lazy {
            Class.forName("java.lang.management.ManagementFactory")
                .getMethod("getThreadMXBean")
                .invoke(null)!!
        }

        private val getAllocMethod by lazy {
            Class.forName("com.sun.management.ThreadMXBean")
                .getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        }

        private fun currentThreadAllocatedBytes(): Long {
            val tid = Thread.currentThread().id
            return getAllocMethod.invoke(threadBean, tid) as Long
        }
    }

    @Test
    fun zeroSliceIsValidSyllableMatchesStringOverloadWithZeroAlloc() {
        val sample = "zhongguorenmingongheguoxianggang"
        for (s in PinyinSegmenter.allValidSyllables()) {
            val padded = "xx${s}yy"
            assertTrue("Expected valid slice for '$s'", PinyinSegmenter.isValidSyllable(padded, 2, 2 + s.length))
        }
        for (i in sample.indices) {
            for (len in 1..minOf(7, sample.length - i)) {
                val sub = sample.substring(i, i + len)
                assertEquals(
                    "Mismatch for slice '$sub'",
                    PinyinSegmenter.isValidSyllable(sub),
                    PinyinSegmenter.isValidSyllable(sample, i, i + len)
                )
            }
        }
        assertFalse(PinyinSegmenter.isValidSyllable(sample, -1, 2))
        assertFalse(PinyinSegmenter.isValidSyllable(sample, 2, 2))
        assertFalse(PinyinSegmenter.isValidSyllable(sample, 0, sample.length + 1))

        // Verify zero heap allocation across 30,000 slice checks (warm up reflection accessor first)
        var hits = 0
        repeat(2_000) {
            if (PinyinSegmenter.isValidSyllable(sample, 0, 5)) hits++
        }
        repeat(32) { currentThreadAllocatedBytes() }
        val probe0 = currentThreadAllocatedBytes()
        val probe1 = currentThreadAllocatedBytes()
        val callOverhead = (probe1 - probe0).coerceAtLeast(0L)

        val before = currentThreadAllocatedBytes()
        repeat(10_000) {
            if (PinyinSegmenter.isValidSyllable(sample, 0, 5)) hits++
            if (PinyinSegmenter.isValidSyllable(sample, 5, 8)) hits++
            if (PinyinSegmenter.isValidSyllable(sample, 0, 6)) hits++
        }
        val allocBytes = (currentThreadAllocatedBytes() - before - callOverhead).coerceAtLeast(0L)
        assertTrue("Expected hits > 0", hits > 0)
        assertTrue(
            "isValidSyllable(CharSequence, start, end) must allocate ~0 bytes over 30,000 calls, got $allocBytes B",
            allocBytes <= 1024L
        )
    }

    @Test
    fun decoderOptionsCachesBySettingsIdentityAndWithoutFuzzy() {
        val settings = PadKeySettings(fuzzyRetroflex = true, fuzzyNasal = true)
        val opt1 = DecoderOptions.from(settings)
        val opt2 = DecoderOptions.from(settings)
        assertSame("DecoderOptions.from should reuse cached instance for identical settings ref", opt1, opt2)

        val nf1 = opt1.withoutFuzzy()
        val nf2 = opt1.withoutFuzzy()
        assertSame("withoutFuzzy() should reuse cached non-fuzzy instance", nf1, nf2)
        assertFalse(nf1.hasAnyFuzzy)
        assertTrue(opt1.hasAnyFuzzy)
    }

    @Test
    fun benchmark15CharSentenceAllocationDropsOver50Percent() {
        val settings = PadKeySettings(
            fuzzyRetroflex = true,
            fuzzyNasal = true,
            fuzzyInitialNLFR = false
        )
        val options = DecoderOptions.from(settings)

        // Warmup JIT
        repeat(40) { idx ->
            val s = SENTENCES_15PLUS[idx % SENTENCES_15PLUS.size]
            container.pinyinLatticeDecoder.clearPrefixCache()
            val res = container.pinyinLatticeDecoder.composeLatticeSentencesDetailed(s, options, now = FIXED_NOW)
            assertTrue(res.isNotEmpty())
        }

        val iterations = 150
        val sampleOutputs = ArrayList<String>(SENTENCES_15PLUS.size)
        for (s in SENTENCES_15PLUS) {
            container.pinyinLatticeDecoder.clearPrefixCache()
            sampleOutputs.add(
                container.pinyinLatticeDecoder.composeLatticeSentencesDetailed(s, options, now = FIXED_NOW)
                    .first().text
            )
        }

        val allocBefore = currentThreadAllocatedBytes()
        val timeBeforeNs = System.nanoTime()
        var sink = 0
        for (i in 0 until iterations) {
            val s = SENTENCES_15PLUS[i % SENTENCES_15PLUS.size]
            container.pinyinLatticeDecoder.clearPrefixCache()
            val res = container.pinyinLatticeDecoder.composeLatticeSentencesDetailed(s, options, now = FIXED_NOW)
            sink += res.size
        }
        val elapsedNs = System.nanoTime() - timeBeforeNs
        val allocBytes = currentThreadAllocatedBytes() - allocBefore

        val avgBytes = allocBytes.toDouble() / iterations
        val avgMs = elapsedNs / 1_000_000.0 / iterations
        val reductionPct = (1.0 - avgBytes / LEGACY_BASELINE_BYTES_PER_DECODE) * 100.0

        println(
            String.format(
                Locale.US,
                "LATTICE_BENCH_15CHAR: iterations=%d | avg_alloc=%.1f KB/decode (%.0f B) | reduction=%.1f%% vs %.1f KB baseline | avg_latency=%.3f ms/decode | top1=%s | sink=%d",
                iterations,
                avgBytes / 1024.0,
                avgBytes,
                reductionPct,
                LEGACY_BASELINE_BYTES_PER_DECODE / 1024.0,
                avgMs,
                sampleOutputs,
                sink
            )
        )

        assertTrue(sink > 0)
        assertEquals(listOf("今天天气好", "我想去北京", "中国人民哈", "明天一起吃饭", "现在工作忙"), sampleOutputs)
        assertTrue(
            "Expected >= 50% allocation reduction vs 1369.7 KB baseline, got ${String.format(Locale.US, "%.1f%% (%.1f KB)", reductionPct, avgBytes / 1024.0)}",
            reductionPct >= 50.0
        )
    }

    @Test
    fun parentPointerBeamAllocatesFarLessThanStringConcatBeam() {
        // Controlled micro-benchmark directly comparing legacy per-step `text + word` + `settings.copy()`
        // against linked-list parent-pointer beam + cached DecoderOptions on a 15-step beam width 35.
        data class LegacyBeam(val text: String, val score: Double)
        class LinkedBeam(val prev: LinkedBeam?, val word: String, val len: Int, val score: Double) {
            fun build(): String {
                val c = CharArray(len)
                var cur = len
                var n: LinkedBeam? = this
                while (n != null && n.word.isNotEmpty()) {
                    cur -= n.word.length
                    n.word.toCharArray(c, cur, 0, n.word.length)
                    n = n.prev
                }
                return String(c)
            }
        }

        val words = arrayOf("今天", "天气", "真好", "我们", "一起", "去", "北京", "旅游")
        val baseSettings = PadKeySettings(fuzzyRetroflex = true, fuzzyNasal = true)
        val cachedOpt = DecoderOptions.from(baseSettings)

        fun runLegacy(): Int {
            val nf = baseSettings.copy(fuzzyRetroflex = false, fuzzyNasal = false, fuzzyInitialNLFR = false)
            var beam = List(35) { LegacyBeam(words[it % words.size], it.toDouble()) }
            for (step in 0 until 8) {
                val next = ArrayList<LegacyBeam>(35 * 6)
                for (st in beam) {
                    for (e in 0 until 6) {
                        val w = words[(step + e) % words.size]
                        next.add(LegacyBeam(st.text + w, st.score + e))
                    }
                }
                beam = next.subList(0, 35)
            }
            return beam.take(8).sumOf { it.text.length } + if (nf.fuzzyRetroflex) 1 else 0
        }

        fun runLinked(): Int {
            val nf = cachedOpt.withoutFuzzy()
            var beam = List(35) {
                val w = words[it % words.size]
                LinkedBeam(null, w, w.length, it.toDouble())
            }
            for (step in 0 until 8) {
                val next = ArrayList<LinkedBeam>(35 * 6)
                for (st in beam) {
                    for (e in 0 until 6) {
                        val w = words[(step + e) % words.size]
                        next.add(LinkedBeam(st, w, st.len + w.length, st.score + e))
                    }
                }
                beam = next.subList(0, 35)
            }
            return beam.take(8).sumOf { it.build().length } + if (nf.fuzzyRetroflex) 1 else 0
        }

        // Warmup
        repeat(20) {
            assertEquals(runLegacy(), runLinked())
        }

        val b0 = currentThreadAllocatedBytes()
        var sLegacy = 0
        repeat(60) { sLegacy += runLegacy() }
        val legacyAlloc = currentThreadAllocatedBytes() - b0

        val b1 = currentThreadAllocatedBytes()
        var sLinked = 0
        repeat(60) { sLinked += runLinked() }
        val linkedAlloc = currentThreadAllocatedBytes() - b1

        assertEquals(sLegacy, sLinked)
        val dropPct = (1.0 - linkedAlloc.toDouble() / legacyAlloc.toDouble()) * 100.0
        println(
            String.format(
                Locale.US,
                "BEAM_AB_MICROBENCH: legacy=%.1f KB | linked=%.1f KB | drop=%.1f%%",
                legacyAlloc / 1024.0 / 60.0,
                linkedAlloc / 1024.0 / 60.0,
                dropPct
            )
        )
        assertTrue(
            "Expected >= 50% allocation reduction in linked-list beam vs string-concat beam, got ${String.format(Locale.US, "%.1f%%", dropPct)}",
            dropPct >= 50.0
        )
    }
}
