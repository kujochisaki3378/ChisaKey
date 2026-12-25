package com.padkeyext.data.pinyin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive JVM unit tests for all 4 Shuangpin schemes:
 * Xiaohe (小鹤), Ziranma (自然码), Microsoft Pinyin (微软), Sogou (搜狗).
 */
class ShuangpinEngineTest {

    @Test
    fun mspyAndSogouSupportSemicolonForIngAndResolveYKeyWithoutVConflict() {
        val ingInitials = listOf('b', 'p', 'm', 'd', 't', 'n', 'l', 'j', 'q', 'x', 'y')
        for (scheme in listOf(ShuangpinScheme.MSPY, ShuangpinScheme.SOGOU)) {
            for (init in ingInitials) {
                val expected = "${init}ing"
                assertEquals(
                    "$scheme: '$init;' must decode to '$expected'",
                    expected,
                    ShuangpinEngine.decodePair(init, ';', scheme)
                )
                assertEquals(
                    "$scheme: '${init}y' must decode to '$expected' (not overridden by v)",
                    expected,
                    ShuangpinEngine.decodePair(init, 'y', scheme)
                )
            }
            // Full sentence decode with ';' in MSPY & Sogou
            val decoded = ShuangpinEngine.decode("j;q;x;y;n;l;", scheme)
            assertEquals("jing'qing'xing'ying'ning'ling", decoded.fullPinyin)
            assertEquals("j;'q;'x;'y;'n;'l;", decoded.rawKeyDisplay)

            // uai on 'y' remains intact for g/k/h/zh(v)/ch(i)/sh(u)
            assertEquals("guai", ShuangpinEngine.decodePair('g', 'y', scheme))
            assertEquals("kuai", ShuangpinEngine.decodePair('k', 'y', scheme))
            assertEquals("huai", ShuangpinEngine.decodePair('h', 'y', scheme))
            assertEquals("zhuai", ShuangpinEngine.decodePair('v', 'y', scheme))
            assertEquals("chuai", ShuangpinEngine.decodePair('i', 'y', scheme))
            assertEquals("shuai", ShuangpinEngine.decodePair('u', 'y', scheme))
        }
    }

    @Test
    fun allFourSchemesHandleConflictingVAndUeAndUoAndIongAndIaUaAndIangUangSyllables() {
        // nv / lv / nve / lve / ju / qu / xu / yu / jue / que / xue / yue across all 4 schemes
        for (scheme in listOf(
            ShuangpinScheme.XIAOHE,
            ShuangpinScheme.ZIRANMA,
            ShuangpinScheme.MSPY,
            ShuangpinScheme.SOGOU
        )) {
            assertEquals("$scheme nv", "nv", ShuangpinEngine.decodePair('n', 'v', scheme))
            assertEquals("$scheme lv", "lv", ShuangpinEngine.decodePair('l', 'v', scheme))
            assertEquals("$scheme nt->nve", "nve", ShuangpinEngine.decodePair('n', 't', scheme))
            assertEquals("$scheme lt->lve", "lve", ShuangpinEngine.decodePair('l', 't', scheme))

            assertEquals("$scheme ju", "ju", ShuangpinEngine.decodePair('j', 'u', scheme))
            assertEquals("$scheme qu", "qu", ShuangpinEngine.decodePair('q', 'u', scheme))
            assertEquals("$scheme xu", "xu", ShuangpinEngine.decodePair('x', 'u', scheme))
            assertEquals("$scheme yu", "yu", ShuangpinEngine.decodePair('y', 'u', scheme))

            assertEquals("$scheme jt->jue", "jue", ShuangpinEngine.decodePair('j', 't', scheme))
            assertEquals("$scheme qt->que", "que", ShuangpinEngine.decodePair('q', 't', scheme))
            assertEquals("$scheme xt->xue", "xue", ShuangpinEngine.decodePair('x', 't', scheme))
            assertEquals("$scheme yt->yue", "yue", ShuangpinEngine.decodePair('y', 't', scheme))

            // ui on 'v' for non-n/l initials
            assertEquals("$scheme dv->dui", "dui", ShuangpinEngine.decodePair('d', 'v', scheme))
            assertEquals("$scheme uv->shui", "shui", ShuangpinEngine.decodePair('u', 'v', scheme))
            assertEquals("$scheme vv->zhui", "zhui", ShuangpinEngine.decodePair('v', 'v', scheme))

            // uo vs o on 'o' (l+o must resolve to luo, not rare interjection lo)
            assertEquals("$scheme lo->luo", "luo", ShuangpinEngine.decodePair('l', 'o', scheme))
            assertEquals("$scheme no->nuo", "nuo", ShuangpinEngine.decodePair('n', 'o', scheme))
            assertEquals("$scheme do->duo", "duo", ShuangpinEngine.decodePair('d', 'o', scheme))
            assertEquals("$scheme bo->bo", "bo", ShuangpinEngine.decodePair('b', 'o', scheme))
            assertEquals("$scheme fo->fo", "fo", ShuangpinEngine.decodePair('f', 'o', scheme))
            assertEquals("$scheme wo->wo", "wo", ShuangpinEngine.decodePair('w', 'o', scheme))
            assertEquals("$scheme yo->yo", "yo", ShuangpinEngine.decodePair('y', 'o', scheme))

            // ong vs iong on 's'
            assertEquals("$scheme js->jiong", "jiong", ShuangpinEngine.decodePair('j', 's', scheme))
            assertEquals("$scheme qs->qiong", "qiong", ShuangpinEngine.decodePair('q', 's', scheme))
            assertEquals("$scheme xs->xiong", "xiong", ShuangpinEngine.decodePair('x', 's', scheme))
            assertEquals("$scheme ys->yong", "yong", ShuangpinEngine.decodePair('y', 's', scheme))
            assertEquals("$scheme vs->zhong", "zhong", ShuangpinEngine.decodePair('v', 's', scheme))
        }

        // Xiaohe-specific shared keys: k(ing/uai), l(iang/uang), x(ia/ua)
        assertEquals("jing", ShuangpinEngine.decodePair('j', 'k', ShuangpinScheme.XIAOHE))
        assertEquals("kuai", ShuangpinEngine.decodePair('k', 'k', ShuangpinScheme.XIAOHE))
        assertEquals("jiang", ShuangpinEngine.decodePair('j', 'l', ShuangpinScheme.XIAOHE))
        assertEquals("guang", ShuangpinEngine.decodePair('g', 'l', ShuangpinScheme.XIAOHE))
        assertEquals("jia", ShuangpinEngine.decodePair('j', 'x', ShuangpinScheme.XIAOHE))
        assertEquals("gua", ShuangpinEngine.decodePair('g', 'x', ShuangpinScheme.XIAOHE))
        assertEquals("rua", ShuangpinEngine.decodePair('r', 'x', ShuangpinScheme.XIAOHE))
        assertEquals("dia", ShuangpinEngine.decodePair('d', 'x', ShuangpinScheme.XIAOHE))

        // Ziranma/MSPY/Sogou shared keys: d(iang/uang), w(ia/ua), y(ing/uai)
        for (scheme in listOf(ShuangpinScheme.ZIRANMA, ShuangpinScheme.MSPY, ShuangpinScheme.SOGOU)) {
            assertEquals("jiang", ShuangpinEngine.decodePair('j', 'd', scheme))
            assertEquals("guang", ShuangpinEngine.decodePair('g', 'd', scheme))
            assertEquals("jia", ShuangpinEngine.decodePair('j', 'w', scheme))
            assertEquals("gua", ShuangpinEngine.decodePair('g', 'w', scheme))
            assertEquals("rua", ShuangpinEngine.decodePair('r', 'w', scheme))
            assertEquals("dia", ShuangpinEngine.decodePair('d', 'w', scheme))
            assertEquals("jing", ShuangpinEngine.decodePair('j', 'y', scheme))
            assertEquals("kuai", ShuangpinEngine.decodePair('k', 'y', scheme))
        }
    }

    @Test
    fun allFourSchemesCoverAllTwelveZeroInitialSyllables() {
        val aeZeroPairs = mapOf(
            "aa" to "a", "ai" to "ai", "an" to "an", "ah" to "ang", "ao" to "ao",
            "ee" to "e", "ei" to "ei", "en" to "en", "eg" to "eng", "er" to "er",
            "oo" to "o", "ou" to "ou"
        )
        for (scheme in listOf(
            ShuangpinScheme.XIAOHE,
            ShuangpinScheme.ZIRANMA,
            ShuangpinScheme.MSPY,
            ShuangpinScheme.SOGOU
        )) {
            for ((pair, expected) in aeZeroPairs) {
                assertEquals(
                    "$scheme zero-initial '$pair'",
                    expected,
                    ShuangpinEngine.decodePair(pair[0], pair[1], scheme)
                )
            }
        }

        // MSPY & Sogou canonical 'o'-prefix zero-initial pairs
        val oZeroPairs = mapOf(
            "oa" to "a", "ol" to "ai", "oj" to "an", "oh" to "ang", "ok" to "ao",
            "oe" to "e", "oz" to "ei", "of" to "en", "og" to "eng", "or" to "er",
            "oo" to "o", "ob" to "ou"
        )
        for (scheme in listOf(ShuangpinScheme.MSPY, ShuangpinScheme.SOGOU)) {
            for ((pair, expected) in oZeroPairs) {
                assertEquals(
                    "$scheme o-prefix zero-initial '$pair'",
                    expected,
                    ShuangpinEngine.decodePair(pair[0], pair[1], scheme)
                )
            }
        }

        // Xiaohe & Ziranma must NOT treat 'o' + consonant-final as zero-initial (e.g. 'oa', 'ol' are invalid)
        for (scheme in listOf(ShuangpinScheme.XIAOHE, ShuangpinScheme.ZIRANMA)) {
            assertNull("$scheme should reject 'oa'", ShuangpinEngine.decodePair('o', 'a', scheme))
            assertNull("$scheme should reject 'ol'", ShuangpinEngine.decodePair('o', 'l', scheme))
        }
    }

    @Test
    fun everyCanonicalMandarinSyllableIsReachableInAllFourSchemes() {
        // Rare interjections or non-canonical spellings intentionally mapped to canonical forms
        val excludedNonCanonical = setOf("ng", "lo", "nue", "lue")
        val requiredSyllables = PinyinSegmenter.allValidSyllables() - excludedNonCanonical
        val keyPool = ('a'..'z').toList() + ';'

        for (scheme in listOf(
            ShuangpinScheme.XIAOHE,
            ShuangpinScheme.ZIRANMA,
            ShuangpinScheme.MSPY,
            ShuangpinScheme.SOGOU
        )) {
            val reachable = HashSet<String>(512)
            for (c1 in 'a'..'z') {
                for (c2 in keyPool) {
                    ShuangpinEngine.decodePair(c1, c2, scheme)?.let { reachable.add(it) }
                }
            }
            val missing = requiredSyllables - reachable
            assertTrue(
                "$scheme is missing reachable syllables: ${missing.sorted()}",
                missing.isEmpty()
            )
            assertNotNull(ShuangpinEngine.decodePair('j', if (scheme == ShuangpinScheme.XIAOHE) 'k' else 'y', scheme))
        }
    }
}
