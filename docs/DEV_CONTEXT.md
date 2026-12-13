# ChisaKey 开发上下文与架构速查（给新对话 / 协作者）

> 最后更新：2026-12-13 · 当前最新版本：**v1.7.1-beta.1**（`versionCode = 18`）  
> GitHub 仓库：https://github.com/kujochisaki3378/ChisaKey  
> 本地工作区：`C:\Users\kaoruko\.gemini\antigravity\scratch\PadKeyExt`

---

## 1. 项目定位与铁律

- **定位**：为安卓平板与手机打造的**双形态轻量离线输入法**（手持时「拇指不离舒适区」，接实体键盘时「智能按需不触屏」）。
- **体积红线**：基础签名 Release APK 始终保持 **~21.7 MB**（当前 `21.7 MB`）；大型专业词库、手写模型等大资源走**按需下载**，不撑爆基础包体。
- **文案约定**：对外宣传、README、CHANGELOG、Release Notes 统一说 **「特色」**，**不要说「独家」**；沟通简洁直白（说人话）。
- **权限克制**：仅声明 `INTERNET`（可选云拼音/按需下载词库/更新检查）、`SYSTEM_ALERT_WINDOW`（可选外接键盘悬浮浮标）、`VIBRATE`（普通权限零弹窗），不收集任何输入隐私。
- **关联搁置项目**：`C:\Users\kaoruko\.gemini\antigravity\scratch\chisakey-promo-video`（Remotion 宣传视频）——**用户已明确指示先别动，等用户自己画完分镜再继续**。

---

## 2. 已落地核心功能总览（截至 v1.7.1-beta.1）

### A. 离线输入引擎（零 GC `mmap`）
- **核心拼音词库**：`app/src/main/assets/pinyin_dict.bin`（`13.16 MB` / 45 万+ 万象词库，5-bit 码池 + UTF-16LE 词池，通过 `AssetFileDescriptor` 直接 `FileChannel.map`，冷启动 `< 2 ms`，`0 MB` JVM 堆占用）。
- **离线 Bigram 二元语言模型**：`pinyin_bigram.bin`（`1.73 MB` CSR 邻接表）+ Room `user_bigrams` 个人搭配学习；同时支撑 Lattice DAG Beam Search（Top-35）、前文语境重排、空态下词预测，以及 **v1.6.4 下词猜测与输入候选融合**（前文 + 声母/前缀直接把高概率下词融进输入候选前排）。
- **多方案与紧凑布局（+0 MB 体积）**：
  - 全拼 + 四大双拼（小鹤、自然码、微软、搜狗）；
  - **26 键 / 18 键 / 14 键 / 九键（T9）**，全部支持 **v1.6.3 连续多音节渐进锁定**（点锁前音节变 `✓ ni`，筛选条自动列出下一音节，点已锁标签回退解锁）；
  - 混拼保护（v1.6.4 修复 `mming` / `m'ming` / `sshi` / `gguo` 等声母+全拼混拼，零 GC `mmap` 二音节全量展开，稳出「明明/命名/莫名/美名」）；
  - 模糊音权重阶梯精调（平翘舌/前后鼻音 `-2.15`，南方声母 `-2.30/-2.40`，多音节叠加阈值 `-3.85`，保留 `ni↔nin` 礼貌联想）；
  - 中英混输严格校验真实英文词典 `EnglishDictIndex.isExactWord` 与品牌规范大小写（不再把 `dawanzidong` 等普通拼音塞进第 2 位）；
  - **中 / 英 / 日三语**（日语 28 万词典懒加载，仅切换日语时加载，防止手机设置页 OOM）。
- **特色扩展输入模式**：
  - **万能化学式 `vc` 模式**（`ChemFormulaEngine.kt`）：118 种 IUPAC 元素大小写 DP、`vch2so4`→`H₂SO₄`、`vccuso4.5h2o`→`CuSO₄·5H₂O`、`vcso42-`→`SO₄²⁻`、`vco2^-`→`O₂⁻`、`vco^2-`→`O²⁻`、`vc^14c`→`¹⁴C`、整条方程式 `vc2h2+o2->2h2o`→`2H₂ + O₂ ⟶ 2H₂O`；兼容双拼纯字母化学式、英文预测模式、大小写 `vC`、符号/123 不打断；软键盘进入 `vc` 自动弹出 `+ - ^ ( ) ⟶ ⇌ · 0-9` 快捷运算符条；附带 ~140 个高频化合物拼音直出（如 `liusuan`→`H₂SO₄`）。
  - **V 模式快输（`vy` 颜文字 / `vb` 表情 / `vf` 符号 / `vrq` 日期 / `vsj` 时间）**：任意布局**长按左下角 `符` 键**一键进入，顶部自动弹快捷切换条；`vy`/`vb` 原生支持 14/18/九键多字母序列模糊匹配。
  - **`u` 模式拆字反查**（`RadicalDictIndex.kt`，13.2 万条带调拼音数据）。
- **按需扩展专业词库商店**（`ExtensionDictManager.kt`）：化学、地质、医学、计算机、萌娘百科（动漫/新番/声优）、动漫轻享、游戏+原神/星铁、网络热词、雾凇全学科大词库 + 本地任意 Rime `.dict.yaml` 导入；带并发互斥锁与 `16 万` 词内存上限防 OOM。

### B. 平板与手机双形态软键盘
- **平板全系分体 + 特色双手分体九键**：26 / 18 / 14 键重叠分体 + 双手双份 3×3 九键，单侧宽度 `26%–44%` 无级可调，横竖屏独立配置，支持单手悬浮小键盘。
- **拇指微触控与手势**：
  - 候选栏连续候选流 + 拇指微触控条（边缘滚词、松手发送、最右 `✕` 取消）+ 候选网格全屏展开 `⌄`（v1.6.4 展开按钮出现时自动隐藏「收起」防误触）；
  - 2D 符号微触控板 + 锁定连输 + 面板内 `+ 收藏` + **长按任意符号/颜文字/Emoji 置顶**；
  - 2D 跨行选区（左 `⇧` 拖选 / 分体双空格分工）+ 退格左滑批量预览快删 + 撤销；
  - 拼音气泡点击/滑移编辑光标，进入编辑态自动放大至 `19sp`（平板 `17.5sp`）并高亮边框；
  - 零缝隙多点触控字母区 + 动态触控热区自学习（密码框禁用）；
  - 空格极简 Canvas 图形样式（可切回文字）；
  - 底部快捷垫高条支持高度与两侧避让间隔（`8dp–96dp`，默认 `56dp`）自定义，主键盘/剪贴板/符号面板完全同步。
- **软/硬键盘独立策略与三段式删字修正**：
  - 联想下词与退格行为支持软/硬独立或同步；
  - 退格三选一：「普通删字 / 仅出候选（含 `d`/`zh` 不完全拼写同声母+同音改选与多字切词替换）/ 还原拼音（含单字母误选 `l→乐` 还原声母）」。
- **剪贴板**：先预览再发送、离线分词横滑连选、X/Twitter/B站 追踪参数一键洗链、顶栏短信验证码直提与洗链直贴。

### C. 外接物理键盘体验
- **三种虚拟键盘策略**（默认「智能按需切换」）：手点输入框可弹软键盘，物理键盘敲任意键自动收起切回实体候选条；未授悬浮窗权限时不关闭 IME 窗口，原地收缩为单行内置物理候选条。
- **严格物理键盘检测 + 一键兜底开关**：过滤系统伪键盘/MagicRing 虚拟节点，Android 10+ 校验外部设备与核心键码；「外接键盘」设置提供 **「始终使用软键盘（忽略物理键盘检测）」** 应对魔改 ROM 误判。
- **实体候选条**：`80%–150%` 自由缩放、光标跟随/底栏切换、角落微胶囊抽屉（不重叠）、英文大写锁定清爽显示 `AA`、`Alt+V` 秒搜剪贴板、`Alt+S` 符号面板、`Alt+Q` 队列粘贴、`Ctrl+K` 忘词、`A–Z` 长按 0.4s 自定义符号映射。

### D. 设置中心、备份与稳定性守护
- **6 大板块 + 实时预览 + 30 秒新手演练场**：首页（点哪改哪 + 搜索 + 演练场）、平板软键盘、手机软键盘（26/18/14/9 键布局同步的逐键上滑编辑器、独立上滑/长按开关、底行排布编辑器）、外接键盘、通用设置、词库与备份；三页顶部均带所见即所得实时预览。
- **选择性导出与合并导入**（`ChisaBackupManager.kt`）：7 个独立勾选模块（外观与主题 / 软键盘布局 / 快捷输入与快捷键 / 输入与纠错 / 外接键盘 / 自定义词库 / 符号集·颜文字·置顶），附「仅选快捷输入快捷键 / 仅选符号集与颜文字」一键预设。
- **内置更新检查**（`AppUpdateChecker.kt`）：直连 GitHub Releases，跳转浏览器下载 APK，零新增权限。
- **本地崩溃守护与诊断日志**（`CrashGuard.kt`）：纯本地记录崩溃堆栈至 `last_crash.txt`，15 秒内连续崩溃 ≥ 2 次自动触发安全模式（临时暂停重型扩展词库防死循环砖机）；「通用设置」底部支持一键「复制诊断与崩溃日志」。

---

## 3. 代码结构速查

| 目录 / 文件 | 职责 |
| :--- | :--- |
| `app/src/main/java/com/padkeyext/PadKeyExtApp.kt` | Application 入口，安装 `CrashGuard` 与初始化 `AppPrefs` |
| `app/src/main/java/com/padkeyext/ime/PadKeyImeService.kt` | IME 核心服务：`InputMethodService` 生命周期、组合输入与候选/删字修正编排、窗口与浮动候选条联动（拆分后约 1.5k 行） |
| `app/src/main/java/com/padkeyext/ime/ImeClipboardController.kt` | 内部控制器（`internal class`）：剪贴板状态、读写与批量操作、剪贴板编辑 |
| `app/src/main/java/com/padkeyext/ime/ImeHardwareKeyboardRouter.kt` | 内部控制器（`internal class`）：物理键盘检测、按键路由、长按与标点映射 |
| `app/src/main/java/com/padkeyext/ime/ImeSoftGestureEditController.kt` | 内部控制器（`internal class`）：软键输入、左滑批量删字、滑移光标、选区与编辑面板、九键逻辑 |
| `app/src/main/java/com/padkeyext/ime/ImeInlineLexiconController.kt` | 内部控制器（`internal class`）：符号使用统计、内联词库、面板与悬浮窗接线、浮动候选条同步 |
| `app/src/main/java/com/padkeyext/ime/ImeSoftKeyboard.kt` | 软键盘编排壳（已拆为 5 文件）：收集切片设置、选择布局并组装 26/18/14/9 键、分体/全宽/悬浮、顶栏与底栏 |
| `app/src/main/java/com/padkeyext/ime/ImeSoftKeyboardCommon.kt` | 键盘公共件：`SoftShiftMode`、公共 CompositionLocal、按键子标签/长按解析、字母键帽与空格图标、闪烁拼音 |
| `app/src/main/java/com/padkeyext/ime/ImeSoftTopBarAndBars.kt` | 顶栏与条带：`SoftTopBar`、候选微触控条、内联词库编辑条、化学式/V 模式快捷条、底栏垫高条、文本编辑面板 |
| `app/src/main/java/com/padkeyext/ime/ImeSoftSplitLayouts.kt` | 分体布局：26/18/14/9 键左右半区与双手分体九键、分体 123 数字/标点半区 |
| `app/src/main/java/com/padkeyext/ime/ImeSoftFullWidthLayouts.kt` | 全宽布局：全宽 26/18/14、九键、手机紧凑 123、数字顶行、自定义底行、候选网格展开 |
| `app/src/main/java/com/padkeyext/ime/ImeCandidateBar.kt` | `ImeUiState`、`ImeRootView`、物理键盘候选条、角落微胶囊与抽屉 |
| `app/src/main/java/com/padkeyext/ime/ImeKeyboardActions.kt` | `@Immutable` IME 回调束（`ImeCandidateActions` / `ImeSoftInputActions` / `ImeLayoutAndPanelActions` / `ImeInlineLexiconActions`）：经 `ImeRootView`（6 参）/ `ImeSoftKeyboard`（5 参）传入键盘子树，减少每帧 lambda 分配 |
| `app/src/main/java/com/padkeyext/ime/SoftHapticFeedback.kt` | 分级震动引擎（见下方第 4 节待合入修复） |
| `app/src/main/java/com/padkeyext/ui/overlay/OverlayPanel.kt` | 剪贴板/符号面板壳：`OverlayPanel(...)` 入口与 `OverlayCallbacks`、顶栏/停靠/悬浮壳、面板尺寸与列数共享计算，订阅 `AppPrefs.overlayPanelSettings` 切片 |
| `app/src/main/java/com/padkeyext/ui/overlay/OverlayClipboardPanel.kt` | 剪贴板面板：列表/预览、分词与洗链（`ClipboardTokenizerSection`）、多选工具栏与撤销 |
| `app/src/main/java/com/padkeyext/ui/overlay/OverlaySymbolPanel.kt` | 符号面板：符号/颜文字/Emoji 网格、分类侧栏、2D 符号触控板、置顶/编辑/快速添加 |
| `app/src/main/java/com/padkeyext/overlay/FloatingImeBarManager.kt` | 3 窗口解耦的 `TYPE_APPLICATION_OVERLAY` 物理键盘浮标/抽屉/候选条管理 |
| `app/src/main/java/com/padkeyext/data/pinyin/` | `PinyinDictIndex`（mmap）、`PinyinBigramIndex`（mmap）、`PinyinSegmenter`（Lattice）、`PinyinFuzzyCorrector`、`PinyinEngine`、`T9PinyinEngine`（9/14/18 键连续锁音节）、`ShuangpinEngine`、`VModeEngine`、`ChemFormulaEngine`、`ExtensionDictManager` |
| `app/src/main/java/com/padkeyext/data/symbol/` | `SymbolRepository`、`SymbolAssetsIndex`、`RadicalDictIndex`、`CustomLexiconStore` |
| `app/src/main/java/com/padkeyext/data/db/ClipboardRepository.kt` | 剪贴板共享仓库：`MAX_NON_PINNED_CLIPS`（非置顶上限）、敏感剪贴检测、安全文本提取、保存/裁剪、过滤排序列表；被 `ImeClipboardController` 与 `KeyInterceptAccessibilityService` 共用 |
| `app/src/main/java/com/padkeyext/data/prefs/` | `ChisaBackupManager`、`AppUpdateChecker`、`CrashGuard`（`AppPrefs` 已拆分，见下） |
| `app/src/main/java/com/padkeyext/data/prefs/AppPrefs.kt` | 单一 `object AppPrefs`：键/默认值、`init`、全部 setter，并提供切片设置 Flow（`softKeyboardSettings` / `overlayPanelSettings` / `keyTouchOffsetJsonFlow`） |
| `app/src/main/java/com/padkeyext/data/prefs/AppPrefsModels.kt` | 枚举与数据类、`PadKeySettings`、`ThemeSettingsSource`、`SoftKeyboardSettingsSlice` / `OverlayPanelSettingsSlice` |
| `app/src/main/java/com/padkeyext/data/prefs/AppPrefsSerialization.kt` | `internal object`：备份导入导出、自定义布局/映射表 JSON 序列化 |
| `app/src/main/java/com/padkeyext/data/prefs/AppPrefsStorage.kt` | `internal object`：从 `SharedPreferences` 还原 `PadKeySettings`（`readSettings`） |
| `app/src/main/java/com/padkeyext/data/prefs/AppPrefsKeys.kt` | `KEY_*` 键名常量（`internal const val`，同包免导入） |
| `app/src/main/java/com/padkeyext/ui/` | `ClipboardEditActivity.kt`、`LauncherIconSwitcher.kt`、`SettingsLexiconSection.kt` 及下述设置分区拆分文件 |
| `app/src/main/java/com/padkeyext/ui/MainActivity.kt` | 设置主壳与 7 个零重叠 `SettingsNav` tab（home/pinyin/keyboard/appearance/hardware/clipboard/lexicon，旧 id `general→pinyin`、`tablet/phone→keyboard` 兼容映射）、页面路由、HOME 仪表盘与诊断日志卡 |
| `app/src/main/java/com/padkeyext/ui/SettingsVisualHub.kt` | 设置首页 Hub：`searchSettingsIndex` 搜索索引与建议查询路由到新 tab ids、`InteractiveKeyboardSettingsMap` 快捷跳转、从 `MainActivity` 迁入的 `SettingsExtDictPacksCard`（Tier-3 说明/本地导入词库计数与清空）与 `SettingsCustomVGroupsCard`、演练场等 HOME 卡 |
| `app/src/main/java/com/padkeyext/ui/SettingsPinyinAndCandidateSection.kt` | 「拼音与候选」tab：拼音方案/双拼/模糊音总开关与 9 对单对 FilterChip/按键自动纠错；候选智能增强（软硬同步/联想/自定义联想规则/人名过滤与自定义人名/中英混输/英文预测/云拼音）；符号·Emoji·化学式联想（含封禁与降权管理）；个人学习记忆（单字调频开关 + 一键清空学习记录） |
| `app/src/main/java/com/padkeyext/ui/SettingsSoftKeyboardSections.kt` | 「软键盘与手势」tab 的 `SettingsSoftKeyboardHubSection` 统一 Hub：竖/横屏独立布局与预览、分体/悬浮/数字行/垫高条/底行管理/逐键上滑/长按延时/大写锁定/退格行为/滑移光标/分体双空格/2D 选区/触感与按场景细分震动/触控护栏与偏移重置 |
| `app/src/main/java/com/padkeyext/ui/SettingsSoftKeyboardHubExtras.kt` | keyboard hub 共享件：`SoftKeyboardHubCard` 卡片外框、`SoftKeyFlickEditorCard` 逐键上滑编辑器、`SoftLayoutJsonShareCard` 布局 JSON 分享、`SoftHapticSceneChips` 按场景触感芯片与 `SoftHapticDiagnosticBlock` 触感诊断 |
| `app/src/main/java/com/padkeyext/ui/SettingsAppearanceSection.kt` | 纯视觉「外观与主题」tab：主题预设、日夜配对、自定义配色与圆角、工具栏顺序、桌面图标、拼音顶行与极简空格图形（布局/符号卡片已迁出） |
| `app/src/main/java/com/padkeyext/ui/SettingsLivePreview.kt` | 设置实时预览：`LiveSoftKeyboardPreview`（26/18/14/9 键、分体、剪贴板/符号/底栏预览）与外观页预览辅助件 |
| `app/src/main/java/com/padkeyext/ui/SettingsGeneralAndHardwareSections.kt` | `SettingsHardwareSection`（物理键盘候选条 + `HardwareCandidateBarLivePreview`）与 `SettingsClipboardAndFormattingSection`（剪贴板与隐私/符号面板微触控/智能标点与排版含数学运算符空格）；旧 `SettingsGeneralSection` 已删除 |
| `app/src/test/java/com/padkeyext/` | `PinyinBenchmarkTest.kt`（100 句语料基准）、`PinyinEngineTest.kt`、`ChemFormulaAndV161Test.kt` 等共 **100 项**单测 |

---

## 4. 已实锤待合入修复（攒到下一版统一发，勿频繁发零碎小版）

1. **vivo X100s Pro（OriginOS 7 / Android 17, SDK 37）按键震动实锤结论**：
   - 经真机实测对照：
     - `HapticFeedbackConstants.KEYBOARD_TAP (3)` → 静默吞掉
     - `HapticFeedbackConstants.VIRTUAL_KEY (1)` → 静默吞掉
     - `Vibrator.vibrate(..., VibrationAttributes.USAGE_TOUCH)` → Android 17 对 `InputMethodService` 静默吞掉
     - **`View.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK (6))` → 唯一 100% 实测能震！**
   - **修复方案**：
     - 彻底移除 `SoftHapticFeedback.kt` 中的 `Vibrator.vibrate()` 分支，三档全部走 `View.performHapticFeedback`；
     - 常规机型：`LIGHT`=`CLOCK_TICK`/`VIRTUAL_KEY`，`STANDARD`=`VIRTUAL_KEY`/`CONTEXT_CLICK`，`STRONG`=`CONTEXT_CLICK`/`LONG_PRESS`；
     - **vivo / iQOO（OriginOS）默认走 `CONTEXT_CLICK` / `LONG_PRESS`**，并在「通用设置 → 按键震动」附一个可选 **「兼容震动通道」开关**，供其他屏蔽 `VIRTUAL_KEY` 的魔改 ROM 手动一键启用。
2. **隐私安全「内部事件环形黑匣子」**：
   - 在 `CrashGuard` 中增加内存中最近 ~80 条关键状态事件环形缓冲（**绝不记录任何用户输入文字**，仅记如 `onStartInput(hasHw=...)`、`onKeyDown(hideSoft, overlay=...)`、`haptic(const=6, ok=true)`），写入「复制诊断与崩溃日志」中，方便秒定位不闪退的兼容问题。

---

## 5. 下一大版本 v1.7.0 规划

1. **离线快速手写**（100% 离线、零 Google 服务依赖，纯 Kotlin 笔画矢量匹配，覆盖 ~6,500 简繁汉字，支持按需下载或轻量内置；生僻字带拼音标注）。
2. **底部长条光标触控**：
   - 在「滑移光标」设置中做成**与主字母区滑移光标可切换的开关/模式**（利用底部垫高条中间空白区域），并在 UI 中**明确注明「主字母区滑移光标与快速手写互斥」**。
3. **`u` 模式拆字反查升级**：
   - 支持**部件模糊拼写**（遵循用户平翘舌/前后鼻音模糊设置）；
   - 支持 **`u<部件>v<读音>` 联合检索**（直接复用 `RadicalDictIndex` 内置 13.2 万条带调拼音数据，如 `umuvlin` 秒筛木字旁读 `lin` 的字）。

---

## 6. 本地构建、测试与发布命令速查

```powershell
# 1. 跑全部单元测试（含 PinyinBenchmarkTest）并构建签名 Release APK
cd C:\Users\kaoruko\.gemini\antigravity\scratch\PadKeyExt
.\gradlew.bat testDebugUnitTest assembleRelease

# 2. 归档 APK 并通过 ADB 安装到用户平板 (a9c5ce15)
Copy-Item app\build\outputs\apk\release\app-release.apk release\ChisaKey-vX.Y.Z-release.apk -Force
& "C:\Users\kaoruko\AppData\Local\Android\Sdk\platform-tools\adb.exe" -s a9c5ce15 install -r release\ChisaKey-vX.Y.Z-release.apk

# 3. 提交、打 Tag、推送并自动发布 GitHub Release（gh 必须走代理 127.0.0.1:7897）
$env:HTTP_PROXY="http://127.0.0.1:7897"
$env:HTTPS_PROXY="http://127.0.0.1:7897"
git add -A
git commit -m "vX.Y.Z: ..."
git tag -f vX.Y.Z
git push origin main
git push origin vX.Y.Z --force
& "C:\Program Files\GitHub CLI\gh.exe" release create vX.Y.Z release\ChisaKey-vX.Y.Z-release.apk -R kujochisaki3378/ChisaKey --title "ChisaKey vX.Y.Z — ..." --notes-file <notes.md> --latest
```
