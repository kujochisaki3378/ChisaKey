package com.padkeyext.data.pinyin

import com.padkeyext.AppContainer
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.PadKeySettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * Pure-JVM tests for 剪贴板瞬时借词 (clipboard transient lexicon): extraction, TTL, privacy
 * guards, removal/clear and PinyinEngine ranking integration.
 */
class ClipboardTransientLexiconTest {

    companion object {
        private const val SHOP_TEXT = "今天去吃滨寿司（徐家汇店）"
        private const val T0 = 1_700_000_000_000L

        private val container = AppContainer.createIsolated()

        @JvmStatic
        @BeforeClass
        fun setUpDict() {
            AppContainer.install(container)
            val dictFile = listOf(
                File("src/main/assets/pinyin_dict.bin"),
                File("app/src/main/assets/pinyin_dict.bin")
            ).first { it.exists() }
            dictFile.inputStream().use { stream ->
                container.pinyinDictIndex.loadFromStream(stream)
            }
        }
    }

    private val lexicon get() = container.clipboardTransientLexicon
    private val pinyinEngine get() = container.pinyinEngine

    @Before
    fun setUp() {
        AppContainer.install(container)
        lexicon.clear()
        container.appPrefs.setEnableClipboardTransientLexicon(true)
    }

    @After
    fun tearDown() {
        lexicon.clear()
        container.appPrefs.setEnableClipboardTransientLexicon(true)
    }

    @Test
    fun copiedShopNameBorrowsFullPinyinAndInitialAbbreviation() {
        val terms = lexicon.extractCandidateTerms(SHOP_TEXT)
        assertTrue("expected 滨寿司 in $terms", "滨寿司" in terms)
        assertTrue("expected 徐家汇店 in $terms", "徐家汇店" in terms)
        assertTrue("expected 徐家汇 in $terms", "徐家汇" in terms)

        lexicon.ingestClipboardText(SHOP_TEXT, T0)

        assertEquals(listOf("滨寿司"), lexicon.lookup("binshousi", T0))
        assertEquals("滨寿司", lexicon.lookup("bss", T0).firstOrNull())
        assertEquals("徐家汇店", lexicon.lookup("xujiahuidian", T0).firstOrNull())
        assertEquals("徐家汇", lexicon.lookup("xjh", T0).firstOrNull())
    }

    @Test
    fun sourceExpiresAfterThirtyMinuteTtl() {
        lexicon.ingestClipboardText(SHOP_TEXT, T0)
        assertTrue(lexicon.lookup("binshousi", T0).isNotEmpty())
        // Still alive exactly at the TTL boundary, gone 1 ms later.
        assertTrue(lexicon.lookup("binshousi", T0 + ClipboardTransientLexicon.TTL_MS).isNotEmpty())
        assertTrue(
            lexicon.lookup("binshousi", T0 + ClipboardTransientLexicon.TTL_MS + 1L).isEmpty()
        )
        assertEquals(0, lexicon.sourceCount)
    }

    @Test
    fun otpDigitsUrlsAndSecretsAreNeverExtracted() {
        val rejected = listOf(
            "839201",
            "【某某】您的验证码是123456，5分钟内有效",
            "1234567890 12345 67890",
            "https://example.com/path/to/resource?token=abcdef123456",
            "sk-proj-abc1234567890defghijklmno"
        )
        for (text in rejected) {
            assertEquals("must not extract terms from: $text", emptyList<String>(), lexicon.extractCandidateTerms(text))
            lexicon.ingestClipboardText(text, T0)
        }
        assertEquals(0, lexicon.sourceCount)
        assertEquals(0, lexicon.termCount)
    }

    @Test
    fun clearDisableRemoveSourceAndRemoveSourcesDropRecall() {
        lexicon.ingestClipboardText(SHOP_TEXT, T0)
        assertTrue(lexicon.lookup("binshousi", T0).isNotEmpty())

        lexicon.clear()
        assertTrue(lexicon.lookup("binshousi", T0).isEmpty())

        // Turning the feature off via AppPrefs clears the pool immediately.
        lexicon.ingestClipboardText(SHOP_TEXT, T0)
        AppPrefs.setEnableClipboardTransientLexicon(false)
        assertFalse(AppPrefs.settings.value.enableClipboardTransientLexicon)
        assertTrue(lexicon.lookup("binshousi", T0).isEmpty())

        // PadKeySettings(enableClipboardTransientLexicon = false) also blocks recall in the engine.
        lexicon.ingestClipboardText(SHOP_TEXT, T0)
        val disabled = PadKeySettings(enableClipboardTransientLexicon = false)
        val cands = pinyinEngine.queryCandidates(
            "binshousi", emptyMap(), disabled, now = T0, isNoLearningField = false
        )
        assertTrue(cands.none { it.annotation == "剪贴板" })
        AppPrefs.setEnableClipboardTransientLexicon(true)

        // Single-row delete removes just that source's borrowed terms.
        lexicon.ingestClipboardText(SHOP_TEXT, T0)
        lexicon.removeSource(SHOP_TEXT)
        assertTrue(lexicon.lookup("binshousi", T0).isEmpty())
        assertEquals(0, lexicon.sourceCount)

        // Batch delete removes every listed source.
        lexicon.ingestClipboardText(SHOP_TEXT, T0)
        lexicon.ingestClipboardText("今天去吃徐家汇店", T0)
        assertEquals(2, lexicon.sourceCount)
        lexicon.removeSources(listOf(SHOP_TEXT, "今天去吃徐家汇店"))
        assertEquals(0, lexicon.sourceCount)
        assertTrue(lexicon.lookup("xujiahuidian", T0).isEmpty())
    }

    @Test
    fun pinyinEngineShowsBorrowedTermInTopTwoButNeverInNoLearningFields() {
        val rareShopText = "今天去吃曜澜居（静安寺店）"
        lexicon.ingestClipboardText(SHOP_TEXT, T0)
        lexicon.ingestClipboardText(rareShopText, T0 + 1_000L)
        val settings = PadKeySettings()

        // 1. `binshousi` has `滨寿司` in Top-2 (normal full-pinyin path, non-symbol)
        val binCands = pinyinEngine.queryCandidates(
            "binshousi", emptyMap(), settings, now = T0 + 2_000L, isNoLearningField = false
        )
        val binIdx = binCands.indexOfFirst { it.text == "滨寿司" }
        assertTrue(
            "expected 滨寿司 at index 0/1, got ${binCands.take(5).map { it.text }}",
            binIdx in 0..1
        )
        assertFalse(binCands[binIdx].isSymbol)
        assertEquals("binshousi".length, binCands[binIdx].consumedLength)

        // 2. 3-letter abbr `bss` borrows `滨寿司` into Top-2 with "剪贴板" annotation
        val bssCands = pinyinEngine.queryCandidates(
            "bss", emptyMap(), settings, now = T0 + 2_000L, isNoLearningField = false
        )
        val bssIdx = bssCands.indexOfFirst { it.text == "滨寿司" }
        assertTrue(
            "expected 滨寿司 at index 0/1 for abbr bss, got ${bssCands.take(5).map { it.text }}",
            bssIdx in 0..1
        )
        assertEquals("剪贴板", bssCands[bssIdx].annotation)
        assertFalse(bssCands[bssIdx].isSymbol)
        assertEquals("bss".length, bssCands[bssIdx].consumedLength)

        // 3. Rare OOV full-pinyin term `yaolanju` -> `曜澜居` borrows into Top-2 with "剪贴板"
        val rareCands = pinyinEngine.queryCandidates(
            "yaolanju", emptyMap(), settings, now = T0 + 2_000L, isNoLearningField = false
        )
        val rareIdx = rareCands.indexOfFirst { it.text == "曜澜居" }
        assertTrue(
            "expected 曜澜居 at index 0/1, got ${rareCands.take(5).map { it.text }}",
            rareIdx in 0..1
        )
        assertEquals("剪贴板", rareCands[rareIdx].annotation)
        assertFalse(rareCands[rareIdx].isSymbol)
        assertEquals("yaolanju".length, rareCands[rareIdx].consumedLength)

        // 4. Password / incognito (`isNoLearningField = true`) strictly forbids clipboard recall
        val noLearningBin = pinyinEngine.queryCandidates(
            "binshousi", emptyMap(), settings, now = T0 + 2_000L, isNoLearningField = true
        )
        assertTrue("no-learning field must never show clipboard borrows", noLearningBin.none { it.annotation == "剪贴板" })

        val noLearningBss = pinyinEngine.queryCandidates(
            "bss", emptyMap(), settings, now = T0 + 2_000L, isNoLearningField = true
        )
        assertTrue("no-learning field must never recall 滨寿司 via abbr", noLearningBss.none { it.text == "滨寿司" })

        val noLearningRare = pinyinEngine.queryCandidates(
            "yaolanju", emptyMap(), settings, now = T0 + 2_000L, isNoLearningField = true
        )
        assertTrue("no-learning field must never recall OOV borrowed term", noLearningRare.none { it.text == "曜澜居" })
        assertTrue("no-learning field must never emit 剪贴板 annotation", noLearningRare.none { it.annotation == "剪贴板" })
    }
}
