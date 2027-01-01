# ChisaKey 架构速览图（开发者 / AI 接手指南）

> 目标：让你在 3 分钟内掌握各目录职责、核心数据流，以及“改一处不炸全局”的模块化边界。

---

## 1. 模块地图（`app/src/main/java/com/padkeyext/`）

| 包路径 | 核心职责 | 关键入口文件 |
|---|---|---|
| `ime/` | 输入法服务、纯 Kotlin 会话控制器、软硬键盘路由、候选中栏、Compose 软键盘与手势 | `PadKeyImeService.kt`、`ImeHostBridge.kt`、`ImeSessionController.kt`、`ImeSessionHelpers.kt`、`ImeHardwareKeyboardRouter.kt`、`ImeSoftGestureEditController.kt`、`ImeCandidateBar.kt`、`ImeSoftKeyboard.kt`、`ImeSoftBodySections.kt`、`ImeSoftPinnedPinyinRow.kt`、`SoftTouchAutoLearnHolder.kt`、`ImeSoftFullWidthLayouts.kt`、`ImeSoftSplitLayouts.kt`、`ImeSoftSplitCompactLayouts.kt`、`ImeSoftSplitT9AndNumLayouts.kt`、`ImeSoftTopBarAndBars.kt`、`ImeSoftCandidateMicroTrackpad.kt`、`ImeSoftAuxiliaryBars.kt`、`ImeSoftKeyboardCommon.kt` |
| `data/pinyin/` | 中文全拼/双拼/T9/14/18 键、Lattice 句解码、Collocation LM、离线 OpenCC 繁简转换、剪贴板瞬时借词、云拼音、词库纪元失效、辅助召回、化学式、V 模式、预编辑缓冲、扩展词库 | `PinyinEngine.kt`（主编排门面）、`PinyinLatticeDecoder.kt`（DAG + Beam 解码）、`PinyinCollocationLm.kt`（`CKBF v1` Binary Fuse 16 mmap + 外挂 `.gram`）、`ChineseScriptConverter.kt`（OpenCC 离线简繁转换）、`ClipboardTransientLexicon.kt`（剪贴板瞬时借词）、`CloudPinyinClient.kt`（百度/Google 双源云拼音）、`PinyinLexiconEpoch.kt`（缓存单调纪元）、`PinyinDisplayFormatter.kt`（分词显示与光标映射）、`PinyinExtraRecall.kt`（部首/网址/双语/符号/化学式/Emoji/颜文）、`PinyinContextPredictor.kt`（删后纠错与下一词预测）、`PinyinDictIndex.kt`、`PinyinBigramIndex.kt`、`PinyinSegmenter.kt`、`PinyinFuzzyCorrector.kt`、`ShuangpinEngine.kt`、`T9PinyinEngine.kt`、`ChemFormulaEngine.kt`、`VModeEngine.kt`、`PreEditBuffer.kt`、`ExtensionDictManager.kt`、`ExtensionDictCatalog.kt`（锁定 SHA-256 扩展源）、`ExtensionDictCkedCodec.kt`（`CKED v1` mmap）、`ExternalGramManager.kt` |
| `data/english/` | 英文词库索引、Bigram 下一词预测、拼写纠错、缩写补全、邮箱联想与大小写 | `EnglishEngine.kt`、`EnglishDictIndex.kt`、`EnglishBigramIndex.kt` |
| `data/japanese/` | 日文罗马音转换、POS 连接代价与 `CKJD v1` 本地 mmap 词典查询（按需懒加载） | `JapaneseEngine.kt`、`JapaneseDictIndex.kt`、`JapaneseDictCkjdCodec.kt`、`RomajiConverter.kt` |
| `data/symbol/` | 内置符号/Emoji/颜文字、按需符号扩展包、`CKRD v1` 本地 mmap 拆字索引、自定义词条与 V 分组存储 | `SymbolRepository.kt`、`SymbolAssetsIndex.kt`、`SymbolPackManager.kt`、`CustomLexiconStore.kt`、`RadicalDictIndex.kt`、`RadicalDictCkrdCodec.kt` |
| `data/prefs/` | 配置模型、SharedPreferences 读写、按域委托、窄 Slice 派发、整机备份、ECDSA 更新验签与免代理镜像路由 | `AppPrefs.kt`（薄门面委托）、`AppPrefsCoreStore`（`AppPrefsStoreAccess.kt`）、`AppPrefsPinyin.kt`、`AppPrefsLayout.kt`、`AppPrefsInteraction.kt`、`AppPrefsTheme.kt`、`AppPrefsSymbols.kt`、`AppPrefsKeys.kt`、`AppPrefsModels.kt`、`AppPrefsStorage.kt`、`AppPrefsSerialization.kt`、`AppPrefsProfileCodec.kt`、`ChisaBackupManager.kt`、`AppUpdateChecker.kt`（ECDSA P-256 验签）、`GithubMirrorRouter.kt`（HTTPS 镜像路由）、`CrashGuard.kt`、`DeviceRomCompat.kt` |
| `data/sync/` | 可选 WebDAV 多设备云同步（BYOS）、`CKSY` E2EE 端到端加密、CRDT 合并、删除墓碑、AndroidKeyStore 凭证库与本地回滚快照 | `CloudSyncManager.kt`、`SyncCoordinator.kt`、`SyncPayloadCodec.kt`（`CKSY` PBKDF2 + AES-256-GCM）、`SyncMergeEngine.kt`、`SyncCredentialStore.kt`、`WebDavSyncTransport.kt`、`SyncRollbackStore.kt`、`SyncLocalStorageBridge.kt`、`SyncModels.kt` |
| `data/db/` | Room 本地数据库（剪贴板历史、用户词/学习词、二元习惯、符号频次） | `AppDatabase.kt`、`ClipboardRepository.kt`、`*Dao.kt`、`*Entity.kt` |
| `ui/` | 设置 App 主壳（9 Tab）与预览/编辑页面 | `MainActivity.kt`、`SettingsHomeAndLexiconPages.kt`、`SettingsPinyinAndCandidateSection.kt`、`SettingsSoftKeyboardSections.kt`、`SettingsSymbolsSection.kt`、`SettingsAppearanceSection.kt`、`SettingsGeneralAndHardwareSections.kt`、`SettingsLexiconSection.kt`、`SettingsVisualHub.kt`、`SettingsLivePreview.kt` |
| `ui/overlay/` | 剪贴板与符号面板悬浮 UI | `OverlayPanel.kt`、`OverlaySymbolPanel.kt`、`OverlaySymbolTrackpad.kt`、`OverlayClipboardPanel.kt` |
| `overlay/` | 悬浮窗定位、候选条跟随窗口生命周期管理 | `OverlayWindowManager.kt`、`FloatingImeBarManager.kt`、`CandidatePositionCalculator.kt` |
| `data/input/` | 智能标点、洗链、括号回中、光标位置映射、动态键位热区模型 | `SmartInputHelper.kt`、`DynamicKeyHitModel.kt` |

---

## 2. 核心数据流

```text
触屏按键 / 物理键盘 KeyEvent
        │
        ▼
ImeSoftGestureEditController / ImeHardwareKeyboardRouter
        │
        ▼
PadKeyImeService（Android 服务壳，实现 ImeHostBridge）
        │
        ▼
ImeSessionController（纯 Kotlin 会话编排：PreEditBuffer + 模式路由 + 学习/删后纠错，支持 JVM 端到端单测）
        │
        ├── 中文全拼/双拼 → PinyinEngine.queryAll()
        ├── T9 / 14键 / 18键 → T9PinyinEngine.queryForLayout()
        ├── 英文 → EnglishEngine.queryAll()
        └── 日文 → JapaneseEngine
        │
        ▼
_uiState: MutableStateFlow<ImeUiState>
        │
        ├── Compose 软键盘（ImeSoftKeyboard，仅订阅 SoftKeyboardSettingsSlice）
        ├── 候选条 / 浮标（ImeCandidateBar，仅订阅 CandidateBarSettingsSlice）
        └── 悬浮符号/剪贴板（OverlayPanel，仅订阅 OverlayPanelSettingsSlice）
```

> 关键隔离：高频静默写入的 `keyTouchOffsetJson` 不参与 Compose 渲染（`SoftTouchAutoLearnHolder` 通过 `AtomicReference` + `LaunchedEffect` 同步），绝不会在每打完一个词时拉起整盘重组。

---

## 3. 模块化红线（由自动化契约测试守卫）

自动化测试文件：[SettingsAndArchitectureContractTest.kt](../app/src/test/java/com/padkeyext/data/prefs/SettingsAndArchitectureContractTest.kt)

1. **窄 Slice 订阅红线**：`ime/` 与 `ui/overlay/` 中禁止直接调用 `AppPrefs.settings.collectAsState()` 或 `AppPrefs.keyTouchOffsetJsonFlow.collectAsState()`。
   - 软键盘需要新配置 → 加进 `SoftKeyboardSettingsSlice`
   - 悬浮符号/剪贴板需要新配置 → 加进 `OverlayPanelSettingsSlice`
   - 候选条/浮标需要新配置 → 加进 `CandidateBarSettingsSlice`
2. **设置序列化全覆盖红线**：`PadKeySettings` 中除显式声明的 `ephemeralRuntimeFields`（窗口坐标、同步时间戳等）外，所有字段都必须出现在 `AppPrefsSerialization.exportSettingsJson` 和 `importSettingsJson` 中。
3. **横竖屏配置单一数据源**：UI 与预览统一读 `settings.softProfile(isLandscape)` / `settings.effective*(isLandscape)`；`PadKeySettings`、`SoftKeyboardSettingsSlice` 与 `OverlayPanelSettingsSlice` 已彻底移除 13 个历史兼容影子字段，旧版 SharedPreferences / 备份 JSON 键名仅在 `AppPrefsStorage.readSettings` 与 `AppPrefsProfileCodec` 向下兼容迁移读取（由 `slicesContainNoDeadLegacyShadowFields` 与 `legacySharedPrefsAndBackupKeysMigrateIntoOrientationProfiles` 守卫）。
4. **不要在 `@Composable` 正文直接读 `StateFlow.value`**：会导致 Compose Lint `StateFlowValueCalledInComposition` 报错；请用 `collectAsState()`（窄 Slice）或 `LaunchedEffect(Unit) { flow.collect { ... } }`。
5. **保持模块门面稳定**：`PinyinEngine` 对 `PinyinDisplayFormatter`、`PinyinExtraRecall`、`PinyinLatticeDecoder`、`PinyinContextPredictor` 保持薄门面转发，由 `pinyinModularFacadesMatchExtractedModules` 守卫。
6. **单向分层红线**：`data/` 下任何文件不得反向依赖 `ime/` 或 `ui/`，由 `dataLayerNeverDependsOnImeOrUi` 守卫（纯数学模型 `DynamicKeyHitModel` 已迁入 `data/input/`）。
7. **单文件行数上限红线**：新增及已拆分文件严格 `<= 900` 行，历史大文件登记在只减不增的 `legacyCeilings` 清单中，由 `refactoredFilesRespectLineCeiling` 守卫（当前遗留 18 个）。
8. **词库缓存显式纪元**：所有词库、二元、LM 与热词重载/变更必须递增 `PinyinLexiconEpoch`，解码器前缀缓存键读取该纪元自动失效。

---

## 4. 高频操作检查清单

### 新增 / 删除一个设置项
1. `AppPrefsKeys.kt`：添加 / 移除 `KEY_*`
2. `AppPrefsModels.kt`：更新 `PadKeySettings`（若 IME/Overlay 需要，同步更新对应窄 Slice）
3. `AppPrefsStorage.kt`：`readSettings` 读取并做默认值/区间 clamp
4. `AppPrefs*.kt`：在对应域模块（Pinyin/Layout/Interaction/Theme/Symbols）新增 setter（必须走 `store.persistAndUpdate` 或 `store.updateSettings`，确保派生 Slice 同步），并在 `AppPrefs.kt` 通过接口委托自动暴露
5. `AppPrefsSerialization.kt`：同时补全 `exportSettingsJson` + `importSettingsJson`（含 `prefs?.edit()` 落盘）
6. `ui/Settings*.kt` & `SettingsVisualHub.kt`：只放**一个**主入口，避免多 Tab 重复；同步更新搜索索引 `SETTINGS_SEARCH_INDEX`
7. 运行 `SettingsAndArchitectureContractTest` 确认序列化与窄 Slice 未漏

### 新增 / 删除一类候选召回（如符号、Emoji、化学式、新领域词）
1. 在 `data/` 对应子模块内完成纯 Kotlin 索引与匹配，并在 `PinyinExtraRecall.kt` 统一挂载（避免往 `PinyinEngine.kt` 堆实现细节）
2. 遵循白名单 / 开关与排序守卫：不要抢占正常中文词 Top-1
3. 补 JVM 单测与 Benchmark 回归（`benchmark/datasets/b0_regress.jsonl` 与 `benchmark/datasets/english/`）

### 新增一个悬浮面板或设置卡片
1. 悬浮面板放 `ui/overlay/`，只消费 `OverlayPanelSettingsSlice` 与回调接口
2. 设置卡片遵循“单一职责 + 条件显隐 + 默认折叠大列表”，不直接跨 Tab 读写另一套影子状态
