package com.padkeyext.data.symbol

import com.padkeyext.data.prefs.AppUpdateChecker
import com.padkeyext.data.prefs.GithubMirrorRouter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

class SymbolPacksAndMirrorRouterTest {

    @After
    fun tearDown() {
        GithubMirrorRouter.setCustomMirrorPrefixForTest("")
        SymbolAssetsIndex.setExternalPackEntries(emptyList(), emptyList())
        SymbolPackManager.setExtraSymbolsForTest(emptyList())
        reloadBuiltInEmojiAsset()
    }

    @Test
    fun generatedRepoSymbolPacksParseCleanly() {
        val packsDir = resolveRepoDir("packs/symbols")
        val flagsText = File(packsDir, "emoji_flags.tsv").readText(Charsets.UTF_8)
        val modernText = File(packsDir, "emoji_modern.tsv").readText(Charsets.UTF_8)
        val kaomojiText = File(packsDir, "kaomoji_ext.tsv").readText(Charsets.UTF_8)
        val symbolsText = File(packsDir, "symbols_pro.tsv").readText(Charsets.UTF_8)

        val flags = SymbolPackManager.parseEmojiTsv(flagsText)
        val modern = SymbolPackManager.parseEmojiTsv(modernText)
        val kaomojis = SymbolPackManager.parseKaomojiTsv(kaomojiText)
        val symbols = SymbolPackManager.parseSymbolTsv(symbolsText)

        assertTrue("Expected >= 250 world flags, got ${flags.size}", flags.size >= 250)
        assertTrue("Expected >= 100 modern/skin-tone emojis, got ${modern.size}", modern.size >= 100)
        assertTrue("Expected >= 90 kaomojis, got ${kaomojis.size}", kaomojis.size >= 90)
        assertTrue("Expected >= 150 pro symbols, got ${symbols.size}", symbols.size >= 150)

        assertTrue(flags.any { it.symbol == "🇨🇭" && "ruishi" in it.aliases })
        assertTrue(flags.any { it.symbol == "🇨🇳" && "zhongguo" in it.aliases })
        assertTrue(modern.any { it.symbol == "\uD83E\uDEE9" && "yandai" in it.aliases })
        assertTrue(kaomojis.any { it.symbol == "(っ´ω`c)" && "tietie" in it.aliases })
        assertTrue(symbols.any { it.symbol == "ℝ" && it.category == SymbolRepository.CAT_MATH })
        assertTrue(symbols.any { it.symbol == "⟹" && it.category == SymbolRepository.CAT_ARROW })
        assertTrue(symbols.any { it.symbol == "☑" && it.category == SymbolRepository.CAT_SHAPE })
    }

    @Test
    fun externalEmojiAndKaomojiPacksMergeAndEnrichBuiltInEntries() {
        val baseEmojiTsv = "🇨🇳\t旗 中国\tqizhongguo,china\tsymbols\n😊\t微笑\tweixiao\tsmileys\n"
        SymbolAssetsIndex.loadEmojiFromStreamForTest(gzipBytes(baseEmojiTsv).inputStream())

        val packFlags = SymbolPackManager.parseEmojiTsv(
            "🇨🇳\t中国国旗\tzhongguo,guoqi,cn\tflags\n🇨🇭\t瑞士国旗\truishi,guoqi,ch\tflags\n"
        )
        val packKaomoji = SymbolPackManager.parseKaomojiTsv(
            "(っ´ω`c)\t贴贴\ttietie,baobao\t贴贴抱抱\n"
        )
        SymbolAssetsIndex.setExternalPackEntries(packFlags, packKaomoji)

        // Built-in 🇨🇳 is enriched without duplication
        assertEquals(1, SymbolAssetsIndex.emojiEntries.count { it.symbol == "🇨🇳" })
        assertTrue(SymbolAssetsIndex.matchEmojisForPinyin("zhongguo").any { it.symbol == "🇨🇳" })
        assertTrue(SymbolAssetsIndex.matchEmojisForPinyin("ruishi").any { it.symbol == "🇨🇭" })
        assertTrue(SymbolAssetsIndex.matchKaomojisForPinyin("tietie").any { it.symbol == "(っ´ω`c)" })
    }

    @Test
    fun externalProSymbolsMergeIntoRepositorySearchAndDirectSuggest() {
        val pro = SymbolPackManager.parseSymbolTsv(
            "ℝ\t实数集R\tmath\tshishu,realset\t数域\n☑\t已勾选框\tshape\tyigouxuan,checkbox\t复选框\n"
        )
        SymbolPackManager.setExtraSymbolsForTest(pro)

        val mathTab = SymbolRepository.search("", SymbolRepository.CAT_MATH, emptyMap())
        assertTrue(mathTab.any { it.symbol == "ℝ" })

        val vfHits = SymbolRepository.searchCuratedSymbols("shishu", emptyMap())
        assertTrue(vfHits.any { it.symbol == "ℝ" })

        val directHits = SymbolRepository.matchDirectSymbols("yigouxuan", englishMode = false)
        assertTrue(directHits.any { it.symbol == "☑" })
        assertNotNull(SymbolPackManager.lookupExtraSymbol("ℝ"))
    }

    @Test
    fun githubMirrorRouterUsesVerifiedProxyFreeMirrorsAndSupportsCustomPrefix() {
        val rawCandidates = GithubMirrorRouter.buildRawFileCandidates(
            "kujochisaki3378", "ChisaKey", "main", "packs/symbols/emoji_flags.tsv"
        )
        assertTrue(rawCandidates.first().startsWith("https://gcore.jsdelivr.net/gh/kujochisaki3378/ChisaKey@main/"))
        assertTrue(rawCandidates.any { it.startsWith("https://cdn.jsdelivr.net/gh/") })
        assertTrue(rawCandidates.any { it.startsWith("https://fastly.jsdelivr.net/gh/") })
        assertFalse("Dead mirror ghfast.top must not be included", rawCandidates.any { it.contains("ghfast.top") })

        val manifestCandidates = GithubMirrorRouter.buildFreshManifestCandidates(
            "kujochisaki3378", "ChisaKey", "main", "docs/latest_version.json"
        )
        assertTrue(manifestCandidates[0].startsWith("https://gh-proxy.org/https://raw.githubusercontent.com/"))
        assertTrue(manifestCandidates[1].startsWith("https://edgeone.gh-proxy.org/https://raw.githubusercontent.com/"))
        assertTrue(manifestCandidates.any { it.contains(".jsdelivr.net/gh/kujochisaki3378/ChisaKey@latest/") })
        assertFalse("Update manifest must not use stale jsDelivr @main", manifestCandidates.any { it.contains(".jsdelivr.net/gh/kujochisaki3378/ChisaKey@main/") })

        val relUrl = "https://github.com/kujochisaki3378/ChisaKey/releases/download/models-v1/chisakey-lm-wanxiang-60m.ckbf"
        val relCandidates = GithubMirrorRouter.buildReleaseCandidates(relUrl)
        assertEquals("https://gh-proxy.org/$relUrl", relCandidates[0])
        assertEquals("https://edgeone.gh-proxy.org/$relUrl", relCandidates[1])
        assertEquals(relUrl, relCandidates.last())
        assertFalse(relCandidates.any { it.contains("ghfast.top") })

        GithubMirrorRouter.setCustomMirrorPrefixForTest("my-mirror.example.com")
        val withCustom = GithubMirrorRouter.buildReleaseCandidates(relUrl)
        assertEquals("https://my-mirror.example.com/$relUrl", withCustom.first())
        assertEquals("自定义镜像源", GithubMirrorRouter.sourceLabelForUrl(withCustom.first()))
    }

    @Test
    fun appUpdateCheckerParsesStaticManifestWithProxyFreeMirrorUrls() {
        val json = """
            {
              "version": "1.8.1",
              "tag": "v1.8.1",
              "title": "ChisaKey v1.8.1",
              "notes": "Binary Fuse 16 + 免代理镜像 + 符号扩展包",
              "apk_name": "ChisaKey-v1.8.1-release.apk",
              "apk_url": "https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.1/ChisaKey-v1.8.1-release.apk",
              "release_url": "https://github.com/kujochisaki3378/ChisaKey/releases/tag/v1.8.1"
            }
        """.trimIndent()

        val info = AppUpdateChecker.parseStaticManifest(json, "1.8.0", "国内 CDN (Gcore)")
        assertTrue(info.hasUpdate)
        assertEquals("1.8.1", info.latestVersion)
        assertEquals("国内 CDN (Gcore)", info.sourceLabel)
        assertTrue(info.mirrorApkDownloadUrl.startsWith("https://gh-proxy.org/https://github.com/"))
        assertTrue(info.backupMirrorApkUrl.startsWith("https://edgeone.gh-proxy.org/https://github.com/"))

        val sameVer = AppUpdateChecker.parseStaticManifest(json, "1.8.1", "国内 CDN (Gcore)")
        assertFalse(sameVer.hasUpdate)
    }

    @Test
    fun tearDownReloadRestoresRealEmojiDictAfterStubOverride() {
        val stubTsv = "🧪\t测试\tceshi\tsymbols\n"
        SymbolAssetsIndex.loadEmojiFromStreamForTest(gzipBytes(stubTsv).inputStream())
        assertEquals(1, SymbolAssetsIndex.emojiEntries.size)

        reloadBuiltInEmojiAsset()
        assertTrue(
            "Expected real emoji_dict.bin restored with > 1000 entries, got ${SymbolAssetsIndex.emojiEntries.size}",
            SymbolAssetsIndex.emojiEntries.size > 1000
        )
        assertTrue(SymbolAssetsIndex.matchEmojisForPinyin("kaixin").isNotEmpty())
    }

    private fun reloadBuiltInEmojiAsset() {
        val asset = listOf(
            File("src/main/assets/emoji_dict.bin"),
            File("app/src/main/assets/emoji_dict.bin")
        ).first { it.isFile }
        asset.inputStream().use { SymbolAssetsIndex.loadEmojiFromStreamForTest(it) }
    }

    private fun gzipBytes(text: String): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return bos.toByteArray()
    }

    private fun resolveRepoDir(relPath: String): File {
        val fromRoot = File(relPath)
        if (fromRoot.isDirectory) return fromRoot
        val fromApp = File("..", relPath)
        if (fromApp.isDirectory) return fromApp
        error("Could not locate $relPath from ${File(".").absolutePath}")
    }
}
