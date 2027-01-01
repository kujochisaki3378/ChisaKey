# ChisaKey 离线二进制资产清单与构建规范

> 所有随包资产均位于 `app/src/main/assets/`，通过 [verify_assets.py](../scripts/verify_assets.py) 自动校验格式、版本、大小与 APK 非压缩存储（`compress_type == 0`，保障 Android `openFd` 零 GC mmap）。

## 1. 资产清单（总计 `45.236 MB`，预算上限 `45.5 MB`）

| 文件名 | 格式 | 大小 | SHA-256 前 12 位 | 加载方式 | 来源与协议 | 构建脚本 |
|---|---|---:|---|---|---|---|
| `pinyin_dict.bin` | `CKPD v4`（8B 键表） | `15.858 MB` | `93e73bcbcb59` | `openFd` mmap（零 GC） | `amzxyz/rime-wanxiang-data` `full50`（CC-BY-4.0） | `py scripts/build_pinyin_mmap.py --wanxiang-dir <dir> --tier full50 --skip-bigram`（旧 v3 无损重打包：`--repack-v3-to-v4`） |
| `pinyin_lm.bin` | `CKBF v1`（Binary Fuse 16，2.26B/条，1,038 万条） | `22.375 MB` | `023165f65ea8` | `openFd` mmap（零 GC O(1)） | `wanxiang-lts-zh-hans.gram`（CC-BY-4.0） | `java -Xmx5g -Xss16m scripts/BuildCollocationLm.java <input.gram> app/src/main/assets/pinyin_lm.bin builtin` |
| `pinyin_bigram.bin` | `CKBG v1` | `1.733 MB` | `60a0972ead09` | `openFd` mmap（零 GC） | 内置高频语法规则 + 万象词表 | `py scripts/build_pinyin_mmap.py` |
| `english_dict.bin` | `gzip` | `0.663 MB` | `c0368cfe754b` | 流式解压 | 英文词频词典 | 随包维护 |
| `english_bigram.bin` | `gzip` | `0.155 MB` | `07edb45be132` | 流式解压 | `wolfgarbe/SymSpell`（MIT，16K 触发词 / 64K 搭配） | `py scripts/build_english_bigram.py` |
| `japanese_dict.bin` | `gzip` | `3.066 MB` | `56da7e05d687` | 按需流式解压 | 日文词典 | 随包维护 |
| `japanese_conn.bin` | `gzip` | `0.253 MB` | `38d3cbb75703` | 按需流式解压 | 日文连接代价表 | 随包维护 |
| `japanese_single_kanji.bin` | `gzip` | `0.059 MB` | `c9aad7dfc223` | 按需流式解压 | 日文单汉字读音表 | 随包维护 |
| `radical_pinyin.bin` | `gzip` | `0.773 MB` | `e77af9fb8729` | 按需流式解压 | 部件拆字拼音索引 | 随包维护 |
| `emoji_dict.bin` | `gzip` | `0.051 MB` | `9b1a1924c852` | 流式解压 | Emoji 与别名索引 | `py scripts/build_emoji_dict.py` |
| `kaomoji_dict.bin` | `gzip` | `0.007 MB` | `536fe9f197cf` | 流式解压 | 颜文字索引 | 随包维护 |
| `s2t_dict.bin` | `gzip` | `0.242 MB` | `f3fd596e1a3f` | 懒加载流式解压 | `BYVoid/OpenCC`（Apache-2.0，`STCharacters` + `TWVariants` + `STPhrases`） | `py scripts/build_s2t_dict.py --opencc-dir <dir>` |

## 2. CKPD v4 无损键表压缩说明

相比 `CKPD v3`（12 字节/键），`CKPD v4` 将 `fullKeys`（444,013 条）与 `abbrKeys`（79,479 条）无损压缩至 8 字节/键（`<Q` 小端 64 位整数），词条/词池/编码池/C2P/倒排表保持完全不变：

- `fullKeys`：`codeOff[0..23]` | `codeLen[24..29]` | `entryStart[30..50]` | `entryCount[51..63]`
- `abbrKeys`：`codeOff[0..23]` | `codeLen[24..28]` | `postingStart[29..49]` | `postingCount[50..63]`
- 收益：无损节省 **`1.997 MB`**，正式包从 `48.92 MB` 降至 **`~46.92 MB`**，为后续功能留出 **`> 3 MB`** 余量（CI 守卫 `< 48.0 MB`）。

## 3. Git 仓库大文件卫生规范

1. **禁止提交原始语料/中间产物**：`.gram`、解压后的 `.yaml` / `.tsv`（含历史 `scripts/pinyin_dict_source.tsv.gz`）字典、`__pycache__/` 均不得提交进 Git。如需本地重建 `pinyin_dict.bin` / `pinyin_bigram.bin`，请从 GitHub `amzxyz/rime-wanxiang-data`（CC-BY-4.0，`dict-nightly` Release）下载词库压缩包解压到仓库外目录后执行 `py scripts/build_pinyin_mmap.py --wanxiang-dir <unpacked_dicts_dir> --tier full50`。
2. **许可证红线**：仅允许使用 CC-BY-4.0 万象数据，**严禁**复制 GPLv3 数据（如 `rime-ice` 词库）进正式资产。
3. **每次更新 `.bin` 后必须校验**：
   ```bash
   py scripts/verify_assets.py --apk app/build/outputs/apk/release/app-release.apk
   ```
4. **后续扩容策略**：若未来资产总和逼近 `50 MB` 上限，优先改为 GitHub Release 按需扩展包或启用 Git LFS，避免主仓库历史继续膨胀。
