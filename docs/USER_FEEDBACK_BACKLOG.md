# ChisaKey 用户反馈问题分析与待办记录（v1.7.2 后）

> 记录时间：2026-12-18  
> 状态：**已定位全部 8 项根因，待排期修复（暂未改动生产代码）**

---

## 总览表

| 编号 | 问题现象 | 优先级 | 根因定位 | 建议归属版本 |
| :---: | :--- | :---: | :--- | :---: |
| **#1** | 剪贴板最新一条删不掉，退出再进又复活 | **P0** | 删 DB 未抑制/清空系统 `primaryClip`，重开面板重新入库 | `v1.7.3` |
| **#6** | 很多 Emoji / 颜文字 / 自定义符号打直出编码不出候选（如 `ye` ✌️、`yezi` 🌱 只出 🥥、`qidai` `*ﾟ∀ﾟ*`） | **P0** | ① 2 字母 Emoji 别名被过滤；② 同音 Emoji 单值覆盖；③ 颜文字未接入常规拼音直出 | `v1.7.3` |
| **#7** | 自定义多行字符画在符号「常用」页显示「常用·1次」而非自定义名称 | **P1** | `getFrequentSymbols` 漏查 `customKaomojis` / `customSymbols` / `customVGroups` | `v1.7.3` |
| **#8** | 撤销/撤回按钮插在最左边，工具栏靠左对齐时顶移按键导致误触 | **P1** | `leadBadges()` 写死在工具栏最左侧，未按对齐方向放空白侧 | `v1.7.3` |
| **#5** | 设置页词库列表靠下项点「改」，需手动滑回顶部才能编辑 | **P1** | 点「改」仅回填顶部卡片，未就地弹窗编辑 | `v1.7.3` |
| **#2** | 多行字符画缺少撤回输出，且编辑框看不到全部内容 | **P1** | ① `onSelectSymbol` 未接入撤回输出；② 编辑框写了 `singleLine = true` / `maxLines = 1` | `v1.7.3` |
| **#4** | 打字界面切到剪贴板/符号界面时，输入法顶部变高一点点 | **P1** | `OverlayPanel` 与 `ImeSoftKeyboard` 各自估算高度存在偏差（123/悬浮/布局间距） | `v1.7.3` |
| **#3** | 符号界面左侧分类栏希望支持自定义排序 | **P2** | `SymbolRepository.categories` 为固定常量列表，未持久化用户排序 | `v1.7.3` / `v1.8.0` |

---

## 逐项根因分析与修复方案

### #1 剪贴板最新一条怎么都删不掉，退出再进又出现（P0）

- **代码定位**：
  - `app/src/main/java/com/padkeyext/ime/ImeClipboardController.kt`：`deleteClipById`（L90-98）、`handleBatchDeleteClips`（L234-245）、`captureLiveClipboardAsync`（L282-310）
  - `app/src/main/java/com/padkeyext/ime/ImeInlineLexiconController.kt`：`openOrSwitchPanel(PanelMode.CLIPBOARD)`（L425-426）
  - `app/src/main/java/com/padkeyext/service/KeyInterceptAccessibilityService.kt`：`deleteClipById`（L508）、`captureLiveClipboardAsync`（L382）
- **根因**：
  - 删除操作仅删除了 Room 数据库记录与内存 `cachedClips`，**系统剪贴板 `ClipboardManager.primaryClip` 中仍保留着这条最新文本**。
  - 每次重新打开剪贴板面板，`openOrSwitchPanel(PanelMode.CLIPBOARD)` 会调用 `captureLiveClipboardAsync(refreshUiIfClipboardOpen = true)`，再次读取系统 `primaryClip` 并将其作为“新剪贴板内容”重新写入数据库，导致刚删掉的最新一条无限复活。
- **修复方案**：
  1. 在 `ImeClipboardController`（以及无障碍服务同步逻辑）记录 `suppressedSystemClipText`：删除记录时若被删文本等于当前系统 `primaryClip` 文本，则记录抑制标记，并在 API 28+ 上 `runCatching { clipboardManager.clearPrimaryClip() }`（同时打上 `lastInternalClipWriteAtMs` 防监听回环）。
  2. `captureLiveClipboardAsync` 读到 `liveText == suppressedSystemClipText` 时直接跳过入库；仅当 `OnPrimaryClipChangedListener` 收到**新的、不同的剪贴板文本**时才清空 `suppressedSystemClipText`。

---

### #2 多行字符画需要撤回输出，且编辑时看不到全部（P1）

- **代码定位**：
  - 撤回缺失：`app/src/main/java/com/padkeyext/ime/ImeInlineLexiconController.kt`：`onSelectSymbol`（L85-99）与 `handlePanelKeyDown`（L379-383）
  - 单行截断：
    - `app/src/main/java/com/padkeyext/ui/SettingsLexiconSection.kt`：L484（`OutlinedTextField` 的 `singleLine = true`）
    - `app/src/main/java/com/padkeyext/ui/SettingsVisualHub.kt`：L790（`SettingsCustomVGroupsCard` 的 `itemContent` 为 `singleLine = true`）
    - `app/src/main/java/com/padkeyext/ime/ImeSoftTopBarAndBars.kt`：`InlineLexiconEditorBar` 的 `FieldBox`（L136 `height(34.dp)`、L172 `maxLines = 1, softWrap = false`）
- **根因**：
  - 符号面板输出字符画走 `commitDirectSymbolOrPair(symbol)`，从未注册进可撤回输出栈（目前只有剪贴板粘贴调用了 `markClipboardPasteUndoable`）。
  - 设置页本体输入框、自定义 V 模式输入框、键盘内联编辑栏全部强制单行，多行字符画无法完整查看和修改。
- **修复方案**：
  1. 符号面板 / 候选栏上屏**多行文本或长度 ≥ 4 的颜文字/字符画**时，复用现有安全后缀校验撤回机制（`markClipboardPasteUndoable` 泛化为「撤回上次输出」），支持一键撤回整块字符画。
  2. 设置页编辑弹窗与自定义 V 模式内容框改为多行输入框（`singleLine = false, minLines = 2, maxLines = 10`，可选等宽字体）；键盘内联编辑栏在 `BODY` 包含换行时自动撑高为多行可滚动预览。

---

### #3 符号界面左侧分类栏支持自定义排序（P2）

- **代码定位**：
  - `app/src/main/java/com/padkeyext/data/symbol/SymbolRepository.kt`：L18-33（`CAT_FREQUENT..CAT_CUSTOM` 与固定列表 `categories`）
  - `app/src/main/java/com/padkeyext/ui/overlay/OverlaySymbolPanel.kt`：左侧分类栏渲染
  - `app/src/main/java/com/padkeyext/ime/ImeInlineLexiconController.kt`：L363-369（`Tab` 切换分类）
- **根因**：分类展示顺序硬编码绑定到常量索引 `0..11`，未提供可持久化的顺序列表。
- **修复方案**：
  1. 在 `AppPrefs` 增加 `symbolCategoryOrder: List<Int>`（存储 `CAT_*` ID 序列，默认 `0..11`，带自动补齐未知/新增分类的 `normalize` 逻辑，纳入整机 JSON 备份）。
  2. 在「剪贴板与排版 → 符号面板」设置中提供「符号分类排序」（上移 / 下移 / 一键恢复默认），并同步作用于软键盘符号面板、悬浮符号面板和外接键盘 `Tab` 切页顺序。

---

### #4 打字界面切到剪贴板/符号界面时，输入法最上面会变高一点点（P1）

- **代码定位**：
  - `app/src/main/java/com/padkeyext/ime/ImeCandidateBar.kt`：L412-446（`OverlayPanel` 与 `ImeSoftKeyboard` 切换宿主）
  - `app/src/main/java/com/padkeyext/ui/overlay/OverlayPanel.kt`：L155-188（手写估算 `gridAreaHeight`）
  - `app/src/main/java/com/padkeyext/ime/ImeSoftKeyboard.kt`：L263-279、L728-743、L1622
  - `app/src/main/java/com/padkeyext/ime/ImeSoftFullWidthLayouts.kt`：L818（14/18 键 `6.dp`）、L997（T9 `4.dp`）
- **根因**：
  - `OverlayPanel(isDockedSoftKeyboard = true)` 通过复制一套估算公式去“猜” `ImeSoftKeyboard` 的高度，在多类场景下会产生偏差：
    - `OverlayPanel` 未感知 `is123Page`、`inputLanguage` 与 `isFloating`，在 123 页或悬浮态切面板时会多算数字行高度或使用非悬浮键高；
    - 不同布局（26 键 / 14 键 / 18 键 / 九键）内部行间距略有差异（`4dp` / `5dp` / `6dp`），导致估算值与主键盘实测高度差几 dp。
- **修复方案**：
  - 在 `ImeCandidateBar.kt` 宿主层通过 `onSizeChanged` 实时记录 `ImeSoftKeyboard` 的**实测像素高度**（按当前屏幕方向/布局状态缓存），切换到停靠态 `OverlayPanel` 时直接锁死为该精确高度，从架构上保证主键盘 ↔ 剪贴板 ↔ 符号面板切换 **0 px 高度跳变**。

---

### #5 设置页「词库与备份」靠下词条点「改」要滑回顶部才能修改（P1，对应用户截图 1）

- **代码定位**：
  - `app/src/main/java/com/padkeyext/ui/SettingsLexiconSection.kt`：L429-563（顶部编辑卡片）、L596-743（列表项 `onEdit` 回调）
- **根因**：
  - 列表项点击「改」仅将值赋给顶部的 `codeInput` / `valueInput` / `nameInput`，既不弹窗也不滚回顶部；列表滚动靠下时（如颜文字/Emoji 长列表）用户点完「改」毫无视觉反馈，必须手动滑回最上面修改。
- **修复方案**：
  - 点击列表项「改」直接弹出 **就地编辑 `AlertDialog`**（支持多行本体、触发词、备注，保存后原位刷新不丢失滚动位置）；顶部卡片保留「快速新增」功能。

---

### #6 很多符号（Emoji、颜文字、自定义等）打直出编码时不出现在候选中（P0）

- **代码定位 & 资产实测**：
  - `app/src/main/java/com/padkeyext/data/symbol/SymbolAssetsIndex.kt`：L45、L186-203（`pinyinToEmojiMap` 构建）、L233-239（`matchEmojiForPinyin`）
  - `app/src/main/java/com/padkeyext/data/pinyin/PinyinEngine.kt`：L1633-1699（直出符号与拼音 Emoji 注入）
  - 实测 `app/src/main/assets/emoji_dict.bin` 与 `kaomoji_dict.bin`：
    - `ye`：在 `emoji_dict.bin` 第 182 行存在 `✌️`（`['ye', 'shengli', ...]`），但因 `SymbolAssetsIndex.kt:189` 要求 `alias.length >= 3 || alias in setOf("ok","ku","nu","tu","yu")`，**2 字母 `ye` 被直接过滤**，从未进入索引。
    - `yezi`：在 `emoji_dict.bin` 同时命中第 702 行 `🍃`（`风吹叶落`）与第 725 行 `🥥`（`椰子`）；由于 `pinyinToEmojiMap` 是**单值 `Map<String, SymbolEntry>`**，主别名 `yezi` 先被 `🥥` 占坑，`🍃` 直接被丢弃（且缺少 `🌱` 的 `yezi` 别名）。
    - `qidai`：在 `kaomoji_dict.bin` 第 28 行存在 `(*ﾟ∀ﾟ*)`、第 71 行存在 `(oﾟωﾟo)`；但 **`PinyinEngine.kt` 常规拼音链路完全没有查询颜文字（内置与自定义均未接入）**，仅在 `vy` 模式下可查，直接打 `qidai` 永远不会出现。
- **修复方案**：
  1. `SymbolAssetsIndex.pinyinToEmojiMap` 升级为**多值映射 `Map<String, List<SymbolEntry>>`**（同拼音按主别名/精选/频次排序，允许返回最多 2–3 个高相关 Emoji，例如 `yezi` 同时提供 `🥥` 与 `🍃`），并补充常用 2 字母主别名白名单（如 `ye → ✌️`、`ai`、`ha` 等，结合现有“绝不抢占首位”门控确保不影响正常中文 Top-1）。
  2. 在 `PinyinEngine` 第 9 步补充 **常规拼音直出颜文字**（优先匹配 `CustomLexiconStore.customKaomojis`，再查内置 `kaomoji_dict.bin`），严格服从「符号联想分组白名单（`CAT_KAOMOJI`）」、屏蔽/降权与防抢占首位规则。
  3. 核查 `SymbolRepository.matchDirectSymbols`，确保用户自定义直出符号（`CustomLexiconStore.customSymbols`）始终优先于内置符号排入候选中，不被 `take(2)` 截断。

---

### #7 自定义多行字符画在符号「常用」界面显示「常用·1次」，而不是自定义名称（P1）

- **代码定位**：
  - `app/src/main/java/com/padkeyext/data/symbol/SymbolRepository.kt`：L740-770（`getFrequentSymbols`）
  - `app/src/main/java/com/padkeyext/data/symbol/SymbolAssetsIndex.kt`：L226-231（`lookupBySymbol`）
- **根因**：
  - `getFrequentSymbols` 回查符号名称时只查了内置 `bySymbolMap` 和 `SymbolAssetsIndex.lookupBySymbol`（后者仅查 `customEmojis` + 内置 Emoji/颜文字），**漏查了 `CustomLexiconStore.customKaomojis`、`customSymbols`、`customVGroups`**，导致所有自定义颜文字/多行字符画/自定义 V 分组条目的名称回退为 `"常用·${usage.useCount}次"`（或置顶时的 `"置顶"`）。
- **修复方案**：
  - 在 `CustomLexiconStore` 增加 `lookupCustomEntryBySymbol(symbol: String): SymbolEntry?`（按 `customVGroups` → `customKaomojis` → `customEmojis` → `customSymbols` 顺序查找），在 `SymbolRepository.getFrequentSymbols` 的「置顶」与「常用」两处均优先调用。

---

### #8 撤销/撤回按钮总在最左边，工具栏靠左对齐时顶移按键导致误触（P1）

- **代码定位**：
  - `app/src/main/java/com/padkeyext/ime/ImeSoftTopBarAndBars.kt`：L1539-1675（`leadBadges` 始终插在 `orderedVisible` 之前）
- **根因**：
  - `↶ 撤销`、`↶ 撤回粘贴` 与最近剪贴板胶囊统一由 `leadBadges()` 渲染在工具栏最左侧；当用户将工具栏设为「靠左对齐（`softToolbarAlign == 0`）」时，一旦出现撤销按钮，所有固定工具栏按钮会整体右移，极易按肌肉记忆误触。
- **修复方案**：
  - 按 `softToolbarAlign` 将动态临时徽标放到**空白反侧**，保证固定工具栏按钮坐标零漂移：
    - **靠左（`0`）**：固定按钮居左不变，`leadBadges` 放在右侧（固定按钮之后 / 靠右贴近「收起」）；
    - **靠右（`1`）**：固定按钮居右不变，`leadBadges` 放在左侧空白处；
    - **分体两侧（`2`）**：`leadBadges` 放在中间空白区（不挤左右拇指区）；
    - **居中（`3`）**：放在右端收起按钮旁或独立不推挤区域。

---

## 第二批追加需求（2026-12-19：英文输入深度优化 + 设置页精简重构）

### A. 英文输入全面优化（源码已审计）
1. **软键盘英文智能空格 & 标点回吞空格**：选词/空格提交自动补尾随空格；后续输入 `,` `.` `!` `?` `:` `;` `)` 时自动吞掉多余前导空格（可开关）。
2. **高置信度自动纠错 & 孤立 `i → I` 置顶 + 退格一键撤回原文**：解决 `EnglishEngine.kt:90` 永远让错拼原文占 Top-1 导致空格上屏错词的问题。
3. **英文常用缩写自动补撇号**：内置 `dont → don't`、`im → I'm`、`cant → can't`、`didnt → didn't`、`youre → you're`、`thats → that's` 等 ~60 条高频缩写映射，跟随大小写模板。
4. **句首自动大写 & 双击空格变 `. `**：英文模式句首自动单次 Shift；双击空格自动转为 `. `（均独立可开关）。
5. **英文键盘上滑符号补齐 `'` 撇号**：修复 `ImeSoftKeyboardCommon.kt:116` 中英文 `abcR2` 的 `H`/`J` 键两个都是 `"`、完全缺失 `'`（单引号/撇号）的问题（改为 `H → '`、`J → "`）。
6. **`@` 后自动联想邮箱后缀**：中/英文输入状态下允许 `@` 保留在编码串中并实时联想常见邮箱后缀（`@qq.com` / `@gmail.com` / `@163.com` / `@outlook.com` / `@icloud.com` / `@foxmail.com` / `@126.com` / `@hotmail.com` / `@proton.me` 等，支持 `@g` 前缀过滤）。
7. **英文模式长按「符」键支持 V 模式**：解开 `SoftCustomBottomRow` 及分体底行中 `inputLanguage == CHINESE` 的限制；通过**显式长按「符」进入 V 模式标记**，既不干扰英文正常打 `very`/`video`，又能直接用 `vy`/`vb`/`vc`/`vf`/自定义 V 分组。
8. **英文个人词频学习 & 下词预测 + 英文回归测试集**：复用 `user_words` / `user_bigrams` 记录英文常用词与搭配，并补轻量高频英文 Bigram 种子与 JVM 回归单测。

### B. 设置页精简、条件显隐与架构拆分
1. **消除方向文案歧义**：`SettingsSoftKeyboardSections.kt` 中「手机竖屏 / 平板横屏」统一改为 **「竖屏 / 横屏」**（预览标题同步改为「竖屏键盘实时预览 / 横屏键盘实时预览」）。
2. **条件显隐（不适用就自动收起）**：
   - `14 / 18 键左侧快捷符号栏`：仅选中 14 键或 18 键时显示，且**同步绘制到上方实时预览中**；
   - `悬浮宽度 / 不透明度`：仅开启「单手悬浮小键盘」时展开；
   - `123 九宫格放左侧`：仅宽屏（平板）或当前编辑「横屏」时显示（窄屏手机竖屏用的是紧凑 123，无左右九宫格切换）；
   - `候选栏微触控选词条`：仅当前方向开启「分体」或宽屏/横屏时显示；
   - `顶部独立数字行`：九键下自动隐藏；`底行按键排布`：分体下自动隐藏。
3. **拆分为「软键盘布局」与「按键与手势」两个独立设置栏（8 栏黄金长度）**：
   - `拼音与候选`（含中/英文输入引擎、纠错、联想、符号/Emoji/颜文分组白名单、学习记忆）
   - `软键盘布局`（纯空间与键位：竖/横屏实时预览、布局、分体、数字行、垫高条、底行、14/18 符号栏、逐键上滑、布局 JSON）
   - `按键与手势`（纯交互手感：上滑、长按行为/延时、大写锁定、退格行为、滑移光标、2D 选区、分级震动、触控纠偏）
4. **「词库与备份」扩展词库默认折叠展开**：`SettingsExtDictPacksCard` 默认收起为单行摘要卡片（展示已加载词数 + 导入本地词库按钮 + 「展开词库商店 ▾」），不再占满首屏。

