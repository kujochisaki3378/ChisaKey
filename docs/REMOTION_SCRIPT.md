# ChisaKey 宣传视频 Remotion 分镜与工程设计文档

> 目标：制作一支 **52 秒、节奏紧凑、高完播率** 的产品发布宣传片（主版 **1920×1080 @ 60fps**，同时组件自适应 **1080×1920 竖屏** 供 B 站/小红书/抖音同步发布）。
> 核心视觉语言：千纱炭灰（`#281F26`）× 千纱柔粉（`#F29BB3` / `#E26D8A`），高对比动效字幕 + 真实 UI 矢量组件 + 原创千纱角色图标/贴纸素材。

---

## 一、全片节奏总览（52 秒 · 3120 帧 @ 60fps）

| 镜头 | 时间 | 帧区间 | 核心主题 | 画面与动效关键词 | 屏幕大字文案 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Scene 1 · 开场破题** | `0:00 – 0:06` | `0 – 360` | 痛点共鸣 + 品牌亮相 | 传统平板全宽键盘上两个红色光标满屏狂飞 → 咔嚓一声裂开为左右分体 + 千纱双图标 spring 弹入 | **安卓平板打字，手总在满屏乱飞？**<br>**ChisaKey · 双形态离线输入法** |
| **Scene 2 · 杀手锏 1** | `0:06 – 0:20` | `360 – 1200` | 平板触控「拇指不离舒适区」 | 两侧半透明握持手势锁定左右边，中间标注「零触碰禁区」；依次无缝切 3 幕微交互：**① 右手候选微触控横滑选词** → **② 同侧 2D 符号微触控 + 锁定连输** → **③ 左手按住 Shift + 右手 2D 跨行选区** | **双手放两侧，不碰中间区**<br>候选微触控 · 2D 符号 · 跨行选区 |
| **Scene 3 · 杀手锏 2** | `0:20 – 0:33` | `1200 – 1980` | 实体键盘「全程不触屏」 | 磁吸键盘合体动效，软键盘向底边收起释放 100% 笔记全屏；**① 光标跟随悬浮条打字（盘古之白 + `x=-5 → x = -5`）** → **② 实体键 `P` 长按 0.4s 进度环变成 `π`** → **③ `Alt+V` 纯键盘浮窗秒搜并 `Shift+Enter` 清洗链接粘贴** | **接上实体键盘，全程不触屏**<br>光标悬浮条 · A–Z 自定义 · Alt+V 清洗发 |
| **Scene 4 · 杀手锏 3** | `0:33 – 0:40` | `1980 – 2400` | 客制化词库「纯离线大脑」 | 数字跳动 `580,000+` 离线词库 + 锁形盾牌「`0 网络权限 · 7.81 MB`」；演示长按候选项原地「忘词/置顶」与单文件 `.json` 一键备份飞出 | **58 万+ 纯离线词库 · 越打越懂你**<br>忘词置顶 · 26 键自定 · 单文件 JSON 备份 |
| **Scene 5 · 杀手锏 4** | `0:40 – 0:47` | `2400 – 2820` | 客制化界面「吸顶实时换肤」 | 顶部吸顶键盘随节拍丝滑切换 **千纱炭灰 → 千纱柔粉 → 深海蓝 → 莫兰迪绿 → 暖纸米**，同步展示 5 通道 RGB 滑块、圆角形变与桌面双图标翻转切换 | **吸顶实时预览 · 所见即所得**<br>8 套主题 · 5 通道 RGB · 双桌面图标 |
| **Scene 6 · 结尾收束** | `0:47 – 0:52` | `2820 – 3120` | 品牌定格 + 开源 CTA | 千纱暗黑/柔粉双图标 + 6 枚贴纸一字排开 + GitHub 仓库地址与 Release 标签定格 | **ChisaKey v1.3.1 · MIT 开源**<br>仅 7.81 MB · 零联网 · 立即下载体验 |

---

## 二、Remotion 项目目录结构建议

```text
chisakey-promo-video/
├── public/
│   └── assets/                         # 直接从主仓库 app/src/main/res/drawable-nodpi/ 拷贝
│       ├── chisa_icon_dark.webp
│       ├── chisa_icon_pink.webp
│       ├── chisa_mascot_bubble.webp
│       ├── chisa_mascot_cursor_i.webp
│       ├── chisa_mascot_avatar.webp
│       ├── chisa_mascot_keygrid.webp
│       ├── chisa_mascot_sleep.webp
│       └── chisa_mascot_sparkle.webp
├── src/
│   ├── Root.tsx                        # 注册 ChisaPromo16x9 (1920x1080) & ChisaPromo9x16 (1080x1920)
│   ├── theme.ts                        # 直接复用 KeyboardThemeSpec.kt 的真实色板常量
│   ├── components/
│   │   ├── SplitKeyboardMock.tsx       # 参数化分体键盘（支持 theme / corner / highlight / thumbPos）
│   │   ├── HoldingHandsOverlay.tsx     # 两侧握持手势 + 虚线拇指热区弧线
│   │   ├── FloatingCandBar.tsx         # 实体键盘光标悬浮条 + 角落微胶囊
│   │   └── KeycapHoldRing.tsx          # 0.4s 长按圆环进度 + 符号替换爆裂动效
│   └── scenes/
│       ├── Scene1Hook.tsx
│       ├── Scene2ThumbZone.tsx
│       ├── Scene3NoTouchKeyboard.tsx
│       ├── Scene4CustomLexicon.tsx
│       ├── Scene5ThemeWorkshop.tsx
│       └── Scene6Outro.tsx
└── package.json
```

---

## 三、关键动效参数与质感秘诀

1. **所有弹性动画统一用 `spring({ fps: 60, config: { damping: 14, stiffness: 180, mass: 0.7 } })`**：干脆利落不拖泥带水，像机械轴体的回弹手感。
2. **Scene 2 的镜头推拉（Camera Zoom）**：用 `transform: scale(...) translate(...)` 局部放大右手微触控区（`scale 1.0 → 1.38`），让观众看清拇指圆点小幅移动如何带动左侧整条候选流滚动，再拉回全景展示「中间区从头到尾零触碰」。
3. **Scene 5 换肤卡点**：配合 120–128 BPM 轻电子 / Lo-fi 鼓点，每 1.2 秒（72 帧）踩鼓点用 `interpolateColors` 丝滑过渡一整套 `KeyboardThemeSpec` 五通道配色，视觉冲击力极强。
4. **字体与音效**：
   - 中文字体：`HarmonyOS Sans SC` / `MiSans` / `思源黑体`（Bold + Regular）；代码/快捷键用 `JetBrains Mono`。
   - 音效层（`Audio`）：轻脆机械键盘轴音（Scene 3）、轻柔气泡弹泡音（Scene 2 选词上屏）、低频转场 Whoosh（场景切换）。

> 如需我现在直接用 `npx create-video` 在本地新建完整的 Remotion 工程并把这 6 个 `<Scene>` 组件全部写好、直接渲染出 `1080p 60fps MP4` 成片，随时告诉我即可开工！
