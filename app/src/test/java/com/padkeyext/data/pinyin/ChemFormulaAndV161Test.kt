package com.padkeyext.data.pinyin

import com.padkeyext.AppContainer
import com.padkeyext.data.prefs.AppUpdateChecker
import com.padkeyext.data.prefs.ChineseKeyLayout
import com.padkeyext.data.symbol.SymbolAssetsIndex
import com.padkeyext.data.symbol.SymbolEntry
import com.padkeyext.data.symbol.SymbolRepository
import com.padkeyext.overlay.CandidatePositionCalculator
import com.padkeyext.overlay.FloatingImeBarManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChemFormulaAndV161Test {

    private val container = AppContainer.createIsolated()
    private val pinyinEngine get() = container.pinyinEngine
    private val extDict get() = container.extensionDictManager
    private val symbolAssets get() = container.symbolAssetsIndex
    private val symbolRepo get() = container.symbolRepository

    @Test
    fun `vc neutral compounds hydrates and brackets format accurately`() {
        assertEquals("H₂SO₄", ChemFormulaEngine.query("vch2so4").first().text)
        assertEquals("CO₂", ChemFormulaEngine.query("vcco2").first().text)
        assertEquals("Fe₂O₃", ChemFormulaEngine.query("vcfe2o3").first().text)
        assertEquals("Al₂(SO₄)₃", ChemFormulaEngine.query("vcal2(so4)3").first().text)
        assertEquals("CuSO₄·5H₂O", ChemFormulaEngine.query("vccuso4.5h2o").first().text)
        assertEquals("2H₂O", ChemFormulaEngine.query("vc2h2o").first().text)
    }

    @Test
    fun `vc charge vs subscript disambiguation has zero conflict`() {
        assertEquals("NH₄⁺", ChemFormulaEngine.query("vcnh4+").first().text)
        assertEquals("Fe³⁺", ChemFormulaEngine.query("vcfe3+").first().text)
        assertEquals("SO₄²⁻", ChemFormulaEngine.query("vcso42-").first().text)
        assertEquals("O₂²⁻", ChemFormulaEngine.query("vco22-").first().text)
        assertEquals("NO₃⁻", ChemFormulaEngine.query("vcno3-").first().text)

        // Ambiguous O2- offers BOTH oxide (O²⁻) and superoxide (O₂⁻)
        val o2Minus = ChemFormulaEngine.query("vco2-").map { it.text }
        assertTrue("Expected O²⁻ in $o2Minus", "O²⁻" in o2Minus)
        assertTrue("Expected O₂⁻ in $o2Minus", "O₂⁻" in o2Minus)

        // Explicit caret `^` guarantees 100% unambiguous superscript / isotope
        assertEquals("O₂⁻", ChemFormulaEngine.query("vco2^-").first().text)
        assertEquals("O²⁻", ChemFormulaEngine.query("vco^2-").first().text)
        assertEquals("Fe³⁺", ChemFormulaEngine.query("vcfe^3+").first().text)
        assertEquals("¹⁴C", ChemFormulaEngine.query("vc^14c").first().text)
    }

    @Test
    fun `vc chemical equations and symbols work end to end`() {
        assertEquals("2H₂ + O₂ ⟶ 2H₂O", ChemFormulaEngine.query("vc2h2+o2->2h2o").first().text)
        assertEquals("N₂ + 3H₂ ⇌ 2NH₃", ChemFormulaEngine.query("vcn2+3h2==2nh3").first().text)
        assertEquals("⟶", ChemFormulaEngine.query("vc->").first().text)
        assertEquals("⇌", ChemFormulaEngine.query("vc==").first().text)
        assertEquals("↑", ChemFormulaEngine.query("vc^").first().text)
        assertEquals("↓", ChemFormulaEngine.query("vcv").first().text)

        // VModeEngine routes `vc...` cleanly and accepts formula characters
        assertTrue(VModeEngine.shouldAcceptDigitOrMathKey("v", 'c'))
        assertTrue(VModeEngine.shouldAcceptDigitOrMathKey("v", 'C'))
        assertTrue(VModeEngine.shouldAcceptDigitOrMathKey("vc", 'N'))
        assertTrue(VModeEngine.shouldAcceptDigitOrMathKey("vch2so", '4'))
        assertTrue(VModeEngine.shouldAcceptDigitOrMathKey("vcso42", '-'))
        assertTrue(VModeEngine.shouldAcceptDigitOrMathKey("vco2", '^'))
        assertEquals("H₂SO₄", VModeEngine.query("vch2so4", emptyMap()).candidates.first().text)
        assertEquals("NaOH", VModeEngine.query("vCnaoh", emptyMap()).candidates.first().text)
    }

    @Test
    fun `vc works under shuangpin for pure-letter formulas and symbol panel normalization`() {
        val xiaohe = com.padkeyext.data.prefs.PadKeySettings(shuangpinScheme = ShuangpinScheme.XIAOHE)
        assertEquals("NaCl", pinyinEngine.queryAll("vcnacl", emptyMap(), xiaohe).candidates.first().text)
        assertEquals("NaOH", pinyinEngine.queryAll("vcnaoh", emptyMap(), xiaohe).candidates.first().text)
        assertEquals("HCl", pinyinEngine.queryAll("vchcl", emptyMap(), xiaohe).candidates.first().text)
        assertEquals("H₂SO₄", pinyinEngine.queryAll("vch2so4", emptyMap(), xiaohe).candidates.first().text)

        // Symbol panel & 123 operator normalization keeps `vc` mode uninterrupted
        assertEquals("+", ChemFormulaEngine.normalizeChemInputText("＋"))
        assertEquals("-", ChemFormulaEngine.normalizeChemInputText("－"))
        assertEquals("->", ChemFormulaEngine.normalizeChemInputText("→"))
        assertEquals("==", ChemFormulaEngine.normalizeChemInputText("⇌"))
        assertEquals("^", ChemFormulaEngine.normalizeChemInputText("↑"))
        assertEquals(".", ChemFormulaEngine.normalizeChemInputText("·"))
        assertEquals(null, ChemFormulaEngine.normalizeChemInputText("你好"))
    }

    @Test
    fun `pinyin compound suggestions cover common acids bases salts and organics`() {
        assertEquals("H₂SO₄", ChemFormulaEngine.lookupPinyinCompounds("liusuan", 7).first().text)
        assertEquals("CO₂", ChemFormulaEngine.lookupPinyinCompounds("eryanghuatan", 12).first().text)
        assertEquals("C₆H₁₂O₆", ChemFormulaEngine.lookupPinyinCompounds("putaotang", 9).first().text)
        assertEquals("NaHCO₃", ChemFormulaEngine.lookupPinyinCompounds("tansuanqingna", 13).first().text)
    }

    @Test
    fun `extension dict parser supports both rime yaml and word-only dicts`() {
        val sampleRime = """
            # Rime dictionary
            ---
            name: test_pack
            version: "1.0"
            ...
            奥陶纪
            硫酸铜	liu suan tong	18000
            珊瑚宫心海	shan hu gong xin hai	9000
            阿司匹林	5000
        """.trimIndent()

        val fakeCharPy = mapOf(
            '奥' to "ao", '陶' to "tao", '纪' to "ji",
            '阿' to "a", '司' to "si", '匹' to "pi", '林' to "lin"
        )
        val out = LinkedHashMap<String, Int>()
        extDict.parseRimeOrWordListInto(sampleRime, out) { ch -> fakeCharPy[ch] }

        assertTrue(out.containsKey("aotaoji\t奥陶纪"))
        assertTrue(out.containsKey("liusuantong\t硫酸铜"))
        assertTrue(out.containsKey("shanhugongxinhai\t珊瑚宫心海"))
        assertTrue(out.containsKey("asipilin\t阿司匹林"))
        assertEquals(18000, out["liusuantong\t硫酸铜"])
        assertEquals(5000, out["asipilin\t阿司匹林"])
    }

    @Test
    fun `update checker compares semantic versions accurately`() {
        assertTrue(AppUpdateChecker.isNewerVersion(remote = "1.6.2", local = "1.6.1"))
        assertTrue(AppUpdateChecker.isNewerVersion(remote = "v1.7.0", local = "1.6.1"))
        assertTrue(AppUpdateChecker.isNewerVersion(remote = "2.0.0", local = "1.9.9"))
        assertFalse(AppUpdateChecker.isNewerVersion(remote = "1.6.1", local = "1.6.1"))
        assertFalse(AppUpdateChecker.isNewerVersion(remote = "1.6.0", local = "1.6.1"))
    }

    @Test
    fun `hardware drawer position never overlaps corner pill`() {
        val density = 2f
        val screenW = 2560
        val screenH = 1600
        val pillW = (96 * density).toInt()
        val pillH = (62 * density).toInt()
        val drawerW = (FloatingImeBarManager.IDLE_DRAWER_WIDTH_DP * density).toInt()

        // Docked right: drawer right edge must stay strictly to the left of pill left edge
        val pillRight = CandidatePositionCalculator.computeEdgeDockedPillPosition(true, 1200, pillW, pillH, screenW, screenH, density)
        val drawerRight = CandidatePositionCalculator.computeDrawerPosition(true, pillRight.y, pillW, pillH, drawerW, pillH, screenW, screenH, density)
        assertTrue(
            "Drawer right edge (${drawerRight.x + drawerW}) overlapped pill left edge (${pillRight.x})",
            drawerRight.x + drawerW < pillRight.x
        )

        // Docked left: drawer left edge must stay strictly to the right of pill right edge
        val pillLeft = CandidatePositionCalculator.computeEdgeDockedPillPosition(false, 1200, pillW, pillH, screenW, screenH, density)
        val drawerLeft = CandidatePositionCalculator.computeDrawerPosition(false, pillLeft.y, pillW, pillH, drawerW, pillH, screenW, screenH, density)
        assertTrue(
            "Drawer left edge (${drawerLeft.x}) overlapped pill right edge (${pillLeft.x + pillW})",
            drawerLeft.x > pillLeft.x + pillW
        )
    }

    @Test
    fun `14-key 18-key and T9 support progressive multi-syllable locking and VB key fix`() {
        // 18-key VB keyChar must be 'b' so ba/bu/bi never collide with V-mode
        val vbSpec = T9PinyinEngine.layout18Rows.flatten().first { it.label == "VB" }
        assertEquals('b', vbSpec.keyChar)
        assertEquals("ba", T9PinyinEngine.pinyinToLayoutKeys("ba", ChineseKeyLayout.COMPACT_18))

        // Progressive multi-syllable locking on 14-key ("ni hao ma")
        val raw14 = T9PinyinEngine.pinyinToLayoutKeys("nihaoma", ChineseKeyLayout.COMPACT_14)
        val step0 = T9PinyinEngine.queryForLayout(raw14, ChineseKeyLayout.COMPACT_14)
        assertTrue("Expected 'ni' in initial 14-key options: ${step0.syllableOptions}", "ni" in step0.syllableOptions)

        val step1 = T9PinyinEngine.queryForLayout(raw14, ChineseKeyLayout.COMPACT_14, lockedSyllables = listOf("ni"))
        assertEquals(listOf("ni"), step1.lockedSyllables)
        assertTrue("Expected 'hao' in next 14-key options after locking 'ni': ${step1.syllableOptions}", "hao" in step1.syllableOptions)

        val step2 = T9PinyinEngine.queryForLayout(raw14, ChineseKeyLayout.COMPACT_14, lockedSyllables = listOf("ni", "hao"))
        assertEquals(listOf("ni", "hao"), step2.lockedSyllables)
        assertTrue("Expected 'ma' in next 14-key options after locking 'ni'+'hao': ${step2.syllableOptions}", "ma" in step2.syllableOptions)

        // Progressive multi-syllable locking on 18-key ("zhong guo")
        val raw18 = T9PinyinEngine.pinyinToLayoutKeys("zhongguo", ChineseKeyLayout.COMPACT_18)
        val z1 = T9PinyinEngine.queryForLayout(raw18, ChineseKeyLayout.COMPACT_18, lockedSyllables = listOf("zhong"))
        assertEquals(listOf("zhong"), z1.lockedSyllables)
        assertTrue("Expected 'guo' in next 18-key options: ${z1.syllableOptions}", "guo" in z1.syllableOptions)

        // Progressive multi-syllable locking on T9 ("ni hao" = 64426)
        val t9Step1 = T9PinyinEngine.queryForLayout("64426", ChineseKeyLayout.T9_9, lockedSyllables = listOf("ni"))
        assertEquals(listOf("ni"), t9Step1.lockedSyllables)
        assertTrue("Expected 'hao' in next T9 options: ${t9Step1.syllableOptions}", "hao" in t9Step1.syllableOptions)
    }

    @Test
    fun `v-mode kaomoji search matches compact 14-key 18-key and T9 key sequences`() {
        val samplePool = listOf(
            SymbolEntry("(｡･ω･｡)", "开心", SymbolRepository.CAT_KAOMOJI, listOf("kaixin", "kx")),
            SymbolEntry("(╥_╥)", "难过", SymbolRepository.CAT_KAOMOJI, listOf("nanguo", "ng"))
        )
        val k14 = T9PinyinEngine.pinyinToLayoutKeys("kaixin", ChineseKeyLayout.COMPACT_14)
        val k18 = T9PinyinEngine.pinyinToLayoutKeys("kaixin", ChineseKeyLayout.COMPACT_18)
        val kT9 = T9PinyinEngine.pinyinToLayoutKeys("kaixin", ChineseKeyLayout.T9_9)

        assertEquals("(｡･ω･｡)", symbolAssets.searchEntries(samplePool, k14, emptyMap(), compactLayout = ChineseKeyLayout.COMPACT_14).first().symbol)
        assertEquals("(｡･ω･｡)", symbolAssets.searchEntries(samplePool, k18, emptyMap(), compactLayout = ChineseKeyLayout.COMPACT_18).first().symbol)
        assertEquals("(｡･ω･｡)", symbolAssets.searchEntries(samplePool, kT9, emptyMap(), compactLayout = ChineseKeyLayout.T9_9).first().symbol)
    }

    @Test
    fun `pinned symbols always float to the top of frequent and category tabs`() {
        val pinned = listOf("≈", "λ")
        val freq = symbolRepo.search("", SymbolRepository.CAT_FREQUENT, emptyMap(), pinnedSymbols = pinned)
        assertEquals("≈", freq[0].symbol)
        assertEquals("λ", freq[1].symbol)

        val greek = symbolRepo.search("", SymbolRepository.CAT_GREEK, emptyMap(), pinnedSymbols = pinned)
        assertEquals("λ", greek[0].symbol)
    }

    @Test
    fun `v164 mming preserves mixed two-syllable parse and fuzzy penalties keep exact ahead`() {
        // Explicit apostrophe m'ming must NOT be mutated into single-syllable ming
        val explicitVariants = PinyinFuzzyCorrector.correctRawInput("m'ming")
        assertEquals(listOf("mming" to 0.0), explicitVariants)

        // Plain mming must keep original valid mixed parse first and heavily penalize ming deletion
        val rawVariants = PinyinFuzzyCorrector.correctRawInput("mming")
        assertEquals("mming", rawVariants.first().first)
        val delMing = rawVariants.firstOrNull { it.first == "ming" }
        assertTrue("Expected ming deletion penalty <= -4.5, got $delMing", delMing == null || delMing.second <= -4.5)

        // Calibrated fuzzy penalties keep exact spelling firmly ahead of fuzzy variants
        val shiExp = PinyinFuzzyCorrector.expandSyllable("shi", com.padkeyext.data.prefs.PadKeySettings(fuzzyRetroflex = true))
        val siPen = shiExp.firstOrNull { it.first == "si" }?.second ?: 0.0
        assertTrue("Expected retroflex fuzzy penalty <= -2.0, got $siPen", siPen <= -2.0)
    }

    @Test
    fun `v164 selective shortcuts-only and symbols-only backup selection works`() {
        val empty = com.padkeyext.data.prefs.BackupExportSelection(
            includeAppearance = false,
            includeSoftLayout = false,
            includeInputPrefs = false,
            includeHardwarePrefs = false,
            includeShortcuts = false,
            includeCustomWords = false,
            includeKaomojiAndSymbols = false,
            includeLearningHabits = false
        )
        assertFalse(empty.hasAnySettings)
        assertFalse(empty.hasAnything)

        val shortcutsOnly = empty.copy(includeShortcuts = true)
        assertTrue(shortcutsOnly.hasAnySettings)
        assertTrue(shortcutsOnly.hasAnything)

        val symbolsOnly = empty.copy(includeKaomojiAndSymbols = true)
        assertTrue(symbolsOnly.hasAnySettings)
        assertTrue(symbolsOnly.hasAnything)

        val sampleSettings = com.padkeyext.data.prefs.PadKeySettings(
            softKeyFlickMap = mapOf("q" to "1", "a" to "(ﾟ∀。)"),
            landscapeSoftProfile = com.padkeyext.data.prefs.AppPrefs.DEFAULT_LANDSCAPE_PROFILE.copy(
                bottomChinHorizontalPaddingDp = 44
            ),
            forceSoftKeyboardIgnoreHw = true
        )
        val layoutJson = com.padkeyext.data.prefs.AppPrefs.exportSoftLayoutProfileJson(sampleSettings)
        assertTrue(layoutJson.contains("\"softKeyFlickMap\""))
        assertTrue(layoutJson.contains("(ﾟ∀。)"))
        assertEquals(44, sampleSettings.effectiveBottomChinHorizontalPaddingDp(isLandscape = true))
        assertTrue(sampleSettings.forceSoftKeyboardIgnoreHw)
    }
}
