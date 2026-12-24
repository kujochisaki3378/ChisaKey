# ChisaKey 开发上下文速查（v1.8.1）

> 当前版本：**v1.8.1**（`versionCode = 22`） · 仓库：https://github.com/kujochisaki3378/ChisaKey  
> 架构边界与红线见 [ARCHITECTURE_MAP.md](ARCHITECTURE_MAP.md)，二进制资产清单见 [ASSETS_MANIFEST.md](ASSETS_MANIFEST.md)。

## 1. 项目定位与铁律

- **定位**：安卓平板与手机双形态离线输入法（手持「拇指不离舒适区」，接物理键盘「智能按需不触屏」）。
- **文案铁律**：对外宣传、README、CHANGELOG、Release Notes 统一说 **「特色」**，**不要说「独家」**；沟通简洁直白。
- **体积与资产红线**：正式签名 APK `< 48.0 MB`、随包 `.bin` 总计 `<= 45.5 MB`（`noCompress += "bin"` 保障零 GC `mmap`）；大词库与扩展符号包走按需下载。仅允许 CC-BY-4.0 / MIT 等合规语料，**严禁**将 GPLv3 词库（如 `rime-ice`）打入正式资产。
- **权限与隐私**：仅声明 `INTERNET`（可选云拼音/按需词库/更新检查）、`SYSTEM_ALERT_WINDOW`（可选外接键盘浮标）、`VIBRATE`；`CrashGuard` 诊断黑匣子仅记录状态事件，绝不记录用户输入内容。

## 2. 常用构建、测试与资产校验命令

```powershell
# 全量单测（含架构契约与拼音回归）+ 构建签名 Release APK
.\gradlew.bat testDebugUnitTest assembleRelease

# 离线资产格式 / 版本 / 体积 / APK 非压缩存储校验（更新 .bin 后必跑）
py scripts/verify_assets.py --apk app/build/outputs/apk/release/app-release.apk

# 一键评测与回归套件（资产校验 + 单测 + Benchmark + 竞品对照）
py scripts/run_eval_suite.py --tag dev_check --quick
py scripts/run_eval_suite.py --tag v1.8.1 --with-apk app/build/outputs/apk/release/app-release.apk
```

> 本机 ADB 装机、代理与发版命令已迁至根目录 `LOCAL_DEV.md`（已加入 `.gitignore`，不入库）。

## 3. 真机实测坑（看代码不易察觉）

- **vivo / iQOO（OriginOS 7 / Android 17）按键震动**：实测 `KEYBOARD_TAP (3)`、`VIRTUAL_KEY (1)` 及 `Vibrator.vibrate(..., USAGE_TOUCH)` 在 IME 窗口内会被静默吞掉，**仅 `View.performHapticFeedback(CONTEXT_CLICK (6))` 与 `LONG_PRESS (0)` 稳定触发**。`SoftHapticFeedback` 已全量移除 `Vibrator` 分支，vivo / iQOO 默认走兼容通道（其他 ROM 可在设置手动开启）。
- **魔改 ROM 伪物理键盘误判**：MagicRing / 系统虚拟节点易被误判为外接键盘导致软键盘弹不出；物理键盘检测需过滤虚拟节点并校验外部设备与核心键码，设置页保留「始终使用软键盘」兜底开关。
- **未授悬浮窗权限时的物理键盘候选条**：不可直接关闭 IME 窗口，需原地收缩为单行内置物理候选条。
- **大词典内存与高频触控隔离**：日语 28 万词典必须切日语时懒加载（防低内存机型设置页 OOM）；扩展词库导入须保并发互斥锁与上限防 OOM；高频静默写入的 `keyTouchOffsetJson` 经 `SoftTouchAutoLearnHolder` 隔离，禁止直接驱动 Compose 重组。
- **国内免代理更新检查**：`AppUpdateChecker` 优先走实时镜像，避免 `jsDelivr @main` 缓存滞后导致漏报新版。

## 4. 改哪块看哪几个核心文件

| 改动领域 | 核心文件（相对 `app/src/main/java/com/padkeyext/`） |
| :--- | :--- |
| IME 生命周期 / 会话与硬键盘路由 | `ime/PadKeyImeService.kt`、`ime/ImeSessionController.kt`、`ime/ImeHardwareKeyboardRouter.kt` |
| 软键盘布局 / 手势 / 震动 / 候选条 | `ime/ImeSoftKeyboard.kt`、`ime/ImeSoftFullWidthLayouts.kt`、`ime/ImeSoftSplitLayouts.kt`、`ime/ImeSoftGestureEditController.kt`、`ime/SoftHapticFeedback.kt`、`ime/ImeCandidateBar.kt` |
| 拼音解码 / LM / T9 / 扩展召回 | `data/pinyin/PinyinEngine.kt`、`PinyinLatticeDecoder.kt`、`PinyinCollocationLm.kt`、`PinyinDictIndex.kt`、`T9PinyinEngine.kt`、`PinyinExtraRecall.kt`、`ChemFormulaEngine.kt`、`VModeEngine.kt` |
| 英 / 日 / 符号与拆字 | `data/english/EnglishEngine.kt`、`data/japanese/JapaneseEngine.kt`、`data/symbol/SymbolRepository.kt`、`data/symbol/RadicalDictIndex.kt` |
| 悬浮面板 / 剪贴板与洗链 | `ui/overlay/OverlayPanel.kt`、`OverlayClipboardPanel.kt`、`OverlaySymbolPanel.kt`、`overlay/FloatingImeBarManager.kt`、`data/db/ClipboardRepository.kt` |
| 设置持久化 / 窄 Slice / 备份与诊断 | `data/prefs/AppPrefs.kt`、`AppPrefsModels.kt`、`AppPrefsStorage.kt`、`AppPrefsSerialization.kt`、`ChisaBackupManager.kt`、`CrashGuard.kt` |
| 设置 UI / 实时预览 / 首页搜索 | `ui/MainActivity.kt`、`ui/SettingsVisualHub.kt`、`ui/SettingsPinyinAndCandidateSection.kt`、`ui/SettingsSoftKeyboardSections.kt`、`ui/SettingsLivePreview.kt` |
| 架构红线与契约测试 | `app/src/test/java/com/padkeyext/data/prefs/SettingsAndArchitectureContractTest.kt` |
