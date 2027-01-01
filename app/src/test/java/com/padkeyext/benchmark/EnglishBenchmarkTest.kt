package com.padkeyext.benchmark

import com.padkeyext.AppContainer
import com.padkeyext.data.english.EnglishDictIndex
import com.padkeyext.data.english.EnglishEngine
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Automated English input benchmark over:
 * 1. Peter Norvig / Birkbeck spell-testset1.txt (270 real typos) & spell-testset2.txt (400 real typos)
 * 2. Modern English IME suite (en_modern_v1.jsonl: contractions, anti-hijack slang/tech words,
 *    prefix completions, mobile QWERTY typos, email domains, next-word predictions).
 */
class EnglishBenchmarkTest {

    companion object {
        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun loadEnglishDict() {
            AppContainer.install(container)
            val dictFile = listOf(
                File("src/main/assets/english_dict.bin"),
                File("app/src/main/assets/english_dict.bin")
            ).first { it.exists() }
            dictFile.inputStream().use { container.englishDictIndex.loadFromStream(it) }
        }

        private fun resolveBenchmarkFile(relPath: String): File {
            return listOf(
                File(relPath),
                File("../$relPath")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate benchmark file '$relPath' from ${File(".").absolutePath}")
        }

        private fun parseNorvigPairs(file: File): List<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>(420)
            file.forEachLine(Charsets.UTF_8) { raw ->
                val line = raw.trim()
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val expected = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                    val wrongs = line.substring(colon + 1).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                    for (w in wrongs) {
                        out.add(w.lowercase(Locale.ROOT) to expected)
                    }
                }
            }
            return out
        }

        private data class ModernCase(val category: String, val input: String, val expected: String)

        private fun parseModernJsonl(file: File): List<ModernCase> {
            val regex = Regex("""\{"category":"([^"]+)","input":"([^"]+)","expected":"([^"]+)"\}""")
            val out = ArrayList<ModernCase>(140)
            file.forEachLine(Charsets.UTF_8) { raw ->
                val m = regex.matchEntire(raw.trim())
                if (m != null) {
                    out.add(ModernCase(m.groupValues[1], m.groupValues[2], m.groupValues[3]))
                }
            }
            return out
        }
    }

    private data class BenchMetrics(
        val name: String,
        val total: Int,
        val top1: Int,
        val top3: Int,
        val anyHit: Int,
        val mrrSum: Double,
        val latenciesMs: List<Double>,
        val misses: List<String>
    ) {
        fun formatSummary(): String {
            val sorted = latenciesMs.sorted()
            val p50 = sorted.getOrNull(sorted.size / 2) ?: 0.0
            val p95 = sorted.getOrNull((sorted.size * 95) / 100) ?: 0.0
            return String.format(
                Locale.US,
                "[%-18s] total=%3d | Top-1=%5.1f%% (%d) | Top-3=%5.1f%% (%d) | Recall=%5.1f%% (%d) | MRR=%.3f | P50=%.2fms P95=%.2fms",
                name, total,
                100.0 * top1 / total.coerceAtLeast(1), top1,
                100.0 * top3 / total.coerceAtLeast(1), top3,
                100.0 * anyHit / total.coerceAtLeast(1), anyHit,
                mrrSum / total.coerceAtLeast(1), p50, p95
            )
        }
    }

    private fun evalSpellPairs(name: String, pairs: List<Pair<String, String>>): BenchMetrics {
        var top1 = 0
        var top3 = 0
        var anyHit = 0
        var mrr = 0.0
        val lat = ArrayList<Double>(pairs.size)
        val misses = ArrayList<String>()

        for ((typo, expected) in pairs) {
            val t0 = System.nanoTime()
            val res = container.englishEngine.queryAll(typo, enableAutoCorrect = true)
            lat.add((System.nanoTime() - t0) / 1_000_000.0)

            // For spell correction evaluation, inspect correction candidates (excluding raw echo if raw != expected)
            val allTexts = res.candidates.map { it.text.lowercase(Locale.ROOT) }
            val corrRank = allTexts.filter { it != typo || it == expected }.indexOf(expected)
            val rawRank = allTexts.indexOf(expected)
            val effRank = if (rawRank == 0) 0 else corrRank

            if (effRank == 0) top1++
            if (effRank in 0..2) top3++
            if (effRank >= 0) {
                anyHit++
                mrr += 1.0 / (effRank + 1.0)
            } else {
                val inDict = container.englishDictIndex.frequencyOf(expected)
                misses.add("$typo -> expected=$expected (dictFreq=$inDict) got=${allTexts.take(4)}")
            }
        }
        return BenchMetrics(name, pairs.size, top1, top3, anyHit, mrr, lat, misses)
    }

    @Test
    fun runEnglishBenchmarkSuite() {
        val devPairs = parseNorvigPairs(resolveBenchmarkFile("benchmark/datasets/english/spell-testset1.txt"))
        val testPairs = parseNorvigPairs(resolveBenchmarkFile("benchmark/datasets/english/spell-testset2.txt"))
        val modernCases = parseModernJsonl(resolveBenchmarkFile("benchmark/datasets/english/en_modern_v1.jsonl"))

        val devMetrics = evalSpellPairs("Norvig-Dev(270)", devPairs)
        val testMetrics = evalSpellPairs("Norvig-Test(400)", testPairs)

        // Evaluate modern suite by category
        val byCat = modernCases.groupBy { it.category }
        val catSummaries = ArrayList<String>()
        var antiHijackFailures = ArrayList<String>()
        var modernMisses = ArrayList<String>()

        for ((cat, cases) in byCat) {
            var top1 = 0
            var top3 = 0
            var anyHit = 0
            var mrr = 0.0
            val lat = ArrayList<Double>(cases.size)

            for (c in cases) {
                val t0 = System.nanoTime()
                val cands = when (cat) {
                    "next_word" -> container.englishEngine.queryNextWordPredictions(c.input).map { it.text }
                    else -> container.englishEngine.queryAll(c.input, enableAutoCorrect = true).candidates.map { it.text }
                }
                lat.add((System.nanoTime() - t0) / 1_000_000.0)

                val rank = when (cat) {
                    "prefix" -> cands.filter { it != c.input }.indexOf(c.expected)
                    else -> cands.indexOf(c.expected)
                }
                if (rank == 0) top1++
                if (rank in 0..2) top3++
                if (rank >= 0) {
                    anyHit++
                    mrr += 1.0 / (rank + 1.0)
                }
                if (cat == "anti_hijack" && rank != 0) {
                    antiHijackFailures.add("${c.input} hijacked by ${cands.take(3)}")
                } else if (cat != "anti_hijack" && rank != 0) {
                    modernMisses.add("[$cat] ${c.input} -> expected=${c.expected}, rank=$rank, got=${cands.take(4)}")
                }
            }
            val m = BenchMetrics("Modern-$cat", cases.size, top1, top3, anyHit, mrr, lat, emptyList())
            catSummaries.add(m.formatSummary())
        }

        println("================ ChisaKey English Benchmark ================")
        println(devMetrics.formatSummary())
        println(testMetrics.formatSummary())
        catSummaries.forEach { println(it) }
        println("Anti-hijack failures (${antiHijackFailures.size}): $antiHijackFailures")
        println("Modern non-Top1 (${modernMisses.size}):")
        modernMisses.take(25).forEach { println("  $it") }
        println("Norvig-Dev sample misses (${devMetrics.misses.size} total, showing 20):")
        devMetrics.misses.take(20).forEach { println("  $it") }
        println("Norvig-Test sample misses (${testMetrics.misses.size} total, showing 20):")
        testMetrics.misses.take(20).forEach { println("  $it") }
        println("============================================================")

        // Hard regression guardrails
        assertTrue("Anti-hijack must have 0 over-corrections (got $antiHijackFailures)", antiHijackFailures.isEmpty())
        assertTrue("Norvig-Dev Top-1 must be >= 73% (got ${devMetrics.formatSummary()})", devMetrics.top1 * 100.0 / devMetrics.total >= 73.0)
        assertTrue("Norvig-Test Top-1 must be >= 73% (got ${testMetrics.formatSummary()})", testMetrics.top1 * 100.0 / testMetrics.total >= 73.0)
    }
}
