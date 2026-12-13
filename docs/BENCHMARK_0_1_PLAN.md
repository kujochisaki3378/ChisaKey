# ChisaKey Benchmark 0.1 架构审计与实现方案（留档）

> 创建日期：2026-12-12  
> 适用版本：ChisaKey `v1.7.1-beta.1` 及后续版本  
> 状态：**方案已就绪，待后续按需启动开发**

---

## 一、第一阶段审计结论：引擎无头（Headless）调用可行性

1. **正式输入引擎入口**：
   - 运行时由 `PadKeyImeService.updateComposing()`（`app/src/main/java/com/padkeyext/ime/PadKeyImeService.kt:1656`）路由：
     - **26 键全拼 / 四大双拼**：`PinyinEngine.queryAll(...)`（`app/src/main/java/com/padkeyext/data/pinyin/PinyinEngine.kt:458`）
     - **九键 / 14 键 / 18 键**：`T9PinyinEngine.queryForLayout(...)`（`app/src/main/java/com/padkeyext/data/pinyin/T9PinyinEngine.kt:259`）
   - 说明：`PadKeyImeService.kt:1709-1728` 在外层额外包了一层中英混输品牌/英文词注入，中文拼音切分、纠错、模糊音、词库召回、DAG + Beam Search 整句解码、Bigram 排序全部位于 `PinyinEngine.queryAll()` 内部。

2. **纯 JVM 可直接复用的现成接口（无需启动 Android UI / 模拟器，零修改正式代码）**：
   - 词库加载（只读 mmap，无需 `Context`）：
     - `PinyinDictIndex.loadFromFileForTest(File("app/src/main/assets/pinyin_dict.bin"))`
     - `PinyinBigramIndex.loadFromFileForTest(File("app/src/main/assets/pinyin_bigram.bin"))`
   - 状态重置（保证测试 100% 可复现）：
     - `PinyinEngine.clearAllDemotionsForTest()`
     - `PinyinEngine.updateUserWords(emptyList())`
     - `PinyinBigramIndex.clearUserBigramsForTest()`
     - `ExtensionDictManager.setEntriesForTest(emptyMap())`
   - 候选查询：
     - `PinyinEngine.queryAll(rawInput, symbolUsage = emptyMap(), settings, now = 固定时间戳, contextBeforeCursor = 上文)`
     - `T9PinyinEngine.queryForLayout(rawKeys, layout, settings, contextBeforeCursor)`
   - JSON 工具：复用项目内置纯 Kotlin `SimpleJson`（`app/src/main/java/com/padkeyext/data/prefs/SimpleJson.kt`），不依赖 Android stub 化的 `org.json.*`。

3. **结论**：
   - `PinyinEngine`、`PinyinSegmenter`、`PinyinFuzzyCorrector`、`ShuangpinEngine`、`T9PinyinEngine`、`ChinesePersonNameFilter` 均无 `android.*` 依赖。
   - `app/build.gradle.kts` 已启用 `testOptions { unitTests.isReturnDefaultValues = true }`。
   - **不需要修改 `app/src/main` 任何正式代码**，直接在 `app/src/test` 中新增评测运行器即可。

---

## 二、规划目录结构

```text
PadKeyExt/
├── benchmark/
│   ├── datasets/
│   │   └── zh_pinyin_v01.jsonl        # JSONL 测试数据集（每行一条，易于手动维护）
│   └── results/                       # 保存的历史评测快照（.json）与对比报告（.md）
├── app/src/test/java/com/padkeyext/benchmark/
│   ├── BenchmarkModels.kt             # 用例、指标、错误分类模型与 JSONL 读写
│   ├── BenchmarkMetrics.kt            # Top-1 / Top-3 / MRR / CER / P50 & P95 延迟
│   ├── BenchmarkErrorClassifier.kt    # 保守、确定性的 6 类错误归因 + 待人工检查
│   └── ChisaBenchmarkRunnerTest.kt    # 通过环境变量 CHISA_BENCH_RUN=1 触发，不干扰常规单测
└── scripts/
    └── bench.py                       # 一键 CLI：run（运行保存） / compare（两版本对比）
```

---

## 三、第二阶段：JSONL 测试数据格式

每行一条独立 JSON：

```json
{"id":"daily_001","input":"nihao","expected":"你好","alternatives":[],"category":"daily_phrase","error_type":"none"}
{"id":"typo_001","input":"zhnegdejiade","expected":"真的假的","alternatives":[],"category":"typo","error_type":"adjacent_swap"}
{"id":"ambig_001","input":"fangan","expected":"方案","alternatives":["反感"],"category":"ambiguous_split","error_type":"none"}
{"id":"ctx_001","input":"s","expected":"是","alternatives":[],"category":"context","error_type":"none","context":"这个方案"}
```

- `id`：用例唯一 ID（跨版本对比主键）
- `input`：拼音输入串
- `expected`：主预期输出
- `alternatives`：可接受替代答案列表
- `category`：测试类别（`daily_phrase` / `sentence` / `ambiguous_split` / `abbr_mixed` / `fuzzy` / `typo` / `long_word` / `context`）
- `error_type`：输入错误类型（`none` / `adjacent_swap` / `wrong_key` / `missing_letter` / `extra_letter` / `fuzzy_pronunciation`）
- `context`（可选）：光标前中文上文（用于测试 Bigram 语境重排）
- `layout` / `scheme`（可选预留字段）：用于后续扩展 9/14/18 键与双拼评测

---

## 四、第三阶段：自动化评测指标

| 指标 | 定义 |
| :--- | :--- |
| **Top-1 准确率** | 第 1 候选命中 `expected` 或任一 `alternatives` 的用例比例 |
| **Top-3 命中率** | 前 3 候选中命中标准答案的用例比例 |
| **MRR** | 命中答案首次出现排名 `r` 的倒数均值（`1/r`，未命中记 `0`） |
| **CER（字符错误率）** | `sum(Levenshtein(actualTop1, closestTarget)) / sum(closestTarget.length)` |
| **P50 / P95 延迟** | 预热 20 次后按 `System.nanoTime()` 统计每条用例耗时的 50% / 95% 分位数（ms） |

- 每条用例保存：`actual_top1`、`top_candidates`（前 10 条）、`matched_rank`、`cer`、`latency_ms`、`error_category`、`diagnosis_detail`。
- 每次结果快照固定记录：`tag`、`git_commit`、`timestamp`、`settings_profile`（如 `default` / `strict`）。

---

## 五、第四阶段：保守错误分类规则（绝不猜测）

仅针对 **Top-1 未命中** 用例，按严格证据链依次判定，无法确定的一律标记为 `NEEDS_MANUAL_REVIEW`：

1. **`RANKING_ERROR`（候选排序错误）**：答案存在于返回候选列表中，但排名 ≥ 2。
2. **`TYPO_CORRECTION_FAILED`（拼音纠错失败）**：属于错字用例（`error_type` 为错字类），`PinyinFuzzyCorrector.correctRawInput(input)` 未能生成任何能匹配正确读音的合法变体，且用正确拼音直查引擎可命中答案。
3. **`DICT_MISSING`（词库缺失）**：
   - 单词/短语：`PinyinDictIndex` 中查无该字或词条；
   - 长句：句子中存在任意单字在 `PinyinDictIndex.lookupPinyinsForChar()` 中无记录。
4. **`CANDIDATE_RECALL_FAILED`（候选召回失败）**：`PinyinDictIndex` 中确实存在该词且拼音编码与输入（含合法模糊/简拼）匹配，但最终 `candidates` 中未出现（例如 5~6 字长词长度受限、桶截断或过滤误杀）。
5. **`PINYIN_MATCH_FAILED`（拼音匹配失败）**：词库存在该词/字，但 `PinyinSegmenter` 与模糊音扩展无法将输入映射到其读音路径。
6. **`SENTENCE_DECODE_ERROR`（整句解码错误）**：多词整句用例，所有单字均在词库中且输入可合法切分，但 `composeLatticeSentences()` 未能产出正确整句。
7. **`NEEDS_MANUAL_REVIEW`（待人工检查）**：多音字读音组合不明确、多因叠加或特殊模式无法唯一归因时统一归入此类，并输出调试线索。

---

## 六、第五阶段：版本保存与对比 CLI

```powershell
# 运行评测并保存结果快照
py scripts/bench.py run --tag v1.7.1-beta.1 --profile default

# 对比两个版本快照（输出指标变化、改善/退化用例明细、最严重错误类别）
py scripts/bench.py compare benchmark/results/baseline.json benchmark/results/after_fix.json
```

---

## 七、启动开发前待确认的 2 个选项

1. 0.1 版是否仅先做 **26 键全拼**，还是同时纳入 **九键 / 14 键 / 18 键 / 双拼**？
2. 默认配置档位使用 **生产默认（模糊音开启）** 还是 **严格模式（模糊音关闭）**？（两档均可支持）
