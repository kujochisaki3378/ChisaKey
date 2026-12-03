<div align="center">

![ChisaKey Banner](docs/images/banner.png)

# ChisaKey

**为安卓平板与手机而生的双形态轻量离线输入法：手持时「拇指不离舒适区」，接键盘时「智能按需不触屏」**

[![Version](https://img.shields.io/badge/version-v1.6.4-F29BB3?style=flat-square)](CHANGELOG.md)
[![APK Size](https://img.shields.io/badge/APK-~10%20MB-3E313B?style=flat-square)](../../releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--34)-E26D8A?style=flat-square)](#安装与上手)
[![Offline First](https://img.shields.io/badge/Engine-零%20GC%20mmap%20离线引擎%20·%20无广告-281F26?style=flat-square)](#隐私与权限说明)
[![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)](LICENSE)

[✨ 核心特色体验](#-为什么是-chisakey核心特色体验) · [✋ 平板拇指零位移](#-1-平板触控拇指不离舒适区) · [⌨️ 外接物理键盘](#-2-外接物理键盘智能按需与全程不触屏) · [🧪 化学式与专业词库](#-3-万能化学式与按需扩展专业词库) · [🎨 实时预览与深度客制化](#-4-实时预览与全形态深度客制化) · [📥 下载安装](#-安装与上手)

</div>

---

## ✨ 为什么是 ChisaKey？（核心特色体验）

主流安卓输入法要么只给手机做、在平板横屏上大拇指满屏乱飞；要么包体动辄上百 MB、充斥广告与臃肿插件；接上蓝牙/一体壳键盘时更是频繁误弹软键盘、找不到顺手的剪贴板和公式工具。

**ChisaKey** 在约 **10 MB** 的极简体积内，集成了 **零 GC `mmap` 离线拼音引擎（52 万+ 词库 + 离线 Bigram + Lattice DAG）** 与一整套围绕平板与效率打磨的特色功能：

| 核心特色 | ChisaKey 做到了什么 |
| :--- | :--- |
| **1. 平板全系分体 + 特色「双手双份九键」+ 连续选拼音** | 不仅 26 键，连 **18 键 / 14 键**都支持中间核心键重叠分体；提供**双手分体九键**（左右拇指各配完整 3×3 九宫格）；14 / 18 / 九键均支持**连续多音节渐进锁定**（点锁前一音节自动列出下一音节）以及**长按 `符` 一键进入 V 模式**模糊快输颜文字/表情/化学式。 |
| **2. 拇指滑选微触控板 + 2D 符号触控板 + 符号长按置顶** | 平板分体打字时，大拇指在候选栏微触控条横滑即可连续控选整条候选流、边缘滚词、松手发送；符号面板自带 2D 微触控区、「锁定连输」与**长按任意符号/颜文字置顶**；分体双空格可分工**一侧移光标、一侧 2D 跨行选区**。 |
| **3. 外接一体壳键盘「智能按需切换」+ 候选条 80%–150% 缩放** | 专门针对平板键盘一体壳优化：手指点输入框照常可弹虚拟键盘，**一旦物理键盘敲下任意按键立刻自动收起切回实体浮条**；角落微胶囊随时一键唤起软键盘；实体候选条支持 `80%–150%` 自由缩放、光标跟随、`Alt+V` 秒搜剪贴板与 `Alt+S` 符号面板。 |
| **4. 万能化学式 `vc` 模式 + 快捷运算符条 + 化合物拼音直出** | 无需切符号板或记编码：`vch2so4`→`H₂SO₄`、`vccuso4.5h2o`→`CuSO₄·5H₂O`、`vcso42-`→`SO₄²⁻`、`vcfe3+`→`Fe³⁺`、加 `^` 精确区分电荷/角标/同位素（`vco2^-`→`O₂⁻`、`vco^2-`→`O²⁻`、`vc^14c`→`¹⁴C`），直接打整条方程式 `vc2h2+o2->2h2o`→`2H₂ + O₂ ⟶ 2H₂O`；软键盘进入 `vc` 自动弹出 `+ - ^ ( ) ⟶ ⇌ · 0-9` 快捷条，日常打 `liusuan` 顺带出 `H₂SO₄`。 |
| **5. 软/硬键盘独立输入策略 + 三段式精细删字修正** | 联想下词与退格行为支持**软键盘 / 实体键盘分开配置或同步**；退格支持「普通删字 / 单字同音+多字切词改选 / 还原拼音」三选一；单字母声母误选（如 `l` 误选「乐」）删字后自动还原 `l` 并降权「乐」，无缝接着拼 `lai`。 |
| **6. 10 MB 轻量本体 + 按需专业词库商店（兼容 Rime）** | 本体常驻 52 万+ 中英日三语离线词库 + 四大双拼 + 零缝隙自学习动态触控热区；需要**化学、地质、医学、计算机、萌娘百科（新番/动漫/声优）、游戏（含原神/星铁）、网络热词**或任意本地 Rime `.dict.yaml` 时按需下载启用，平时不占基础包体积。 |
| **7. 布局同步逐键自定义 + 线性马达分级震动 + 剪贴板洗链** | 切 26/18/14/九键时逐键上滑/长按编辑器实时同步；上滑与长按拆分为独立开关；线性马达针对字符、退格、长按、滑光标分级调校；剪贴板内置 X/Twitter/B站 追踪参数「一键洗链」、短信验证码顶栏直提与离线分词连选。 |

![为什么安卓平板需要 ChisaKey](docs/images/comparison_card.png)

---

## ✋ 1. 平板触控：「拇指不离舒适区」

> **核心理念：双手自然握持屏幕两侧，打字、选词、符号、跨行选字与批量删除，全程不碰中间区。**

![平板触控拇指不离舒适区动图演示](docs/images/demo_thumb_zero_reach.gif)

| 痛点 | ChisaKey 解决方案 |
| :--- | :--- |
| **横屏双手打字布局单一** | **26 / 18 / 14 键重叠分体 + 双手分体九键**：18/14 键大键帽中间重叠常用键；双手九键左右各一套完整 3×3 九宫格，单侧宽度 `26%–44%` 自由调节。 |
| **横屏选词要伸大拇指够中间** | **连续候选流 + 候选栏微触控条**：大拇指在右/左侧舒适热区横滑连续选词，边缘自动滚词、松手发送、滑到最右 `✕` 取消；支持点击 `⌄` 原地展开全屏候选网格。 |
| **大屏找符号/颜文字满屏戳** | **2D 符号微触控区 + 锁定连输 + 面板内 `+ 收藏`**：支持松手即发 / 点按确认、分类栏同侧并排；直接在符号面板顶部点 `+ 收藏` 即可把刚复制的颜文字/符号收入自定义库。 |
| **修改/复制长文总要抬手戳屏幕** | **双方案 2D 跨行选区 + 左滑批量快删**：支持左 `⇧` + 2D 拖选，或分体双空格分工（一侧移光标、一侧跨行选区）；退格左滑逐段预览快删并支持顶栏撤销。 |
| **剪贴板一碰就误发半截长文** | **先预览再发送 + 离线分词连选 + 链接洗链**：手机/平板剪贴板点选预览不误发，支持离线分词横滑连选片段，自动识别短信验证码与追踪链接一键「清洗发」。 |

<details>
<summary>📷 查看高清静态细节图（分体键盘 & 符号/剪贴板）</summary>

![平板分体触控细节](docs/images/showcase_split_keyboard.png)
![符号微触控与先预览再发送剪贴板](docs/images/showcase_symbol_clipboard.png)

</details>

---

## ⌨️ 2. 外接物理键盘：「智能按需与全程不触屏」

> **核心理念：接上蓝牙/磁吸一体壳键盘后，手敲实体键像 PC 桌面一样行云流水；偶发想点屏幕打字也能智能按需弹出软键盘。**

![外接实体键盘全程不触屏动图演示](docs/images/demo_keyboard_no_touch.gif)

| 痛点 | ChisaKey 解决方案 |
| :--- | :--- |
| **一体壳键盘有时想用手点触屏打字** | **三种虚拟键盘策略（默认「智能按需切换」）**：手指点输入框照常可弹软键盘，一旦物理键盘敲下任意键瞬间自动收起切回实体候选条；角落微胶囊展开抽屉也可一键唤起 `软键盘`。 |
| **高分屏平板实体候选条太小看不清** | **实体候选条 `80%–150%` 自由缩放**：提供小 / 标准 / 大 / 特大四档与无级滑块，实时预览同步缩放字号、编号与边距。 |
| **光标遮挡 / 翻剪贴板插符号必须触屏** | **光标跟随浮条 + 角落微胶囊 + 纯键盘浮窗**：按 `Alt+V` 秒搜剪贴板、`Alt+S` 呼出符号面板、`Alt+Q` 顺序队列逐条粘贴、`Shift+Enter` 清洗链接参数粘贴；英文大写锁定直接在胶囊显示清爽 `AA`。 |
| **理工笔记/写代码频繁切输入法** | **学术直输 + `vc` 化学式 + `A–Z` 长按 0.4s 自定义**：支持 `delta`/`vf`/`vy`/`vb`/`vc`/`u` 拆字反查；英文模式按住 `A–Z` 0.4 秒直出自定义符号（26 键全可改）；支持盘古之白与数学运算符智能空格。 |

### 物理键盘高频快捷键与内联指令速查

| 快捷键 / 指令 | 功能 |
| :--- | :--- |
| `Shift`（单按） / `Ctrl + Space` / `Alt + J` | 中 / 英 / 日 三语秒切 |
| `Alt + V` / `Alt + S` / `Alt + Q` | 剪贴板浮窗 / 符号浮窗 / 顺序队列粘贴下一条 |
| `Ctrl + K`（候选状态） | 键盘直接忘词删除错学词条 |
| `vc` + 化学式 / 离子 / 方程式 | 万能化学式（如 `vch2so4`、`vcso42-`、`vco2^-`、`vc2h2+o2->2h2o`） |
| `vf` / `vy` / `vb` / `v`+数字 / `u`+部件 | 符号 / 颜文字 / Emoji / 日期计算器 / 拆字反查生僻字 |
| 英文模式长按 `A–Z`（`0.4s`） | 输出 26 字母表自定义快捷符号 |

<details>
<summary>📷 查看物理键盘与中英日三语细节图</summary>

![物理键盘模式与中英日三语](docs/images/showcase_physical_trilingual.png)

</details>

---

## 🧪 3. 万能化学式与按需扩展专业词库

### 化学式与化合物快速输入（+0 MB 负担）
- **通用化合物与水合物**：`vch2so4` → `H₂SO₄`、`vcfe2o3` → `Fe₂O₃`、`vcal2(so4)3` → `Al₂(SO₄)₃`、`vccuso4.5h2o` → `CuSO₄·5H₂O`、`vc2h2o` → `2H₂O`
- **离子电荷与角标零冲突**：
  - 日常免 `^` 简写：`vcnh4+` → `NH₄⁺`、`vcfe3+` → `Fe³⁺`、`vcso42-` → `SO₄²⁻`、`vco22-` → `O₂²⁻`；遇到两义离子 `vco2-` 自动同时给出 `O²⁻`（氧离子）和 `O₂⁻`（超氧离子）；
  - 精确 `^` 上标：`vco2^-` 必出 `O₂⁻`、`vco^2-` 必出 `O²⁻`、`vcfe^3+` → `Fe³⁺`、`vc^14c` → `¹⁴C`。
- **完整化学方程式与符号**：`vc2h2+o2->2h2o` → `2H₂ + O₂ ⟶ 2H₂O`、`vcn2+3h2==2nh3` → `N₂ + 3H₂ ⇌ 2NH₃`、`vc->` → `⟶`、`vc==` → `⇌`、`vc^` → `↑`、`vcv` → `↓`。
- **高频化合物拼音直出**：内置 ~140 个常用化合物，打 `liusuan` 候选附带 `H₂SO₄`、`eryanghuatan` 附带 `CO₂`、`putaotang` 附带 `C₆H₁₂O₆`（可在通用设置自由开关）。

### 按需扩展专业词库（基础包稳守 ~10 MB）
- **核心内置引擎**：52 万+ 零 GC `mmap` 离线三语词库 + 0.74 MB 量化 Bigram 二元模型 + 全切分 Lattice DAG + 四大双拼（小鹤/自然码/微软/搜狗）+ 自动学习词库可视化管理。
- **扩展词库商店（按需下载）**：在「词库与备份」顶部一键按需下载启停开源词库：
  - **理工与医学**：化学化工、地质地理、医学医药、计算机理工
  - **动漫游戏与热词**：萌娘百科（自动拉最新 Release，覆盖新番/动漫/声优/热词）、动漫轻享、游戏综合 + 原神/星铁、网络热词、雾凇全学科扩展大词库
  - **兼容任意 Rime `.dict.yaml`**：支持从本地导入任意 Rime 词库文件（带拼音或纯词表均可自动解析编译）。

---

## 🎨 4. 实时预览与全形态深度客制化

> **核心理念：设置按设备形态分栏（首页 / 平板软键盘 / 手机软键盘 / 外接键盘 / 通用设置 / 词库与备份），改哪里、顶部实时预览立刻同步。**

![吸顶实时预览皮肤工坊动图演示](docs/images/demo_theme_custom.gif)

- **四处实时预览 +「点哪改哪」+ 30 秒新手演练场**：
  - 外观皮肤工坊、平板软键盘、手机软键盘、外接键盘全部内置实时预览；
  - 首页内置搜索框、互动键盘点选导航与 30 秒交互式新手演练场（亲手试一遍左滑快删、2D 滑光标与剪贴板洗链）。
- **逐键自定义 & 空格极简图形 & 底行排布**：
  - 26 / 18 / 14 / 九键逐键自定义上滑/长按输出（支持符号、短语与颜文字），上滑与长按独立开关；
  - 空格键默认采用极简图形线条（`⎵` 风格，可切回文字）；支持 4/5 行独立数字行、底行按键顺序与逗号/句号显隐、手机底部防误触垫高条。
- **线性马达分级震动 & 皮肤主题**：
  - 区分字符轻点、退格/功能键、长按上滑与滑移光标的「轻柔 / 标准 / 强劲」三级触觉调校；
  - 8 套官方主题 + 5 通道 RGB 自由调色 + 键帽圆角（`4–14dp`）+ 桌面双图标热切换。
- **选择性模块备份 & 内置更新检查**：
  - 支持按模块勾选导出 JSON（外观 / 布局与上滑 / 输入与纠错 / 外接键盘 / 自定义词库 / 颜文字与符号），导入时无损合并；
  - 内置 GitHub Releases 版本检查与更新日志查看（零新增安装权限）。

---

## 📥 安装与上手

1. 前往 [**Releases 页面**](../../releases) 下载最新正式签名包 `ChisaKey-v1.6.2-release.apk`（`~10 MB`，Android 8.0+）。
2. 打开 **ChisaKey**，按首页指引启用输入法并设为默认，可在首页花 30 秒体验「新手演练场」。
3. **权限提示**：手机端与平板触控端**无需悬浮窗权限**；仅平板外接实体键盘希望启用「光标跟随悬浮条」时，按需授权悬浮窗即可。

---

## 🔒 隐私与权限说明

- **核心输入 100% 本地离线**：打字解码、双拼、九键/14键/18键、化学式、Bigram 联想与个人词库学习全部在本地毫秒级完成，无广告、无遥测、无后台上传；密码框自动直出英文并暂停一切词库与触控学习。
- **联网权限用途完全透明**：`INTERNET` 仅用于你主动触发或开启的可选功能——「检查 GitHub 更新」「按需下载扩展词库包」「可选云拼音补全（可在高级设置关闭）」。

---

## 🛠️ 从源码构建与评测回归

- 环境要求：JDK 17+（推荐 JDK 17 / 21），Android SDK `compileSdk = 34` / `minSdk = 26`

```bash
git clone https://github.com/kujochisaki3378/ChisaKey.git
cd ChisaKey

# 直接构建 Debug 包（无需签名密钥，开箱即用）
./gradlew :app:assembleDebug

# 运行全部 94 项单元测试（含 100 句中文语料首选率与 P50/P95 延迟基准）
./gradlew :app:testDebugUnitTest
```

如需构建正式签名 Release 包，在项目根目录创建 `keystore.properties`（已被 `.gitignore` 忽略，切勿提交）并填入 `storeFile` / `storePassword` / `keyAlias` / `keyPassword` 后执行 `./gradlew :app:assembleRelease`。

---

## 📄 开源协议与素材声明

- 源代码基于 [MIT License](LICENSE) 开源。
- 仓库内 `app/src/main/res/drawable-nodpi/chisa_*.webp` 与 `ic_launcher_chisa_*.webp` 原创角色图标/贴纸素材仅随 ChisaKey 分发，未经授权请勿用于无关商业用途。

---

<details>
<summary>🌐 English Summary — Lightweight Dual-Mode Android Tablet &amp; Phone IME</summary>

**ChisaKey** is a lightweight (`~10 MB`), offline-first Chinese / English / Japanese Input Method Editor built specifically for **Android tablets (touch + physical keyboard cases) and phones** (Android 8.0+).

- **Zero-Reach Split Tablet Ergonomics (26 / 18 / 14 / Dual-T9)**: Overlapping split layouts for 26/18/14-key plus a **dual-thumb split T9** (full 3×3 T9 keypad on both halves), adjustable split width (`26%–44%`), continuous **Candidate Micro-Trackpad**, **2D Symbol Thumb Trackpad**, and dual-spacebar cursor/2D-selection split.
- **Smart On-Demand Physical Keyboard Workflow**: Tap an input box to use touch typing on a tablet keyboard case, and the soft keyboard automatically collapses the moment you press any physical key; resizable floating candidate bar (`80%–150%`), cursor-following bar + non-overlapping corner micro-pill, searchable clipboard/symbol overlays (`Alt+V` / `Alt+S` / `Alt+Q` / URL tracking cleaner), and customizable `0.4s A–Z` long-press symbols.
- **Universal Chemical Formula Mode (`vc`) & Compound Assist**: Conflict-free automatic capitalization, subscripts, superscript charges (`vch2so4` → `H₂SO₄`, `vcso42-` → `SO₄²⁻`, `vco2^-` vs `vco^2-`, `vc^14c` → `¹⁴C`, equations `vc2h2+o2->2h2o` → `2H₂ + O₂ ⟶ 2H₂O`) plus ~140 common Chinese compound pinyin suggestions.
- **Zero-GC `mmap` Engine + On-Demand Domain Dict Packs**: 520K+ offline CN/EN/JP dictionary, quantized Bigram LM, Lattice DAG, 4 Shuangpin schemes, plus on-demand downloadable Rime packs (Chemistry, Geology, Medicine, CS, Moegirlpedia Anime/Gaming, Internet Slang) and local `.dict.yaml` import.
- **Live-Preview Settings & Deep Customization**: Real-time previews for Tablet, Phone, External Keyboard, and Theme Workshop; layout-synced per-key flick/long-press editor, minimalist graphic spacebar, graded linear-motor haptics, selective modular JSON backup, 30s interactive onboarding playground, and zero-permission GitHub Releases update checker.

</details>
