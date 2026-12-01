<div align="center">

![ChisaKey Banner](docs/images/banner.png)

# ChisaKey

**为安卓平板而生的双形态纯离线输入法：手持时「拇指不离舒适区」，接键盘时「全程不触屏」**

[![Version](https://img.shields.io/badge/version-v1.3.2-F29BB3?style=flat-square)](CHANGELOG.md)
[![APK Size](https://img.shields.io/badge/APK-7.81%20MB-3E313B?style=flat-square)](../../releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--34)-E26D8A?style=flat-square)](#安装与上手)
[![Offline](https://img.shields.io/badge/Privacy-100%25%20纯离线%20·%20零网络权限-281F26?style=flat-square)](#隐私与零权限)
[![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)](LICENSE)

[✋ 平板拇指零位移](#-1-平板触控拇指不离舒适区) · [⌨️ 实体键盘不触屏](#-2-实体键盘全程不触屏) · [📚 客制化词库](#-3-客制化词库纯离线可驯服大脑) · [🎨 客制化界面](#-4-客制化界面吸顶实时皮肤工坊) · [📥 下载安装](#-安装与上手)

</div>

---

## 💡 为什么需要 ChisaKey？

在安卓平板上，主流手机输入法有两个绕不开的硬伤：
1. **横屏双手握持时，大拇指满屏乱飞**：选候选词要往中间戳、找标点符号要满屏点、选一段文字要抬手戳正文。
2. **接上磁吸/蓝牙键盘时，依然被迫频繁触屏**：动不动弹半屏软键盘挡视野，翻剪贴板、插希腊字母/上下标、删错词全得抬手戳屏幕。

**ChisaKey** 把安装包压到 **7.81 MB 且零网络权限**，围绕 **4 个真正击中痛点的核心特性** 打造：

![为什么安卓平板需要 ChisaKey](docs/images/comparison_card.png)

---

## ✋ 1. 平板触控：「拇指不离舒适区」

> **核心理念：双手自然握持屏幕两侧，选词、符号、跨行选字与批量删除，全程不碰中间区。**

![平板触控拇指不离舒适区动图演示](docs/images/demo_thumb_zero_reach.gif)

| 痛点 | ChisaKey 独创解决方案 |
| :--- | :--- |
| **横屏选词要伸大拇指够中间** | **连续候选流 + 候选词微触控区**：取消机械翻页，大拇指在右手（或左手）舒适热区内横滑即可连续控选整条候选流，边缘平滑滚词、松手即发送、滑到最右 `取消` 撤回；宽度 `104–260dp` 可调。 |
| **大屏找符号/颜文字满屏戳** | **2D 符号拇指微触控区 + 锁定连输**：侧边一寸小框实时二维映射满屏符号网格，支持**「松手即发 / 点按确认」**双模式、**「分类栏与微触控同侧并排」**或左右分置，开**「锁定连输」**可连续打多个符号不退回键盘。 |
| **修改/复制长文总要抬手戳屏幕** | **双方案 2D 跨行批量选区 + 左滑批量快删**：支持**方案 C**（左手按住 `⇧` + 右手二维滑动跨行选字）与**方案 D**（分体双空格分别管光标与选区），松手直接出 `复制 / 剪切 / 删除 / 全选`；删除键左滑逐段高亮快删并支持撤销。 |
| **剪贴板一碰就误发半截长文** | **停靠剪贴板 · 先预览再发送**：左侧点选、右侧全文滚动预览、再点才发送；内置链接净化**「清洗发」**去除追踪参数与刚复制顶栏一次性提示。 |

<details>
<summary>📷 查看高清静态细节图（分体键盘 & 符号/剪贴板）</summary>

![平板分体触控细节](docs/images/showcase_split_keyboard.png)
![符号微触控与先预览再发送剪贴板](docs/images/showcase_symbol_clipboard.png)

</details>

---

## ⌨️ 2. 实体键盘：「全程不触屏」

> **核心理念：接上蓝牙/磁吸键盘后，像 PC 桌面一样手不离键，绝不弹半屏软键盘。**

![外接实体键盘全程不触屏动图演示](docs/images/demo_keyboard_no_touch.gif)

| 痛点 | ChisaKey 独创解决方案 |
| :--- | :--- |
| **弹软键盘挡视野 / 没开悬浮窗挡输入框** | **光标跟随悬浮条 + 角落隐身微胶囊**：授权悬浮窗时以极简浮条紧随光标并带 `CapsLock ⇪` 微胶囊；未开悬浮窗时内嵌长条自动上报高度、**绝不遮挡输入框**。 |
| **翻剪贴板 / 插符号必须抬手戳屏幕** | **纯键盘浮窗（`Alt+V` / `Alt+S`）**：打字秒搜、方向键与数字键选条、`Shift+Enter` 一键清洗链接参数粘贴，还支持 **`Alt+Q` 顺序队列逐条粘贴**。 |
| **记理工笔记/写公式切来切去** | **学术直输 + `A–Z` 长按 0.4s 全自定义**：输 `delta`/`vf`/`vy`/`vb`/`u` 拆字直出希腊字母/分数/上下标/生僻字；英文模式按住 `A–Z` 0.4 秒直接替换为自定义符号（`p→π`、`r→→`、`d→Δ`… 26 键全可改）。 |
| **中英混排 & 写代码排版繁琐** | **中英混输 + 英文预测开关 + 双智能空格**：一键关闭英文预测实现写代码纯直出零候选；开启**盘古之白**与**数学运算符自动加空格**（`x=-5` 自动排版为 `x = -5`，保护负号、`https://...` 与 `++ / --`）。 |

### 物理键盘高频快捷键速查

| 快捷键 / 指令 | 功能 |
| :--- | :--- |
| `Shift`（单按） / `Ctrl + Space` / `Alt + J` | 中 / 英 / 日 三语秒切 |
| `Alt + V` / `Alt + S` / `Alt + Q` | 剪贴板浮窗 / 符号浮窗 / 顺序队列粘贴下一条 |
| `Ctrl + K`（候选状态） | 键盘直接忘词删除错学词条 |
| `delta` / `vf` / `vy` / `vb` / `v` / `u` | 希腊字母 / 分数 / 上下标 / 日期金额 / 拆字反查 |
| 英文模式长按 `A–Z`（`0.4s`） | 输出 26 字母表自定义快捷符号 |

<details>
<summary>📷 查看物理键盘与学术直输高清细节图</summary>

![物理键盘模式与中英日三语](docs/images/showcase_physical_trilingual.png)

</details>

---

## 📚 3. 客制化词库：「纯离线可驯服大脑」

- **58 万+ 纯离线三语词库**：内置中文全拼/双拼/模糊音/智能纠错、英文词典、日语罗马音假名-汉字转换与生僻字拆字索引，**零联网、零云端上传**。
- **完全可控的自学习词库**：
  - 词库页独立提供**「自动学习词条」**标签页，可直观查看每条词的使用频次、单条删除或一键清空；
  - 打错词随时一键忘词（软键盘**长按候选项原地「忘词删除 / 置顶首位」**，物理键盘 **`Ctrl + K`** 直接忘词）。
- **个人短语 & 26 键长按映射 & 单文件 JSON 备份**：自定义常用短语、专有名词、物理键盘 `A–Z` 符号对照表，与全部偏好设置一键导出为**单个 `.json` 文件**，换机重装 1 秒无损恢复。

---

## 🎨 4. 客制化界面：「吸顶实时皮肤工坊」

> **核心理念：调主题、换配色、改圆角、排工具栏，顶部吸顶真机预览毫秒同步，所见即所得。**

![吸顶实时预览皮肤工坊动图演示](docs/images/demo_theme_custom.gif)

- **顶部吸顶实时预览**：外观设置页上方常驻实时软键盘预览，下方参数独立滚动，无需切出去试打。
- **8 套官方主题 + 5 通道 RGB 自由调色**：内置原创「千纱炭灰」「千纱柔粉」等 8 套预设，并开放 **背景 / 键帽 / 功能键 / 强调色 / 文字** 5 通道 RGB 与 HEX 自由调色、键帽圆角（`4–14dp`）调节。
- **桌面双图标热切换**：内置千纱暗黑版与柔粉版两套 App 图标，设置页一键秒换无需重装。
- **工具栏与布局全客制化**：空闲顶栏按钮显隐、顺序、左/右/分体对齐全可调；悬浮迷你窗支持 `310/360/420dp` 宽与 `75%–100%` 透明度调节（同时完整适配手机端日常使用）。

---

## 📥 安装与上手

1. 前往 [**Releases 页面**](../../releases) 下载正式签名包 `ChisaKey-v1.3.2-release.apk`（`7.81 MB`，Android 8.0+）。
2. 打开 **ChisaKey**，按首页指引启用输入法并设为默认。
3. **权限提示**：手机端与平板触控端**无需任何悬浮窗权限**；仅平板外接实体键盘希望启用「光标跟随悬浮条」时，按需授权悬浮窗即可。

---

## 🔒 隐私与零权限

- **零网络权限**：`AndroidManifest.xml` 不申请 `android.permission.INTERNET`，从系统底层断绝一切联网上传可能。
- **100% 纯本地运行**：无广告、无遥测、无推送；密码框自动直出英文并暂停一切词库与触控学习。

---

## 🛠️ 从源码构建

- 环境要求：JDK 17+（推荐 JDK 17 / 21），Android SDK `compileSdk = 34` / `minSdk = 26`

```bash
git clone https://github.com/kujochisaki3378/ChisaKey.git
cd ChisaKey

# 直接构建 Debug 包（无需签名密钥，开箱即用）
./gradlew :app:assembleDebug

# 运行全部 64 项单元测试
./gradlew :app:testDebugUnitTest
```

如需构建正式签名 Release 包，在项目根目录创建 `keystore.properties`（已被 `.gitignore` 忽略，切勿提交）并填入 `storeFile` / `storePassword` / `keyAlias` / `keyPassword` 后执行 `./gradlew :app:assembleRelease`。

---

## 📄 开源协议与素材声明

- 源代码基于 [MIT License](LICENSE) 开源。
- 仓库内 `app/src/main/res/drawable-nodpi/chisa_*.webp` 与 `ic_launcher_chisa_*.webp` 原创角色图标/贴纸素材仅随 ChisaKey 分发，未经授权请勿用于无关商业用途。

---

<details>
<summary>🌐 English Summary — Dual-Mode Offline Android Tablet &amp; Physical Keyboard IME</summary>

**ChisaKey** is a lightweight (`7.81 MB`), **100% offline (zero `INTERNET` permission)** Chinese / English / Japanese Input Method Editor built specifically for **Android tablets and phones** (Android 8.0+).

- **Zero-Reach Split Tablet Ergonomics**: Keep both thumbs naturally on the screen edges — scrub a continuous candidate stream via an adjustable **Candidate Micro-Trackpad**, pick symbols across a full grid via a **2D Thumb Symbol Trackpad** (with continuous-input lock & same-side layout), and perform **2D multi-line text selection** directly on the keyboard without touching the center of the screen.
- **No-Touch Physical Keyboard Workflow**: Cursor-following compact floating candidate bar + corner micro-pill (never pops up a half-screen soft keyboard), pure-keyboard searchable clipboard & symbol overlays (`Alt+V` / `Alt+S` / `Alt+Q` paste queue / `Shift+Enter` URL tracking cleaner), academic shortcuts (`delta`, `vf`, `vy`, `vb`, `u`), and customizable **0.4s `A–Z` long-press symbols** in English mode.
- **Customizable Offline Brain**: 580K+ offline CN/EN/JP dictionary, visual auto-learned word manager, instant forget/pin, and single-file JSON backup/restore.
- **Sticky Live-Preview Theme Workshop**: 8 presets, 5-channel RGB color picker, corner radius control, dual desktop launcher icon switcher, customizable top & bottom bars.

</details>
