package com.padkeyext.benchmark

import com.padkeyext.data.prefs.SimpleJson
import java.time.OffsetDateTime
import java.util.Locale

/**
 * ChisaKey Benchmark 0.1 — data models, JSONL dataset parsing and result-report serialization.
 *
 * Pure-Kotlin / JVM only: uses the project's [SimpleJson] helper (NOT `org.json.*`, which is
 * stubbed out in local unit tests) so the benchmark framework runs on a plain Gradle unit test
 * without Android runtime.
 */

/** One evaluation case from the JSONL dataset (see `benchmark/datasets/zh_pinyin_v01.jsonl`). */
data class BenchmarkCase(
    val id: String,
    val input: String,
    val expected: String,
    val alternatives: List<String> = emptyList(),
    val category: String,
    val errorType: String = "none",
    val context: String? = null,
    val layout: String? = null,
    val scheme: String? = null
) {
    /** All acceptable outputs for this case (expected first, then alternatives). */
    val targets: List<String> get() = ArrayList<String>(alternatives.size + 1).apply {
        add(expected)
        addAll(alternatives)
    }
}

/** Conservative error attribution for Top-1 misses (never guesses; see plan §5). */
enum class ErrorCategory {
    NONE,
    RANKING_ERROR,
    TYPO_CORRECTION_FAILED,
    DICT_MISSING,
    CANDIDATE_RECALL_FAILED,
    PINYIN_MATCH_FAILED,
    SENTENCE_DECODE_ERROR,
    NEEDS_MANUAL_REVIEW;

    /** Stable lowercase name used in the JSON report / Python CLI. */
    val jsonName: String get() = name.lowercase(Locale.US)
}

/** Per-case evaluation outcome persisted in the report. */
data class CaseEvalResult(
    val caseId: String,
    val category: String,
    val input: String,
    val expected: String,
    val actualTop1: String,
    val topCandidates: List<String>,
    /** 1-based rank of the first accepted target in [topCandidates]; 0 = not recalled. */
    val matchedRank: Int,
    val cer: Double,
    val editDistance: Int,
    val targetLength: Int,
    val latencyMs: Double,
    val errorCategory: ErrorCategory,
    val diagnosisDetail: String
) {
    val top1Hit: Boolean get() = matchedRank == 1
    val top3Hit: Boolean get() = matchedRank in 1..3
    val reciprocalRank: Double get() = if (matchedRank > 0) 1.0 / matchedRank else 0.0
}

/** Aggregate metrics for a whole benchmark run. */
data class MetricSummary(
    val total: Int,
    val top1Hits: Int,
    val top3Hits: Int,
    val mrr: Double,
    val cer: Double,
    val avgMs: Double,
    val p50Ms: Double,
    val p95Ms: Double
) {
    val top1Accuracy: Double get() = if (total == 0) 0.0 else top1Hits.toDouble() / total
    val top3HitRate: Double get() = if (total == 0) 0.0 else top3Hits.toDouble() / total
}

/** Per-category metric breakdown. */
data class CategorySummary(
    val category: String,
    val total: Int,
    val top1Hits: Int,
    val top3Hits: Int,
    val mrr: Double,
    val cer: Double
) {
    val top1Accuracy: Double get() = if (total == 0) 0.0 else top1Hits.toDouble() / total
    val top3HitRate: Double get() = if (total == 0) 0.0 else top3Hits.toDouble() / total
}

/** Full benchmark report, serialized to UTF-8 JSON by [BenchmarkJson.toJson]. */
data class BenchmarkReport(
    val tag: String,
    val profile: String,
    val contextMode: String = "context_aware",
    val gitCommit: String,
    val timestamp: String = OffsetDateTime.now().toString(),
    val dataset: String,
    val caseCount: Int,
    val metrics: MetricSummary,
    val categories: List<CategorySummary>,
    val errorCounts: Map<ErrorCategory, Int>,
    val cases: List<CaseEvalResult>,
    val invariants: Map<String, Int> = emptyMap()
) {
    companion object {
        const val FORMAT_VERSION = "chisakey-benchmark-0.1"
    }
}

// ---------------------------------------------------------------- JSONL parsing

object BenchmarkJsonl {

    /**
     * Parses a JSONL dataset. Blank lines and lines whose first non-space character is `#` are
     * ignored. Malformed lines fail fast with a line number so the dataset stays trustworthy.
     */
    fun parse(text: String): List<BenchmarkCase> {
        val cases = ArrayList<BenchmarkCase>()
        text.split('\n').forEachIndexed { index, rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val obj = SimpleJson.parseObject(line)
                ?: throw IllegalArgumentException("Invalid JSON at dataset line ${index + 1}: $line")
            val id = (obj["id"] as? String)?.trim().orEmpty()
            val input = (obj["input"] as? String)?.trim().orEmpty()
            val expected = (obj["expected"] as? String)?.trim().orEmpty()
            val category = (obj["category"] as? String)?.trim().orEmpty()
            require(id.isNotEmpty()) { "Missing id at dataset line ${index + 1}" }
            require(input.isNotEmpty()) { "Missing input at dataset line ${index + 1}" }
            require(expected.isNotEmpty()) { "Missing expected at dataset line ${index + 1}" }
            require(category.isNotEmpty()) { "Missing category at dataset line ${index + 1}" }
            cases.add(
                BenchmarkCase(
                    id = id,
                    input = input,
                    expected = expected,
                    alternatives = obj["alternatives"].asStringList(),
                    category = category,
                    errorType = (obj["error_type"] as? String)?.trim().orEmpty().ifEmpty { "none" },
                    context = (obj["context"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                    layout = (obj["layout"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                    scheme = (obj["scheme"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }
        return cases
    }

    fun parseFile(file: java.io.File): List<BenchmarkCase> =
        parse(file.readText(Charsets.UTF_8))
}

// ---------------------------------------------------------------- JSON writer

object BenchmarkJson {

    /** Serializes a full [BenchmarkReport] as pretty-printed, UTF-8-safe JSON. */
    fun toJson(report: BenchmarkReport): String = buildString {
        append("{\n")
        append("  \"benchmark\": \"").append(BenchmarkReport.FORMAT_VERSION).append("\",\n")
        append("  \"tag\": ").append(str(report.tag)).append(",\n")
        append("  \"profile\": ").append(str(report.profile)).append(",\n")
        append("  \"context_mode\": ").append(str(report.contextMode)).append(",\n")
        append("  \"git_commit\": ").append(str(report.gitCommit)).append(",\n")
        append("  \"timestamp\": ").append(str(report.timestamp)).append(",\n")
        append("  \"dataset\": ").append(str(report.dataset)).append(",\n")
        append("  \"case_count\": ").append(report.caseCount).append(",\n")
        append("  \"metrics\": ").append(metricsJson(report.metrics)).append(",\n")
        append("  \"categories\": [\n")
        report.categories.forEachIndexed { i, c ->
            append("    {")
            append("\"category\": ").append(str(c.category)).append(", ")
            append("\"total\": ").append(c.total).append(", ")
            append("\"top1_hits\": ").append(c.top1Hits).append(", ")
            append("\"top3_hits\": ").append(c.top3Hits).append(", ")
            append("\"mrr\": ").append(num(c.mrr)).append(", ")
            append("\"cer\": ").append(num(c.cer))
            append("}")
            append(if (i == report.categories.lastIndex) "\n" else ",\n")
        }
        append("  ],\n")
        append("  \"error_counts\": {\n")
        val ordered = ErrorCategory.entries
        ordered.forEachIndexed { i, e ->
            append("    ").append(str(e.jsonName)).append(": ").append(report.errorCounts[e] ?: 0)
            append(if (i == ordered.lastIndex) "\n" else ",\n")
        }
        append("  },\n")
        if (report.invariants.isNotEmpty()) {
            append("  \"invariants\": {\n")
            val invEntries = report.invariants.entries.toList()
            invEntries.forEachIndexed { i, (k, v) ->
                append("    ").append(str(k)).append(": ").append(v)
                append(if (i == invEntries.lastIndex) "\n" else ",\n")
            }
            append("  },\n")
        }
        append("  \"cases\": [\n")
        report.cases.forEachIndexed { i, c ->
            append("    {")
            append("\"id\": ").append(str(c.caseId)).append(", ")
            append("\"category\": ").append(str(c.category)).append(", ")
            append("\"input\": ").append(str(c.input)).append(", ")
            append("\"expected\": ").append(str(c.expected)).append(", ")
            append("\"actual_top1\": ").append(str(c.actualTop1)).append(", ")
            append("\"top_candidates\": [").append(c.topCandidates.take(10).joinToString(", ") { str(it) }).append("], ")
            append("\"matched_rank\": ").append(c.matchedRank).append(", ")
            append("\"cer\": ").append(num(c.cer)).append(", ")
            append("\"edit_distance\": ").append(c.editDistance).append(", ")
            append("\"target_length\": ").append(c.targetLength).append(", ")
            append("\"latency_ms\": ").append(num(c.latencyMs)).append(", ")
            append("\"error_category\": ").append(str(c.errorCategory.jsonName)).append(", ")
            append("\"diagnosis_detail\": ").append(str(c.diagnosisDetail))
            append("}")
            append(if (i == report.cases.lastIndex) "\n" else ",\n")
        }
        append("  ]\n")
        append("}\n")
    }

    private fun metricsJson(m: MetricSummary): String = String.format(
        Locale.US,
        "{\"top1_accuracy\": %s, \"top3_hit_rate\": %s, \"mrr\": %s, \"cer\": %s, " +
            "\"avg_ms\": %s, \"p50_ms\": %s, \"p95_ms\": %s, \"total\": %d, \"top1_hits\": %d, \"top3_hits\": %d}",
        num(m.top1Accuracy), num(m.top3HitRate), num(m.mrr), num(m.cer),
        num(m.avgMs), num(m.p50Ms), num(m.p95Ms), m.total, m.top1Hits, m.top3Hits
    )

    private fun str(value: String): String = "\"" + SimpleJson.escapeString(value) + "\""

    private fun num(value: Double): String {
        if (!value.isFinite()) return "0.0"
        return String.format(Locale.US, "%.6f", value)
    }
}

// ---------------------------------------------------------------- helpers

private fun Any?.asStringList(): List<String> {
    val list = this as? List<*> ?: return emptyList()
    return list.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }
}
