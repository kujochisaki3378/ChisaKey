# Benchmark Datasets

| Dataset | Cases | Status | Provenance & Purpose |
| :--- | ---: | :--- | :--- |
| `b0_regress.jsonl` | 20 | **Active (CI Gate)** | Frozen regression guardrails derived from real user bug reports (symbol hijacks, abbr single-char/prefix recall, core phrase ranking). Never tune hyperparameters on B0. |
| `blind_v2.jsonl` | 2,764 | **Active (Primary)** | Zero-leakage blind benchmark compiled purely from public natively-annotated corpora (`metasequoiaime/chinese-ime-lm`: CrossWOZ / KdConv / RiSAWOZ / Gov + `msime_sentences_v1.tsv` + `msime_quanpin_words_v1.tsv`) with zero reads from ChisaKey's internal dictionary/assets and 0 severe errors under `scripts/audit_benchmark_labels.py`. Split into **Clean Pinyin** (2,464 cases across 11 buckets) and **Robustness** (`b5_fuzzy` 150 + `b5_typo` 150). |
| `zh_pinyin_v01.jsonl` | 64 | **Active (Smoke)** | Compact 64-case daily sanity suite covering phrases, sentences, ambiguous splits, abbreviations, fuzzy/typo, idioms, and context. |
| `blind_v1.jsonl` | 2,764 | **Legacy Archive** | Deprecated v1 blind set retained for historical reference only. Contained internal-dictionary filtering (`full_top`) and 17 upstream auto-G2P polyphone label errors (e.g. `duozhangshijian`); superseded by `blind_v2.jsonl`. |

## Reproducibility & Auditing

```powershell
# Rebuild blind_v2.jsonl deterministically from public raw_sources (zero internal asset reads)
py scripts/build_benchmark_corpus.py --seed 42

# Audit any dataset for polyphone mislabeling & illegal syllables (must report 0 severe errors)
py scripts/audit_benchmark_labels.py benchmark/datasets/blind_v2.jsonl

# Run fair stateless Clean Pinyin + Robustness + separate Context-Aware evaluation suite
py scripts/run_eval_suite.py --tag fair_check
```
