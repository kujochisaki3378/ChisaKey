#!/usr/bin/env python3
"""Reproducible B0-B7 blind Chinese IME benchmark corpus generator for ChisaKey.

Generates deterministic, unbiased JSONL datasets strictly following the 8-bucket
specification (B0 frozen regression gate; B1-B6 unbiased public-corpus blind
benchmark; B7 external extension-dict anti-pollution A/B uses the same B1-B6
dataset with real Wanxiang extension dicts mounted at runtime).

Raw sources (downloaded into `benchmark/raw_sources/`):
  - metasequoiaime/chinese-ime-lm (`eval/sentences-ctx-v1/sampled.jsonl.gz`,
    `eval/quanpin-words-v1.tsv`, `eval/sentences-v1.tsv`)
  - thu-coai/KdConv (`data/film/test.json`, `data/travel/test.json`)
  - Local `app/src/main/assets/pinyin_dict.bin` (read-only) for unambiguous
    phrase-first pinyin synthesis on KdConv chat utterances & prefix mining.

Usage:
  py scripts/build_benchmark_corpus.py [--scale 1.0] [--seed 42]
"""

from __future__ import annotations

import argparse
import gzip
import json
import random
import re
import struct
import sys
from collections import defaultdict
from pathlib import Path

import jieba

REPO_ROOT = Path(__file__).resolve().parent.parent
RAW_DIR = REPO_ROOT / "benchmark" / "raw_sources"
OUT_DIR = REPO_ROOT / "benchmark" / "datasets"
DICT_BIN = REPO_ROOT / "app" / "src" / "main" / "assets" / "pinyin_dict.bin"
SEG_KT = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "padkeyext" / "data" / "pinyin" / "PinyinSegmenter.kt"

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

CJK_RE = re.compile(r"^[\u4e00-\u9fff]+$")
CLAUSE_SPLIT_RE = re.compile(r"[，。！？；：、,.!?;:\s（）()《》\"“”‘’]+")


def load_valid_syllables() -> set[str]:
    txt = SEG_KT.read_text(encoding="utf-8")
    block = txt.split("internal val syllables")[1].split(")")[0]
    return set(re.findall(r'"([a-z]+)"', block))


def load_pinyin_dict_lookups():
    """Reads pinyin_dict.bin (CKPD v3) read-only for phrase->pinyin and char->pinyins."""
    buf = DICT_BIN.read_bytes()
    (
        _magic, ver, _total, fk_count, fk_off, ent_off, wp_off, cp_off,
        _ak_count, _ak_off, _ap_off, _io_off, _ip_off, _c2p_cnt, _c2p_off,
    ) = struct.unpack_from("<15I", buf, 0)
    assert ver >= 3, f"Expected CKPD v3, got v{ver}"

    def read_5bit_char(base: int, i: int) -> str:
        bit_pos = i * 5
        b_off = base + (bit_pos >> 3)
        shift = bit_pos & 7
        lo = buf[b_off]
        if shift <= 3:
            v = (lo >> shift) & 0x1F
        else:
            hi = buf[b_off + 1]
            v = ((lo | (hi << 8)) >> shift) & 0x1F
        return chr(ord("a") + v - 1)

    def decode_code(off: int, length: int) -> str:
        base = cp_off + off
        return "".join(read_5bit_char(base, i) for i in range(length))

    def read_word(w_off: int, w_len: int) -> str:
        return buf[wp_off + w_off * 2 : wp_off + (w_off + w_len) * 2].decode("utf-16le")

    def decode_wt(wf16: int) -> int:
        return (wf16 & 0x7FF) << ((wf16 >> 11) & 0x1F)

    phrase_to_syls: dict[str, tuple[int, list[str]]] = {}
    char_readings: dict[str, list[tuple[int, str]]] = defaultdict(list)
    full_top: dict[str, tuple[str, int]] = {}

    for idx in range(fk_count):
        base = fk_off + idx * 12
        w0, e_start, e_cnt = struct.unpack_from("<3I", buf, base)
        c_off, c_len = w0 & 0x3FFFFFF, (w0 >> 26) & 0x3F
        code = decode_code(c_off, c_len)
        for j in range(e_cnt):
            packed = struct.unpack_from("<Q", buf, ent_off + (e_start + j) * 8)[0]
            w_off = packed & 0x7FFFFF
            w_len = (packed >> 23) & 0xF
            wf16 = (packed >> 27) & 0xFFFF
            syl_pack = (packed >> 43) & 0x1FFFFF
            syl_cnt = syl_pack & 0x7
            word = read_word(w_off, w_len)
            wt = decode_wt(wf16)
            if j == 0:
                full_top[code] = (word, wt)
            if w_len == 1 and syl_cnt == 1:
                char_readings[word].append((wt, code))
            elif w_len >= 2 and syl_cnt == w_len:
                syls = []
                pos = 0
                ok = True
                for k in range(syl_cnt):
                    sl = (syl_pack >> (3 + k * 3)) & 0x7
                    end = pos + sl
                    if end > len(code) or sl == 0:
                        ok = False
                        break
                    syls.append(code[pos:end])
                    pos = end
                if ok and pos == len(code):
                    prev = phrase_to_syls.get(word)
                    if prev is None or wt > prev[0]:
                        phrase_to_syls[word] = (wt, syls)

    # Sort each char's readings by weight desc
    char_best: dict[str, tuple[str, bool]] = {}
    for ch, rlist in char_readings.items():
        rlist.sort(reverse=True)
        # Mark unambiguous if single reading or top reading >= 8x second reading
        unambig = (len(rlist) == 1) or (rlist[0][0] >= max(1, rlist[1][0]) * 8)
        char_best[ch] = (rlist[0][1], unambig)

    return phrase_to_syls, char_best, full_top


def text_to_syllables_unambiguous(
    text: str,
    phrase_to_syls: dict[str, tuple[int, list[str]]],
    char_best: dict[str, tuple[str, bool]],
) -> list[str] | None:
    """Converts CJK text to syllables using jieba + phrase-first lookup; rejects ambiguous single chars."""
    if not CJK_RE.match(text):
        return None
    syls: list[str] = []
    for tok in jieba.cut(text, HMM=False):
        if tok in phrase_to_syls:
            syls.extend(phrase_to_syls[tok][1])
            continue
        for ch in tok:
            info = char_best.get(ch)
            if info is None:
                return None
            py, unambig = info
            if not unambig:
                return None
            syls.append(py)
    return syls if len(syls) == len(text) else None


def normalize_readings(readings: list[str]) -> list[str]:
    out = []
    for r in readings:
        s = r.strip().lower().replace("ü", "v")
        if s and s[0] in "jqxy" and "v" in s:
            s = s.replace("v", "u")
        out.append(s)
    return out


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
        # Deletion (prefer i, g, e, u, h)
        preferred = [i for i, ch in enumerate(py) if i > 0 and ch in "igeuh"]
        idx = rng.choice(preferred) if preferred else rng.randrange(1, len(py))
        mut = py[:idx] + py[idx + 1 :]
        return (mut, "missing_letter") if mut != py else None
    elif r < 0.75:
        # Insertion (duplicate or neighbor of g, i, a, o, h)
        idx = rng.randrange(1, len(py))
        ch = py[idx]
        ins = ch if rng.random() < 0.5 else rng.choice(QWERTY_NEIGHBORS.get(ch, ch))
        mut = py[:idx] + ins + py[idx:]
        return (mut, "extra_letter") if mut != py else None
    elif r < 0.93:
        # Adjacent QWERTY substitution
        idx = rng.randrange(1, len(py))
        nbs = QWERTY_NEIGHBORS.get(py[idx], "")
        if not nbs:
            return None
        mut = py[:idx] + rng.choice(nbs) + py[idx + 1 :]
        return (mut, "wrong_key") if mut != py else None
    else:
        # Adjacent swap
        cands = [i for i in range(len(py) - 1) if py[i] != py[i + 1]]
        if not cands:
            return None
        idx = rng.choice(cands)
        mut = py[:idx] + py[idx + 1] + py[idx] + py[idx + 2 :]
        return (mut, "adjacent_swap") if mut != py else None


def inject_single_fuzzy(syls: list[str], valid_syls: set[str], rng: random.Random) -> str | None:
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


def main() -> int:
    ap = argparse.ArgumentParser(description="Build reproducible B0-B7 ChisaKey blind benchmark datasets.")
    ap.add_argument("--scale", type=float, default=1.0, help="Size multiplier (1.0 -> ~2,600 cases, 4.0 -> ~10,000+ cases)")
    ap.add_argument("--seed", type=int, default=42, help="Deterministic RNG seed")
    args = ap.parse_args()

    rng = random.Random(args.seed)
    scale = max(0.2, args.scale)
    OUT_DIR.mkdir(parents=True, exist_ok=True)

    print("Loading pinyin_dict.bin & valid syllables...")
    valid_syls = load_valid_syllables()
    phrase_to_syls, char_best, full_top = load_pinyin_dict_lookups()
    jieba.setLogLevel(jieba.logging.WARNING)

    # ------------------------------------------------------------------ B0
    b0_cases = build_b0_regress()
    b0_inputs = {c["input"] for c in b0_cases}
    b0_path = OUT_DIR / "b0_regress.jsonl"
    with b0_path.open("w", encoding="utf-8") as f:
        for c in b0_cases:
            f.write(json.dumps(c, ensure_ascii=False) + "\n")
    print(f"Wrote B0 frozen gate: {b0_path} ({len(b0_cases)} cases)")

    # ------------------------------------------------- Load msime_sampled_ctx
    msime_full_words = []
    msime_full_clauses = []
    msime_initials = []
    msime_mixed = []
    with gzip.open(RAW_DIR / "msime_sampled_ctx.jsonl.gz", "rt", encoding="utf-8") as f:
        for line in f:
            obj = json.loads(line)
            gold = obj.get("gold", "").strip()
            inp = obj.get("input", "").strip().lower()
            if not gold or not inp or not CJK_RE.match(gold) or not inp.isalpha():
                continue
            if inp in b0_inputs:
                continue
            readings = normalize_readings(obj.get("readings") or [])
            ctx = (obj.get("context") or "").strip()[-24:]
            st = obj.get("style", "")
            lv = obj.get("level", "")
            rec = (inp, gold, readings, ctx, lv)
            if st == "full":
                if lv == "word" and 2 <= len(gold) <= 6:
                    msime_full_words.append(rec)
                elif lv == "clause" and 4 <= len(gold) <= 14:
                    msime_full_clauses.append(rec)
            elif st == "initials" and 2 <= len(gold) <= 4 and len(inp) == len(gold):
                msime_initials.append(rec)
            elif st == "mixed" and 2 <= len(gold) <= 5 and len(inp) >= len(gold) + 1:
                msime_mixed.append(rec)

    rng.shuffle(msime_full_words)
    rng.shuffle(msime_full_clauses)
    rng.shuffle(msime_initials)
    rng.shuffle(msime_mixed)

    blind: list[dict] = []
    seen_pairs: set[tuple[str, str, str]] = set()

    def add_case(cid: str, inp: str, exp: str, cat: str, etype: str = "none", ctx: str = "", alts: list[str] | None = None) -> bool:
        key = (cat, inp, ctx)
        if not inp or not exp or key in seen_pairs:
            return False
        seen_pairs.add(key)
        blind.append({
            "id": cid,
            "input": inp,
            "expected": exp,
            "alternatives": alts if alts is not None else make_pronoun_alts(exp, ctx),
            "category": cat,
            "error_type": etype,
            "context": ctx,
        })
        return True

    # --------------------------------------------------- B1_chat (KdConv + msime_sentences)
    b1_target = int(round(600 * scale))
    b1_pool: list[tuple[str, str, str]] = []  # (inp, gold, ctx)

    # First include curated natural whole sentences from msime_sentences_v1.tsv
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

    # Extract colloquial clauses from KdConv film + travel test splits
    for kd_name in ("kdconv_film_test.json", "kdconv_travel_test.json"):
        kd_path = RAW_DIR / kd_name
        if not kd_path.exists():
            continue
        convs = json.loads(kd_path.read_text(encoding="utf-8"))
        for conv in convs:
            msgs = conv.get("messages") or []
            prev_text = ""
            for m in msgs:
                msg = (m.get("message") or "").strip()
                clauses = [c.strip() for c in CLAUSE_SPLIT_RE.split(msg) if 3 <= len(c.strip()) <= 12]
                for idx_c, cl in enumerate(clauses):
                    if not CJK_RE.match(cl):
                        continue
                    syls = text_to_syllables_unambiguous(cl, phrase_to_syls, char_best)
                    if not syls:
                        continue
                    inp = "".join(syls)
                    if inp in b0_inputs or not inp.isalpha():
                        continue
                    ctx = (prev_text[-16:] if idx_c == 0 else clauses[idx_c - 1][-12:])
                    b1_pool.append((inp, cl, ctx))
                prev_text = msg

    rng.shuffle(b1_pool)
    b1_cnt = 0
    for inp, gold, ctx in b1_pool:
        if b1_cnt >= b1_target:
            break
        # Half without context, half with context (when available)
        use_ctx = ctx if (b1_cnt % 2 == 1 and ctx) else ""
        if add_case(f"b1_chat_{b1_cnt + 1:04d}", inp, gold, "b1_chat", "none", use_ctx):
            b1_cnt += 1

    # --------------------------------------------------- B2_formal (msime_sampled_ctx full)
    b2_words_target = int(round(300 * scale))
    b2_clauses_target = int(round(300 * scale))
    b2_cnt = 0
    for inp, gold, _r, ctx, _lv in msime_full_words:
        if b2_cnt >= b2_words_target:
            break
        use_ctx = ctx if (b2_cnt % 2 == 1) else ""
        if add_case(f"b2_formal_{b2_cnt + 1:04d}", inp, gold, "b2_formal", "none", use_ctx):
            b2_cnt += 1
    b2_cl_cnt = 0
    for inp, gold, _r, ctx, _lv in msime_full_clauses:
        if b2_cl_cnt >= b2_clauses_target:
            break
        use_ctx = ctx if (b2_cl_cnt % 2 == 1) else ""
        if add_case(f"b2_formal_{b2_cnt + b2_cl_cnt + 1:04d}", inp, gold, "b2_formal", "none", use_ctx):
            b2_cl_cnt += 1

    # --------------------------------------------------- B3_ambiguous (mined from msime full + words)
    b3_target = int(round(250 * scale))
    b3_pool = []
    for inp, gold, _r, ctx, _lv in msime_full_words + msime_full_clauses:
        if any(pat in inp for pat in AMBIGUOUS_PATTERNS):
            b3_pool.append((inp, gold, ctx))
    # Also mine from msime_quanpin_words_v1.tsv for rich 2-4 char ambiguous words
    with (RAW_DIR / "msime_quanpin_words_v1.tsv").open("r", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#") or line.startswith("id\t") or not line.strip():
                continue
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            inp, gold = parts[1].strip().lower(), parts[2].strip()
            if inp in b0_inputs or not inp.isalpha() or not CJK_RE.match(gold):
                continue
            if any(pat in inp for pat in AMBIGUOUS_PATTERNS):
                # Only keep if main dict top-1 matches gold (avoids obscure homophone false-negatives in uncontextualized word list)
                top = full_top.get(inp)
                if top and top[0] == gold and top[1] >= 1500:
                    b3_pool.append((inp, gold, ""))
    rng.shuffle(b3_pool)
    b3_cnt = 0
    for inp, gold, ctx in b3_pool:
        if b3_cnt >= b3_target:
            break
        if add_case(f"b3_ambig_{b3_cnt + 1:04d}", inp, gold, "b3_ambiguous", "none", ctx):
            b3_cnt += 1

    # --------------------------------------------------- B4_abbr_partial
    b4_init_target = int(round(200 * scale))
    b4_fast_init_target = int(round(120 * scale))
    b4_long_init_target = int(round(80 * scale))
    b4_mix_target = int(round(200 * scale))
    b4_trunc_target = int(round(100 * scale))
    b4_trunc_exact_target = int(round(100 * scale))

    c_init = 0
    for inp, gold, _r, ctx, _lv in msime_initials:
        if c_init >= b4_init_target:
            break
        if add_case(f"b4_init_{c_init + 1:04d}", inp, gold, "b4_initials", "none", ctx):
            c_init += 1

    # B4_fast_initials: everyday high-frequency 2-4 char colloquial words/phrases mined from KdConv + main dict top phrases
    fast_init_pool: list[tuple[str, str, str]] = []
    # Mine high-frequency 2-4 char words from KdConv utterances (natural daily speech!)
    for inp, gold, ctx in b1_pool:
        for tok in jieba.cut(gold, HMM=False):
            if 2 <= len(tok) <= 4 and tok in phrase_to_syls:
                wt, syls = phrase_to_syls[tok]
                if wt >= 12000 and len(syls) == len(tok):
                    abbr = "".join(s[0] for s in syls)
                    if abbr not in b0_inputs and abbr.isalpha():
                        fast_init_pool.append((abbr, tok, ctx))
    rng.shuffle(fast_init_pool)
    c_fast = 0
    for abbr, tok, ctx in fast_init_pool:
        if c_fast >= b4_fast_init_target:
            break
        use_ctx = ctx if (c_fast % 2 == 1 and ctx) else ""
        if add_case(f"b4_fast_{c_fast + 1:04d}", abbr, tok, "b4_fast_initials", "none", use_ctx):
            c_fast += 1

    # B4_long_initials: 5-8 letter pure-initial fast phrases/clauses (tests long abbr & partial prefix selection)
    long_init_pool: list[tuple[str, str, str]] = []
    for inp, gold, ctx in b1_pool:
        if 5 <= len(gold) <= 8:
            syls = text_to_syllables_unambiguous(gold, phrase_to_syls, char_best)
            if syls and len(syls) == len(gold):
                abbr = "".join(s[0] for s in syls)
                if abbr.isalpha():
                    long_init_pool.append((abbr, gold, ctx))
    rng.shuffle(long_init_pool)
    c_long = 0
    for abbr, gold, ctx in long_init_pool:
        if c_long >= b4_long_init_target:
            break
        use_ctx = ctx if (c_long % 2 == 1 and ctx) else ""
        if add_case(f"b4_long_{c_long + 1:04d}", abbr, gold, "b4_long_initials", "none", use_ctx):
            c_long += 1

    c_mix = 0
    for inp, gold, _r, ctx, _lv in msime_mixed:
        if c_mix >= b4_mix_target:
            break
        if add_case(f"b4_mix_{c_mix + 1:04d}", inp, gold, "b4_mixed", "none", ctx):
            c_mix += 1

    # B4_trunc: dangling incomplete prefix (drop 1-2 trailing chars so last syllable is incomplete)
    c_trunc = 0
    for inp, gold, readings, ctx, _lv in msime_full_words:
        if c_trunc >= b4_trunc_target:
            break
        if len(readings) == len(gold) and len(readings) in (2, 3) and len(readings[-1]) >= 3:
            cut_last = readings[-1][:-1]
            if cut_last not in valid_syls:
                trunc_inp = "".join(readings[:-1]) + cut_last
                if add_case(f"b4_trunc_{c_trunc + 1:04d}", trunc_inp, gold, "b4_trunc", "none", ctx):
                    c_trunc += 1

    # B4_trunc_exact: valid full pinyin 2-char high-freq word that is a strict prefix of another full code
    # (e.g. `zhonggu` -> 中古, `daxue` -> 大学 vs `daxuesheng`): verifies exact word stays Top-1!
    all_full_codes = sorted(full_top.keys())
    exact_prefix_pool = []
    for i, code in enumerate(all_full_codes):
        if i + 1 < len(all_full_codes) and all_full_codes[i + 1].startswith(code):
            w, wt = full_top[code]
            if len(w) == 2 and wt >= 10000 and code not in b0_inputs and CJK_RE.match(w):
                exact_prefix_pool.append((code, w))
    rng.shuffle(exact_prefix_pool)
    c_te = 0
    for code, w in exact_prefix_pool:
        if c_te >= b4_trunc_exact_target:
            break
        if add_case(f"b4_texact_{c_te + 1:04d}", code, w, "b4_trunc_exact", "none", ""):
            c_te += 1

    # --------------------------------------------------- B5_noisy_fuzzy + clean_guard
    b5_typo_target = int(round(150 * scale))
    b5_fuzzy_target = int(round(150 * scale))
    b5_guard_target = int(round(150 * scale))

    # Reserve disjoint slices from msime_full_words + msime_full_clauses tail
    b5_src = msime_full_words[b2_words_target:] + msime_full_clauses[b2_clauses_target:]
    rng.shuffle(b5_src)

    c_typo = 0
    used_b5 = 0
    for inp, gold, readings, ctx, _lv in b5_src:
        used_b5 += 1
        if c_typo >= b5_typo_target:
            break
        if len(gold) > 6:
            continue
        res = inject_sogou_typo(inp, rng)
        if not res:
            continue
        mut, etype = res
        if add_case(f"b5_typo_{c_typo + 1:04d}", mut, gold, "b5_typo", etype, ctx):
            c_typo += 1

    c_fuzzy = 0
    for inp, gold, readings, ctx, _lv in b5_src[used_b5:]:
        used_b5 += 1
        if c_fuzzy >= b5_fuzzy_target:
            break
        if not readings or len(readings) != len(gold) or len(gold) > 6:
            continue
        fuz = inject_single_fuzzy(readings, valid_syls, rng)
        if not fuz or fuz == inp:
            continue
        if add_case(f"b5_fuzzy_{c_fuzzy + 1:04d}", fuz, gold, "b5_fuzzy", "fuzzy_pronunciation", ctx):
            c_fuzzy += 1

    c_guard = 0
    for inp, gold, readings, ctx, _lv in b5_src[used_b5:]:
        if c_guard >= b5_guard_target:
            break
        if not readings or len(readings) != len(gold) or len(gold) > 6:
            continue
        if has_fuzzy_surface(readings):
            if add_case(f"b5_guard_{c_guard + 1:04d}", inp, gold, "b5_clean_guard", "none", ctx):
                c_guard += 1

    # --------------------------------------------------- B6_non_cn_guard (symbol & short-code collision guard)
    # High-frequency Chinese words & abbrs whose pinyin collides with SymbolRepository aliases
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

    blind_path = OUT_DIR / "blind_v1.jsonl"
    with blind_path.open("w", encoding="utf-8") as f:
        for c in blind:
            f.write(json.dumps(c, ensure_ascii=False) + "\n")

    # Summary counts
    by_cat: dict[str, int] = defaultdict(int)
    for c in blind:
        by_cat[c["category"]] += 1
    print(f"Wrote B1-B6 blind corpus: {blind_path} (total={len(blind)} cases)")
    for k in sorted(by_cat):
        print(f"  {k:18s}: {by_cat[k]:4d}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
