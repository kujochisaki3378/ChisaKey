package com.padkeyext

import com.padkeyext.data.pinyin.ExtensionDictManager
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinDictIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.T9PinyinEngine
import com.padkeyext.data.pinyin.VModeEngine
import com.padkeyext.data.pinyin.matchCustomPersonNames
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.symbol.CustomLexiconStore
import com.padkeyext.data.symbol.CustomVGroupItem
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.ime.InlineLexiconCategory
import com.padkeyext.ime.InlineLexiconDraft
import com.padkeyext.ime.InlineLexiconField
import com.padkeyext.ime.SoftTouchSpatialGuard
import com.padkeyext.ime.TouchPosture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ChisaV17Phase1Test {

    companion object {
        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun setUpDict() {
            AppContainer.install(container)
            val dictFile = listOf(
                File("src/main/assets/pinyin_dict.bin"),
                File("app/src/main/assets/pinyin_dict.bin")
            ).firstOrNull { it.exists() } ?: error("pinyin_dict.bin not found")
            val bigramFile = listOf(
                File("src/main/assets/pinyin_bigram.bin"),
                File("app/src/main/assets/pinyin_bigram.bin")
            ).firstOrNull { it.exists() } ?: error("pinyin_bigram.bin not found")
            container.pinyinDictIndex.loadFromFile(dictFile)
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

    private val dict get() = container.pinyinDictIndex
    private val engine get() = container.pinyinEngine
    private val t9Engine get() = container.t9PinyinEngine
    private val extDict get() = container.extensionDictManager
    private val lexiconStore get() = container.customLexiconStore
    private val symbolRepo get() = container.symbolRepository
    private val spatialGuard get() = container.softTouchSpatialGuard

    @Test
    fun `image6 regression - xz outputs xianzai and high-freq abbreviations are never truncated`() {
        val xz = engine.queryAll("xz", emptyMap(), PadKeySettings()).candidates.map { it.text }
        assertTrue("Expected '现在' in top 3 for xz, got ${xz.take(10)}", "现在" in xz.take(3))

        val xs = engine.queryAll("xs", emptyMap(), PadKeySettings()).candidates.map { it.text }
        assertTrue("Expected '学生' in top 5 for xs, got ${xs.take(10)}", "学生" in xs.take(5))

        val gz = engine.queryAll("gz", emptyMap(), PadKeySettings()).candidates.map { it.text }
        assertTrue("Expected '工作' in top 5 for gz, got ${gz.take(10)}", "工作" in gz.take(5))
    }

    @Test
    fun `image4 regression - single letter s after jiejuefangan ranks shi first above shishi and sheji`() {
        val ctx = "关于预测词，词库手感，模糊音修正这些问题，一个解决方案"
        val res = engine.queryAll(
            rawInput = "s",
            symbolUsage = emptyMap(),
            settings = PadKeySettings(enableNextWordPrediction = true),
            contextBeforeCursor = ctx
        )
        val top = res.candidates.map { it.text }
        assertTrue("Expected non-empty candidates for 's'", top.isNotEmpty())
        assertEquals("Expected '是' at rank #1 after '解决方案', got ${top.take(8)}", "是", top.first())
    }

    @Test
    fun `image3 regression - rangl with NLFR and nasal fuzzy does not let fuzzy rang-n hijack exact rang-l`() {
        val fuzzySettings = PadKeySettings(
            fuzzyRetroflex = true,
            fuzzyNasal = true,
            fuzzyInitialNLFR = true
        )
        val res = engine.queryAll(
            rawInput = "rangl",
            symbolUsage = emptyMap(),
            settings = fuzzySettings,
            contextBeforeCursor = "但这样会"
        )
        val top = res.candidates.map { it.text }
        assertTrue("Expected non-empty candidates for rangl", top.isNotEmpty())
        assertNotEquals(
            "Fuzzy '让你' must NOT hijack rank #1 for exact 'rangl', got ${top.take(10)}",
            "让你",
            top.first()
        )
        val idxRang = top.indexOf("让")
        val idxRan = top.indexOf("然")
        if (idxRang >= 0 && idxRan >= 0) {
            assertTrue("Exact '让' ($idxRang) should precede fuzzy '然' ($idxRan)", idxRang < idxRan)
        }
    }

    @Test
    fun `image5 regression - 14key locked shi includes poem char and invalid combo never dead-ends`() {
        // 1. Locked `shi` on 14-key must include '诗' and > 40 single-char candidates
        val lockedShi = t9Engine.queryForLayout(
            rawKeys = "agh", // s(AS=a), h(GH=g), i(UI=u) -> let's use exact profile encoding!
            layout = ChineseKeyLayout.COMPACT_14,
            lockedSyllables = listOf("shi")
        )
        val encodedShi = T9PinyinEngine.pinyinToLayoutKeys("shi", ChineseKeyLayout.COMPACT_14)
        val lockedRes = t9Engine.queryForLayout(
            rawKeys = encodedShi,
            layout = ChineseKeyLayout.COMPACT_14,
            lockedSyllables = listOf("shi")
        )
        val words = lockedRes.candidates.map { it.text }
        assertTrue("Expected '诗' in locked 14-key shi candidates (count=${words.size})", "诗" in words)
        assertTrue("Expected > 50 candidates for locked 14-key shi, got ${words.size}", words.size > 50)
        assertTrue(lockedShi.candidates.isNotEmpty())

        // 2. Mis-tapped invalid combo (`qw` prefix or middle stray key) on 14-key must NEVER return empty
        val badOnly = t9Engine.queryForLayout("qq", ChineseKeyLayout.COMPACT_14)
        assertTrue("Invalid 14-key combo must not dead-end with empty candidates", badOnly.candidates.isNotEmpty())

        val strayMid = t9Engine.queryForLayout(
            T9PinyinEngine.pinyinToLayoutKeys("ni", ChineseKeyLayout.COMPACT_14) + "q" +
                T9PinyinEngine.pinyinToLayoutKeys("hao", ChineseKeyLayout.COMPACT_14),
            ChineseKeyLayout.COMPACT_14
        )
        assertTrue("Stray key in middle of 14-key sequence must recover candidates", strayMid.candidates.isNotEmpty())
    }

    @Test
    fun `14key and 18key support native fuzzy pinyin`() {
        val settings = PadKeySettings(fuzzyRetroflex = true, fuzzyNasal = true)
        val keys = T9PinyinEngine.pinyinToLayoutKeys("zongguo", ChineseKeyLayout.COMPACT_18)
        val res = t9Engine.queryForLayout(keys, ChineseKeyLayout.COMPACT_18, settings = settings)
        val top = res.candidates.map { it.text }
        assertTrue("Expected fuzzy '中国' from 18-key zongguo, got ${top.take(10)}", "中国" in top.take(10))
    }

    @Test
    fun `18key single key c matches 26key rich single-char depth`() {
        val c26 = engine.queryAll("c", emptyMap(), PadKeySettings()).candidates.map { it.text }
        val c18 = t9Engine.queryForLayout("c", ChineseKeyLayout.COMPACT_18).candidates.map { it.text }
        assertTrue("Expected >= 80 candidates for 26-key 'c', got ${c26.size}", c26.size >= 80)
        assertTrue("Expected >= 80 candidates for 18-key 'c' (matching 26-key), got ${c18.size}", c18.size >= 80)
        assertTrue("Expected common char '从' or '才' in top 10, got ${c18.take(10)}", "从" in c18.take(10) || "才" in c18.take(10))
    }

    @Test
    fun `inline lexicon draft supports cross-field cursor glide and editing`() {
        var d = InlineLexiconDraft(
            category = InlineLexiconCategory.KAOMOJI,
            trigger = "ku",
            body = "QAQ",
            note = "哭",
            activeField = InlineLexiconField.TRIGGER,
            cursor = 1
        )
        // Glide right across TRIGGER -> BODY -> NOTE
        d = d.moveCursorHorizontal(1) // end of "ku" (pos=2)
        assertEquals(InlineLexiconField.TRIGGER, d.activeField)
        assertEquals(2, d.cursor)

        d = d.moveCursorHorizontal(1) // crosses into BODY at 0
        assertEquals(InlineLexiconField.BODY, d.activeField)
        assertEquals(0, d.cursor)

        d = d.moveCursorHorizontal(4) // 0->1->2->3 (end of "QAQ") -> crosses into NOTE at 0
        assertEquals(InlineLexiconField.NOTE, d.activeField)
        assertEquals(0, d.cursor)

        // Glide left back across NOTE -> BODY -> TRIGGER
        d = d.moveCursorHorizontal(-1) // crosses back into BODY at 3
        assertEquals(InlineLexiconField.BODY, d.activeField)
        assertEquals(3, d.cursor)

        d = d.insertAtCursor("!")
        assertEquals("QAQ!", d.body)
        assertEquals(4, d.cursor)

        d = d.moveCursorHorizontal(-5) // 4->3->2->1->0 -> crosses into TRIGGER at 2
        assertEquals(InlineLexiconField.TRIGGER, d.activeField)
        assertEquals(2, d.cursor)

        d = d.backspaceAtCursor()
        assertEquals("k", d.trigger)
        assertEquals(1, d.cursor)

        // Surrogate-pair emoji alignment in focusField must never split UTF-16 pair
        val emojiDraft = InlineLexiconDraft(body = "A😀B", activeField = InlineLexiconField.BODY)
        val aligned = emojiDraft.focusField(InlineLexiconField.BODY, 2) // index 2 is low surrogate of 😀
        assertEquals("focusField must snap back from low surrogate", 1, aligned.cursor)
    }

    @Test
    fun `wave1 regressions - split midline isolation, topWeight O(1), and JSON curly-brace safety`() {
        // 1. Split left-wing 't' right-edge must NEVER rescue across the center gap to 'y'
        spatialGuard.reset()
        val rescued = spatialGuard.resolveLetterTap(
            tappedChar = 't',
            tapX = 95f,
            tapY = 50f,
            keyWidthPx = 100,
            keyHeightPx = 100,
            posture = TouchPosture.TABLET_SPLIT_LEFT,
            composingRaw = "x",
            isChinesePinyinMode = true,
            enabled = true
        )
        assertEquals('t', rescued)

        // 2. O(1) lookupTopWeight matches full lookup weight
        val wTop = dict.lookupTopWeight("shi")
        val wFull = dict.lookupFull("shi").firstOrNull()?.weight ?: 0
        assertEquals(wFull, wTop)
        assertTrue(wTop > 0)

        // 3. JSON with curly braces in symbol/flick map must not truncate
        val jsonSym = """[{"triggers":["br","kuohao"],"symbol":"{x}","name":"花括号"}]"""
        val parsedSyms = lexiconStore.parseSymbolText(jsonSym)
        assertEquals(1, parsedSyms.size)
        assertEquals("{x}", parsedSyms.first().symbol)
    }

    @Test
    fun `native sogou scel binary parser extracts word, pinyin, and abbr accurately`() {
        // Build a minimal valid Sogou .scel binary buffer
        val buf = ByteArray(0x2700)
        // Header magic: 0x40 0x15 0x00 0x00 0x44 0x43 0x53 0x01
        val header = byteArrayOf(0x40, 0x15, 0x00, 0x00, 0x44, 0x43, 0x53, 0x01)
        System.arraycopy(header, 0, buf, 0, header.size)

        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        // Pinyin table at 0x1540: magic 0x9D 0x01 0x00 0x00
        var p = 0x1540
        bb.putInt(p, 0x0000019D)
        p += 4
        fun putPy(idx: Int, syl: String) {
            val b = syl.toByteArray(Charsets.UTF_16LE)
            bb.putShort(p, idx.toShort()); p += 2
            bb.putShort(p, b.size.toShort()); p += 2
            System.arraycopy(b, 0, buf, p, b.size); p += b.size
        }
        putPy(0, "ce")
        putPy(1, "shi")
        putPy(2, "zuo")

        // Word table at 0x2628: 1 word "测试" with pinyin indices [0, 1]
        var wPos = 0x2628
        bb.putShort(wPos, 1.toShort()); wPos += 2 // sameCount = 1
        bb.putShort(wPos, 4.toShort()); wPos += 2 // pyIdxBytes = 4 (2 indices)
        bb.putShort(wPos, 0.toShort()); wPos += 2 // "ce"
        bb.putShort(wPos, 1.toShort()); wPos += 2 // "shi"
        val wordBytes = "测试词条".toByteArray(Charsets.UTF_16LE)
        bb.putShort(wPos, wordBytes.size.toShort()); wPos += 2
        System.arraycopy(wordBytes, 0, buf, wPos, wordBytes.size); wPos += wordBytes.size
        bb.putShort(wPos, 2.toShort()); wPos += 2 // extLen = 2
        bb.putShort(wPos, 500.toShort()); wPos += 2 // freq = 500

        assertTrue(extDict.isSogouScelBytes(buf))
        val parsed = LinkedHashMap<String, Pair<Int, String>>()
        extDict.parseScelBytesInto(buf, parsed)
        val hit = parsed["ceshi\t测试词条"]
        assertTrue("Expected parsed scel entry 'ceshi\\t测试词条', got $parsed", hit != null)
        assertEquals("cs", hit!!.second)
    }

    @Test
    fun `spatial touch guard honors 0_25 core exemption and rescues edge slips`() {
        spatialGuard.reset()
        // 1. Core tap within 0.25 radius is NEVER overridden even if fragment looks invalid
        val core = spatialGuard.resolveLetterTap(
            tappedChar = 'o',
            tapX = 50f, // exact center of 100px key
            tapY = 50f,
            keyWidthPx = 100,
            keyHeightPx = 100,
            posture = TouchPosture.TABLET_SPLIT_RIGHT,
            composingRaw = "n",
            isChinesePinyinMode = true,
            enabled = true
        )
        assertEquals('o', core)

        // 2. Far-left edge slip on 'o' (tapX = 4px -> nx = -0.46) after 'n' ("no" invalid, "ni" valid!) rescues to 'i'
        val rescued = spatialGuard.resolveLetterTap(
            tappedChar = 'o',
            tapX = 4f,
            tapY = 50f,
            keyWidthPx = 100,
            keyHeightPx = 100,
            posture = TouchPosture.TABLET_SPLIT_RIGHT,
            composingRaw = "n",
            isChinesePinyinMode = true,
            enabled = true
        )
        assertEquals('i', rescued)

        // 3. Word-initial edge tap is NEVER overridden
        val wordInit = spatialGuard.resolveLetterTap(
            tappedChar = 'o',
            tapX = 4f,
            tapY = 50f,
            keyWidthPx = 100,
            keyHeightPx = 100,
            posture = TouchPosture.TABLET_SPLIT_RIGHT,
            composingRaw = "",
            isChinesePinyinMode = true,
            enabled = true
        )
        assertEquals('o', wordInit)
    }

    @Test
    fun `expanded symbol panel and custom v-mode groups work end to end`() {
        val punctSymbols = SymbolRepository.allSymbols
            .filter { it.category == SymbolRepository.CAT_PUNCT }
            .map { it.symbol }
            .toSet()
        listOf("，", "。", "？", "！", "（）", "“”", "@", "#", "%", "&", "*", "-", "_", "+", "=", "/", "\\", "?", "!")
            .forEach { sym ->
                assertTrue("Expected symbol '$sym' in CAT_PUNCT", sym in punctSymbols)
            }

        lexiconStore.clearInMemory()
        assertTrue(lexiconStore.upsertVGroup("m", "我的常用语"))
        assertTrue(
            lexiconStore.addVGroupItem(
                "m",
                CustomVGroupItem(content = "test@chisakey.dev", label = "邮箱", key = "yx")
            )
        )
        assertTrue(
            lexiconStore.addVGroupItem(
                "m",
                CustomVGroupItem(content = "收到，马上处理！", label = "回复", key = "sd")
            )
        )

        val vmAll = VModeEngine.query("vm", emptyMap()).candidates
        assertEquals(2, vmAll.size)

        val vmyx = VModeEngine.query("vmyx", emptyMap()).candidates
        assertEquals("test@chisakey.dev", vmyx.firstOrNull()?.commitText)

        // Cross-group fallback without remembering prefix `m`
        val vyx = VModeEngine.query("vyx", emptyMap()).candidates
        assertEquals("test@chisakey.dev", vyx.firstOrNull()?.commitText)

        // Custom panel entries include the V-group items
        val customPanel = symbolRepo.search("", SymbolRepository.CAT_CUSTOM, emptyMap()).map { it.symbol }
        assertTrue("test@chisakey.dev" in customPanel)
        lexiconStore.clearInMemory()
    }

    @Test
    fun `wave1b - independent orientation layout, 18-key English po, symbol filter, custom theme preset, and fuzzy settings search`() {
        // 1. Portrait/Landscape independent ChineseKeyLayout & compactLeftSymbolRail
        val s = com.padkeyext.data.prefs.PadKeySettings(
            landscapeSoftProfile = com.padkeyext.data.prefs.AppPrefs.DEFAULT_LANDSCAPE_PROFILE.copy(
                chineseKeyLayout = com.padkeyext.data.prefs.ChineseKeyLayout.COMPACT_18,
                compactLeftSymbolRail = true
            ),
            portraitSoftProfile = com.padkeyext.data.prefs.AppPrefs.DEFAULT_PORTRAIT_PROFILE.copy(
                chineseKeyLayout = com.padkeyext.data.prefs.ChineseKeyLayout.QWERTY_26,
                compactLeftSymbolRail = false
            )
        )
        assertEquals(com.padkeyext.data.prefs.ChineseKeyLayout.COMPACT_18, s.effectiveChineseKeyLayout(isLandscape = true))
        assertEquals(com.padkeyext.data.prefs.ChineseKeyLayout.QWERTY_26, s.effectiveChineseKeyLayout(isLandscape = false))
        assertTrue(s.effectiveCompactLeftSymbolRail(isLandscape = true))
        assertFalse(s.effectiveCompactLeftSymbolRail(isLandscape = false))

        // 2. 14/18-key duplicate comma cleanup
        assertTrue(T9PinyinEngine.layout14Rows.flatten().none { it.defaultSub == "，" || it.defaultSub == "。" })
        assertTrue(T9PinyinEngine.layout18Rows.flatten().none { it.defaultSub == "，" || it.defaultSub == "。" })

        // 3. 18-key typing OP+OP ("oo") surfaces English "po" in candidates
        val res18 = t9Engine.queryForLayout(
            rawKeys = "oo",
            layout = com.padkeyext.data.prefs.ChineseKeyLayout.COMPACT_18,
            settings = s
        )
        val candTexts18 = res18.candidates.map { it.text }
        assertTrue("Expected 'po' in 18-key candidates for 'oo', got: ${candTexts18.take(10)}", "po" in candTexts18)

        // 4. Symbol suggestion master switch, category filter & block list
        val alphaOn = symbolRepo.matchDirectSymbols("alpha", englishMode = false, settings = s)
        assertTrue(alphaOn.any { it.symbol == "α" })
        val alphaMasterOff = symbolRepo.matchDirectSymbols(
            "alpha",
            englishMode = false,
            settings = s.copy(enableDirectSymbolSuggest = false)
        )
        assertTrue(alphaMasterOff.isEmpty())
        val alphaCatOff = symbolRepo.matchDirectSymbols(
            "alpha",
            englishMode = false,
            settings = s.copy(disabledSymbolSuggestCategories = setOf(SymbolRepository.CAT_GREEK))
        )
        assertTrue(alphaCatOff.isEmpty())
        val alphaBlocked = symbolRepo.matchDirectSymbols(
            "alpha",
            englishMode = false,
            settings = s.copy(blockedSuggestSymbols = setOf("α"))
        )
        assertTrue(alphaBlocked.none { it.symbol == "α" })

        // 5. Custom Theme Preset JSON round-trip & palette resolution
        val preset = com.padkeyext.data.prefs.CustomThemePreset(
            id = "user_12345",
            name = "霓虹紫",
            bgColor = 0xFF1A1026.toInt(),
            keyColor = 0xFF2D1E40.toInt(),
            fnColor = 0xFF231633.toInt(),
            accentColor = 0xFFC084FC.toInt(),
            textColor = 0xFFF5F3FF.toInt(),
            keyCornerDp = 12
        )
        val serialized = com.padkeyext.data.prefs.AppPrefs.serializeCustomThemePresetsJson(listOf(preset))
        val restored = com.padkeyext.data.prefs.AppPrefs.parseCustomThemePresetsJson(serialized)
        assertEquals(listOf(preset), restored)
        val resolvedPalette = com.padkeyext.ime.KeyboardThemePresets.resolve(
            s.copy(
                kbThemeId = preset.id,
                kbThemeBgColor = preset.bgColor,
                kbThemeKeyColor = preset.keyColor,
                kbThemeFnColor = preset.fnColor,
                kbThemeAccentColor = preset.accentColor,
                kbThemeTextColor = preset.textColor,
                kbKeyCornerDp = preset.keyCornerDp
            ),
            systemDark = false
        )
        assertTrue(resolvedPalette.isDark)

        // 6. Fuzzy + Pinyin + Synonym Settings Search
        val zdHits = com.padkeyext.ui.searchSettingsIndex("zd")
        assertTrue("Expected haptic hit for 'zd'", zdHits.any { it.title.contains("震动") })
        val moonHits = com.padkeyext.ui.searchSettingsIndex("moonlight")
        assertTrue("Expected ignore list hit for 'moonlight'", moonHits.any { it.targetPage == "hardware" && it.title.contains("屏蔽") })
        val symHits = com.padkeyext.ui.searchSettingsIndex("fuhao")
        assertTrue("Expected symbol suggest hit for 'fuhao'", symHits.any { it.title.contains("符号联想") })
    }

    @Test
    fun `batch1 - jve xve normalization, Moegirl 5plus-char extension dict ranking and mirrors, auto-pair symbols, and full direct symbols`() {
        // A1: j/q/x/y + v normalization (`jve` -> `jue`, `xve` -> `xue`, preserving `nv`/`lv`)
        assertEquals("jue", com.padkeyext.data.pinyin.PinyinSegmenter.normalizeJqxyV("jve"))
        assertEquals("xue", com.padkeyext.data.pinyin.PinyinSegmenter.normalizeJqxyV("xve"))
        assertEquals("quan", com.padkeyext.data.pinyin.PinyinSegmenter.normalizeJqxyV("qvan"))
        assertEquals("yun", com.padkeyext.data.pinyin.PinyinSegmenter.normalizeJqxyV("yvn"))
        assertEquals("nv", com.padkeyext.data.pinyin.PinyinSegmenter.normalizeJqxyV("nv"))
        assertEquals("lv", com.padkeyext.data.pinyin.PinyinSegmenter.normalizeJqxyV("lv"))

        val jveCands = engine.queryCandidates("jve", emptyMap()).map { it.text }
        assertTrue("Expected 觉/决/绝/角 for 'jve', got ${jveCands.take(10)}", jveCands.take(10).any { it in setOf("觉", "决", "绝", "角") })
        val xveCands = engine.queryCandidates("xve", emptyMap()).map { it.text }
        assertTrue("Expected 学/雪/血 for 'xve', got ${xveCands.take(10)}", xveCands.take(10).any { it in setOf("学", "雪", "血") })

        // A2: Moegirl 2-col weightless dict parsing (including 5+ char & 8-char abbr) + ranking + mirrors
        val sampleMoegirl = """
            ---
            name: moegirl
            sort: by_weight
            ...
            芙莉莲	fu li lian
            葬送的芙莉莲	zang song de fu li lian
            五条悟	wu tiao wu
            千早爱音	qian zao ai yin
            雾雨魔理沙	wu yu mo li sha
            空条承太郎	kong tiao cheng tai lang
            只有神知道的世界	zhi you shen zhi dao de shi jie
        """.trimIndent()
        val parsed = LinkedHashMap<String, Pair<Int, String>>()
        extDict.parseRimeOrWordListIntoWithAbbr(sampleMoegirl, parsed)
        assertTrue("Expected 6-char 葬送的芙莉莲 parsed", parsed.containsKey("zangsongdefulilian\t葬送的芙莉莲"))
        assertEquals("zyszddsj", parsed["zhiyoushenzhidaodeshijie\t只有神知道的世界"]?.second)

        val codeMap = HashMap<String, MutableList<Pair<String, Int>>>()
        val abbrMap = HashMap<String, MutableList<Pair<String, Int>>>()
        for ((k, v) in parsed) {
            val parts = k.split('\t')
            codeMap.getOrPut(parts[0]) { ArrayList() }.add(parts[1] to v.first)
            if (v.second.isNotEmpty()) {
                abbrMap.getOrPut(v.second) { ArrayList() }.add(parts[1] to v.first)
            }
        }
        try {
            extDict.setInMemoryEntries(codeMap, abbrMap)
            val candsFll = engine.queryCandidates("fulilian", emptyMap()).map { it.text }
            assertEquals("芙莉莲 should be #1 for 'fulilian', got ${candsFll.take(5)}", "芙莉莲", candsFll.firstOrNull())

            val candsZsd = engine.queryCandidates("zangsongdefulilian", emptyMap()).map { it.text }
            assertEquals("葬送的芙莉莲 should be #1 for 'zangsongdefulilian', got ${candsZsd.take(5)}", "葬送的芙莉莲", candsZsd.firstOrNull())

            val candsWtw = engine.queryCandidates("wutiaowu", emptyMap()).map { it.text }
            assertEquals("五条悟 should be #1 for 'wutiaowu', got ${candsWtw.take(5)}", "五条悟", candsWtw.firstOrNull())

            val cands8Abbr = engine.queryCandidates("zyszddsj", emptyMap()).map { it.text }
            assertTrue("Expected 只有神知道的世界 for 8-char abbr 'zyszddsj', got ${cands8Abbr.take(5)}", "只有神知道的世界" in cands8Abbr.take(5))

            val mirrors = extDict.buildMirrorCandidates("https://raw.githubusercontent.com/gaboolic/rime-frost/master/cn_dicts_cell/game.dict.yaml")
            assertTrue("Expected jsDelivr CDN mirror first, got ${mirrors.first()}", mirrors.first().contains(".jsdelivr.net/gh/gaboolic/rime-frost@master/"))
            assertTrue("Expected gh-proxy.org mirror fallback", mirrors.any { it.startsWith("https://gh-proxy.org/") })
        } finally {
            extDict.setInMemoryEntries(emptyMap(), emptyMap())
        }

        // B1: Paired symbols from symbol panel resolve to cursorBackOffset = 1
        listOf("（）", "“”", "‘’", "《》", "【】", "「」", "『』", "()", "[]", "{}", "<>").forEach { sym ->
            val p = com.padkeyext.data.input.SmartInputHelper.resolveAutoPair(sym, enabled = true)
            assertTrue("Expected auto-pair for $sym", p != null)
            assertEquals(1, p?.cursorBackOffset)
        }

        // B2: Full direct symbols cover math ops, book-title quotes, units, and arrows
        assertTrue(symbolRepo.matchDirectSymbols("jiahao", englishMode = false).any { it.symbol == "+" })
        assertTrue(symbolRepo.matchDirectSymbols("chenghao", englishMode = false).any { it.symbol == "×" })
        assertTrue(symbolRepo.matchDirectSymbols("chuhao", englishMode = false).any { it.symbol == "÷" })
        assertTrue(symbolRepo.matchDirectSymbols("shuminghao", englishMode = false).any { it.symbol == "《》" })
        assertTrue(symbolRepo.matchDirectSymbols("pingfangmi", englishMode = false).any { it.symbol == "㎡" })
        assertTrue(symbolRepo.matchDirectSymbols("jiantou", englishMode = false).any { it.symbol == "→" })
    }

    @Test
    fun batch2_systemDayNightThemes_customNextWordRules_andUppercaseModes() {
        // D1: Follow-system day/night theme pairing supports built-in and custom user presets
        val customNight = com.padkeyext.data.prefs.CustomThemePreset(
            id = "user_midnight_violet",
            name = "午夜紫",
            bgColor = 0xFF1A1423.toInt(),
            keyColor = 0xFF2D223B.toInt(),
            fnColor = 0xFF231A2F.toInt(),
            accentColor = 0xFFC084FC.toInt(),
            textColor = 0xFFF5F3FF.toInt(),
            keyCornerDp = 12
        )
        val pairedSettings = PadKeySettings(
            kbThemeId = com.padkeyext.ime.KeyboardThemePresets.ID_SYSTEM,
            kbSystemLightThemeId = com.padkeyext.ime.KeyboardThemePresets.ID_CHISA_PINK,
            kbSystemDarkThemeId = customNight.id,
            customThemePresets = listOf(customNight)
        )
        val dayPalette = com.padkeyext.ime.KeyboardThemePresets.resolve(pairedSettings, systemDark = false)
        assertEquals(androidx.compose.ui.graphics.Color(com.padkeyext.ime.KeyboardThemePresets.CHISA_PINK.bgArgb), dayPalette.panelBg)
        assertFalse(dayPalette.isDark)

        val nightPalette = com.padkeyext.ime.KeyboardThemePresets.resolve(pairedSettings, systemDark = true)
        assertEquals(androidx.compose.ui.graphics.Color(customNight.bgColor), nightPalette.panelBg)
        assertEquals(androidx.compose.ui.graphics.Color(customNight.accentColor), nightPalette.enterBg)
        assertEquals(12, nightPalette.keyCornerDp.value.toInt())
        assertTrue(nightPalette.isDark)

        // A5: Custom next-word prediction rules SimpleJson round-trip + longest-suffix resolution
        val rules = linkedMapOf(
            "呢" to listOf("？", "吧"),
            "对呀" to listOf("！", "～"),
            "呀" to listOf("～")
        )
        val json = com.padkeyext.data.prefs.AppPrefs.serializeCustomNextWordRulesJson(rules)
        val parsedRules = com.padkeyext.data.prefs.AppPrefs.parseCustomNextWordRulesJson(json)
        assertEquals(rules, parsedRules)
        assertEquals(listOf("？", "吧"), com.padkeyext.data.prefs.AppPrefs.resolveCustomNextWordCandidates("那你觉得好呢", parsedRules))
        assertEquals(listOf("！", "～"), com.padkeyext.data.prefs.AppPrefs.resolveCustomNextWordCandidates("对呀", parsedRules))
        assertTrue(com.padkeyext.data.prefs.AppPrefs.resolveCustomNextWordCandidates("你好", parsedRules).isEmpty())

        // C2: Letter long-press enum mapping & defaults
        assertEquals(com.padkeyext.data.prefs.SoftLetterLongPressMode.SUB_SYMBOL, com.padkeyext.data.prefs.SoftLetterLongPressMode.fromCode(0))
        assertEquals(com.padkeyext.data.prefs.SoftLetterLongPressMode.UPPERCASE_LETTER, com.padkeyext.data.prefs.SoftLetterLongPressMode.fromCode(1))
        assertEquals(com.padkeyext.data.prefs.SoftLetterLongPressMode.OFF, com.padkeyext.data.prefs.SoftLetterLongPressMode.fromCode(2))
        assertFalse(PadKeySettings().cnShiftSingleTapCapsLock)
    }

    @Test
    fun batch3_oInitialFallback_japaneseLongVowel_andPersonNameFilter() {
        // A3: Single `o` includes `ou` chars (偶/欧), and `oxiang` returns 偶像 & partial 偶
        val candsO = engine.queryCandidates("o", emptyMap()).map { it.text }
        assertTrue("Expected 哦 for 'o', got ${candsO.take(10)}", "哦" in candsO.take(5))
        assertTrue("Expected 偶 or 欧 for 'o', got ${candsO.take(20)}", "偶" in candsO.take(20) || "欧" in candsO.take(20))

        val candsOxiang = engine.queryCandidates("oxiang", emptyMap()).map { it.text }
        assertTrue("Expected 偶像 in top 3 for 'oxiang', got ${candsOxiang.take(6)}", "偶像" in candsOxiang.take(3))
        assertTrue("Expected partial 偶 for 'oxiang', got ${candsOxiang.take(25)}", "偶" in candsOxiang)

        // A6: Japanese RomajiConverter handles both '-' and 'ー' identically into composing kana
        val convHyphen = com.padkeyext.data.japanese.RomajiConverter.convert("ra-men")
        val convChoon = com.padkeyext.data.japanese.RomajiConverter.convert("raーmen")
        assertEquals("らーめ", convHyphen.kana)
        assertEquals("n", convHyphen.pending)
        assertEquals(convHyphen, convChoon)
        assertEquals("らーめん", com.padkeyext.data.japanese.RomajiConverter.toCommitHiragana("raーmen"))
        assertEquals("ラーメン", com.padkeyext.data.japanese.RomajiConverter.hiraganaToKatakana(
            com.padkeyext.data.japanese.RomajiConverter.toCommitHiragana("raーmen")
        ))

        // A4: Person-name filter hides noisy names without hurting common words, and custom names always win
        assertTrue(com.padkeyext.data.pinyin.ChinesePersonNameFilter.isLikelyPersonName("王明", weight = 5_000))
        assertTrue(com.padkeyext.data.pinyin.ChinesePersonNameFilter.isLikelyPersonName("周杰伦", weight = 12_000))
        assertTrue(com.padkeyext.data.pinyin.ChinesePersonNameFilter.isLikelyPersonName("欧阳修", weight = 8_000))
        assertFalse("Common word 高兴 must NEVER be filtered", com.padkeyext.data.pinyin.ChinesePersonNameFilter.isLikelyPersonName("高兴", weight = 10_000))
        assertFalse("Common word 周末 must NEVER be filtered", com.padkeyext.data.pinyin.ChinesePersonNameFilter.isLikelyPersonName("周末", weight = 10_000))
        assertFalse("Common word 马上 must NEVER be filtered", com.padkeyext.data.pinyin.ChinesePersonNameFilter.isLikelyPersonName("马上", weight = 10_000))
        assertFalse("High-freq word must NEVER be filtered", com.padkeyext.data.pinyin.ChinesePersonNameFilter.isLikelyPersonName("王明", weight = 60_000))

        val customMatchedFull = com.padkeyext.data.pinyin.ChinesePersonNameFilter.matchCustomPersonNames(
            cleanInput = "linqiansha",
            customEntries = listOf("林千纱", "单田芳=shantianfang")
        )
        assertEquals(listOf("林千纱"), customMatchedFull)
        val customMatchedAbbr = com.padkeyext.data.pinyin.ChinesePersonNameFilter.matchCustomPersonNames(
            cleanInput = "lqs",
            customEntries = listOf("林千纱")
        )
        assertEquals(listOf("林千纱"), customMatchedAbbr)
        val customMatchedOverride = com.padkeyext.data.pinyin.ChinesePersonNameFilter.matchCustomPersonNames(
            cleanInput = "shantianfang",
            customEntries = listOf("单田芳=shantianfang")
        )
        assertEquals(listOf("单田芳"), customMatchedOverride)

        val settingsWithName = PadKeySettings(
            hidePersonNameCandidates = true,
            customPersonNames = listOf("林千纱")
        )
        val candsCustomName = engine.queryCandidates("linqiansha", emptyMap(), settings = settingsWithName).map { it.text }
        assertEquals("Custom person name should rank #1 even when filter is ON", "林千纱", candsCustomName.firstOrNull())
    }
}
