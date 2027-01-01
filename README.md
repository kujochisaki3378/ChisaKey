<div align="center">

![ChisaKey Banner](docs/images/banner.png)

# ChisaKey

**为安卓平板与手机设计的双形态轻量离线输入法**  
手持触控时「拇指不离舒适区」，连接物理键盘时「智能按需、全程不触屏」

[![Version](https://img.shields.io/badge/version-v1.8.2-F29BB3?style=flat-square)](CHANGELOG.md)
[![APK Size](https://img.shields.io/badge/APK-%3C48.0%20MB-3E313B?style=flat-square)](../../releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--34)-E26D8A?style=flat-square)](#安装与上手)
[![Offline First](https://img.shields.io/badge/Engine-离线优先%20mmap%20引擎%20·%20无广告-281F26?style=flat-square)](#隐私与权限说明)
[![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)](LICENSE)

[核心特性](#核心特性总览) · [平板与手机触控](#1-平板与手机触控拇指不离舒适区) · [外接物理键盘](#2-外接物理键盘智能按需切换) · [离线拼音与横向评测](#3-离线拼音引擎双拼与化学式) · [导入导出与云同步](#4-通用词库符号库学习习惯与-webdav-云同步) · [设置与深度客制化](#5-9-栏零重复设置与实时预览) · [隐私与权限说明](#隐私与权限说明) · [构建与评测](#从源码构建与离线评测) · [下载安装](#安装与上手)

</div>

---

## 核心特性总览

**ChisaKey** 在 `< 48.0 MB` 的全离线安装包中提供中 / 英 / 日三语输入（含 **12 个随包离线 `.bin` 资产、总计 `45.29 MB`**：核心中文词库、Bigram 与 **1,038 万条 `CKBF v1` 搭配语言模型**随包零 GC `mmap` 直读；日语与拆字词典按需首次编译为本地零 GC `mmap` 缓存；其余轻量词表与 OpenCC 繁简词表按需流式 gzip 加载），核心聚焦两类经常被主流输入法忽略的场景：**大屏平板双手触控**与**平板外接一体壳/蓝牙键盘**，同时兼顾手机端高效单手/双手输入。

| 模块 | 核心能力 |
| :--- | :--- |
| **混合 `mmap` 离线引擎** | **59.2 万条**万象 `full50` 词库（无损 `CKPD v4`）+ **1,038 万条 `CKBF v1`（Binary Fuse 16）离线搭配语言模型** + `1.73 MB` 量化 Bigram + Lattice DAG 统一概率标尺解码；零泄漏盲测 `blind_v2`（Clean Pinyin 2,464 条，无上下文、关闭模糊音/纠错）Top-1 **`58.81%`** / Top-3 **`72.04%`**（P50 `1.52 ms`）；内置 **OpenCC 离线繁简转换**（`s2t_dict.bin`）、**剪贴板瞬时借词**，支持**按需挂载 `60 MB` / `130 MB` 外挂模型与 Rime `.gram`**，并支持 9/14/18 键紧凑布局解码。 |
| **双拼、英文与日语输入** | 内置**小鹤 / 自然码 / 微软 / 搜狗**四大双拼方案，支持**显示拼音 / 显示键位**自由切换与逐音节光标定位；英文内置离线 **Bigram 下一词预测**（`english_bigram.bin`），支持句首自动大写、上滑常用符号（`'`）、`@` 邮箱后缀联想与显式 V 模式；9 对模糊音精细开关；日语 28 万词典按需编译为 `CKJD v1` 本地 `mmap` 缓存。 |
| **平板分体与手机单手触控** | **竖屏 / 横屏 10+ 项独立配置**（布局、分体、底部垫高条、顶部数字行、拼音顶行、候选微触控板、底行排布）与**竖屏单手模式**；中文长按字母弹出大写/符号拖动选择、按词段左滑批删与删完拼音自动停顿；统一符号组/V 模式 + 右侧拖拽手柄排序 + **Unicode 15.1 内置 1,661 枚 Emoji + 4 套按需扩展包（677 条）**。 |
| **外接物理键盘生态** | 专为键盘一体壳打造的「智能按需切换」；**完整支持实体键盘空闲猜词与删后改选**（`1–9` 选词、`-/=` 翻页、`↑/↓` 切换、`Enter` 上屏）；实体候选条 `80%–150%` 缩放、光标跟随浮条、`Alt+V` / `Alt+S` / `Alt+Q` / `Ctrl+Shift+F` 快捷键、英文长按 `A–Z` 自定义符号、应用直通屏蔽。 |
| **安全供应链 · 学术直输 · 通用迁移** | **全链路免代理国内镜像路由**（仅允许 HTTPS 镜像前缀；更新清单强制 **ECDSA P-256 `SHA256withECDSA`** 验签与域名白名单；在线模型 / 专业扩展词库 / 符号包全部锁定源并强制 **SHA-256** 完整性校验）；`vc` 万能化学式、`u` 拆字音形联查（`CKRD v1` 本地 `mmap` 缓存）；免转换导入 Rime `.dict.yaml` / 搜狗 `.scel` / 搜狗·百度·QQ 短语 / Gboard 词典，支持整机 JSON 备份与**可选 WebDAV 端到端加密云同步**。 |
| **清晰设置与 CI 门禁评测** | **9 栏零重复**设置页（8 枚首页导航图标、实时预览、演练场与「关于与开源许可」查看入口）；配套 **366 项 JVM 单元测试**（含端到端交互状态机、供应链安全、WebDAV 同步、编码器与架构红线）与 **4 项 `androidTest`** 冒烟测试、资产完整性校验与一键离线评测脚本（`scripts/run_eval_suite.py`）。 |

![为什么安卓平板需要 ChisaKey](docs/images/comparison_card.png)

---

## 1. 平板与手机触控：「拇指不离舒适区」

> 双手自然握持屏幕两侧时，打字、选词、插符号、跨行选区与批量删除都可以留在拇指舒适区内完成。

![平板触控拇指不离舒适区动图演示](docs/images/demo_thumb_zero_reach.gif)

- **竖屏 / 横屏独立配置与手机单手模式**：横屏与竖屏各自记忆布局（26 / 18 / 14 / 双手双份九键）、分体宽度（`26%–44%`）、**竖屏贴边单手模式**、**底部垫高条（开关 / 高度 / 左右留白）**、**顶部独立数字行**、**拼音单独顶行**、**候选微触控板（开关 / 方向 / 宽度）**与**底行按键顺序/显隐**，旋转屏幕即时切换互不干扰。
- **候选栏微触控条 & 长按退格防误删**：大拇指在侧边微触控热区横滑即可连续控选候选流、触边自动滚动、松手直接上屏；**长按退格删完当前拼音编码后自动停顿**，必须松手再按才会继续删正文，彻底杜绝删过头。
- **Emoji 词库与按需扩展包（0 KB 安装包膨胀）**：内置 **1,661 枚 Unicode 15.1 Emoji**（CLDR 中文语义标注，拆分为「常用 / 全部 / 自定 + 8 大类」共 11 个子分组）；另在「符号与表情」提供 4 套免代理 CDN 秒下扩展包（全套仅 `~49 KB`、共 **677 条**：**全球国旗 270 面**、**Unicode 16/17 新表情 + 肤色手势 114 个**、**现代颜文字 106 条**、**科研数学/箭头/排版/装饰符号 187 个**），下载强制 SHA-256 校验，安装即实时同步至符号面板、V 模式与拼音联想。
- **精细光标与跨行编辑**：
  - 滑移光标支持「仅空格 / 全键盘 / 底部长条」三种范围与触发距离调节；
  - 按住左 `⇧` 拖动字母区可 2D 跨行选区，按住 `⇧` 从退格键拖出可直接跨行选删（支持撤销）；
  - 分体双空格可配置一侧移光标、一侧选区；退格键左滑支持实时高亮预览批量删除。
- **先预览再发送的剪贴板 & 瞬时借词**：点选剪贴板先预览再上屏避免误发；进入「分词」支持横滑跨行连选片段；自动识别验证码（顶栏快捷胶囊）与追踪链接参数一键洗链；自动忽略密码与敏感剪贴板；支持从近期非敏感剪贴板中纯内存暂存 30 分钟的**剪贴板瞬时借词**（不落盘）。

<details>
<summary>查看高清细节图（分体键盘 &amp; 符号 / 剪贴板）</summary>

![平板分体触控细节](docs/images/showcase_split_keyboard.png)
![符号微触控与先预览再发送剪贴板](docs/images/showcase_symbol_clipboard.png)

</details>

---

## 2. 外接物理键盘：「智能按需切换」

> 接上蓝牙或磁吸一体壳键盘后，输入体验贴近桌面端；偶尔想手指点屏幕打字时也不会被硬性锁死。

![外接实体键盘全程不触屏动图演示](docs/images/demo_keyboard_no_touch.gif)

- **三种虚拟键盘策略（默认「智能按需切换」）**：手指点输入框照常可弹软键盘，一旦敲下任意物理按键立刻收起软键盘并切回实体候选条；角落微胶囊随时一键唤起软键盘。
- **可缩放候选条与光标跟随**：实体候选条支持 `80%–150%` 缩放，支持跟随输入框光标浮动或停靠固定位置。
- **应用屏蔽 / 直通列表**：可为 Moonlight / Parsec 串流、Termux 终端、密码管理器等应用配置按键直通，避免输入法拦截游戏或终端组合键。
- **高频快捷键与内联指令**：

| 快捷键 / 指令 | 功能 |
| :--- | :--- |
| `Shift`（单按） / `Ctrl + Space` / `Alt + J` | 中 / 英 / 日 三语切换 |
| `Ctrl + Shift + F` | 离线 OpenCC 简体 / 繁体输出快速切换 |
| `Tab` / `Shift + Tab`（编码中） | 按音节 / 双拼两键快速跳转光标 |
| `1–9` / `-/=` / `↑/↓` / `Enter`（空闲猜词/删后改选） | 外接键盘直接选词、翻页与上屏；`Space` 直接出空格并关闭联想 |
| `Backspace` 长按（编码中） | 删空当前拼音后自动停顿，松手再按才删正文 |
| `Alt + V` / `Alt + S` / `Alt + Q` | 剪贴板浮窗 / 符号浮窗 / 顺序队列逐条粘贴 |
| `Ctrl + K`（候选状态） | 忘词（删除当前误学候选） |
| `Shift + Enter`（剪贴板内） | 清洗链接追踪参数后粘贴 |
| `vc` + 化学式 / `vf` / `vy` / `vb` / `v`+数字 / `u`+部件 | 化学式 / 符号 / 颜文字 / Emoji / 日期计算器 / 拆字反查 |
| 英文模式长按 `A–Z`（`0.4s`） | 输出 26 键自定义快捷符号 |

<details>
<summary>查看物理键盘与中英日三语细节图</summary>

![物理键盘模式与中英日三语](docs/images/showcase_physical_trilingual.png)

</details>

---

## 3. 离线拼音引擎、双拼与化学式

### 离线拼音与解码质量
- **统一概率标尺 + `CKBF v1`（Binary Fuse 16）搭配语言模型**：内置 **59.2 万条**万象 `full50` 词库（无损 `CKPD v4` 零 GC `mmap`）、**1,038 万条 `CKBF v1` 离线搭配模型**（`22.375 MB`，O(1) 三次查表零 GC 直读）与 `1.73 MB` 量化 Bigram；支持分步上屏预览（`PreEditBuffer`）、离线 OpenCC 简繁转换、温和人名软惩罚与机械拼词限流。
- **可选外挂高阶语言模型（`60 MB` / `130 MB` / `.gram`）**：在「词库与备份 → 高阶语言模型」可免代理断点续传下载 **轻量增强版（`~60 MB`，2,776 万条）** 或 **全量满血版（`~130 MB`，6,023 万条）**，下载强制 SHA-256 校验，也支持直接导入原生 Rime `.gram` 文件，运行时零 GC 按页 `mmap` 挂载、随时可暂停或一键卸载回退。
- **公平横向盲测对比（`blind_v2`，零自家词库泄漏公开语料；全部脚本开源可复现）**：

  **主表 · Clean Pinyin（2,464 条，严格对齐条件：`context_mode=stateless` 无上下文、关闭模糊音与键位纠错，不含 `b5_fuzzy`/`b5_typo`）**

| 引擎 / 方案 | 上下文 | 模糊/纠错 | Clean Top-1 | Clean Top-3 | MRR | CER（越低越好） | P50 / P95 |
| :--- | :---: | :---: | ---: | ---: | ---: | ---: | ---: |
| 万象 Rime + gram（`366 MB` 原版 `.gram`） | `stateless` | 关 | 64.98% | 70.37% | 0.6817 | 15.06% | 3.30 / 8.17 ms |
| 雾凇 Rime + gram（`366 MB` 原版 `.gram`） | `stateless` | 关 | 64.12% | 68.51% | 0.6688 | 16.02% | 1.20 / 2.30 ms |
| CyIME-Rime + gram（`366 MB` 原版 `.gram`） | `stateless` | 关 | 63.03% | 68.14% | 0.6606 | 16.16% | 1.28 / 3.89 ms |
| 雾凇 Rime（无 gram） | `stateless` | 关 | 60.31% | 64.73% | 0.6308 | 17.52% | 1.07 / 2.12 ms |
| **ChisaKey 内置（`22.4 MB` `CKBF v1` · `strict`）** | `stateless` | 关 | **58.81%** | **72.04%** | **0.6603** | **17.39%** | **1.52 / 3.54 ms** |

  **Robustness 子表 · 模糊音（`b5_fuzzy`, 150 条）与键位纠错（`b5_typo`, 150 条），均在 `stateless` 下独立报告**

| 引擎 / 配置 | 模糊音与纠错开关 | `b5_fuzzy` Top-1 / Top-3 | `b5_typo` Top-1 / Top-3 | `b5_clean_guard` Top-1 |
| :--- | :--- | ---: | ---: | ---: |
| **ChisaKey 默认（`default`）** | 模糊音开 + 纠错开 | **50.00% / 78.00%** | **27.33% / 34.67%** | 72.67% |
| ChisaKey 严格（`strict`） | 模糊音关 + 纠错关 | 0.00% / 0.00% | 7.33% / 9.33% | 72.67% |
| 万象 Rime + gram | 默认（无模糊音/无纠错） | 0.00% / 0.00% | 12.00% / 18.67% | 80.67% |
| 雾凇 Rime + gram | 默认（无模糊音/无纠错） | 0.00% / 0.00% | 18.00% / 22.67% | 82.00% |

> 说明：
> 1. **Context-Aware 独立评估**（不与无上下文 Rime 混排）：在 `blind_v2` 含上下文的 912 条 Clean 样本上，ChisaKey 开启上下文后 Top-1 从 `57.13%` 提升至 `58.33%`（`+1.21 pp`，CER `18.97% → 18.36%`）。
> 2. 以上全部数据均可通过 `py scripts/run_eval_suite.py --tag fair_check` 端到端复现（`blind_v2.jsonl` 由公开语料生成、经 `scripts/audit_benchmark_labels.py` 核验 0 严重标签错误；外挂 `60 MB`/`130 MB` 模型与紧凑布局/Fcitx5 `libime` 对比待仓库补齐完整复现脚本后再另行披露）。

- **上下文二元联想与中英混输**：支持双锚点跨虚词上下文预测与自定义下一词规则；中文模式下 `github` / `android` 等品牌词自动置前为 `GitHub` / `Android`。
- **四大双拼 & 编码展示可选**：支持小鹤、自然码、微软、搜狗双拼；可在设置中选择候选栏**显示拼音**（如 `dao'ni'ming'ban`）或**显示键位**（如 `dc'ni'mk'bj`），且不干扰规范全拼词频学习。
- **细粒度容错与学习管理**：
  - 模糊音支持平翘舌 / 前后鼻音 / 声母总开关 + **9 对单对独立开关**；
  - 拼音相邻键误触/漏键自动纠错、单字自动调频学习均可独立开关，并支持一键清空已学习词频与二元习惯；
  - 支持人名候选过滤与自定义人名白名单。

### `vc` 万能化学式 & `u` 拆字反查
- **化合物与水合物**：`vch2so4` → `H₂SO₄`、`vcal2(so4)3` → `Al₂(SO₄)₃`、`vccuso4.5h2o` → `CuSO₄·5H₂O`
- **离子与同位素**：`vcfe3+` → `Fe³⁺`、`vcso42-` → `SO₄²⁻`、`vco2^-` → `O₂⁻`、`vco^2-` → `O²⁻`、`vc^14c` → `¹⁴C`
- **完整方程式**：`vc2h2+o2->2h2o` → `2H₂ + O₂ ⟶ 2H₂O`、`vcn2+3h2==2nh3` → `N₂ + 3H₂ ⇌ 2NH₃`
- **日常拼音附带**：内置 ~140 个高频化合物，打 `liusuan` 顺带出 `H₂SO₄`（可开关）
- **`u` 拆字音形联查**：支持部件倒排检索、豆腐块缺字自动过滤、部件模糊拼写与 `u部件v读音` 联查（如 `umuvlin` 快速召回林 / 淋 / 霖）

### 随包离线资产架构与按需扩展词库（Tier-3 防污染）
正式包控制在 **`< 48.0 MB`**（随包 **`12` 个 `.bin` 资产总计 `45.29 MB`**，全部无 GPLv3/ShareAlike 传染性数据，详见 [docs/ASSETS_MANIFEST.md](docs/ASSETS_MANIFEST.md)），按访问热度与内存特征分层加载：
- **随包零 GC `openFd` mmap 直读（3 个，`39.97 MB`）**：`pinyin_dict.bin` (`CKPD v4`)、`pinyin_lm.bin` (`CKBF v1`)、`pinyin_bigram.bin` (`CKBG v1`)；
- **按需首次编译为本地零 GC mmap 缓存（2 个，`3.95 MB`）**：`japanese_dict.bin`（`CKJD v1`）、`radical_pinyin.bin`（`CKRD v1`）；
- **流式 gzip 解压按需/轻量索引（7 个，`1.38 MB`）**：`english_dict.bin`、`english_bigram.bin`、`japanese_conn.bin`、`japanese_single_kanji.bin`、`emoji_dict.bin`、`kaomoji_dict.bin`、`s2t_dict.bin`。

需要专业领域词汇或更强长句语序时，可在「词库与备份」按需免代理下载或导入：
- **在线扩展词库**：化学化工、地质地理、医学医药、计算机理工、萌娘百科（动漫 / 声优 / 热词）、游戏综合（含原神 / 星铁）、网络热词等——全部源均**锁定上游不可变 commit SHA / Release tag + 强制 SHA-256 校验**，启用后编译为本地零 GC `CKED v1` mmap 缓存。
- **高阶语言模型**：可选下载 `60 MB` / `130 MB` `CKBF v1`（SHA-256 校验 + HTTP 断点续传）或本地导入 `.ckbf` / `.gram`。
- **本地词库导入**：支持直接导入 Rime `.dict.yaml` 与搜狗 `.scel`，并可一键清空本地导入词库。
- **Tier-3 权重归一化**：专业词库经归一化与多词路径隔离处理，既能准确召回专业名词，也不会把日常高频词挤下首位。

---

## 4. 通用词库、符号库、学习习惯与 WebDAV 云同步

> 完整规范、合并策略与云端同步架构设计见 [docs/IMPORT_EXPORT_SPEC.md](docs/IMPORT_EXPORT_SPEC.md)。

- **统一编码与容错**：所有文本/JSON 统一 `UTF-8`（自动剥离 UTF-8 BOM），跳过空行及 `#` / `//` / `;` / YAML 头部注释，逐行容错并提示识别到的格式与跳过行数。
- **自定义词库 / 短语免转换兼容**（设置 → 词库与备份 → 自定义词库）：
  - **ChisaKey TSV**：`编码<Tab>词条[<Tab>权重]`（权重省略默认 `80000`）
  - **Rime `.dict.yaml`**：自动跳过 `--- ...` YAML 头，自动识别 `词条<Tab>拼音[<Tab>词频]` 并翻转列序、去声调与 `;辅助码`
  - **搜狗 / 百度 / QQ 拼音短语**：自动识别 `编码,位置=词条`（如 `yx,1=name@example.com`）、`位置,编码=词条` 与 `编码=词条`
  - **Gboard 个人词典 TSV**：自动忽略第 3 列 BCP-47 语言标签（如 `zh-CN`）
  - **JSON**：`[{"code":"ck","word":"ChisaKey","weight":80000}]` 或 `{"customWords":[...]}`
  - **大词库扩展**：另支持原生二进制搜狗细胞词库 `.scel` 与 Rime 单列/多列 `.dict.yaml`。
- **符号库 / 颜文字 / Emoji**：
  - 统一 TSV：`触发词1,触发词2<Tab>符号本体<Tab>备注名称(可选)`，同时支持 JSON 数组；删除内置项记录为 `hidden*` 隐藏集合，备份迁移后不会复原。
- **输入学习习惯（`learningProfile`, `schema: "learning-v1"`）**：
  - 随整机 JSON 备份（`version = 2`）一键导出/恢复，完整覆盖 **`learnedWords`（自动学习词 + 频次/时间戳）**、**`userBigrams`（上下文二元联词习惯）**、**`symbolUsage`（符号/Emoji 常用度）**、`customNextWordRules` 与 `customPersonNames`。
  - **CRDT-lite 幂等合并**：同键取 `max(useCount)` 与 `max(lastUsedAt)`，绝不把本地自定义词降级，重复导入不会翻倍；**触控热区偏移**默认导入时不覆盖（提供「仅同机型换机同步触控热区」开关），**剪贴板历史**因含隐私永不纳入备份或云同步。
- **可选 WebDAV 多设备云同步（BYOS，自带网盘）**：
  - 默认关闭；支持坚果云等标准 HTTPS WebDAV 服务，手机与平板独立保留各自形态布局；
  - 支持删除墓碑同步、本地回滚快照与可选口令的 **`CKSY` 端到端加密（PBKDF2-HMAC-SHA256 100,000 次迭代 + AES-256-GCM）**；WebDAV 密码与同步口令经 **AndroidKeyStore AES-256-GCM** 本地加密保存，绝不进入普通备份或诊断日志。

---

## 5. 9 栏零重复设置与实时预览

设置页按使用心智划分为 **9 个互不重叠的分类**，所有开关唯一归位、支持顶部全局搜索与实时预览：

![吸顶实时预览皮肤工坊动图演示](docs/images/demo_theme_custom.gif)

1. **首页**：激活向导、全局设置搜索、30 秒新手演练场、点哪改哪互动键盘、GitHub 更新检查（ECDSA P-256 验签）、一键复制诊断日志与「关于与开源许可」查看入口。
2. **输入与候选**：全拼 / 四大双拼与显示模式、OpenCC 繁体输出、模糊音总开关与单对微调、英文自动大写/纠错/联想、按键自动纠错、单字学习与清空记忆、下一词与自定义联想规则、人名过滤、中英混输 / 云拼音（百度/Google 切换与自动回退）、化学式联想。
3. **软键盘布局**：竖屏 / 横屏独立布局与分体宽度、手机竖屏单手模式、14/18 键快捷符号栏（条件显隐）、九宫格左右位、微触控板、独立数字行、底部垫高条与底行排布。
4. **按键与手势**：逐键上滑与长按延时（`200–600ms`）、大写锁定策略、退格三段行为、滑移光标、分级与场景细分震动（含 OriginOS 兼容通道）、触控护栏与动态热区校准。
5. **符号与表情**：统一符号组与 V 模式管理、右侧拖拽手柄排序、**Emoji 与符号扩展包按需下载（国旗/新表情/颜文字/科研符号）**、符号直出联想总开关与分组白名单、颜文字与 Emoji 触发词自定义。
6. **外观与主题**：吸顶实时预览、8 套官方主题 + 自定义预设、跟随系统日夜自动配对、5 通道 RGB 配色与键帽圆角、工具栏排布、独立拼音顶行、空格极简图形与桌面图标切换。
7. **外接键盘**：虚拟键盘弹出策略、实体候选条缩放、空闲猜词与删后改选开关、快捷键 / 热键 / 角落浮条、英文长按 `A–Z` 自定义、应用屏蔽 / 直通列表。
8. **剪贴板与排版**：顶栏快捷粘贴与验证码胶囊、敏感剪贴板过滤、剪贴板瞬时借词、符号面板微触控布局、智能标点 / 成对括号 / 盘古之白 / 数学运算符空格。
9. **词库与备份**：WebDAV 云同步（含 E2EE 与本地回滚快照）、高阶语言模型（`60M`/`130M` `.ckbf` 与 `.gram` 免代理断点续传 + HTTPS 自定义镜像前缀）、默认折叠的在线扩展词库商店、本地 `.dict.yaml` / `.scel` 导入与清理、自定义词条管理、选择性模块 JSON 导出与无损合并导入。

---

## 安装与上手

1. 前往 [**Releases 页面**](../../releases) 下载最新正式签名包 `ChisaKey-v1.8.2-release.apk`（`< 48.0 MB`，Android 8.0+）；国内免代理直下：[主镜像 (gh-proxy.org)](https://gh-proxy.org/https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk) / [备用镜像 (EdgeOne)](https://edgeone.gh-proxy.org/https://github.com/kujochisaki3378/ChisaKey/releases/download/v1.8.2/ChisaKey-v1.8.2-release.apk)。
2. 打开 **ChisaKey**，按首页指引启用并设为默认输入法，可花 30 秒体验首页「新手演练场」；后续可在设置内一键免代理检查更新。
3. **权限提示**：手机与平板触控模式**无需悬浮窗权限**；仅在外接实体键盘并启用「光标跟随悬浮条」时，才需按提示授予悬浮窗权限。

---

## 隐私与权限说明

- **核心输入 100% 本地离线**：拼音解码、双拼、九键 / 14 键 / 18 键、英文 Bigram 预测、日语转换、OpenCC 繁简转换、化学式、剪贴板分词与个人学习全部在本地完成；无广告、无遥测、无后台数据上传；密码输入框自动直出英文并暂停学习与触控记录；`CrashGuard` 诊断黑匣子仅记录机型与状态事件，绝不记录用户输入内容。
- **最小化权限清单**：`AndroidManifest.xml` 仅声明以下 4 项权限，**不包含无障碍服务权限（无 `BIND_ACCESSIBILITY_SERVICE`）**，亦不申请定位、通讯录、通话记录或外部存储读写权限：
  - `INTERNET`：仅用于下述显式触发或用户主动开启的联网功能；
  - `ACCESS_NETWORK_STATE`：仅用于 WebDAV 云同步的「仅 Wi-Fi 自动同步」网络类型判断；
  - `SYSTEM_ALERT_WINDOW`（可选）：仅在外接物理键盘启用光标跟随悬浮条时需要；
  - `VIBRATE`：用于触屏按键震动反馈。
- **全部联网触发点透明披露**：
  1. **应用更新检查与下载（手动触发）**：点击「检查更新」时经免代理镜像或 GitHub API 拉取 `docs/latest_version.json`；客户端对静态清单强制执行 **ECDSA P-256（`SHA256withECDSA`）签名验证**与 HTTPS 可信域名白名单校验，拒绝未签名、被篡改或指向非官方仓库的响应；自定义镜像前缀默认拒绝所有明文 `http://` 地址。
  2. **按需下载高阶语言模型（手动触发）**：仅在用户主动下载 `60 MB` / `130 MB` `.ckbf` 模型时联网，强制校验内置 **SHA-256** 与跨镜像断点续传重叠校验。
  3. **按需下载专业扩展词库（手动触发）**：仅在用户手动点击下载扩展词库包时联网，所有上游源均锁定不可变 **commit SHA / Release tag** 并强制校验 **SHA-256**，同时对下载体积、解析行数与单行长度实施沙箱上限。
  4. **按需下载 Emoji / 颜文字 / 专业符号包（手动触发）**：仅在用户手动点击安装符号扩展包时联网，强制校验内置 **SHA-256**。
  5. **可选云拼音补全（默认关闭）**：仅当用户在设置中手动开启「云拼音」时，将当前正在输入的拼音编码片段通过 HTTPS 发送至用户选择的 **百度（`olimenew.baidu.com`）** 或 **Google China（`www.google.cn/inputtools`）** 接口（支持自动回退），不发送上下文正文或设备标识。
  6. **可选 WebDAV 多设备云同步（默认关闭）**：仅当用户自行配置并开启 WebDAV 网盘（如坚果云）后触发同步（自动同步默认仅限 Wi-Fi 且间隔 6 小时）；WebDAV 密码与端到端加密口令使用 **AndroidKeyStore AES-256-GCM** 本地加密存储，同步快照采用 `CKSY` 封装并支持可选 **PBKDF2-HMAC-SHA256 (100,000 次) + AES-256-GCM 端到端加密（E2EE）**，剪贴板历史永不参与云同步。

---

## 从源码构建与离线评测

- 环境要求：JDK 17+（推荐 JDK 17 / 21）、Android SDK（`compileSdk = 34` / `minSdk = 26`）、可选 Python 3.10+（用于运行资产校验、清单签名与离线评测脚本）。

```bash
git clone https://github.com/kujochisaki3378/ChisaKey.git
cd ChisaKey

# 构建 Debug APK（无需签名密钥）
./gradlew :app:assembleDebug

# 运行全部 366 项 JVM 单元测试（含交互状态机、ECDSA 验签、扩展词库安全、云同步、架构红线与 Room 迁移校验）
./gradlew :app:testDebugUnitTest

# 校验随包 12/12 个 .bin 资产格式、版本、体积与 mmap 非压缩约束
py scripts/verify_assets.py

# 运行 Android Lint 检查
./gradlew :app:lintDebug
```

如需构建正式签名 Release 包，在项目根目录新建 `keystore.properties`（已在 `.gitignore` 中忽略，切勿提交）并配置 `storeFile` / `storePassword` / `keyAlias` / `keyPassword`，然后执行 `./gradlew :app:assembleRelease`。发布前使用 `py scripts/sign_manifest.py` 为 `docs/latest_version.json` 生成 ECDSA P-256 签名（私钥务必存放在仓库外路径，绝不提交进 Git）。

### 离线拼音评测（Benchmark 0.1）

仓库内置离线拼音评测套件（[scripts/bench.py](scripts/bench.py) + [benchmark/datasets/](benchmark/datasets/)），可在不启动 Android UI 的情况下输出 **Top-1 / Top-3 / MRR / CER / P50 / P95** 指标、自动错误归因与跨版本 diff：

```bash
# 质检盲测集标签质量（多音字与合法音节校验，要求 0 严重错误）
py scripts/audit_benchmark_labels.py benchmark/datasets/blind_v2.jsonl

# 运行 20 条门禁回归集（B0，默认无上下文 stateless）
py scripts/bench.py run --dataset benchmark/datasets/b0_regress.jsonl --tag b0_check

# 运行 2,764 条零泄漏公开语料盲测集 blind_v2（strict + stateless，与 Rime 开关对齐）
py scripts/bench.py run --dataset benchmark/datasets/blind_v2.jsonl --profile strict --context-mode stateless --tag current

# 对比两个版本的评测结果（按桶展示改善 / 退化）
py scripts/bench.py compare benchmark/results/before.json benchmark/results/current.json

# 一键端到端公平评测（自动拆分为 Clean Pinyin 主表 / Robustness 子表 / Context-Aware 独立报表）
py scripts/run_eval_suite.py --tag fair_check
```

---

## 开源协议与素材声明

- 源代码基于 [MIT License](LICENSE) 开源，全部 12 项随包离线资产、扩展包与第三方库版权声明见 [NOTICE](NOTICE) 与 [docs/ASSETS_MANIFEST.md](docs/ASSETS_MANIFEST.md)（亦可在 App 设置页「关于与开源许可」内直接查看）。
- 仓库内 `app/src/main/res/drawable-nodpi/chisa_*.webp` 与 `ic_launcher_chisa_*.webp` 原创角色图标/贴纸素材仅随 ChisaKey 分发，未经授权请勿用于无关商业用途。

---

<details>
<summary>English Summary — Lightweight Dual-Mode Android Tablet &amp; Phone IME</summary>

**ChisaKey** is an offline-first (`< 48.0 MB` APK, 12 bundled `.bin` assets totaling `45.29 MB`) Chinese / English / Japanese Input Method Editor built for **Android tablets (split touch + physical keyboard cases) and phones** (Android 8.0+, API 26–34).

- **Tiered `mmap` Offline Engine (`CKPD v4` + `CKBF v1`)**: 592K Wanxiang `full50` lexicon, **10.38M-entry `CKBF v1` (Binary Fuse 16) collocation LM** (`22.375 MB`), and `1.73 MB` quantized Bigram read directly via zero-GC `openFd` `mmap`; Japanese (`CKJD v1`) and radical (`CKRD v1`) dictionaries compile on first use into local zero-GC `mmap` caches; offline OpenCC Simplified-to-Traditional conversion (`s2t_dict.bin`), English Bigram prediction, and in-memory clipboard transient lexicon recall. On the zero-leakage `blind_v2` Clean Pinyin split (2,464 cases, stateless, fuzzy/typo OFF parity), reaches **58.81% Top-1 / 72.04% Top-3 / 17.39% CER** at **1.52 ms P50**, plus **50.00% / 78.00%** (`b5_fuzzy`) and **27.33% / 34.67%** (`b5_typo`) Top-1/Top-3 on the separate Robustness split, with optional `60 MB` / `130 MB` `CKBF v1` and native `.gram` external models.
- **Hardened Supply Chain & Privacy**: Zero ads, zero telemetry, and no Accessibility Service permission. Update manifests enforce **ECDSA P-256 (`SHA256withECDSA`)** signature verification and HTTPS domain allowlists; custom mirror prefixes reject plaintext `http://`; all downloadable models, symbol packs, and pinned-commit extension dictionaries enforce **SHA-256** integrity checks and streaming/parsing bounds. Optional BYOS WebDAV cloud sync supports **CKSY E2EE (PBKDF2-HMAC-SHA256 + AES-256-GCM)** and AndroidKeyStore credential protection (clipboard history is never synced).
- **Four Shuangpin Schemes, Compact Layouts & Zero-Reach Ergonomics**: Xiaohe, Ziranma, Microsoft, and Sogou Shuangpin with Full Pinyin / Raw Key display toggle; upgraded 9/14/18-key compact decoder; independent portrait/landscape layouts, portrait one-handed mode, Candidate Micro-Trackpad, 2D Symbol Trackpad, `Shift + Backspace` cross-line select-delete, and preview-first clipboard.
- **Smart On-Demand Physical Keyboard Workflow**: Automatically collapses the soft keyboard on the first physical keypress, resizable floating candidate bar (`80%–150%`), hardware idle prediction & post-delete correction, `Alt+V` / `Alt+S` / `Alt+Q` / `Ctrl+Shift+F` shortcuts, customizable `0.4s A–Z` symbols, and per-app passthrough list.
- **Universal Chemical Formula Mode (`vc`) & `u` Radical Lookup**: Automatic capitalization, subscripts, superscript charges, isotopes, and full reaction equations (`vch2so4` → `H₂SO₄`, `vcso42-` → `SO₄²⁻`, `vc2h2+o2->2h2o` → `2H₂ + O₂ ⟶ 2H₂O`).
- **9-Tab Zero-Overlap Settings & Guardrails**: Modularized `ImeSessionController`, delegated `AppPrefs`, **366 JVM unit tests** + **4 `androidTest`** smoke tests, in-app third-party license viewer, CI asset/benchmark gates, and reproducible `scripts/run_eval_suite.py` + `scripts/bench.py`.

</details>
