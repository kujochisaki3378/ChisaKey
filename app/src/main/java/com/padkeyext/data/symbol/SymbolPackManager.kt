package com.padkeyext.data.symbol

import android.content.Context
import com.padkeyext.data.net.HttpTransport
import com.padkeyext.data.net.NetworkClient
import com.padkeyext.data.prefs.GithubMirrorRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

enum class SymbolPackKind { EMOJI, KAOMOJI, SYMBOL }

data class SymbolPackSpec(
    val id: String,
    val title: String,
    val badge: String,
    val kind: SymbolPackKind,
    val description: String,
    val sizeHint: String,
    val repoPath: String,
    val expectedSha256: String = ""
)

data class SymbolPackStatus(
    val downloaded: Boolean,
    val enabled: Boolean,
    val itemCount: Int
)

/**
 * On-demand downloadable Emoji, Kaomoji, and Pro Symbol extension pack manager.
 *
 * - Keeps base APK lean (0 KB bundled overhead); packs are fetched proxy-free via
 *   [GithubMirrorRouter] (jsDelivr Gcore/CDN/Fastly -> domestic mirrors -> GitHub raw).
 * - Persists downloaded TSV packs under `filesDir/symbol_packs/<packId>.tsv` and enabled IDs
 *   in `filesDir/symbol_packs/enabled.meta` without touching `PadKeySettings` serialization.
 * - Live-merges enabled packs into [SymbolAssetsIndex] (Emoji & Kaomoji) and exposes symbol
 *   pack entries to [SymbolRepository] so Symbol Panel, V-mode (`vb`/`vy`/`vf`), and direct
 *   pinyin suggestions reflect changes immediately with zero restart.
 */
class SymbolPackManager(
    private val httpTransport: HttpTransport = NetworkClient.defaultTransport,
    private val mirrorRouter: GithubMirrorRouter = GithubMirrorRouter(),
    private val symbolAssetsIndexProvider: () -> SymbolAssetsIndex = { com.padkeyext.AppContainer.current.symbolAssetsIndex },
    initialPackDir: File? = null,
    initialExtraSymbols: List<SymbolEntry> = emptyList()
) {

    internal class IntegrityCheckException(message: String) : IOException(message)

    val catalog: List<SymbolPackSpec> get() = CATALOG

    private val lock = Any()

    @Volatile
    private var packDir: File? = initialPackDir

    @Volatile
    private var initialized = false

    @Volatile
    private var extraBySymbol: Map<String, SymbolEntry> = emptyMap()

    @Volatile
    private var extraByCategory: Map<Int, List<SymbolEntry>> = emptyMap()

    @Volatile
    private var extraDirectAliasMap: Map<String, List<SymbolEntry>> = emptyMap()

    private val _extraSymbols = MutableStateFlow<List<SymbolEntry>>(emptyList())
    val extraSymbols: StateFlow<List<SymbolEntry>> = _extraSymbols.asStateFlow()

    private val _packStatuses = MutableStateFlow<Map<String, SymbolPackStatus>>(emptyMap())
    val packStatuses: StateFlow<Map<String, SymbolPackStatus>> = _packStatuses.asStateFlow()

    private val _totalInstalledActive = MutableStateFlow(0)
    val totalInstalledActive: StateFlow<Int> = _totalInstalledActive.asStateFlow()

    init {
        if (initialPackDir != null) {
            initialPackDir.mkdirs()
            initialized = true
            reloadFromDiskLocked(initialPackDir)
        }
        if (initialExtraSymbols.isNotEmpty()) {
            applyExtraSymbolsLocked(initialExtraSymbols)
        }
    }

    fun init(context: Context) {
        init(File(context.applicationContext.filesDir, DIR_NAME))
    }

    fun init(dir: File) {
        synchronized(lock) {
            val resolved = dir.apply { mkdirs() }
            packDir = resolved
            if (initialized) return
            initialized = true
            reloadFromDiskLocked(resolved)
        }
    }

    fun lookupExtraSymbol(symbol: String): SymbolEntry? = extraBySymbol[symbol]

    fun extraSymbolsForCategory(categoryId: Int): List<SymbolEntry> =
        extraByCategory[categoryId].orEmpty()

    fun matchExtraDirectSymbols(cleanCode: String): List<SymbolEntry> {
        val map = extraDirectAliasMap
        if (map.isEmpty()) return emptyList()
        return map[cleanCode].orEmpty()
    }

    fun setPackEnabled(context: Context, packId: String, enabled: Boolean) {
        synchronized(lock) {
            val dir = ensureDirLocked(context)
            val set = readEnabledSetLocked(dir).toMutableSet()
            if (enabled) set.add(packId) else set.remove(packId)
            writeEnabledSetLocked(dir, set)
            reloadFromDiskLocked(dir)
        }
    }

    fun deletePack(context: Context, packId: String) {
        synchronized(lock) {
            val dir = ensureDirLocked(context)
            File(dir, "$packId.tsv").delete()
            val set = readEnabledSetLocked(dir).toMutableSet()
            if (set.remove(packId)) {
                writeEnabledSetLocked(dir, set)
            }
            reloadFromDiskLocked(dir)
        }
    }

    internal fun computeSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes)
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    internal fun verifyOptionalSha256(bytes: ByteArray, expectedSha256: String) {
        val normalizedExpected = expectedSha256.trim().lowercase(Locale.ROOT)
        if (normalizedExpected.isEmpty()) return
        val actual = computeSha256(bytes)
        if (actual != normalizedExpected) {
            throw IntegrityCheckException(
                "符号包 SHA-256 校验失败（预期 ${normalizedExpected.take(12)}，实际 ${actual.take(12)}）"
            )
        }
    }

    internal fun downloadVerifiedPack(
        candidates: List<String>,
        spec: SymbolPackSpec,
        requireHttps: Boolean = true,
        fetcher: (String) -> ByteArray = { url -> downloadBytes(url, requireHttps = requireHttps) }
    ): Pair<ByteArray, Int> {
        var lastErr: Throwable? = null
        for (url in candidates) {
            val res = runCatching {
                val rawBytes = fetcher(url)
                verifyOptionalSha256(rawBytes, spec.expectedSha256)
                val parsedCount = parsePackCount(spec.kind, rawBytes.toString(Charsets.UTF_8))
                if (parsedCount <= 0) error("下载成功但未解析到有效符号条目")
                rawBytes to parsedCount
            }
            if (res.isSuccess) {
                return res.getOrThrow()
            }
            lastErr = res.exceptionOrNull()
        }
        throw (lastErr ?: IOException("所有国内 CDN 节点均下载失败"))
    }

    suspend fun downloadAndInstallPack(context: Context, spec: SymbolPackSpec): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                mirrorRouter.init(context)
                val candidates = mirrorRouter.buildRawFileCandidates(
                    owner = REPO_OWNER,
                    repo = REPO_NAME,
                    branch = "main",
                    path = spec.repoPath
                )
                val (rawBytes, parsedCount) = downloadVerifiedPack(candidates, spec)

                synchronized(lock) {
                    val dir = ensureDirLocked(context)
                    val out = File(dir, "${spec.id}.tsv")
                    val tmp = File(dir, "${spec.id}.tsv.tmp")
                    tmp.writeBytes(rawBytes)
                    if (!tmp.renameTo(out)) {
                        tmp.copyTo(out, overwrite = true)
                        tmp.delete()
                    }
                    val enabled = readEnabledSetLocked(dir).toMutableSet()
                    enabled.add(spec.id)
                    writeEnabledSetLocked(dir, enabled)
                    reloadFromDiskLocked(dir)
                }
                parsedCount
            }
        }

    fun setExtraSymbols(entries: List<SymbolEntry>) {
        synchronized(lock) {
            applyExtraSymbolsLocked(entries)
        }
    }

    private fun ensureDirLocked(context: Context): File =
        packDir ?: File(context.applicationContext.filesDir, DIR_NAME).apply {
            mkdirs()
            packDir = this
        }

    private fun readEnabledSetLocked(dir: File): Set<String> {
        val file = File(dir, ENABLED_META_FILE)
        if (!file.isFile) return emptySet()
        return runCatching {
            file.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())
    }

    private fun writeEnabledSetLocked(dir: File, ids: Set<String>) {
        val file = File(dir, ENABLED_META_FILE)
        file.writeText(ids.joinToString("\n"), Charsets.UTF_8)
    }

    private fun reloadFromDiskLocked(dir: File) {
        val enabledIds = readEnabledSetLocked(dir)
        val statusMap = LinkedHashMap<String, SymbolPackStatus>(catalog.size)
        val mergedEmojis = ArrayList<SymbolEntry>(320)
        val mergedKaomojis = ArrayList<SymbolEntry>(128)
        val mergedSymbols = ArrayList<SymbolEntry>(200)
        var activeTotal = 0

        for (spec in catalog) {
            val file = File(dir, "${spec.id}.tsv")
            val downloaded = file.isFile && file.length() > 0L
            val enabled = downloaded && spec.id in enabledIds
            var itemCount = 0
            if (downloaded) {
                val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
                when (spec.kind) {
                    SymbolPackKind.EMOJI -> {
                        val parsed = parseEmojiTsv(raw)
                        itemCount = parsed.size
                        if (enabled) {
                            mergedEmojis.addAll(parsed)
                            activeTotal += parsed.size
                        }
                    }
                    SymbolPackKind.KAOMOJI -> {
                        val parsed = parseKaomojiTsv(raw)
                        itemCount = parsed.size
                        if (enabled) {
                            mergedKaomojis.addAll(parsed)
                            activeTotal += parsed.size
                        }
                    }
                    SymbolPackKind.SYMBOL -> {
                        val parsed = parseSymbolTsv(raw)
                        itemCount = parsed.size
                        if (enabled) {
                            mergedSymbols.addAll(parsed)
                            activeTotal += parsed.size
                        }
                    }
                }
            }
            statusMap[spec.id] = SymbolPackStatus(downloaded = downloaded, enabled = enabled, itemCount = itemCount)
        }

        symbolAssetsIndexProvider().setExternalPackEntries(mergedEmojis, mergedKaomojis)
        applyExtraSymbolsLocked(mergedSymbols)
        _packStatuses.value = statusMap
        _totalInstalledActive.value = activeTotal
    }

    private fun applyExtraSymbolsLocked(symbols: List<SymbolEntry>) {
        val dedup = ArrayList<SymbolEntry>(symbols.size)
        val bySym = HashMap<String, SymbolEntry>(symbols.size * 2)
        val byCat = HashMap<Int, MutableList<SymbolEntry>>(8)
        val aliasMap = HashMap<String, MutableList<SymbolEntry>>(symbols.size * 2)

        for (entry in symbols) {
            if (bySym.putIfAbsent(entry.symbol, entry) != null) continue
            dedup.add(entry)
            byCat.getOrPut(entry.category) { ArrayList() }.add(entry)
            for (rawAlias in entry.aliases) {
                val alias = rawAlias.trim().lowercase()
                if (alias.length >= 3) {
                    val bucket = aliasMap.getOrPut(alias) { ArrayList(2) }
                    if (bucket.none { it.symbol == entry.symbol } && bucket.size < 4) {
                        bucket.add(entry)
                    }
                }
            }
        }
        extraBySymbol = bySym
        extraByCategory = byCat
        extraDirectAliasMap = aliasMap
        _extraSymbols.value = dedup
    }

    internal fun parseEmojiTsv(raw: String): List<SymbolEntry> {
        val out = ArrayList<SymbolEntry>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 2) continue
            val emoji = cols[0].trim()
            val name = cols[1].trim()
            val aliases = cols.getOrNull(2)?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }.orEmpty()
            val group = cols.getOrNull(3)?.trim().orEmpty()
            if (emoji.isNotEmpty()) {
                out.add(
                    SymbolEntry(
                        symbol = emoji,
                        name = name.ifEmpty { emoji },
                        category = SymbolRepository.CAT_EMOJI,
                        aliases = aliases,
                        emojiGroup = group
                    )
                )
            }
        }
        return out
    }

    internal fun parseKaomojiTsv(raw: String): List<SymbolEntry> {
        val out = ArrayList<SymbolEntry>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 2) continue
            val value = unescapeValue(cols[0])
            val label = cols[1].trim()
            val aliases = cols.getOrNull(2)?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }.orEmpty()
            val subGroup = cols.getOrNull(3)?.trim().orEmpty()
            if (value.isNotEmpty()) {
                out.add(
                    SymbolEntry(
                        symbol = value,
                        name = label.ifEmpty { value },
                        category = SymbolRepository.CAT_KAOMOJI,
                        aliases = aliases,
                        subGroup = subGroup
                    )
                )
            }
        }
        return out
    }

    internal fun parseSymbolTsv(raw: String): List<SymbolEntry> {
        val out = ArrayList<SymbolEntry>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 3) continue
            val sym = cols[0].trim()
            val name = cols[1].trim()
            val catId = categoryIdForKey(cols[2].trim())
            val aliases = cols.getOrNull(3)?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }.orEmpty()
            val subGroup = cols.getOrNull(4)?.trim().orEmpty()
            if (sym.isNotEmpty()) {
                out.add(
                    SymbolEntry(
                        symbol = sym,
                        name = name.ifEmpty { sym },
                        category = catId,
                        aliases = aliases,
                        subGroup = subGroup
                    )
                )
            }
        }
        return out
    }

    private fun parsePackCount(kind: SymbolPackKind, raw: String): Int = when (kind) {
        SymbolPackKind.EMOJI -> parseEmojiTsv(raw).size
        SymbolPackKind.KAOMOJI -> parseKaomojiTsv(raw).size
        SymbolPackKind.SYMBOL -> parseSymbolTsv(raw).size
    }

    private fun categoryIdForKey(key: String): Int = when (key.lowercase()) {
        "punct" -> SymbolRepository.CAT_PUNCT
        "math" -> SymbolRepository.CAT_MATH
        "greek" -> SymbolRepository.CAT_GREEK
        "unit" -> SymbolRepository.CAT_UNIT
        "shape" -> SymbolRepository.CAT_SHAPE
        "arrow" -> SymbolRepository.CAT_ARROW
        else -> SymbolRepository.CAT_SHAPE
    }

    private fun unescapeValue(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    else -> { sb.append(c).append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun downloadBytes(urlStr: String, requireHttps: Boolean = true): ByteArray {
        val resp = httpTransport.get(
            url = urlStr,
            maxBytes = MAX_PACK_BYTES,
            connectTimeoutMs = 6_500,
            readTimeoutMs = 15_000,
            requireHttps = requireHttps
        )
        if (!resp.isSuccessful) error("HTTP ${resp.code}")
        return resp.body
    }

    companion object {
        private const val REPO_OWNER = "kujochisaki3378"
        private const val REPO_NAME = "ChisaKey"
        private const val DIR_NAME = "symbol_packs"
        private const val ENABLED_META_FILE = "enabled.meta"
        private const val MAX_PACK_BYTES = 2 * 1024 * 1024

        val CATALOG: List<SymbolPackSpec> = listOf(
            SymbolPackSpec(
                id = "emoji_flags",
                title = "全球国旗与地区旗帜全集",
                badge = "270 面",
                kind = SymbolPackKind.EMOJI,
                description = "补齐全球 258 个国家/地区国旗 + 彩虹/海盗/英格兰等特殊旗，支持中文国名与拼音直搜（如 ruishi → 🇨🇭）",
                sizeHint = "~24 KB",
                repoPath = "packs/symbols/emoji_flags.tsv",
                expectedSha256 = "fd95a6d5c32cbad6095633b1c080ad683d92c67238dec63bb16e7aa2f7428312"
            ),
            SymbolPackSpec(
                id = "emoji_modern",
                title = "Unicode 16/17 新表情 + 肤色手势包",
                badge = "114 个",
                kind = SymbolPackKind.EMOJI,
                description = "收录眼袋疲惫脸 🫩、指纹 🫆、虎鲸 🫍、宝箱 🪎 等 Unicode 16/17 新表情及常用手势全肤色变体",
                sizeHint = "~8 KB",
                repoPath = "packs/symbols/emoji_modern.tsv",
                expectedSha256 = "23ac0ef0e6728abb1e82f2dc3bb49fad5a206b3483c20679723b8172ab858e17"
            ),
            SymbolPackSpec(
                id = "kaomoji_ext",
                title = "现代二次元与日常颜文字扩展包",
                badge = "106 条",
                kind = SymbolPackKind.KAOMOJI,
                description = "贴贴抱抱、躺平摆烂、无语摊手、吃瓜围观、颜艺整活等 9 组精选颜文字，支持 vy 与拼音直出",
                sizeHint = "~7 KB",
                repoPath = "packs/symbols/kaomoji_ext.tsv",
                expectedSha256 = "27fe603dc7bcb9aceeada663b21c7e886f7f481db9ec1d2c7391e1dc51f74f70"
            ),
            SymbolPackSpec(
                id = "symbols_pro",
                title = "科研数学 · 箭头 · 排版 · 装饰全集",
                badge = "187 个",
                kind = SymbolPackKind.SYMBOL,
                description = "微积分/逻辑/数域 ℝℕℤ/上下标 ²₃、长箭头 ⟹⇌、黑圆序号 ❶–❿、扑克/象棋/星座/复选框 ☑",
                sizeHint = "~10 KB",
                repoPath = "packs/symbols/symbols_pro.tsv",
                expectedSha256 = "4bef97a72c289a7e94823c1d1ef42fdd77075d1dcc8c6008fdc1a7ce4177db8d"
            )
        )
    }
}
