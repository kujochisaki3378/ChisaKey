package com.padkeyext.benchmark

import com.padkeyext.AppContainer
import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.pinyin.ImeCandidate
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinCollocationLm
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinFuzzyCorrector
import com.padkeyext.data.pinyin.PinyinSegmenter
import com.padkeyext.data.pinyin.ShuangpinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.SimpleJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * ChisaKey Benchmark 0.1 runner + framework self-tests.
 *
 * Fast framework tests always run as part of `testDebugUnitTest`. The real evaluation only runs
 * when `CHISA_BENCH_RUN=1` is set (so a normal unit-test run stays fast and offline):
 *
 * ```
 * CHISA_BENCH_RUN=1 CHISA_BENCH_DATASET=benchmark/datasets/zh_pinyin_v01.jsonl \
 *   CHISA_BENCH_OUTPUT=benchmark/results/latest.json CHISA_BENCH_TAG=dev \
 *   ./gradlew testDebugUnitTest --tests com.padkeyext.benchmark.ChisaBenchmarkRunnerTest
 * ```
 *
 * No production code is modified: the runner uses the existing headless test entry points
 * (`PinyinEngine.queryAll` / `T9PinyinEngine.queryForLayout` + mmap `loadFromFileForTest` loaders).
 */
class ChisaBenchmarkRunnerTest {

    companion object {
        /** Deterministic frozen clock so timing/TTL behaviour is reproducible across runs. */
        const val FIXED_NOW: Long = 1_760_000_000_000L

        private const val DEFAULT_DATASET = "benchmark/datasets/zh_pinyin_v01.jsonl"
        private const val DEFAULT_OUTPUT = "benchmark/results/latest.json"
        private const val WARMUP_RUNS = 20

        private val LAYOUT_IDS = setOf("qwerty26", "t9", "compact14", "compact18")

        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun loadRealMmapAssets() {
            AppContainer.install(container)
            val dictFile = firstExisting(
                "src/main/assets/pinyin_dict.bin",
                "app/src/main/assets/pinyin_dict.bin",
                "../app/src/main/assets/pinyin_dict.bin"
            ) ?: error("Cannot locate pinyin_dict.bin from ${File("").absolutePath}")
            container.pinyinDictIndex.loadFromFile(dictFile)

            val bigramFile = firstExisting(
                "src/main/assets/pinyin_bigram.bin",
                "app/src/main/assets/pinyin_bigram.bin",
                "../app/src/main/assets/pinyin_bigram.bin"
            ) ?: error("Cannot locate pinyin_bigram.bin from ${File("").absolutePath}")
            container.pinyinBigramIndex.loadFromFile(bigramFile)

            val lmFile = firstExisting(
                "src/main/assets/pinyin_lm.bin",
                "app/src/main/assets/pinyin_lm.bin",
                "../app/src/main/assets/pinyin_lm.bin"
            )
            if (lmFile != null) {
                container.collocationLm.loadBuiltInFromFile(lmFile)
            }
        }

        private fun firstExisting(vararg paths: String): File? =
            paths.map { File(it) }.firstOrNull { it.isFile }

        private fun repoRoot(): File {
            var dir = File("").absoluteFile
            while (dir.parentFile != null) {
                if (File(dir, "settings.gradle.kts").isFile || File(dir, ".git").isDirectory) return dir
                dir = dir.parentFile!!
            }
            return File("").absoluteFile
        }

        private fun resolveInput(pathSpec: String): File {
            val file = File(pathSpec)
            if (file.isAbsolute) return file
            return listOf(File(repoRoot(), pathSpec), File(File("").absoluteFile, pathSpec))
                .firstOrNull { it.isFile }
                ?: File(repoRoot(), pathSpec)
        }

        private fun resolveOutput(pathSpec: String): File {
            val file = File(pathSpec)
            return if (file.isAbsolute) file else File(repoRoot(), pathSpec)
        }

        private fun envOr(name: String, default: String): String =
            System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() } ?: default

        internal fun isIgnoreContextEnv(raw: String?): Boolean {
            val normalized = raw?.trim()?.lowercase(Locale.US) ?: return false
            return normalized == "1" || normalized == "true"
        }

        internal fun resolveContextForCase(rawContext: String?, ignoreContext: Boolean): String =
            if (ignoreContext) "" else rawContext.orEmpty()

        private fun settingsForProfile(profile: String): PadKeySettings = when (profile) {
            "default", "" -> PadKeySettings()
            "strict" -> PadKeySettings(
                fuzzyRetroflex = false,
                fuzzyNasal = false,
                fuzzyInitialNLFR = false,
                enablePinyinTypoCorrection = false
            )
            "fuzzy_all" -> PadKeySettings(
                fuzzyRetroflex = true,
                fuzzyNasal = true,
                fuzzyInitialNLFR = true
            )
            "with_ext_sim" -> PadKeySettings()
            else -> throw IllegalArgumentException("Unknown CHISA_BENCH_PROFILE: $profile")
        }

        private fun layoutForId(id: String): ChineseKeyLayout = when (id) {
            "qwerty26", "26" -> ChineseKeyLayout.QWERTY_26
            "t9", "9" -> ChineseKeyLayout.T9_9
            "compact14", "14" -> ChineseKeyLayout.COMPACT_14
            "compact18", "18" -> ChineseKeyLayout.COMPACT_18
            else -> throw IllegalArgumentException("Unknown layout: $id")
        }

        private fun schemeForId(id: String): ShuangpinScheme = when (id) {
            "off", "" -> ShuangpinScheme.OFF
            "xiaohe" -> ShuangpinScheme.XIAOHE
            "ziranma", "zrm" -> ShuangpinScheme.ZIRANMA
            "mspy", "ms" -> ShuangpinScheme.MSPY
            "sogou", "abc" -> ShuangpinScheme.SOGOU
            else -> throw IllegalArgumentException("Unknown scheme: $id")
        }

        /** Deterministic synthetic extension dictionary used by the `with_ext_sim` stress profile. */
        private fun syntheticExtensionEntries(): Pair<Map<String, List<Pair<String, Int>>>, Map<String, List<Pair<String, Int>>>> =
            mapOf(
                "ceshide" to listOf("测试的" to 100),
                "nihao" to listOf("尼豪" to 1, "你豪" to 1),
                "zhongguo" to listOf("中帼" to 1),
                "zzzz" to listOf("扩展压力测试词" to 999_999)
            ) to mapOf(
                "zzz" to listOf("扩展压力测试词" to 999_999)
            )

        /** Loads real Rime `.dict.yaml` / `.tsv` files into ExtensionDictManager for B7 anti-pollution testing. */
        private fun loadExternalExtDictFiles(pathListSpec: String): Int {
            val files = pathListSpec.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { resolveInput(it) }
            val parsed = LinkedHashMap<String, Pair<Int, String>>(32_768)
            for (f in files) {
                require(f.isFile) { "CHISA_BENCH_EXT_DICT file not found: ${f.absolutePath}" }
                container.extensionDictManager.parseRimeOrWordListIntoWithAbbr(f.readText(Charsets.UTF_8), parsed)
            }
            val merged = HashMap<String, MutableList<Pair<String, Int>>>(16_384)
            val mergedAbbr = HashMap<String, MutableList<Pair<String, Int>>>(8_192)
            for ((key, wtAndAbbr) in parsed) {
                val tab = key.indexOf('\t')
                if (tab <= 0) continue
                val code = key.substring(0, tab)
                val word = key.substring(tab + 1)
                val (weight, abbr) = wtAndAbbr
                val bucket = merged.getOrPut(code) { ArrayList(2) }
                if (bucket.none { it.first == word } && bucket.size < 24) {
                    bucket.add(word to weight)
                }
                if (abbr.length in 2..8) {
                    val aBucket = mergedAbbr.getOrPut(abbr) { ArrayList(4) }
                    if (aBucket.none { it.first == word } && aBucket.size < 32) {
                        aBucket.add(word to weight)
                    }
                }
            }
            merged.values.forEach { if (it.size > 1) it.sortByDescending { p -> p.second } }
            mergedAbbr.values.forEach { if (it.size > 1) it.sortByDescending { p -> p.second } }
            container.extensionDictManager.setInMemoryEntries(merged, mergedAbbr)
            return parsed.size
        }

        private fun resetEngineState() {
            AppContainer.install(container)
            container.pinyinEngine.clearAllDemotions()
            container.pinyinEngine.updateUserWords(emptyList())
            container.pinyinBigramIndex.clearUserBigrams()
            container.extensionDictManager.setInMemoryEntries(emptyMap())
        }

        /** Pinyin readings for a Chinese string (bounded cartesian product; deterministic order). */
        private fun expectedPinyinCodes(expected: String, maxCodes: Int = 16, readingsPerChar: Int = 3): List<String> {
            var acc = listOf("")
            for (ch in expected) {
                val readings = container.pinyinDictIndex.lookupPinyinsForChar(ch).take(readingsPerChar)
                if (readings.isEmpty()) return emptyList()
                val next = ArrayList<String>(acc.size * readings.size)
                for (prefix in acc) {
                    for (reading in readings) {
                        next.add(prefix + reading)
                        if (next.size >= maxCodes) break
                    }
                    if (next.size >= maxCodes) break
                }
                acc = next
                if (acc.isEmpty()) break
            }
            return acc
        }

        private fun anyCandidate(query: () -> List<String>, expected: String): Boolean =
            runCatching { query().any { it == expected } }.getOrDefault(false)
    }

    @Before
    fun setUp() {
        resetEngineState()
    }

    @After
    fun tearDown() {
        resetEngineState()
    }

    // ------------------------------------------------------------ framework self-tests

    @Test
    fun testJsonlParsingAndSerialization() {
        val jsonl = """
            # dataset comment line (ignored)

            {"id":"daily_001","input":"nihao","expected":"你好","alternatives":["妳好"],"category":"daily_phrase","error_type":"none"}
            {"id":"ambig_001","input":"xi'an","expected":"西安","alternatives":[],"category":"ambiguous_split","error_type":"none","context":"我想去"}
            {"id":"typo_001","input":"zhnegde","expected":"真的","alternatives":[],"category":"typo","error_type":"adjacent_swap"}
        """.trimIndent()

        val cases = BenchmarkJsonl.parse(jsonl)
        assertEquals(3, cases.size)
        assertEquals("daily_001", cases[0].id)
        assertEquals("你好", cases[0].expected)
        assertEquals(listOf("你好", "妳好"), cases[0].targets)
        assertEquals("我想去", cases[1].context)
        assertEquals("adjacent_swap", cases[2].errorType)

        val result = CaseEvalResult(
            caseId = "daily_001",
            category = "daily_phrase",
            input = "nihao",
            expected = "你好",
            actualTop1 = "你好",
            topCandidates = listOf("你好", "尼好"),
            matchedRank = 1,
            cer = 0.0,
            editDistance = 0,
            targetLength = 2,
            latencyMs = 1.25,
            errorCategory = ErrorCategory.NONE,
            diagnosisDetail = "Top-1 hit \"quoted\" 中文"
        )
        val report = BenchmarkReport(
            tag = "unit",
            profile = "default",
            gitCommit = "test",
            dataset = "benchmark/datasets/zh_pinyin_v01.jsonl",
            caseCount = 1,
            metrics = BenchmarkMetrics.aggregate(listOf(result)),
            categories = BenchmarkMetrics.categorySummaries(listOf(result)),
            errorCounts = BenchmarkMetrics.errorCounts(listOf(result)),
            cases = listOf(result)
        )
        val json = BenchmarkJson.toJson(report)
        val parsed = SimpleJson.parseObject(json)
        assertNotNull("serialized report must be valid JSON", parsed)
        assertEquals("chisakey-benchmark-0.1", parsed!!["benchmark"])
        assertEquals("unit", parsed["tag"])
        assertEquals(1, (parsed["case_count"] as? Number)?.toInt())
        val metrics = parsed["metrics"] as? Map<*, *> ?: error("metrics object missing")
        assertEquals(1.0, (metrics["top1_accuracy"] as? Number)?.toDouble() ?: -1.0, 1e-9)
        val parsedCases = parsed["cases"] as? List<*> ?: error("cases array missing")
        assertEquals(1, parsedCases.size)
    }

    @Test
    fun testMetricsCalculation() {
        assertEquals(3, BenchmarkMetrics.levenshtein("kitten", "sitting"))
        assertEquals(0, BenchmarkMetrics.levenshtein("你好", "你好"))
        assertEquals(2, BenchmarkMetrics.levenshtein("你好", ""))
        assertEquals(1, BenchmarkMetrics.levenshtein("abc", "abd"))

        assertEquals(0 to 2, BenchmarkMetrics.computeCaseEditStats("你好", listOf("你好", "尼好")))
        assertEquals(1 to 2, BenchmarkMetrics.computeCaseEditStats("尼好", listOf("你好", "泥号")))
        assertEquals(0 to 0, BenchmarkMetrics.computeCaseEditStats("abc", emptyList()))

        val sorted = (1..100).map { it.toDouble() }
        assertEquals(50.0, BenchmarkMetrics.percentile(sorted, 50.0), 1e-9)
        assertEquals(95.0, BenchmarkMetrics.percentile(sorted, 95.0), 1e-9)
        assertEquals(0.0, BenchmarkMetrics.percentile(emptyList(), 95.0), 1e-9)

        fun result(rank: Int, dist: Int, len: Int, ms: Double) = CaseEvalResult(
            caseId = "c$rank-$dist-$len",
            category = "daily_phrase",
            input = "x",
            expected = "y",
            actualTop1 = "z",
            topCandidates = emptyList(),
            matchedRank = rank,
            cer = if (len > 0) dist.toDouble() / len else 0.0,
            editDistance = dist,
            targetLength = len,
            latencyMs = ms,
            errorCategory = if (rank == 1) ErrorCategory.NONE else ErrorCategory.RANKING_ERROR,
            diagnosisDetail = "test"
        )

        val results = listOf(
            result(1, 0, 2, 1.0),
            result(2, 1, 2, 2.0),
            result(0, 2, 2, 3.0),
            result(0, 0, 2, 4.0)
        )
        val summary = BenchmarkMetrics.aggregate(results)
        assertEquals(4, summary.total)
        assertEquals(1, summary.top1Hits)          // only rank==1 counts as Top-1 hit
        assertEquals(2, summary.top3Hits)          // ranks 1 and 2
        assertEquals((1.0 + 0.5 + 0.0 + 0.0) / 4, summary.mrr, 1e-9)
        assertEquals(3.0 / 8.0, summary.cer, 1e-9) // (0+1+2+0) / (2+2+2+2)
        assertEquals(2.5, summary.avgMs, 1e-9)
        assertEquals(2.0, summary.p50Ms, 1e-9)
        assertEquals(4.0, summary.p95Ms, 1e-9)

        val categories = BenchmarkMetrics.categorySummaries(results)
        assertEquals(1, categories.size)
        assertEquals(4, categories[0].total)
        assertFalse(BenchmarkMetrics.errorCounts(results).isEmpty())
        assertEquals(ErrorCategory.RANKING_ERROR, BenchmarkMetrics.mostSevereError(results))
    }

    @Test
    fun testErrorClassifierConservativeRules() {
        val case = BenchmarkCase(
            id = "t",
            input = "ceshi",
            expected = "测试",
            category = "daily_phrase"
        )
        fun evidence(
            rank: Int,
            typoLike: Boolean = false,
            typoVariants: List<String> = emptyList(),
            directHit: Boolean = false,
            inDict: Boolean = true,
            charsKnown: Boolean = true,
            legal: Boolean = true,
            sentence: Boolean = false,
            latticeHas: Boolean = false
        ) = ClassifierEvidence(
            matchedRank = rank,
            typoLike = typoLike,
            typoVariants = typoVariants,
            directExpectedHit = directHit,
            expectedInDict = inDict,
            expectedCharsKnown = charsKnown,
            inputLegallySegmentable = legal,
            sentenceLike = sentence,
            latticeContainsExpected = latticeHas,
            inputSyllables = listOf("ce", "shi")
        )

        assertEquals(ErrorCategory.NONE, BenchmarkErrorClassifier.classify(case, evidence(1)).first)
        assertEquals(ErrorCategory.RANKING_ERROR, BenchmarkErrorClassifier.classify(case, evidence(2)).first)
        assertEquals(
            ErrorCategory.TYPO_CORRECTION_FAILED,
            BenchmarkErrorClassifier.classify(case.copy(errorType = "adjacent_swap"), evidence(0, typoLike = true, directHit = true)).first
        )
        assertEquals(
            ErrorCategory.DICT_MISSING,
            BenchmarkErrorClassifier.classify(case, evidence(0, charsKnown = false)).first
        )
        assertEquals(
            ErrorCategory.DICT_MISSING,
            BenchmarkErrorClassifier.classify(case, evidence(0, inDict = false)).first
        )
        assertEquals(
            ErrorCategory.CANDIDATE_RECALL_FAILED,
            BenchmarkErrorClassifier.classify(case, evidence(0)).first
        )
        assertEquals(
            ErrorCategory.PINYIN_MATCH_FAILED,
            BenchmarkErrorClassifier.classify(case, evidence(0, legal = false)).first
        )
        assertEquals(
            ErrorCategory.SENTENCE_DECODE_ERROR,
            BenchmarkErrorClassifier.classify(case.copy(category = "sentence"), evidence(0, sentence = true)).first
        )
        // No unique evidence chain -> manual review fallback (never guess).
        assertEquals(
            ErrorCategory.NEEDS_MANUAL_REVIEW,
            BenchmarkErrorClassifier.classify(case.copy(category = "sentence"), evidence(0, sentence = true, latticeHas = true)).first
        )
        assertTrue(BenchmarkErrorClassifier.isTypoCase(case.copy(errorType = "wrong_key")))
        assertFalse(BenchmarkErrorClassifier.isTypoCase(case.copy(errorType = "none")))
    }

    @Test
    fun testContextModeEnvAndSerialization() {
        assertTrue(isIgnoreContextEnv("1"))
        assertTrue(isIgnoreContextEnv("true"))
        assertTrue(isIgnoreContextEnv(" TRUE "))
        assertFalse(isIgnoreContextEnv("0"))
        assertFalse(isIgnoreContextEnv("false"))
        assertFalse(isIgnoreContextEnv(""))
        assertFalse(isIgnoreContextEnv(null))

        assertEquals("", resolveContextForCase("我想去", ignoreContext = true))
        assertEquals("我想去", resolveContextForCase("我想去", ignoreContext = false))
        assertEquals("", resolveContextForCase(null, ignoreContext = false))

        val statelessReport = BenchmarkReport(
            tag = "ctx_unit",
            profile = "strict",
            contextMode = "stateless",
            gitCommit = "test",
            dataset = "benchmark/datasets/blind_v2.jsonl",
            caseCount = 0,
            metrics = BenchmarkMetrics.aggregate(emptyList()),
            categories = emptyList(),
            errorCounts = BenchmarkMetrics.errorCounts(emptyList()),
            cases = emptyList()
        )
        val parsedStateless = SimpleJson.parseObject(BenchmarkJson.toJson(statelessReport))
        assertNotNull(parsedStateless)
        assertEquals("stateless", parsedStateless!!["context_mode"])

        val awareReport = statelessReport.copy(contextMode = "context_aware")
        val parsedAware = SimpleJson.parseObject(BenchmarkJson.toJson(awareReport))
        assertNotNull(parsedAware)
        assertEquals("context_aware", parsedAware!!["context_mode"])
    }

    // ------------------------------------------------------------ env-gated real benchmark

    @Test
    fun runBenchmarkFromEnv() {
        Assume.assumeTrue(
            "CHISA_BENCH_RUN != 1: skipping the real benchmark run (framework self-tests still ran)",
            System.getenv("CHISA_BENCH_RUN") == "1"
        )
        runBenchmark()
    }

    private fun runBenchmark() {
        val datasetSpec = envOr("CHISA_BENCH_DATASET", DEFAULT_DATASET)
        val datasetFile = resolveInput(datasetSpec)
        require(datasetFile.isFile) { "Benchmark dataset not found: ${datasetFile.absolutePath}" }
        val outputFile = resolveOutput(envOr("CHISA_BENCH_OUTPUT", DEFAULT_OUTPUT))
        val tag = envOr("CHISA_BENCH_TAG", "dev")
        val profile = envOr("CHISA_BENCH_PROFILE", "default")
        val gitCommit = envOr("CHISA_BENCH_GIT_COMMIT", "unknown")
        val ignoreContext = isIgnoreContextEnv(System.getenv("CHISA_BENCH_IGNORE_CONTEXT"))
        val contextMode = if (ignoreContext) "stateless" else "context_aware"
        val globalLayout = envOr("CHISA_BENCH_LAYOUT", "qwerty26")
        val globalScheme = envOr("CHISA_BENCH_SCHEME", "off")
        require(globalLayout in LAYOUT_IDS) { "Unsupported CHISA_BENCH_LAYOUT=$globalLayout" }
        schemeForId(globalScheme) // validate early

        val cases = BenchmarkJsonl.parseFile(datasetFile)
        require(cases.isNotEmpty()) { "Benchmark dataset is empty: ${datasetFile.absolutePath}" }

        val settings = settingsForProfile(profile)
        resetEngineState()
        val gramSpec = System.getenv("CHISA_BENCH_GRAM")?.trim().orEmpty()
        if (gramSpec.isNotEmpty()) {
            val gramFile = resolveInput(gramSpec)
            require(container.collocationLm.loadExternalGram(gramFile)) {
                "Failed to load CHISA_BENCH_GRAM: ${gramFile.absolutePath}"
            }
            val scaleSpec = System.getenv("CHISA_BENCH_GRAM_SCALE")?.trim().orEmpty()
            if (scaleSpec.isNotEmpty()) {
                container.collocationLm.withGramScaleOverride(scaleSpec.toDouble())
            }
            println(
                "Loaded CHISA_BENCH_GRAM: ${gramFile.absolutePath} " +
                    "(scale=${scaleSpec?.toDoubleOrNull() ?: PinyinCollocationLm.GRAM_COLLOCATION_SCALE})"
            )
        }
        val extDictSpec = System.getenv("CHISA_BENCH_EXT_DICT")?.trim().orEmpty()
        if (extDictSpec.isNotEmpty()) {
            val loadedExt = loadExternalExtDictFiles(extDictSpec)
            println("Loaded CHISA_BENCH_EXT_DICT: $loadedExt entries from $extDictSpec")
        } else if (profile == "with_ext_sim") {
            val (full, abbr) = syntheticExtensionEntries()
            container.extensionDictManager.setInMemoryEntries(full, abbr)
        }

        try {
            // Warm-up: 20 deterministic query runs before any measurement (plan §4).
            for (i in 0 until WARMUP_RUNS) {
                queryCandidatesRaw(cases[i % cases.size], globalLayout, globalScheme, settings, ignoreContext)
            }

            val results = ArrayList<CaseEvalResult>(cases.size)
            var invSymbolTop1Hijacks = 0
            var invAbbrMissingSingleChar = 0
            var invAbbrMissingPrefixWord = 0
            var invEmptyCandidates = 0
            var invCoreWordBehindSingleChar = 0
            for (case in cases) {
                val startedAtNs = System.nanoTime()
                val rawCandidates = queryCandidatesRaw(case, globalLayout, globalScheme, settings, ignoreContext)
                val latencyMs = (System.nanoTime() - startedAtNs) / 1_000_000.0
                val candidates = rawCandidates.map { it.text }
                val eval = evaluateCase(case, candidates, latencyMs, settings)
                results.add(eval)

                // Hard CI invariants
                if (rawCandidates.isEmpty()) {
                    invEmptyCandidates++
                }
                if (rawCandidates.firstOrNull()?.isSymbol == true && rawCandidates.any { !it.isSymbol }) {
                    invSymbolTop1Hijacks++
                }
                val cleanInp = case.input.lowercase().replace("'", "")
                val isPureInitials = case.category in setOf("b4_initials", "b4_fast_initials", "b4_long_initials") ||
                    (cleanInp.length >= 2 && cleanInp.all { PinyinSegmenter.isValidInitial(it.toString()) })
                if (isPureInitials) {
                    val firstSeg = PinyinSegmenter.segment(cleanInp).firstOrNull().orEmpty()
                    val firstConsumed = firstSeg.length.coerceAtLeast(1)
                    if (rawCandidates.none { !it.isSymbol && it.text.length == 1 && it.consumedLength in 1..firstConsumed }) {
                        invAbbrMissingSingleChar++
                    }
                    if (cleanInp.length >= 3 &&
                        rawCandidates.none { !it.isSymbol && it.text.length >= 2 && it.consumedLength in 2 until cleanInp.length }
                    ) {
                        invAbbrMissingPrefixWord++
                    }
                }
                if (case.errorType == "none" &&
                    case.expected.length >= 2 &&
                    eval.matchedRank >= 2 &&
                    rawCandidates.firstOrNull()?.text?.length == 1 &&
                    PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(case.input)) == 0
                ) {
                    invCoreWordBehindSingleChar++
                }
            }

            val invariants = linkedMapOf(
                "symbol_top1_hijacks" to invSymbolTop1Hijacks,
                "abbr_missing_single_char" to invAbbrMissingSingleChar,
                "abbr_missing_prefix_word" to invAbbrMissingPrefixWord,
                "empty_candidates" to invEmptyCandidates,
                "core_word_behind_single_char" to invCoreWordBehindSingleChar
            )
            val summary = BenchmarkMetrics.aggregate(results)
            val report = BenchmarkReport(
                tag = tag,
                profile = profile,
                contextMode = contextMode,
                gitCommit = gitCommit,
                timestamp = java.time.OffsetDateTime.now().toString(),
                dataset = datasetSpec,
                caseCount = cases.size,
                metrics = summary,
                categories = BenchmarkMetrics.categorySummaries(results),
                errorCounts = BenchmarkMetrics.errorCounts(results),
                cases = results,
                invariants = invariants
            )
            outputFile.parentFile?.mkdirs()
            outputFile.writeText(BenchmarkJson.toJson(report), Charsets.UTF_8)

            printSummary(report, outputFile)
        } finally {
            container.collocationLm.withGramScaleOverride(null)
            container.collocationLm.clearExternalGram()
            container.extensionDictManager.setInMemoryEntries(emptyMap())
            resetEngineState()
        }
    }

    private val shuangpinInverseCache = HashMap<ShuangpinScheme, Map<String, String>>()

    private fun encodeFullPinyinToShuangpin(fullInput: String, scheme: ShuangpinScheme): String {
        if (scheme == ShuangpinScheme.OFF) return fullInput
        val inv = shuangpinInverseCache.getOrPut(scheme) {
            val map = LinkedHashMap<String, String>(512)
            for (c1 in 'a'..'z') {
                for (c2 in 'a'..'z') {
                    val syl = ShuangpinEngine.decodePair(c1, c2, scheme)
                    if (syl != null && syl !in map) {
                        map[syl] = "$c1$c2"
                    }
                }
            }
            map
        }
        val clean = fullInput.lowercase().replace("'", "")
        val segs = PinyinSegmenter.segment(clean)
        if (segs.isEmpty()) return fullInput
        val sb = StringBuilder(segs.size * 2)
        for (seg in segs) {
            val pair = inv[seg]
            if (pair != null) sb.append(pair) else sb.append(seg)
        }
        return sb.toString()
    }

    private fun queryCandidatesRaw(
        case: BenchmarkCase,
        globalLayout: String,
        globalScheme: String,
        settings: PadKeySettings,
        ignoreContext: Boolean = false
    ): List<ImeCandidate> {
        val layoutId = case.layout ?: globalLayout
        val scheme = schemeForId(case.scheme ?: globalScheme)
        val effectiveSettings = if (scheme != ShuangpinScheme.OFF) {
            settings.copy(shuangpinScheme = scheme)
        } else {
            settings
        }
        val effectiveInput = if (scheme != ShuangpinScheme.OFF && case.scheme == null) {
            encodeFullPinyinToShuangpin(case.input, scheme)
        } else {
            case.input
        }
        val context = resolveContextForCase(case.context, ignoreContext)
        return when (layoutForId(layoutId)) {
            ChineseKeyLayout.QWERTY_26 ->
                container.pinyinEngine.queryAll(effectiveInput, emptyMap(), effectiveSettings, FIXED_NOW, context).candidates

            ChineseKeyLayout.T9_9 ->
                container.t9PinyinEngine.queryForLayout(
                    rawKeys = T9PinyinEngine.pinyinToT9Digits(case.input),
                    layout = ChineseKeyLayout.T9_9,
                    settings = effectiveSettings,
                    contextBeforeCursor = context,
                    now = FIXED_NOW
                ).candidates

            ChineseKeyLayout.COMPACT_14 ->
                container.t9PinyinEngine.queryForLayout(
                    rawKeys = T9PinyinEngine.pinyinToLayoutKeys(case.input, ChineseKeyLayout.COMPACT_14),
                    layout = ChineseKeyLayout.COMPACT_14,
                    settings = effectiveSettings,
                    contextBeforeCursor = context,
                    now = FIXED_NOW
                ).candidates

            ChineseKeyLayout.COMPACT_18 ->
                container.t9PinyinEngine.queryForLayout(
                    rawKeys = T9PinyinEngine.pinyinToLayoutKeys(case.input, ChineseKeyLayout.COMPACT_18),
                    layout = ChineseKeyLayout.COMPACT_18,
                    settings = effectiveSettings,
                    contextBeforeCursor = context,
                    now = FIXED_NOW
                ).candidates
        }
    }

    private fun evaluateCase(
        case: BenchmarkCase,
        candidates: List<String>,
        latencyMs: Double,
        settings: PadKeySettings
    ): CaseEvalResult {
        val targets = case.targets
        val matchedIndex = candidates.indexOfFirst { it in targets }
        val matchedRank = if (matchedIndex >= 0) matchedIndex + 1 else 0
        val top1 = candidates.firstOrNull().orEmpty()
        val (editDistance, targetLength) = BenchmarkMetrics.computeCaseEditStats(top1, targets)
        val cer = if (targetLength > 0) editDistance.toDouble() / targetLength else 0.0

        val (errorCategory, detail) = if (matchedRank == 1) {
            ErrorCategory.NONE to "Top-1 hit"
        } else if (matchedRank >= 2) {
            ErrorCategory.RANKING_ERROR to
                "expected recalled at rank $matchedRank (>=2); ranking/scoring pushed it below Top-1"
        } else {
            classifyMiss(case, settings)
        }

        return CaseEvalResult(
            caseId = case.id,
            category = case.category,
            input = case.input,
            expected = case.expected,
            actualTop1 = top1,
            topCandidates = candidates.take(10),
            matchedRank = matchedRank,
            cer = cer,
            editDistance = editDistance,
            targetLength = targetLength,
            latencyMs = latencyMs,
            errorCategory = errorCategory,
            diagnosisDetail = detail
        )
    }

    /** Builds real dictionary/segmenter/lattice evidence for a Top-1 miss, then classifies it. */
    private fun classifyMiss(case: BenchmarkCase, settings: PadKeySettings): Pair<ErrorCategory, String> {
        val rawLayout = case.layout ?: envOr("CHISA_BENCH_LAYOUT", "qwerty26")
        val schemeId = case.scheme ?: envOr("CHISA_BENCH_SCHEME", "off")
        if (layoutForId(rawLayout) != ChineseKeyLayout.QWERTY_26 || schemeForId(schemeId) != ShuangpinScheme.OFF) {
            return ErrorCategory.NEEDS_MANUAL_REVIEW to
                "conservative classification is only implemented for 26-key full pinyin " +
                "(layout=$rawLayout, scheme=$schemeId); inspect candidates manually"
        }

        val expected = case.expected
        val codes = expectedPinyinCodes(expected)
        val expectedCharsKnown = expected.isNotEmpty() &&
            expected.all { container.pinyinDictIndex.lookupPinyinsForChar(it).isNotEmpty() }
        val expectedInDict = expectedCharsKnown && if (expected.length <= 1) {
            true
        } else {
            codes.any { code -> container.pinyinDictIndex.lookupFull(code).any { it.word == expected } }
        }
        val segments = PinyinSegmenter.segment(case.input)
        val inputLegallySegmentable = !PinyinFuzzyCorrector.hasTripleRepeat(case.input) &&
            PinyinSegmenter.countInvalidFragments(segments) == 0
        val directExpectedHit = codes.take(8).any { code ->
            anyCandidate(
                { container.pinyinEngine.queryAll(code, emptyMap(), settings, FIXED_NOW).candidates.map { it.text } },
                expected
            )
        }
        val typoLike = BenchmarkErrorClassifier.isTypoCase(case)
        val typoVariants = if (typoLike) {
            val cleanInput = case.input.lowercase().replace("'", "")
            PinyinFuzzyCorrector.correctRawInput(case.input)
                .map { it.first.lowercase().replace("'", "") }
                .filter { it != cleanInput && PinyinSegmenter.countInvalidFragments(PinyinSegmenter.segment(it)) == 0 }
                .distinct()
        } else {
            emptyList()
        }
        val sentenceLike = case.category == "sentence" ||
            case.category == "b1_chat" ||
            (case.category == "b2_formal" && case.expected.length >= 4)
        val latticeContainsExpected = if (sentenceLike) {
            runCatching {
                container.pinyinEngine.composeLatticeSentences(case.input, settings, FIXED_NOW)
                    .any { it.first.contains(expected) }
            }.getOrDefault(false)
        } else {
            false
        }

        val evidence = ClassifierEvidence(
            matchedRank = 0,
            typoLike = typoLike,
            typoVariants = typoVariants,
            directExpectedHit = directExpectedHit,
            expectedInDict = expectedInDict,
            expectedCharsKnown = expectedCharsKnown,
            inputLegallySegmentable = inputLegallySegmentable,
            sentenceLike = sentenceLike,
            latticeContainsExpected = latticeContainsExpected,
            inputSyllables = segments
        )
        return BenchmarkErrorClassifier.classify(case, evidence)
    }

    private fun printSummary(report: BenchmarkReport, outputFile: File) {
        val m = report.metrics
        println("================================================================")
        println("ChisaKey Benchmark 0.1  tag=${report.tag}  profile=${report.profile}  context=${report.contextMode}  cases=${m.total}")
        println(
            String.format(
                Locale.US,
                "Top-1 %.2f%%   Top-3 %.2f%%   MRR %.4f   CER %.4f",
                m.top1Accuracy * 100.0, m.top3HitRate * 100.0, m.mrr, m.cer
            )
        )
        println(
            String.format(
                Locale.US,
                "latency avg %.3f ms   p50 %.3f ms   p95 %.3f ms",
                m.avgMs, m.p50Ms, m.p95Ms
            )
        )
        val errors = report.errorCounts.filter { it.key != ErrorCategory.NONE && it.value > 0 }
        println("errors: " + errors.entries.joinToString(", ") { "${it.key.jsonName}=${it.value}" })
        println("report: ${outputFile.absolutePath}")
        println("================================================================")
    }
}
