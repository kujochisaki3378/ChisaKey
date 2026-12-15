# ChisaKey 通用导入导出规范与云端同步设计

> 适用版本：`v1.7.2+`  
> 对应核心实现：[CustomLexiconStore.kt](../app/src/main/java/com/padkeyext/data/symbol/CustomLexiconStore.kt)、[ExtensionDictManager.kt](../app/src/main/java/com/padkeyext/data/pinyin/ExtensionDictManager.kt)、[ChisaBackupManager.kt](../app/src/main/java/com/padkeyext/data/prefs/ChisaBackupManager.kt)

本文档定义 ChisaKey 在 **词库、符号库、输入学习习惯、整机配置** 四个维度上的通用导入导出格式、冲突合并策略、隐私边界，以及面向未来的 **多端云同步架构演进路线**。

---

## 1. 通用文件与解析基线

1. **字符编码**：统一 `UTF-8`；导入自动剥离 UTF-8 BOM（`\uFEFF`），同时兼容 `LF` 与 `CRLF`。
2. **注释与空白**：纯文本中空行以及 `#`、`//`、`;`、`[`（INI 节头）开头的行默认跳过；Rime `.dict.yaml` 中 `---` 至 `...` 之间的 YAML 元数据头自动跳过。
3. **转义规则**：TSV 多行短语使用 `\n`、`\t`、`\\` 表示换行、制表符和反斜杠，避免破坏行边界。
4. **容错策略**：导入采用「逐行容错 + 跳过计数」，单行异常不阻断整批导入，完成后向用户明确反馈识别到的格式、成功条数与跳过条数。

---

## 2. 词库导入导出规则

### 2.1 自定义词条 / 短语（`SettingsLexiconSection`）

**标准导出格式（TSV）**：
```text
# ChisaKey 自定义词库（每行：编码<Tab>词条）
ck	ChisaKey
yx	name@example.com	90000
```
- 第 3 列权重省略时默认为 `80000`。
- JSON 数组格式：`[{"code":"ck","word":"ChisaKey","weight":80000}]`（同时兼容 `{"customWords":[...]}`）。

**通用导入自动嗅探（免手动转换）**：

| 来源输入法 / 格式 | 示例行 | 解析规则 |
| --- | --- | --- |
| ChisaKey TSV | `ck<Tab>ChisaKey[<Tab>85000]` | 编码归一化后入库，保留合法权重（`1..500000`） |
| Rime `.dict.yaml` | `千纱键盘<Tab>qian sha jian pan<Tab>500` | 自动跳过 YAML 头；检测到第 1 列含汉字且第 2 列为 ASCII/带声调拼音时**自动翻转列序**，剥离空格、声调与 `;辅助码` |
| 搜狗自定义短语 | `yx,1=name@example.com` | 识别 `编码,位置=词条`，位置 `1..16` 线性映射至 `90000..75000` 权重 |
| 百度 / QQ 自定义短语 | `1,dz=上海市徐汇区` 或 `hw=Hello World` | 识别 `位置,编码=词条` 与 `编码=词条` |
| Gboard 个人词典 | `ck<Tab>ChisaKey<Tab>zh-CN` | 自动识别第 3 列 BCP-47 语言标签并忽略，不误作权重 |
| JSON | `[{"code":"ck","word":"ChisaKey"}]` | 解析数组或 `customWords` 字段 |

### 2.2 扩展大词库（`ExtensionDictManager`）

- 支持在线按需拉取与本地导入：**Rime `.dict.yaml`**（含 2/3 列及单列纯词自动补拼音）、**搜狗细胞词库 `.scel`**（原生二进制解析）、**THUOCL / 纯文本 `.txt`**。
- 大词库不直接打包进整机 JSON 备份；整机备份仅保存已启用的词库包 ID（`enabledExtDictPacks`），保持备份体积轻量化。

---

## 3. 符号库导入导出规则（颜文字 / Emoji / 直出符号 / 自定义 `v` 分组）

**单类纯文本标准格式（TSV）**：
```text
# 触发词(逗号分隔)<Tab>符号本体<Tab>备注名称(可选)
chigua,cg	🍉	吃瓜
yygq,yyr	(　^ω^)	阴阳人
ohm,oumu	Ω	欧姆
```
- 触发词支持 `,` / `，` / `;` / `；` 分隔，统一转小写并去重。
- JSON 格式：`[{"triggers":["cg","chigua"],"symbol":"🍉","name":"吃瓜"}]`。
- **内置项隐藏语义**：用户删除内置 Emoji / 颜文字 / 符号时不修改只读资产，而是写入 `hiddenEmojis` / `hiddenKaomojis` / `hiddenSymbols`；导入同名符号时自动从隐藏集合移除。
- **自定义 `v` 分组**：随整机 JSON 的 `customVGroups` 完整导出与按前缀合并恢复。

---

## 4. 输入学习习惯导入导出规则（`learningProfile`, `schema: "learning-v1"`）

输入学习习惯支持 **随整机备份（`version = 2`）一键导出/合并**，同时解析器原生兼容独立的 `learning-v1` JSON 文件：

```json
{
  "app": "ChisaKey",
  "schema": "learning-v1",
  "exportedAt": 1765800000000,
  "learnedWords": [
    {"code": "chisakey", "word": "ChisaKey", "weight": 62000, "useCount": 8, "lastUsedAt": 1765799000000}
  ],
  "userBigrams": [
    {"prev": "今天", "next": "吃什么", "useCount": 5, "lastUsedAt": 1765799000000}
  ],
  "symbolUsage": [
    {"symbol": "😅", "useCount": 23, "lastUsedAt": 1765799000000}
  ],
  "customNextWordRules": {"呢": ["？", "吧"]},
  "customPersonNames": ["林千纱"],
  "keyTouchOffsetJson": "{}"
}
```

### 4.1 确定性合并规则（CRDT-lite，支持多次双端合并）

所有学习数据采用 **幂等、交换律友好的合并函数**（[ChisaBackupManager.kt](../app/src/main/java/com/padkeyext/data/prefs/ChisaBackupManager.kt)），同一份文件重复导入不会重复翻倍：

| 数据表 | 主键 / 唯一键 | 合并策略 |
| --- | --- | --- |
| `user_words`（自动学习词） | `(code, word)` | `weight = max(本地, 导入)`，`useCount = max(本地, 导入)`，`lastUsedAt = max(本地, 导入)`；**绝不将本地 `isCustom=true` 降级为学习词** |
| `user_bigrams`（上下文联词） | `(prevWord, nextWord)` | `useCount = max(本地, 导入)`，`lastUsedAt = max(本地, 导入)`；合并后按 `lastUsedAt DESC` 裁剪至 `512` 条 |
| `symbol_usage`（符号常用度） | `symbol` | `useCount = max(本地, 导入)`，`lastUsedAt = max(本地, 导入)` |
| `customNextWordRules` / `customPersonNames` | 触发词 / 人名 | 按条并集增量合并，不覆盖本地其他规则 |
| `keyTouchOffsetJson`（触控热区偏移） | 设备相关 | **默认导入时不覆盖**，仅在用户勾选「同机型换机同步触控热区」时才应用，防止平板热区污染手机 |

---

## 5. 整机备份版本兼容与隐私红线

- **版本兼容**：`BACKUP_VERSION = 2`；所有新模块（`customEmojis`、`learningProfile`）导入前先判断字段存在性，旧版 `v1` 备份缺字段时**不清空本地新数据**。
- **选择性导出**：支持 8 大模块独立勾选（外观主题 / 软键盘布局 / 快捷输入与快捷键 / 输入与纠错 / 外接键盘 / 自定义词库 / 符号集·颜文字·Emoji / 输入学习习惯）。
- **隐私红线**：`clipboard_items`（剪贴板历史，含验证码/密码）与敏感内容**永不纳入默认备份**；导出的 JSON 不含设备序列号或账号凭证。

---

## 6. 未来云端同步演进路线（调研与架构设计）

### 6.1 其他输入法与隐私工具的常见做法

| 方案路线 | 代表软件 | 优点 | 局限 |
| --- | --- | --- | --- |
| **厂商自建云账号** | 搜狗 / 百度 / 微信输入法 / Gboard | 开箱即用、登录即同步 | 需运维服务器+实名/合规成本，且用户对输入法上传词库有强烈隐私顾虑 |
| **BYOS（自带网盘 WebDAV）** | **Joplin / KeePassDX / Obsidian 插件 / 开源阅读 / 静读天下** | 零服务器成本、国内坚果云/Alist/NAS 极稳、数据完全归用户 | 需用户填写一次 WebDAV 地址与应用密码 |
| **本地目录 + 第三方同步** | **Rime（小狼毫/同文）+ Syncthing / 坚果云 / iCloud** | 无需输入法自己联网，最极客最安全 | 普通 Android 用户配置 Syncthing 门槛稍高 |
| **Git / GitHub 私有仓库或 Gist** | **VS Code / Termux / Rime 极客用户** | 自带完整版本历史、可回滚 | 对非开发者门槛偏高，国内网络需代理 |
| **Google Drive AppData** | **部分海外独立 App** | OAuth 一键登录，隐藏应用目录 | 依赖 GMS，国内设备/无谷歌框架平板不可用 |

### 6.2 最适合 ChisaKey 的分阶段云同步路线（推荐）

ChisaKey 的核心卖点是 **纯本地隐私 + 手机/平板双端协同 + 个人维护零服务器负担**，因此最契合的是 **「BYOS 双通道 + 确定性合并」**：

1. **阶段一（最轻量，零联网权限也能同步）：Android SAF 同步目录**
   - 用户通过系统 `OpenDocumentTree` 指定一个本地同步文件夹（由用户手机/平板上已有的 Syncthing / 坚果云 / OneDrive / FolderSync 负责同步）。
   - ChisaKey 只需定时将 `device-<id>.json`（配置 + 词库 + `learningProfile`）写入该目录，并读取其他设备的 `device-*.json` 调用 `ChisaBackupManager` 的 CRDT-lite 合并函数即可。
   - **关键设计：每台设备只写自己的文件，读全目录合并**——彻底消除网盘文件冲突副本（`conflict copy`）！

2. **阶段二（国内手机/平板最佳体验）：内置 WebDAV 同步（坚果云 / Nextcloud / Alist / 自建 NAS）**
   - 直接复用 Android `HttpURLConnection`（零新依赖），使用基础认证（凭证存 `EncryptedSharedPreferences` / Android Keystore）+ 可选端到端密码加密（AES-256-GCM，用户口令派生密钥，网盘侧完全不可读）。
   - 同样采用 **分设备快照 + 合并** 模型：
     - `chisakey-sync/profile-shared.json`（词库、符号库、颜文字、学习习惯——双端自动合并）
     - `chisakey-sync/layout-phone.json` / `layout-tablet.json`（软键盘布局、横竖屏配置、触控热区——**按设备形态隔离**，手机与平板互不覆盖布局！）
   - 触发时机：`WorkManager` 每日/Wi-Fi 空闲静默同步 + 设置页「立即同步」按钮，绝不在打字热路径上做网络 I/O。

3. **阶段三（可选）：GitHub 私有 Gist / 自定义 S3 兼容接口**
   - 作为进阶后端选项挂载到同一套 `SyncTransport` 接口上，上层合并引擎（`ChisaBackupManager`）完全复用，无需重写。
