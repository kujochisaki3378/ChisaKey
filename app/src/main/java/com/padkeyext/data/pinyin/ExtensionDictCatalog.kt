package com.padkeyext.data.pinyin

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

data class ExtDictSource(
    val url: String,
    val expectedSha256: String,
    val maxBytes: Int = ExtensionDictCatalog.MAX_DOWNLOAD_TEXT_BYTES
)

data class ExtDictPackSpec(
    val id: String,
    val title: String,
    val category: String,
    val description: String,
    val sizeHint: String,
    val sources: List<ExtDictSource> = emptyList()
) {
    /** Backward-compatible read-only view of pinned source URLs. */
    val rawUrls: List<String>
        get() = sources.map { it.url }
}

/**
 * Pinned, SHA-256-verified catalog for ChisaKey's on-demand extension dictionary packs.
 *
 * Supply-chain policy:
 * - Every remote source is pinned to an immutable upstream commit SHA or explicit GitHub
 *   Release tag (no floating `main`/`master` branches or unpinned `/releases/latest` URLs).
 * - Every downloaded payload MUST fit within [MAX_DOWNLOAD_TEXT_BYTES] and match its
 *   pinned 64-hex `expectedSha256` before being parsed or persisted to disk; compromised
 *   mirrors are immediately discarded and retried on the next mirror candidate.
 *
 * Pinned upstream snapshot revisions (audited 2026-12-31):
 * - `gaboolic/rime-frost`        @ `cc4e98a43832c7ad69986d74b311767ea21211f4`
 * - `amzxyz/rime-wanxiang-data`  @ `eec6c4d597d86b2eddf7df744e94e83a42921a6d`
 * - `akass-org/mict`             @ `9c87c04f502eb118499f3952a2e50b2424700d8c`
 * - `iDvel/rime-ice`             @ `1b6b7d8f02889df9a7fb17e6597bcb4b3835c8f9`
 * - `outloudvi/mw2fcitx`         @ release tag `20261211`
 *
 * Maintenance: when refreshing upstream snapshots, advance the commit SHA / tag constant
 * below, re-fetch each file over HTTPS, and update the matching `expectedSha256` hashes.
 */
object ExtensionDictCatalog {

    const val MAX_DOWNLOAD_TEXT_BYTES = 16 * 1024 * 1024
    const val MAX_PARSED_LINES = 500_000
    const val MAX_LINE_LENGTH = 2_048
    const val MAX_PARSED_ENTRIES = ExtensionDictCkedCodec.DEFAULT_MAX_ACTIVE_WORDS

    private const val FROST_SHA = "cc4e98a43832c7ad69986d74b311767ea21211f4"
    private const val WANXIANG_SHA = "eec6c4d597d86b2eddf7df744e94e83a42921a6d"
    private const val MICT_SHA = "9c87c04f502eb118499f3952a2e50b2424700d8c"
    private const val ICE_SHA = "1b6b7d8f02889df9a7fb17e6597bcb4b3835c8f9"
    private const val MOEGIRL_TAG = "20261211"

    internal class IntegrityCheckException(message: String) : IOException(message)

    val packs: List<ExtDictPackSpec> = listOf(
        // ── 理工学科 ──
        ExtDictPackSpec(
            id = "frost_computer",
            title = "白霜 · 计算机与编程词库",
            category = "理工学科",
            description = "来自 gaboolic/rime-frost 固定快照：AI、大模型、编程、算法与硬件术语",
            sizeHint = "~420 KB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/computer.dict.yaml",
                    expectedSha256 = "a92fe61d48b53d1d20f1e66be4ca83ac2e8be0caa1fa3f383c5c15de6cb7d5ea"
                )
            )
        ),
        ExtDictPackSpec(
            id = "frost_shulihua",
            title = "白霜 · 数理化综合词库",
            category = "理工学科",
            description = "数学、物理、化学高频学科名词（白霜现代语料重校）",
            sizeHint = "~1.3 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/shulihua.dict.yaml",
                    expectedSha256 = "4bdfbbaf8f82df98ed67b02b8389cb70554606342db7ec8c668f47dcde268826"
                )
            )
        ),
        ExtDictPackSpec(
            id = "wanxiang_huaxue",
            title = "万象 · 化学与化工全库",
            category = "理工学科",
            description = "来自 amzxyz/rime-wanxiang-data 固定快照：化合物、试剂与有机/无机化学",
            sizeHint = "~1.4 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/$WANXIANG_SHA/dicts/huaxue.dict.yaml",
                    expectedSha256 = "b52d7872b5a56af3518a88151facc71f9ebadf591bf2cd77262dd31829235675"
                )
            )
        ),
        ExtDictPackSpec(
            id = "frost_geography",
            title = "白霜 · 地理与地质词库",
            category = "理工学科",
            description = "地貌、地质、气候与地理专业名词（白霜固定快照）",
            sizeHint = "~90 KB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/geography.dict.yaml",
                    expectedSha256 = "f78cec3f88f6bbcb8970c6174d68819df16d0f1a7731fa8ecf30f7e15602b956"
                )
            )
        ),
        // ── 医学健康 ──
        ExtDictPackSpec(
            id = "wanxiang_medicine",
            title = "万象 · 医学与药品专业全库",
            category = "医学健康",
            description = "万象医学表 + 药品表固定快照：临床病症、解剖、西药/中成药名称",
            sizeHint = "~2.0 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/$WANXIANG_SHA/dicts/yixue.dict.yaml",
                    expectedSha256 = "beb4ecf14eee281594b989221e4c3b166a7f39fa3df8436283393cc692b4d037"
                ),
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/$WANXIANG_SHA/dicts/yaopin.dict.yaml",
                    expectedSha256 = "0eeb3636b3fa59fc274d4a9713ce588511baabf215bff71c5fb096e90f9c59aa"
                )
            )
        ),
        ExtDictPackSpec(
            id = "frost_medication",
            title = "白霜 · 医药细胞词库",
            category = "医学健康",
            description = "白霜精校医药高频词（固定快照，覆盖看病/查药常用词）",
            sizeHint = "~5.3 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/medication.dict.yaml",
                    expectedSha256 = "f58f41c6167aac2c34fe73f6eeacc00693d27d5adb16b8d977acfd33fa76172f"
                )
            )
        ),
        // ── 动漫游戏 ──
        ExtDictPackSpec(
            id = "moegirl",
            title = "萌娘百科（动漫 · 新番 · 声优 · 热梗）",
            category = "动漫游戏",
            description = "锁定 outloudvi/mw2fcitx $MOEGIRL_TAG Release 资产，涵盖新番、角色与 ACGN 梗",
            sizeHint = "~4.0 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://github.com/outloudvi/mw2fcitx/releases/download/$MOEGIRL_TAG/moegirl.dict.yaml",
                    expectedSha256 = "da2eb46b1cdfe3a28b9861ce5aaaee3d15528eacb8c90b7398667d9794d5aee4"
                )
            )
        ),
        ExtDictPackSpec(
            id = "frost_game",
            title = "白霜 · 游戏综合 + 二游词库（原神 · 星铁）",
            category = "动漫游戏",
            description = "白霜游戏细胞库 + 原神 / 崩坏：星穹铁道专有名词固定快照",
            sizeHint = "~6.0 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/game.dict.yaml",
                    expectedSha256 = "835e26c6757d02dbbc39fe54b0e02420f8a30c0a0630046b7dd333eb1dfd12b7"
                ),
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/akass-org/mict/$MICT_SHA/genshin_impact.dict.yaml",
                    expectedSha256 = "782f7a8166d5745eeb9ab6f45233c9cc5cf99a45b2bc47b06ef371c4ebebada9"
                ),
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/akass-org/mict/$MICT_SHA/honkai_star_rail.dict.yaml",
                    expectedSha256 = "70305eb60114de581c818f781757dcc813b88c1ed78f92f6c03ffd3dd930111c"
                )
            )
        ),
        // ── 热词百科 ──
        ExtDictPackSpec(
            id = "frost_exthot",
            title = "白霜 · 现代网络热词与影视传媒",
            category = "热词百科",
            description = "白霜维护的社区流行语、新梗、影视综艺与媒体词汇固定快照",
            sizeHint = "~50 KB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/exthot.dict.yaml",
                    expectedSha256 = "d1510996d669e303735933afbc3a81aafc501c468c9fa3cfb8767c4a9606da42"
                ),
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/media.dict.yaml",
                    expectedSha256 = "028f3513a33290f1d8b97b215775238294a0086af0e7d675a449ba220609f220"
                )
            )
        ),
        ExtDictPackSpec(
            id = "frost_life",
            title = "白霜 · 美食 · 体育 · 音乐 · 历史文史",
            category = "热词百科",
            description = "涵盖日常美食、体育赛事、音乐、成语与文史精选细胞词库固定快照",
            sizeHint = "~6.4 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/food.dict.yaml",
                    expectedSha256 = "172ea6e0e7d5a8a4f0d5c9031a234350ad2e854627bd1333b262d78654286f31"
                ),
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/sport.dict.yaml",
                    expectedSha256 = "eda6dcfa367d3e69a542c59e879311dd0045b38dfa3db99f647d81ff597e6fe2"
                ),
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/music.dict.yaml",
                    expectedSha256 = "0b5822b6ca5ce738b50bdb524cebc86b74a733cc0afe47426c24ec97b6d65c33"
                ),
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts_cell/idiom.dict.yaml",
                    expectedSha256 = "a8c019c1d0f6f660d6561faa28e41f378c1407b8c6669f633b76141003df89aa"
                )
            )
        ),
        ExtDictPackSpec(
            id = "wanxiang_diming",
            title = "万象 · 全国地名与名人词库",
            category = "热词百科",
            description = "万象全国省市县乡地名 + 名人表固定快照",
            sizeHint = "~3.8 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/$WANXIANG_SHA/dicts/diming.dict.yaml",
                    expectedSha256 = "cebdd0e396dcf8d76ef28a9f87be1df47c27e315e11b017af7ee814055a3b1dd"
                ),
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/$WANXIANG_SHA/dicts/mingren.dict.yaml",
                    expectedSha256 = "a0b986fe792a0b4224aa07a941d801d18cc1ec25daa63782848ae5b21c8dacbb"
                )
            )
        ),
        ExtDictPackSpec(
            id = "frost_tencent",
            title = "白霜 · 腾讯大模型语料大词库",
            category = "热词百科",
            description = "来自 gaboolic/rime-frost 的高质量现代互联网词频扩展大表（固定快照）",
            sizeHint = "~10.2 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/gaboolic/rime-frost/$FROST_SHA/cn_dicts/tencent.dict.yaml",
                    expectedSha256 = "0a4b73083873bc1b6aaea47656dc70a05368d099ea9645a941edf49f58288ec6"
                )
            )
        ),
        ExtDictPackSpec(
            id = "rime_ext",
            title = "雾凇 · 全学科长尾扩展大词库",
            category = "热词百科",
            description = "来自 iDvel/rime-ice 扩展表固定快照，覆盖物理、科技与长尾百科词",
            sizeHint = "~11.4 MB",
            sources = listOf(
                ExtDictSource(
                    url = "https://raw.githubusercontent.com/iDvel/rime-ice/$ICE_SHA/cn_dicts/ext.dict.yaml",
                    expectedSha256 = "028f95be1ebfbbcb7984d5bd8db593e47b754623a35371172e46e36f2d12da27"
                )
            )
        )
    )

    internal fun computeSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes)
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    internal fun verifySha256(bytes: ByteArray, expectedSha256: String, requireHash: Boolean = true) {
        val expected = expectedSha256.trim().lowercase(Locale.ROOT)
        if (expected.isEmpty()) {
            if (requireHash) {
                throw IntegrityCheckException("扩展词库源缺少必填 SHA-256 校验值")
            }
            return
        }
        val actual = computeSha256(bytes)
        if (actual != expected) {
            throw IntegrityCheckException(
                "扩展词库 SHA-256 校验失败（预期 ${expected.take(12)}，实际 ${actual.take(12)}）"
            )
        }
    }

    internal fun readBytesBounded(input: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(16 * 1024)
        val out = ByteArrayOutputStream(32 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("扩展词库响应超过 $maxBytes 字节上限，已中止读取")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
