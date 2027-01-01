# ChisaKey 离线二进制资产清单与构建规范

> 所有随包资产均位于 `app/src/main/assets/`（共 **12 个 `.bin` 文件**，总计 `45.290 MB`，预算上限 `45.5 MB`，**12/12 全部无 GPLv3 / 无 ShareAlike 传染性数据**），通过 [verify_assets.py](../scripts/verify_assets.py) 自动校验格式、版本、大小与 APK 非压缩存储（`compress_type == 0`，保障随包 mmap 资产支持 Android `openFd` 零 GC 映射）。完整第三方版权声明见根目录 [NOTICE](../NOTICE)（同步内置于 `app/src/main/res/raw/third_party_notices.txt`，可在 App 设置页「关于与开源许可」只读查看）。

## 1. 资产清单（12/12 完整溯源与 100% 合规）

| 文件名 | 格式 | 大小 | SHA-256 前 12 位 | 加载方式 | 上游来源与开源协议 | 合规状态与可复现构建命令 |
|---|---|---:|---|---|---|---|
| `pinyin_dict.bin` | `CKPD v4`（8B 键表） | `15.858 MB` | `93e73bcbcb59` | 随包 `openFd` 零 GC mmap | `amzxyz/rime-wanxiang-data` `full50`（**CC-BY-4.0**） | ✅ 合规 · `py scripts/build_pinyin_mmap.py --wanxiang-dir <dir> --tier full50 --skip-bigram` |
| `pinyin_lm.bin` | `CKBF v1`（Binary Fuse 16，1,038 万条） | `22.375 MB` | `023165f65ea8` | 随包 `openFd` 零 GC mmap O(1) | `amzxyz/rime-wanxiang-data` `wanxiang-lts-zh-hans.gram`（**CC-BY-4.0**） | ✅ 合规 · `java -Xmx5g -Xss16m scripts/BuildCollocationLm.java <input.gram> app/src/main/assets/pinyin_lm.bin builtin` |
| `pinyin_bigram.bin` | `CKBG v1` | `1.733 MB` | `60a0972ead09` | 随包 `openFd` 零 GC mmap | `amzxyz/rime-wanxiang-data`（**CC-BY-4.0**）+ ChisaKey 语法规则（**MIT**） | ✅ 合规 · `py scripts/build_pinyin_mmap.py` |
| `japanese_dict.bin` | `gzip`（280,000 条） | `3.066 MB` | `56da7e05d687` | 按需首次流式编译为 `CKJD v1` 本地 mmap 缓存 | `google/mozc` `src/data/dictionary_oss/dictionary00..09.txt`（**BSD-3-Clause** + **IPAdic** + **Okinawa Dictionary**） | ✅ 合规（无 GPLv3）· 源自 Mozc 开源词典 |
| `japanese_conn.bin` | `gzip`（758×758 矩阵） | `0.253 MB` | `38d3cbb75703` | 按需流式解压 | `google/mozc` `src/data/dictionary_oss/connection_single_column.txt`（**BSD-3-Clause** + **IPAdic**） | ✅ 合规（无 GPLv3）· Big-Endian `uint16 posCount + int16[posCount^2]` |
| `japanese_single_kanji.bin` | `gzip`（3,726 读音） | `0.059 MB` | `c9aad7dfc223` | 按需流式解压 | `google/mozc` `src/data/single_kanji/single_kanji.tsv`（**BSD-3-Clause**） | ✅ 合规（无 GPLv3）· `reading\tkanji_chars` TSV |
| `english_dict.bin` | `gzip`（152,000 词） | `0.608 MB` | `735fd9642438` | 流式解压 | `wolfgarbe/SymSpell` `frequency_dictionary_en_82_765.txt`（**MIT**）+ `dwyl/english-words` `words_alpha.txt`（**Unlicense**）+ ChisaKey 现代词补录（**MIT**） | ✅ 合规 · `py scripts/build_english_dict.py --download` |
| `english_bigram.bin` | `gzip`（16,595 触发词） | `0.155 MB` | `07edb45be132` | 启动/英文按需流式解压 | `wolfgarbe/SymSpell` `frequency_bigramdictionary_en_243_342.txt`（**MIT**） | ✅ 合规 · `py scripts/build_english_bigram.py` |
| `radical_pinyin.bin` | `gzip`（140,223 行） | `0.882 MB` | `85c7294898a0` | 按需首次流式编译为 `CKRD v1` 本地 mmap 缓存 | BabelStone `IDS.TXT`（**Public Domain**）+ `mozillazg/pinyin-data`（**MIT**）+ 万象单字字频（**CC-BY-4.0**） | ✅ 合规 · `py scripts/build_radical_pinyin.py --download` |
| `s2t_dict.bin` | `gzip`（53,353 行） | `0.242 MB` | `f3fd596e1a3f` | 懒加载流式解压 | `BYVoid/OpenCC` `STCharacters.txt` + `TWVariants.txt` + `STPhrases.txt`（**Apache-2.0**） | ✅ 合规 · `py scripts/build_s2t_dict.py --opencc-dir <dir>` |
| `emoji_dict.bin` | `gzip`（1,661 条） | `0.051 MB` | `9b1a1924c852` | 流式解压 | Unicode 15.1 `emoji-test.txt` + Unicode CLDR `zh.xml`（**Unicode-3.0**）+ ChisaKey 别名（**MIT**） | ✅ 合规 · `py scripts/build_emoji_dict.py` |
| `kaomoji_dict.bin` | `gzip`（196 条含 31 多行） | `0.007 MB` | `536fe9f197cf` | 流式解压 | ChisaKey 自编整理常见社区颜文字与拼音触发词（**MIT**） | ✅ 合规（项目自维护，无外部依赖） |

### 按加载方式汇总（12/12）

1. **随包 `openFd` 零 GC mmap 直读（3 个，`39.966 MB`）**：`pinyin_dict.bin`、`pinyin_lm.bin`、`pinyin_bigram.bin`。
2. **首次按需流式编译为本地零 GC mmap 缓存（2 个，`3.948 MB`）**：`japanese_dict.bin`（`CKJD v1` → `noBackupFilesDir/dict_cache/`）、`radical_pinyin.bin`（`CKRD v1` → `noBackupFilesDir/radical_dict_cache/`）。
3. **流式 gzip 解压内存索引（7 个，`1.376 MB`）**：`english_dict.bin`、`english_bigram.bin`、`japanese_conn.bin`、`japanese_single_kanji.bin`、`emoji_dict.bin`、`kaomoji_dict.bin`、`s2t_dict.bin`。

## 2. CKPD v4 无损键表压缩说明

相比 `CKPD v3`（12 字节/键），`CKPD v4` 将 `fullKeys`（444,013 条）与 `abbrKeys`（79,479 条）无损压缩至 8 字节/键（`<Q` 小端 64 位整数），词条/词池/编码池/C2P/倒排表保持完全不变：

- `fullKeys`：`codeOff[0..23]` | `codeLen[24..29]` | `entryStart[30..50]` | `entryCount[51..63]`
- `abbrKeys`：`codeOff[0..23]` | `codeLen[24..28]` | `postingStart[29..49]` | `postingCount[50..63]`
- 收益：无损节省 **`1.997 MB`**，正式包控制在 **`< 48.0 MB`** 红线内（`verify_assets.py` 自动守卫）。

## 3. Git 仓库大文件卫生与版权红线

1. **禁止提交原始语料/中间产物**：`.gram`、解压后的 `.yaml` / `.tsv` 字典、`__pycache__/` 均不得提交进 Git。如需本地重建 `pinyin_dict.bin` / `pinyin_bigram.bin`，请从 GitHub `amzxyz/rime-wanxiang-data`（CC-BY-4.0，`dict-nightly` Release）下载词库压缩包解压到仓库外目录后执行 `py scripts/build_pinyin_mmap.py --wanxiang-dir <unpacked_dicts_dir> --tier full50`。
2. **许可证红线**：随包 12/12 资产仅允许 CC-BY-4.0 / MIT / Apache-2.0 / BSD-3-Clause / Unicode-3.0 / Unlicense / Public Domain 等兼容语料，**严禁**引入任何 GPLv3 或 ShareAlike 传染性数据进入正式 APK。
3. **每次更新 `.bin` 后必须校验**：
   ```powershell
   py scripts/verify_assets.py --apk app/build/outputs/apk/release/app-release.apk
   ```
4. **后续扩容策略**：若未来资产总和逼近 `45.5 MB` 上限，优先改为 GitHub Release 按需扩展包（附 SHA-256 校验）或启用 Git LFS，避免主仓库历史继续膨胀。
