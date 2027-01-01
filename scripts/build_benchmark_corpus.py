#!/usr/bin/env python3
"""Reproducible zero-leakage blind Chinese IME benchmark corpus generator (blind_v2).

Generates deterministic, unbiased JSONL datasets strictly from public, independently
annotated corpora in `benchmark/raw_sources/` — ZERO reads from any ChisaKey internal
dictionary or assets, and ZERO third-party Python package dependencies (pure Python 3.12
stdlib only).

Public raw sources (`benchmark/raw_sources/`):
  - metasequoiaime/chinese-ime-lm:
      * `msime_sampled_ctx.jsonl.gz` (CrossWOZ / KdConv / RiSAWOZ colloquial dialogues
        + Gov formal prose; natively annotated with per-character `readings` and `context`)
      * `msime_sentences_v1.tsv` (natural daily full-pinyin sentences)
      * `msime_quanpin_words_v1.tsv` (public quanpin word list for strict-prefix mining)

All readings are audited and cleaned via `scripts/audit_benchmark_labels.py` to fix
upstream auto-G2P polyphone errors (e.g. 多长时间 zhang->chang, 流行乐 le->yue,
都会把 du->dou, 传统 zhuan->chuan, 加热和 huo->he, 带来了 liao->le, 我得/必须得 de->dei)
and reject any illegal syllables before emitting `benchmark/datasets/blind_v2.jsonl`.

Legacy note: `benchmark/datasets/blind_v1.jsonl` is preserved untouched as a legacy
archive; `benchmark/datasets/b0_regress.jsonl` is preserved for CI regression gating.

Usage:
  py scripts/build_benchmark_corpus.py [--scale 1.0] [--seed 42]
"""

from __future__ import annotations

import argparse
import gzip
import json
import random
import re
import sys
from collections import defaultdict
from pathlib import Path

from audit_benchmark_labels import (
    VALID_PINYIN_SYLLABLES,
    audit_case,
    audit_cases,
    clean_readings,
    normalize_syllable,
)

REPO_ROOT = Path(__file__).resolve().parent.parent
RAW_DIR = REPO_ROOT / "benchmark" / "raw_sources"
OUT_DIR = REPO_ROOT / "benchmark" / "datasets"

QWERTY_NEIGHBORS = {
    "q": "wa", "w": "qeas", "e": "wrsd", "r": "etdf", "t": "ryfg",
    "y": "tugh", "u": "yihj", "i": "uojk", "o": "ipkl", "p": "ol",
    "a": "qwsz", "s": "awedxz", "d": "serfcx", "f": "drtgvc", "g": "ftyhbv",
    "h": "gyujnb", "j": "huikmn", "k": "jiolm", "l": "kop",
    "z": "asx", "x": "zsdc", "c": "xdfv", "v": "cfgb", "b": "vghn",
    "n": "bhjm", "m": "njk",
}

AMBIGUOUS_PATTERNS = (
    "xian", "jian", "juan", "fangan", "xinan", "dangan", "tian", "lian",
    "qian", "guan", "jie", "bian", "tao", "changan", "piao", "yinan",
    "pingan", "yuan", "mian", "luan", "dian", "huan", "jiao",
)

CHAT_SOURCES = frozenset({"kdconv", "crosswoz", "risawoz"})
FORMAL_SOURCES = frozenset({"gov"})

CJK_RE = re.compile(r"^[\u4e00-\u9fff]+$")


def make_pronoun_alts(expected: str, context: str) -> list[str]:
    """Adds natural 他/她 homophone alternative ONLY when context is empty (unresolvable gender)."""
    if context or ("他" not in expected and "她" not in expected):
        return []
    alts = []
    if "他" in expected:
        alts.append(expected.replace("他", "她"))
    if "她" in expected:
        alts.append(expected.replace("她", "他"))
    return [a for a in alts if a != expected]


def build_b0_regress() -> list[dict]:
    """Frozen regression gate from user's 15 screenshots + symbol/abbr defects. NEVER tune params on B0."""
    rows = [
        ("b0_001", "xiaozheng", "小郑", ["校正", "小镇"], "b0_regress", "none", ""),
        ("b0_002", "gaofen", "高分", ["高峰"], "b0_regress", "none", ""),
        ("b0_003", "xibeimen", "西北门", [], "b0_regress", "none", ""),
        ("b0_004", "meili", "美丽", ["魅力"], "b0_regress", "none", ""),
        ("b0_005", "shenqi", "神奇", ["神器", "神气", "生气"], "b0_regress", "none", ""),
        ("b0_006", "taoti", "套题", [], "b0_regress", "none", ""),
        ("b0_007", "qingxiang", "倾向", ["清香"], "b0_regress", "none", ""),
        ("b0_008", "zhemxie", "这么写", ["这么些"], "b0_regress", "none", ""),
        ("b0_009", "zuot", "昨天", ["做题", "作图"], "b0_regress", "none", ""),
        ("b0_010", "sm", "什么", ["甚么", "上面", "说明", "生命"], "b0_regress", "none", ""),
        ("b0_011", "juanzishang", "卷子上", [], "b0_regress", "none", ""),
        ("b0_012", "smfeng", "什么风", ["水墨风", "什么风格"], "b0_regress", "none", ""),
        ("b0_013", "wanshangjian", "晚上见", ["网上见"], "b0_regress", "none", ""),
        ("b0_014", "fuhaomianban", "符号面板", ["富豪面板"], "b0_regress", "none", ""),
        ("b0_015", "jian", "见", ["间", "建", "件", "简", "键"], "b0_regress", "none", ""),
        ("b0_016", "mm", "密码", ["妹妹", "秘密", "买卖", "慢慢"], "b0_regress", "none", ""),
        ("b0_017", "kg", "开关", ["看过", "客观", "可供", "空格"], "b0_regress", "none", ""),
        ("b0_018", "km", "科目", ["开门", "开幕", "昆明", "看门"], "b0_regress", "none", ""),
        ("b0_019", "ml", "目录", ["魅力", "美丽", "明了", "命令"], "b0_regress", "none", ""),
        ("b0_020", "gt", "沟通", ["共同", "高铁", "个体", "钢铁"], "b0_regress", "none", ""),
    ]
    return [
        {
            "id": cid, "input": inp, "expected": exp, "alternatives": alts,
            "category": cat, "error_type": etype, "context": ctx,
        }
        for cid, inp, exp, alts, cat, etype, ctx in rows
    ]


def inject_sogou_typo(py: str, rng: random.Random) -> tuple[str, str] | None:
    """Applies 1 realistic typo following Sogou ACL 2011 distribution (del 47%, ins 28%, sub 18%, swap 7%)."""
    if len(py) < 4:
        return None
    r = rng.random()
    if r < 0.47:
        preferred = [i for i, ch in enumerate(py) if i > 0 and ch in "igeuh"]
        idx = rng.choice(preferred) if preferred else rng.randrange(1, len(py))
        mut = py[:idx] + py[idx + 1 :]
        return (mut, "missing_letter") if mut != py else None
    elif r < 0.75:
        idx = rng.randrange(1, len(py))
        ch = py[idx]
        ins = ch if rng.random() < 0.5 else rng.choice(QWERTY_NEIGHBORS.get(ch, ch))
        mut = py[:idx] + ins + py[idx:]
        return (mut, "extra_letter") if mut != py else None
    elif r < 0.93:
        idx = rng.randrange(1, len(py))
        nbs = QWERTY_NEIGHBORS.get(py[idx], "")
        if not nbs:
            return None
        mut = py[:idx] + rng.choice(nbs) + py[idx + 1 :]
        return (mut, "wrong_key") if mut != py else None
    else:
        cands = [i for i in range(len(py) - 1) if py[i] != py[i + 1]]
        if not cands:
            return None
        idx = rng.choice(cands)
        mut = py[:idx] + py[idx + 1] + py[idx] + py[idx + 2 :]
        return (mut, "adjacent_swap") if mut != py else None


def inject_single_fuzzy(syls: list[str], valid_syls: frozenset[str], rng: random.Random) -> str | None:
    """Applies exactly 1 standard retroflex or nasal fuzzy swap to a syllable list."""
    options = []
    for i, s in enumerate(syls):
        swaps = []
        if s.startswith("zh"):
            swaps.append("z" + s[2:])
        elif s.startswith("ch"):
            swaps.append("c" + s[2:])
        elif s.startswith("sh"):
            swaps.append("s" + s[2:])
        elif s.startswith("z"):
            swaps.append("zh" + s[1:])
        elif s.startswith("c"):
            swaps.append("ch" + s[1:])
        elif s.startswith("s"):
            swaps.append("sh" + s[1:])

        if s.endswith("ang"):
            swaps.append(s[:-1])
        elif s.endswith("eng"):
            swaps.append(s[:-1])
        elif s.endswith("ing"):
            swaps.append(s[:-1])
        elif s.endswith("an"):
            swaps.append(s + "g")
        elif s.endswith("en"):
            swaps.append(s + "g")
        elif s.endswith("in"):
            swaps.append(s + "g")

        for sw in swaps:
            if sw in valid_syls and sw != s:
                options.append((i, sw))
    if not options:
        return None
    idx, sw = rng.choice(options)
    out = list(syls)
    out[idx] = sw
    return "".join(out)


def has_fuzzy_surface(syls: list[str]) -> bool:
    for s in syls:
        if s.startswith(("z", "c", "s")) or s.endswith(("an", "ang", "en", "eng", "in", "ing")):
            return True
    return False


def rebuild_mixed_input(orig_input: str, orig_readings: list[str], cleaned_readings: list[str]) -> str | None:
    """Preserves the exact full-vs-initial mask of a `mixed` sample while applying cleaned readings."""
    if orig_readings == cleaned_readings:
        return orig_input
    # Reconstruct mask by matching orig_readings against orig_input from left to right.
    pos = 0
    out: list[str] = []
    for old_r, new_r in zip(orig_readings, cleaned_readings):
        if orig_input.startswith(old_r, pos):
            out.append(new_r)
            pos += len(old_r)
        elif len(old_r) >= 2 and old_r[:2] in ("zh", "ch", "sh") and orig_input.startswith(old_r[:2], pos):
            out.append(new_r[:2] if new_r[:2] in ("zh", "ch", "sh") else new_r[0])
            pos += 2
        elif orig_input.startswith(old_r[0], pos):
            out.append(new_r[0])
            pos += 1
        else:
            return None
    return "".join(out) if pos == len(orig_input) else None


def main() -> int:
    for stream in (sys.stdout, sys.stderr):
        reconf = getattr(stream, "reconfigure", None)
        if reconf is not None:
            try:
                reconf(encoding="utf-8", errors="replace")
            except (OSError, ValueError):
                pass

    ap = argparse.ArgumentParser(description="Build reproducible zero-leakage blind_v2 ChisaKey benchmark datasets.")
    ap.add_argument("--scale", type=float, default=1.0, help="Size multiplier (1.0 -> ~2,700 cases)")
    ap.add_argument("--seed", type=int, default=42, help="Deterministic RNG seed")
    ap.add_argument("--write-b0", action="store_true", help="Also regenerate b0_regress.jsonl (frozen by default)")
    args = ap.parse_args()

    rng = random.Random(args.seed)
    scale = max(0.2, args.scale)
    OUT_DIR.mkdir(parents=True, exist_ok=True)

    # ------------------------------------------------------------------ B0 (frozen gate)
    b0_cases = build_b0_regress()
    b0_inputs = {c["input"] for c in b0_cases}
    b0_path = OUT_DIR / "b0_regress.jsonl"
    if args.write_b0 or not b0_path.is_file():
        with b0_path.open("w", encoding="utf-8") as f:
            for c in b0_cases:
                f.write(json.dumps(c, ensure_ascii=False) + "\n")
        print(f"Wrote B0 frozen gate: {b0_path} ({len(b0_cases)} cases)")
    else:
        print(f"Preserved existing B0 frozen gate: {b0_path} ({len(b0_cases)} cases)")

    # ------------------------------------------------- Load & clean msime_sampled_ctx
    chat_full_clauses: list[tuple[str, str, list[str], str, str]] = []
    chat_full_words: list[tuple[str, str, list[str], str, str]] = []
    formal_full_words: list[tuple[str, str, list[str], str, str]] = []
    formal_full_clauses: list[tuple[str, str, list[str], str, str]] = []
    all_full_records: list[tuple[str, str, list[str], str, str]] = []
    msime_initials: list[tuple[str, str, list[str], str, str]] = []
    chat_initials_words: list[tuple[str, str, list[str], str, str]] = []
    chat_initials_long: list[tuple[str, str, list[str], str, str]] = []
    msime_mixed: list[tuple[str, str, list[str], str, str]] = []

    polyphone_fix_count = 0
    rejected_invalid = 0

    ctx_gz = RAW_DIR / "msime_sampled_ctx.jsonl.gz"
    if not ctx_gz.is_file():
        print(f"error: missing public raw source {ctx_gz}", file=sys.stderr)
        return 2

    with gzip.open(ctx_gz, "rt", encoding="utf-8") as f:
        for line in f:
            obj = json.loads(line)
            gold = (obj.get("gold") or "").strip()
            raw_inp = (obj.get("input") or "").strip().lower()
            raw_readings = [normalize_syllable(r) for r in (obj.get("readings") or [])]
            if not gold or not raw_inp or not CJK_RE.match(gold) or not raw_inp.isalpha():
                continue
            if len(raw_readings) != len(gold):
                rejected_invalid += 1
                continue

            cleaned, fixes = clean_readings(gold, raw_readings)
            if any(s not in VALID_PINYIN_SYLLABLES for s in cleaned):
                rejected_invalid += 1
                continue
            if fixes:
                polyphone_fix_count += 1

            ctx = (obj.get("context") or "").strip()[-24:]
            st = obj.get("style", "")
            lv = obj.get("level", "")
            src = (obj.get("source") or "").strip().lower()

            if st == "full":
                inp = "".join(cleaned)
                if inp in b0_inputs or not inp.isalpha():
                    continue
                rec = (inp, gold, cleaned, ctx, src)
                all_full_records.append(rec)
                if src in CHAT_SOURCES:
                    if lv == "clause" and 3 <= len(gold) <= 14:
                        chat_full_clauses.append(rec)
                    elif lv == "word" and 2 <= len(gold) <= 6:
                        chat_full_words.append(rec)
                elif src in FORMAL_SOURCES:
                    if lv == "word" and 2 <= len(gold) <= 6:
                        formal_full_words.append(rec)
                    elif lv == "clause" and 4 <= len(gold) <= 14:
                        formal_full_clauses.append(rec)
            elif st == "initials":
                inp = "".join(s[0] for s in cleaned)
                if inp in b0_inputs or not inp.isalpha():
                    continue
                rec = (inp, gold, cleaned, ctx, src)
                if 2 <= len(gold) <= 4 and len(inp) == len(gold):
                    msime_initials.append(rec)
                    if src in CHAT_SOURCES and lv == "word":
                        chat_initials_words.append(rec)
                elif src in CHAT_SOURCES and lv == "clause" and 5 <= len(gold) <= 8:
                    chat_initials_long.append(rec)
            elif st == "mixed":
                inp = rebuild_mixed_input(raw_inp, raw_readings, cleaned)
                if not inp or inp in b0_inputs or not inp.isalpha():
                    continue
                if 2 <= len(gold) <= 5 and len(inp) >= len(gold) + 1:
                    msime_mixed.append((inp, gold, cleaned, ctx, src))

    print(
        f"Cleaned public corpus: polyphone_fixes={polyphone_fix_count}, "
        f"rejected_invalid={rejected_invalid}, full_records={len(all_full_records)}"
    )

    for bucket in (
        chat_full_clauses,
        chat_full_words,
        formal_full_words,
        formal_full_clauses,
        all_full_records,
        msime_initials,
        chat_initials_words,
        chat_initials_long,
        msime_mixed,
    ):
        rng.shuffle(bucket)

    blind: list[dict] = []
    seen_pairs: set[tuple[str, str, str]] = set()
    used_full_golds: set[str] = set()

    def add_case(
        cid: str,
        inp: str,
        exp: str,
        cat: str,
        etype: str = "none",
        ctx: str = "",
        alts: list[str] | None = None,
    ) -> bool:
        key = (cat, inp, ctx)
        if not inp or not exp or key in seen_pairs:
            return False
        candidate = {
            "id": cid,
            "input": inp,
            "expected": exp,
            "alternatives": alts if alts is not None else make_pronoun_alts(exp, ctx),
            "category": cat,
            "error_type": etype,
            "context": ctx,
        }
        # Strict gate: every emitted case MUST pass audit_benchmark_labels with 0 errors.
        if audit_case(candidate):
            return False
        seen_pairs.add(key)
        blind.append(candidate)
        return True

    # --------------------------------------------------- B1_chat (public daily sentences + KdConv/CrossWOZ/RiSAWOZ)
    b1_target = int(round(600 * scale))
    b1_pool: list[tuple[str, str, str]] = []

    sent_tsv = RAW_DIR / "msime_sentences_v1.tsv"
    if sent_tsv.exists():
        with sent_tsv.open("r", encoding="utf-8") as f:
            for line in f:
                if line.startswith("#") or line.startswith("id\t") or not line.strip():
                    continue
                parts = line.rstrip("\n").split("\t")
                if len(parts) >= 3:
                    inp, gold = parts[1].strip().lower(), parts[2].strip()
                    if inp.isalpha() and CJK_RE.match(gold) and inp not in b0_inputs:
                        b1_pool.append((inp, gold, ""))

    for inp, gold, _r, ctx, _src in chat_full_clauses:
        b1_pool.append((inp, gold, ctx))

    rng.shuffle(b1_pool)
    b1_cnt = 0
    for inp, gold, ctx in b1_pool:
        if b1_cnt >= b1_target:
            break
        use_ctx = ctx if (b1_cnt % 2 == 1 and ctx) else ""
        if add_case(f"b1_chat_{b1_cnt + 1:04d}", inp, gold, "b1_chat", "none", use_ctx):
            used_full_golds.add(gold)
            b1_cnt += 1

    # --------------------------------------------------- B2_formal (Gov formal words & clauses)
    b2_words_target = int(round(300 * scale))
    b2_clauses_target = int(round(300 * scale))
    b2_cnt = 0
    for inp, gold, _r, ctx, _src in formal_full_words:
        if b2_cnt >= b2_words_target:
            break
        use_ctx = ctx if (b2_cnt % 2 == 1 and ctx) else ""
        if add_case(f"b2_formal_{b2_cnt + 1:04d}", inp, gold, "b2_formal", "none", use_ctx):
            used_full_golds.add(gold)
            b2_cnt += 1
    b2_cl_cnt = 0
    for inp, gold, _r, ctx, _src in formal_full_clauses:
        if b2_cl_cnt >= b2_clauses_target:
            break
        use_ctx = ctx if (b2_cl_cnt % 2 == 1 and ctx) else ""
        if add_case(f"b2_formal_{b2_cnt + b2_cl_cnt + 1:04d}", inp, gold, "b2_formal", "none", use_ctx):
            used_full_golds.add(gold)
            b2_cl_cnt += 1

    # --------------------------------------------------- B3_ambiguous (purely public corpus, zero internal dict filter)
    b3_target = int(round(250 * scale))
    b3_pool = [
        (inp, gold, ctx)
        for inp, gold, _r, ctx, _src in all_full_records
        if gold not in used_full_golds and any(pat in inp for pat in AMBIGUOUS_PATTERNS)
    ]
    rng.shuffle(b3_pool)
    b3_cnt = 0
    for inp, gold, ctx in b3_pool:
        if b3_cnt >= b3_target:
            break
        use_ctx = ctx if (b3_cnt % 2 == 1 and ctx) else ""
        if add_case(f"b3_ambig_{b3_cnt + 1:04d}", inp, gold, "b3_ambiguous", "none", use_ctx):
            used_full_golds.add(gold)
            b3_cnt += 1

    # --------------------------------------------------- B4_abbr_partial
    b4_init_target = int(round(200 * scale))
    b4_fast_init_target = int(round(120 * scale))
    b4_long_init_target = int(round(80 * scale))
    b4_mix_target = int(round(200 * scale))
    b4_trunc_target = int(round(100 * scale))
    b4_trunc_exact_target = int(round(100 * scale))

    c_init = 0
    used_init_keys: set[tuple[str, str]] = set()
    for inp, gold, _r, ctx, _src in msime_initials:
        if c_init >= b4_init_target:
            break
        use_ctx = ctx if (c_init % 2 == 1 and ctx) else ""
        if add_case(f"b4_init_{c_init + 1:04d}", inp, gold, "b4_initials", "none", use_ctx):
            used_init_keys.add((inp, gold))
            c_init += 1

    # B4_fast_initials: colloquial 2-4 char word initials from public dialogue splits (no internal dict freq filter)
    c_fast = 0
    for inp, gold, _r, ctx, _src in chat_initials_words:
        if c_fast >= b4_fast_init_target:
            break
        if (inp, gold) in used_init_keys:
            continue
        use_ctx = ctx if (c_fast % 2 == 1 and ctx) else ""
        if add_case(f"b4_fast_{c_fast + 1:04d}", inp, gold, "b4_fast_initials", "none", use_ctx):
            used_init_keys.add((inp, gold))
            c_fast += 1

    # B4_long_initials: 5-8 char colloquial clause initials from public dialogue splits
    c_long = 0
    for inp, gold, _r, ctx, _src in chat_initials_long:
        if c_long >= b4_long_init_target:
            break
        use_ctx = ctx if (c_long % 2 == 1 and ctx) else ""
        if add_case(f"b4_long_{c_long + 1:04d}", inp, gold, "b4_long_initials", "none", use_ctx):
            c_long += 1

    c_mix = 0
    for inp, gold, _r, ctx, _src in msime_mixed:
        if c_mix >= b4_mix_target:
            break
        use_ctx = ctx if (c_mix % 2 == 1 and ctx) else ""
        if add_case(f"b4_mix_{c_mix + 1:04d}", inp, gold, "b4_mixed", "none", use_ctx):
            c_mix += 1

    # B4_trunc: dangling incomplete prefix (drop trailing char so last syllable is incomplete)
    c_trunc = 0
    trunc_src = [rec for rec in (chat_full_words + formal_full_words) if rec[1] not in used_full_golds]
    rng.shuffle(trunc_src)
    for inp, gold, readings, ctx, _src in trunc_src:
        if c_trunc >= b4_trunc_target:
            break
        if len(readings) == len(gold) and len(readings) in (2, 3) and len(readings[-1]) >= 3:
            cut_last = readings[-1][:-1]
            if cut_last not in VALID_PINYIN_SYLLABLES:
                trunc_inp = "".join(readings[:-1]) + cut_last
                use_ctx = ctx if (c_trunc % 2 == 1 and ctx) else ""
                if add_case(f"b4_trunc_{c_trunc + 1:04d}", trunc_inp, gold, "b4_trunc", "none", use_ctx):
                    used_full_golds.add(gold)
                    c_trunc += 1

    # B4_trunc_exact: mined purely from public `msime_quanpin_words_v1.tsv` (zero ChisaKey dict dependency!).
    # Selects 2-char words whose quanpin is unambiguous in the public list AND is a strict prefix of another entry.
    pub_words_by_code: dict[str, list[str]] = defaultdict(list)
    words_tsv = RAW_DIR / "msime_quanpin_words_v1.tsv"
    if words_tsv.is_file():
        with words_tsv.open("r", encoding="utf-8") as f:
            for line in f:
                if line.startswith("#") or line.startswith("id\t") or not line.strip():
                    continue
                parts = line.rstrip("\n").split("\t")
                if len(parts) < 3:
                    continue
                code, word = parts[1].strip().lower(), parts[2].strip()
                if code.isalpha() and CJK_RE.match(word):
                    pub_words_by_code[code].append(word)

    all_pub_codes = sorted(pub_words_by_code.keys())
    exact_prefix_pool: list[tuple[str, str]] = []
    for i, code in enumerate(all_pub_codes[:-1]):
        if all_pub_codes[i + 1].startswith(code):
            words = pub_words_by_code[code]
            if len(words) == 1 and len(words[0]) == 2 and code not in b0_inputs and words[0] not in used_full_golds:
                exact_prefix_pool.append((code, words[0]))
    rng.shuffle(exact_prefix_pool)
    c_te = 0
    for code, word in exact_prefix_pool:
        if c_te >= b4_trunc_exact_target:
            break
        if add_case(f"b4_texact_{c_te + 1:04d}", code, word, "b4_trunc_exact", "none", ""):
            used_full_golds.add(word)
            c_te += 1

    # --------------------------------------------------- B5_noisy_fuzzy + clean_guard (disjoint slice)
    b5_typo_target = int(round(150 * scale))
    b5_fuzzy_target = int(round(150 * scale))
    b5_guard_target = int(round(150 * scale))

    b5_src = [rec for rec in all_full_records if rec[1] not in used_full_golds and 2 <= len(rec[1]) <= 6]
    rng.shuffle(b5_src)

    c_typo = 0
    used_b5 = 0
    for inp, gold, readings, ctx, _src in b5_src:
        used_b5 += 1
        if c_typo >= b5_typo_target:
            break
        res = inject_sogou_typo(inp, rng)
        if not res:
            continue
        mut, etype = res
        use_ctx = ctx if (c_typo % 2 == 1 and ctx) else ""
        if add_case(f"b5_typo_{c_typo + 1:04d}", mut, gold, "b5_typo", etype, use_ctx):
            used_full_golds.add(gold)
            c_typo += 1

    c_fuzzy = 0
    for inp, gold, readings, ctx, _src in b5_src[used_b5:]:
        used_b5 += 1
        if c_fuzzy >= b5_fuzzy_target:
            break
        if len(readings) != len(gold):
            continue
        fuz = inject_single_fuzzy(readings, VALID_PINYIN_SYLLABLES, rng)
        if not fuz or fuz == inp:
            continue
        use_ctx = ctx if (c_fuzzy % 2 == 1 and ctx) else ""
        if add_case(f"b5_fuzzy_{c_fuzzy + 1:04d}", fuz, gold, "b5_fuzzy", "fuzzy_pronunciation", use_ctx):
            used_full_golds.add(gold)
            c_fuzzy += 1

    c_guard = 0
    for inp, gold, readings, ctx, _src in b5_src[used_b5:]:
        if c_guard >= b5_guard_target:
            break
        if len(readings) != len(gold):
            continue
        if has_fuzzy_surface(readings):
            use_ctx = ctx if (c_guard % 2 == 1 and ctx) else ""
            if add_case(f"b5_guard_{c_guard + 1:04d}", inp, gold, "b5_clean_guard", "none", use_ctx):
                used_full_golds.add(gold)
                c_guard += 1

    # --------------------------------------------------- B6_non_cn_guard (symbol & short-code collision guard)
    b6_curated = [
        ("ge", "个", ["哥", "各", "歌"]),
        ("chi", "吃", ["持", "尺", "迟"]),
        ("cong", "从", ["聪", "丛"]),
        ("bang", "帮", ["棒", "绑", "榜"]),
        ("baohan", "包含", ["包涵"]),
        ("cunzai", "存在", []),
        ("fuwu", "服务", []),
        ("banquan", "版权", []),
        ("dayu", "大于", ["大雨", "大鱼"]),
        ("changdu", "长度", []),
        ("duanluo", "段落", []),
        ("budeng", "不等", []),
        ("bushuyu", "不属于", []),
        ("chuizhi", "垂直", []),
        ("gantan", "感叹", []),
        ("chenghao", "称号", ["乘号"]),
        ("bianhao", "编号", []),
        ("beita", "被他", ["贝塔"]),
        ("fangkuai", "方块", []),
        ("douhao", "都好", ["逗号"]),
        ("dengjia", "等价", []),
        ("aixin", "爱心", []),
        ("bitebi", "比特币", []),
        ("duishu", "对数", []),
        ("cifang", "次方", []),
        ("aite", "艾特", []),
        ("denghao", "等号", []),
        ("dunhao", "顿号", []),
        ("daxie", "大写", []),
        ("fenhao", "分好", ["分号"]),
        ("pingfang", "平方", []),
        ("wuxian", "无限", ["无线"]),
        ("zhengfu", "政府", ["正负", "征服"]),
        ("xiangdeng", "相等", []),
        ("xiaoyu", "小于", ["小雨", "小鱼"]),
        ("yuedeng", "约等", []),
        ("shuyu", "属于", ["术语", "熟语"]),
        ("suoyi", "所以", []),
        ("yinwei", "因为", []),
        ("jifen", "积分", ["几分", "记分"]),
        ("qiuhe", "求和", ["秋禾"]),
        ("sanjiao", "三角", []),
        ("xingxing", "星星", ["行行", "猩猩"]),
        ("yinfu", "音符", ["应付"]),
        ("ouyuan", "欧元", []),
        ("riyuan", "日元", []),
        ("yingbang", "英镑", []),
        ("sheshidu", "摄氏度", []),
        ("qianmi", "千米", []),
        ("haomi", "毫米", []),
        ("limi", "厘米", []),
        ("qianke", "千克", []),
        ("haoke", "毫克", []),
        ("haosheng", "毫升", []),
        ("pm", "屏幕", ["排名", "拍卖", "泡沫", "破门"]),
        ("eq", "而且", ["二期", "恩情", "尔前"]),
        ("lt", "聊天", ["论坛", "龙头", "蓝天", "立体"]),
        ("tm", "他们", ["题目", "透明", "天明", "提名"]),
        ("bfh", "百分比", ["百分号", "不会发", "不符合"]),
        ("dyh", "第一话", ["单引号", "大运会", "电影院"]),
        ("gth", "共同体", ["感叹号", "共同和", "个体户"]),
        ("hsd", "华氏度", ["黑色的", "好时代", "还是得"]),
        ("zsj", "直升机", ["左三角", "总书记", "这时候"]),
        ("dsj", "电视剧", ["大数据", "倒三角", "大事记"]),
    ]
    b6_cnt = 0
    for inp, exp, alts in b6_curated:
        if add_case(f"b6_guard_{b6_cnt + 1:04d}", inp, exp, "b6_non_cn_guard", "none", "", alts):
            b6_cnt += 1

    # Final hard quality gate before writing blind_v2.jsonl
    findings = [f for f in audit_cases(blind) if f.severity == "ERROR"]
    if findings:
        print(f"error: blind_v2 failed label audit with {len(findings)} severe errors!", file=sys.stderr)
        for f in findings[:10]:
            print(f"  {f}", file=sys.stderr)
        return 1

    blind_path = OUT_DIR / "blind_v2.jsonl"
    with blind_path.open("w", encoding="utf-8") as f:
        for c in blind:
            f.write(json.dumps(c, ensure_ascii=False) + "\n")

    by_cat: dict[str, int] = defaultdict(int)
    ctx_nonempty = 0
    for c in blind:
        by_cat[c["category"]] += 1
        if c.get("context"):
            ctx_nonempty += 1
    print(f"Wrote B1-B6 zero-leakage blind_v2 corpus: {blind_path} (total={len(blind)} cases, with_context={ctx_nonempty})")
    for k in sorted(by_cat):
        print(f"  {k:18s}: {by_cat[k]:4d}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
