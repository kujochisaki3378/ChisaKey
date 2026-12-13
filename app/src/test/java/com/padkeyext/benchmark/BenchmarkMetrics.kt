package com.padkeyext.benchmark

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Metric calculations for ChisaKey Benchmark 0.1.
 *
 * Definitions match `docs/BENCHMARK_0_1_PLAN.md` §4:
 * Top-1 accuracy, Top-3 hit rate, MRR, corpus CER, average / P50 / P95 latency.
 */
object BenchmarkMetrics {

    /** Standard Levenshtein edit distance (insert / delete / substitute = 1). */
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return prev[b.length]
    }

    /**
     * Picks the closest target (minimizing edit distance to [actualTop1]) and returns
     * `editDistance to targetLength`. Ties keep the earlier target (expected first), making the
     * metric deterministic.
     */
    fun computeCaseEditStats(actualTop1: String, targets: List<String>): Pair<Int, Int> {
        if (targets.isEmpty()) return 0 to 0
        var bestDist = Int.MAX_VALUE
        var bestLen = 0
        for (target in targets) {
            val dist = levenshtein(actualTop1, target)
            if (dist < bestDist) {
                bestDist = dist
                bestLen = target.length
            }
        }
        return bestDist to bestLen
    }

    /** Nearest-rank percentile on an already-sorted list; returns 0.0 for empty input. */
    fun percentile(sortedValues: List<Double>, p: Double): Double {
        if (sortedValues.isEmpty()) return 0.0
        if (sortedValues.size == 1) return sortedValues[0]
        val clamped = p.coerceIn(0.0, 100.0)
        val rank = ceil(clamped / 100.0 * sortedValues.size).toInt().coerceAtLeast(1)
        return sortedValues[(rank - 1).coerceIn(0, sortedValues.lastIndex)]
    }

    /** Top-1 / Top-3 / MRR / corpus CER / latency aggregates over all case results. */
    fun aggregate(results: List<CaseEvalResult>): MetricSummary {
        if (results.isEmpty()) {
            return MetricSummary(0, 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0)
        }
        val total = results.size
        val top1 = results.count { it.top1Hit }
        val top3 = results.count { it.top3Hit }
        val mrr = results.sumOf { it.reciprocalRank } / total
        val cer = corpusCer(results)
        val latencies = results.map { it.latencyMs }.sorted()
        val avg = latencies.sum() / total
        return MetricSummary(
            total = total,
            top1Hits = top1,
            top3Hits = top3,
            mrr = mrr,
            cer = cer,
            avgMs = avg,
            p50Ms = percentile(latencies, 50.0),
            p95Ms = percentile(latencies, 95.0)
        )
    }

    /** Sum(editDistance) / Sum(targetLength); 0.0 when no target length is known. */
    fun corpusCer(results: List<CaseEvalResult>): Double {
        val sumDist = results.sumOf { it.editDistance.toLong() }.toDouble()
        val sumLen = results.sumOf { it.targetLength.toLong() }.toDouble()
        return if (sumLen <= 0.0) 0.0 else sumDist / sumLen
    }

    /** Per-category breakdown, sorted by category name for stable reports. */
    fun categorySummaries(results: List<CaseEvalResult>): List<CategorySummary> =
        results.groupBy { it.category }
            .toSortedMap()
            .map { (category, group) ->
                val total = group.size
                CategorySummary(
                    category = category,
                    total = total,
                    top1Hits = group.count { it.top1Hit },
                    top3Hits = group.count { it.top3Hit },
                    mrr = group.sumOf { it.reciprocalRank } / total,
                    cer = corpusCer(group)
                )
            }

    /** Error-category histogram with every enum value present (0 counts included). */
    fun errorCounts(results: List<CaseEvalResult>): Map<ErrorCategory, Int> {
        val counts = LinkedHashMap<ErrorCategory, Int>()
        for (e in ErrorCategory.entries) counts[e] = 0
        for (r in results) counts[r.errorCategory] = (counts[r.errorCategory] ?: 0) + 1
        return counts
    }

    /** Builds the complete metric/category/error sections for a result set. */
    fun summarize(results: List<CaseEvalResult>): Triple<MetricSummary, List<CategorySummary>, Map<ErrorCategory, Int>> =
        Triple(aggregate(results), categorySummaries(results), errorCounts(results))

    /** Top-1 accuracy helper used by tests / CLI formatting. */
    fun accuracy(hits: Int, total: Int): Double = if (total == 0) 0.0 else hits.toDouble() / total

    /** Most severe error category present in [results] (plan §6 severity order), or NONE. */
    fun mostSevereError(results: List<CaseEvalResult>): ErrorCategory {
        val severity = listOf(
            ErrorCategory.NEEDS_MANUAL_REVIEW,
            ErrorCategory.SENTENCE_DECODE_ERROR,
            ErrorCategory.PINYIN_MATCH_FAILED,
            ErrorCategory.CANDIDATE_RECALL_FAILED,
            ErrorCategory.DICT_MISSING,
            ErrorCategory.TYPO_CORRECTION_FAILED,
            ErrorCategory.RANKING_ERROR,
            ErrorCategory.NONE
        )
        val present = results.map { it.errorCategory }.toSet()
        return severity.firstOrNull { it in present } ?: ErrorCategory.NONE
    }
}
