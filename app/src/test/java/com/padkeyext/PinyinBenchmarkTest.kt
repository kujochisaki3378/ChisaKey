package com.padkeyext

import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.ShuangpinScheme
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.prefs.BackupExportSelection
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.HwSoftKeyboardPolicy
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.SoftHapticStrength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Automated local Chinese corpus benchmark for ChisaKey:
 * evaluates Top-1 accuracy, Top-5 recall, and P50/P95 decoding latency across
 * 26-key full pinyin, full sentences, T9 9-key, 14-key, 18-key, and Xiaohe Shuangpin
 * directly against the production mmap dictionary (`pinyin_dict.bin` + `pinyin_bigram.bin`).
 *
 * Run via `.\gradlew.bat testDebugUnitTest --tests com.padkeyext.PinyinBenchmarkTest`
 * before & after any dictionary or language-model change to prevent regressions.
 */
class PinyinBenchmarkTest {

    companion object {
        private val CORPUS_PHRASES: List<Pair<String, String>> = listOf(
            // Daily conversation (30)
            "nihao" to "你好", "xiexie" to "谢谢", "buhaoyisi" to "不好意思", "meiguanxi" to "没关系",
            "zenmele" to "怎么了", "zenmehuishi" to "怎么回事", "shenme" to "什么", "weishenme" to "为什么",
            "meiyou" to "没有", "keyi" to "可以", "zhidao" to "知道", "mingtian" to "明天",
            "jintian" to "今天", "zuotian" to "昨天", "xianzai" to "现在", "shihou" to "时候",
            "wanshang" to "晚上", "zaoshang" to "早上", "zhongwu" to "中午", "xiawu" to "下午",
            "chifan" to "吃饭", "shuijiao" to "睡觉", "shangban" to "上班", "xiaban" to "下班",
            "gaoxing" to "高兴", "kaixin" to "开心", "xihuan" to "喜欢", "pengyou" to "朋友",
            "jiaren" to "家人", "laoshi" to "老师",
            // Work, tech & modern vocabulary (25)
            "shurufa" to "输入法", "jianpan" to "键盘", "shouji" to "手机", "pingban" to "平板",
            "diannao" to "电脑", "ruanjian" to "软件", "yingjian" to "硬件", "xitong" to "系统",
            "chengxu" to "程序", "daima" to "代码", "shujuku" to "数据库", "wangluo" to "网络",
            "fuwuqi" to "服务器", "rengongzhineng" to "人工智能", "jishukaifa" to "技术开发",
            "xiangmu" to "项目", "gongzuo" to "工作", "gongsi" to "公司", "huiyi" to "会议",
            "baogao" to "报告", "wendang" to "文档", "ceshi" to "测试", "youhua" to "优化",
            "xingneng" to "性能", "jiemian" to "界面",
            // Tricky segmentation & high-frequency disambiguation (25)
            "fangan" to "方案", "xi'an" to "西安", "xian" to "先", "yinggai" to "应该",
            "yijing" to "已经", "yinwei" to "因为", "suoyi" to "所以", "danshi" to "但是",
            "ruguo" to "如果", "suiran" to "虽然", "erqie" to "而且", "huozhe" to "或者",
            "wenti" to "问题", "fangfa" to "方法", "jieguo" to "结果", "yuanyin" to "原因",
            "qingkuang" to "情况", "fazhan" to "发展", "jingji" to "经济", "wenhua" to "文化",
            "shenghuo" to "生活", "lishi" to "历史", "shijian" to "时间", "shijie" to "世界",
            "zhongguo" to "中国",
            // Multi-word full sentences (20)
            "jintiantianqizhenhao" to "今天天气真好",
            "wanshangchishenme" to "晚上吃什么",
            "zhegefanganfeichanghao" to "这个方案非常好",
            "qingwenxianzaijidianle" to "请问现在几点了",
            "mingtianyiqichifan" to "明天一起吃饭",
            "xiexienidebangzhu" to "谢谢你的帮助",
            "woxiangqubeijing" to "我想去北京",
            "zhegeshurufazhenhaoyong" to "这个输入法真好用",
            "nibuyaozheyang" to "你不要这样",
            "womenyiqinuli" to "我们一起努力",
            "nimenzaiganshenme" to "你们在干什么",
            "woyijingzhidaole" to "我已经知道了",
            "qingwenkeyima" to "请问可以吗",
            "zuijingongzuohenmang" to "最近工作很忙",
            "zhuninshunli" to "祝您顺利",
            "womenmingtianjian" to "我们明天见",
            "zhegewentihenzhongyao" to "这个问题很重要",
            "dajiawanshanghao" to "大家晚上好",
            "xiwangyIQieshunli".lowercase() to "希望一切顺利",
            "womendouhenkaixin" to "我们都很开心"
        )

        private val COMPACT_CORPUS: List<Pair<String, String>> = listOf(
            "nihao" to "你好", "zhongguo" to "中国", "jintian" to "今天", "mingtian" to "明天",
            "shenme" to "什么", "xianzai" to "现在", "keyi" to "可以", "zhidao" to "知道",
            "meiyou" to "没有", "wenti" to "问题", "shijian" to "时间", "gongzuo" to "工作",
            "pengyou" to "朋友", "xihuan" to "喜欢", "shouji" to "手机", "diannao" to "电脑",
            "wanshang" to "晚上", "chifan" to "吃饭", "shurufa" to "输入法", "jianpan" to "键盘"
        )

        private val XIAOHE_CORPUS: List<Pair<String, String>> = listOf(
            "nihc" to "你好", "vsgo" to "中国", "jbtm" to "今天", "mktm" to "明天",
            "ufme" to "什么", "xmzd" to "现在", "keyi" to "可以", "vidc" to "知道",
            "wfti" to "问题", "uijm" to "时间", "gszo" to "工作", "pgyz" to "朋友"
        )

        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun loadRealMmapAssets() {
            AppContainer.install(container)
            val dictFile = listOf(
                File("src/main/assets/pinyin_dict.bin"),
                File("app/src/main/assets/pinyin_dict.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_dict.bin from ${File(".").absolutePath}")
            container.pinyinDictIndex.loadFromFile(dictFile)

            val bigramFile = listOf(
                File("src/main/assets/pinyin_bigram.bin"),
                File("app/src/main/assets/pinyin_bigram.bin")
            ).firstOrNull { it.exists() }
                ?: error("Cannot locate pinyin_bigram.bin from ${File(".").absolutePath}")
            container.pinyinBigramIndex.loadFromFile(bigramFile)

            val lmFile = listOf(
                File("src/main/assets/pinyin_lm.bin"),
                File("app/src/main/assets/pinyin_lm.bin")
            ).firstOrNull { it.exists() }
            if (lmFile != null) {
                container.collocationLm.loadBuiltInFromFile(lmFile)
            }
        }
    }

    private val engine get() = container.pinyinEngine
    private val t9Engine get() = container.t9PinyinEngine

    @Before
    fun resetSessionState() {
        AppContainer.install(container)
        engine.clearAllDemotions()
        container.pinyinBigramIndex.clearUserBigrams()
    }

    private data class BenchMetrics(
        val name: String,
        val total: Int,
        val top1Hits: Int,
        val top5Hits: Int,
        val avgMs: Double,
        val p50Ms: Double,
        val p95Ms: Double,
        val misses: List<String>
    ) {
        val top1Pct: Double get() = if (total == 0) 0.0 else top1Hits * 100.0 / total
        val top5Pct: Double get() = if (total == 0) 0.0 else top5Hits * 100.0 / total

        fun formatSummary(): String = String.format(
            Locale.US,
            "[BENCH %-14s] N=%3d | Top-1=%5.1f%% (%d/%d) | Top-5=%5.1f%% (%d/%d) | avg=%.2fms p50=%.2fms p95=%.2fms",
            name, total, top1Pct, top1Hits, total, top5Pct, top5Hits, total, avgMs, p50Ms, p95Ms
        )
    }

    private fun runBench(
        name: String,
        cases: List<Pair<String, String>>,
        queryFn: (String) -> List<String>
    ): BenchMetrics {
        // Warmup
        cases.take(5).forEach { (input, _) -> queryFn(input) }

        val timesNs = LongArray(cases.size)
        var top1 = 0
        var top5 = 0
        val misses = ArrayList<String>()

        cases.forEachIndexed { idx, (input, expected) ->
            val t0 = System.nanoTime()
            val cands = queryFn(input)
            timesNs[idx] = System.nanoTime() - t0

            if (cands.firstOrNull() == expected) top1++
            if (cands.take(5).any { it == expected }) {
                top5++
            } else {
                misses.add("$input -> expected '$expected', got ${cands.take(3)}")
            }
        }

        val sortedMs = timesNs.map { it / 1_000_000.0 }.sorted()
        val avgMs = sortedMs.average()
        val p50Ms = sortedMs[sortedMs.size / 2]
        val p95Ms = sortedMs[((sortedMs.size - 1) * 0.95).toInt()]
        return BenchMetrics(name, cases.size, top1, top5, avgMs, p50Ms, p95Ms, misses)
    }

    @Test
    fun benchmark_26KeyFullCorpusAccuracyAndLatency() {
        val settings = PadKeySettings(
            fuzzyRetroflex = false,
            fuzzyNasal = false,
            fuzzyInitialNLFR = false
        )
        val metrics = runBench("26-Key Corpus", CORPUS_PHRASES) { raw ->
            engine.queryAll(raw, emptyMap(), settings).candidates.map { it.text }
        }
        println(metrics.formatSummary())
        if (metrics.misses.isNotEmpty()) {
            println("  Top-5 misses: ${metrics.misses.take(8).joinToString(" ; ")}")
        }
        assertTrue("26-key Top-1 accuracy should stay >= 85%: ${metrics.formatSummary()}", metrics.top1Pct >= 85.0)
        assertTrue("26-key Top-5 recall should stay >= 95%: ${metrics.formatSummary()}", metrics.top5Pct >= 95.0)
        val p95LimitMs = if (System.getenv("CI") == "true") 60.0 else 25.0
        assertTrue(
            "26-key P95 latency should stay < ${p95LimitMs.toInt()}ms: ${metrics.formatSummary()}",
            metrics.p95Ms < p95LimitMs
        )
    }

    @Test
    fun benchmark_compactLayoutsAndShuangpinAccuracyAndLatency() {
        val settings = PadKeySettings()

        val m18 = runBench("18-Key", COMPACT_CORPUS) { py ->
            val keys = T9PinyinEngine.pinyinToLayoutKeys(py, ChineseKeyLayout.COMPACT_18)
            t9Engine.queryForLayout(keys, ChineseKeyLayout.COMPACT_18, settings = settings).candidates.map { it.text }
        }
        val m14 = runBench("14-Key", COMPACT_CORPUS) { py ->
            val keys = T9PinyinEngine.pinyinToLayoutKeys(py, ChineseKeyLayout.COMPACT_14)
            t9Engine.queryForLayout(keys, ChineseKeyLayout.COMPACT_14, settings = settings).candidates.map { it.text }
        }
        val m9 = runBench("T9 9-Key", COMPACT_CORPUS) { py ->
            val keys = T9PinyinEngine.pinyinToT9Digits(py)
            t9Engine.query(keys, settings = settings).candidates.map { it.text }
        }
        val spSettings = settings.copy(shuangpinScheme = ShuangpinScheme.XIAOHE)
        val mSp = runBench("Xiaohe SP", XIAOHE_CORPUS) { code ->
            engine.queryAll(code, emptyMap(), spSettings).candidates.map { it.text }
        }

        println(m18.formatSummary())
        println(m14.formatSummary())
        println(m9.formatSummary())
        println(mSp.formatSummary())

        assertTrue("18-key Top-5 recall should stay >= 90%: ${m18.formatSummary()}", m18.top5Pct >= 90.0)
        assertTrue("14-key Top-5 recall should stay >= 85%: ${m14.formatSummary()}", m14.top5Pct >= 85.0)
        assertTrue("9-key Top-5 recall should stay >= 85%: ${m9.formatSummary()}", m9.top5Pct >= 85.0)
        assertTrue("Xiaohe Shuangpin Top-1 accuracy should stay >= 90%: ${mSp.formatSummary()}", mSp.top1Pct >= 90.0)
        val compactP95LimitMs = if (System.getenv("CI") == "true") 100.0 else 30.0
        assertTrue(
            String.format(
                Locale.US,
                "Compact layout P95 latency should stay < %.0fms (18-key=%.2fms, 14-key=%.2fms, 9-key=%.2fms)",
                compactP95LimitMs, m18.p95Ms, m14.p95Ms, m9.p95Ms
            ),
            m18.p95Ms < compactP95LimitMs && m14.p95Ms < compactP95LimitMs && m9.p95Ms < compactP95LimitMs
        )
    }

    @Test
    fun v16Settings_splitFlickLongPressHwPolicyAndSelectiveBackupDefaults() {
        val s = PadKeySettings(
            enableFlickUpSubLabel = true,
            enableLongPressSubLabel = false,
            hwCandidateBarScalePercent = 125,
            hwSoftKeyboardPolicy = HwSoftKeyboardPolicy.SMART_ON_DEMAND,
            softHapticStrength = SoftHapticStrength.STRONG
        )
        assertTrue(s.enableFlickUpSubLabel)
        assertFalse(s.enableLongPressSubLabel)
        assertEquals(125, s.hwCandidateBarScalePercent)
        assertEquals(HwSoftKeyboardPolicy.SMART_ON_DEMAND, s.hwSoftKeyboardPolicy)
        assertEquals(SoftHapticStrength.STRONG, s.softHapticStrength)

        val emptySel = BackupExportSelection(
            includeAppearance = false,
            includeSoftLayout = false,
            includeInputPrefs = false,
            includeHardwarePrefs = false,
            includeShortcuts = false,
            includeCustomWords = false,
            includeKaomojiAndSymbols = false,
            includeLearningHabits = false
        )
        assertFalse(emptySel.hasAnySettings)
        assertFalse(emptySel.hasAnything)

        val wordsOnly = emptySel.copy(includeCustomWords = true)
        assertFalse(wordsOnly.hasAnySettings)
        assertTrue(wordsOnly.hasAnything)

        val learningOnly = emptySel.copy(includeLearningHabits = true)
        assertFalse(learningOnly.hasAnySettings)
        assertTrue(learningOnly.hasAnything)
    }
}
