#!/usr/bin/env python3
"""
Builds two zero-GC, uncompressed mmap-ready binary assets for ChisaKey (~20 MB Release tier):
  1. app/src/main/assets/pinyin_dict.bin   (magic "CKPD", v3)
  2. app/src/main/assets/pinyin_bigram.bin (magic "CKBG", v1)

Supports compiling directly from CC-BY-4.0 Wanxiang Pinyin (`amzxyz/rime-wanxiang-data`,
`dict-nightly` release) via `--wanxiang-dir <unpacked_dicts_dir>`.
Raw source corpora (such as legacy `pinyin_dict_source.tsv.gz`) are intentionally excluded
from Git per `docs/ASSETS_MANIFEST.md` section 3; keep unpacked corpora outside the repo.
"""

from __future__ import annotations

import argparse
import gzip
import math
import os
import shutil
import struct
import unicodedata
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
SCRIPTS = ROOT / "scripts"
SRC_GZ = SCRIPTS / "pinyin_dict_source.tsv.gz"
DICT_OUT = ASSETS / "pinyin_dict.bin"
BIGRAM_OUT = ASSETS / "pinyin_bigram.bin"


def ensure_source_backup() -> None:
    SCRIPTS.mkdir(parents=True, exist_ok=True)
    if SRC_GZ.exists():
        return
    if not DICT_OUT.exists():
        return
    with open(DICT_OUT, "rb") as f:
        magic = f.read(2)
    if magic == b"\x1f\x8b":
        shutil.copy2(DICT_OUT, SRC_GZ)
        print(f"Backed up original gzip dictionary to {SRC_GZ}")


def encode_weight_f16(weight: int) -> int:
    """Packs non-negative 32-bit int into 16 bits: 5-bit shift + 11-bit mantissa."""
    w = max(0, min(weight, 0x7FFFFFFF))
    if w < 2048:
        return w
    bit_len = w.bit_length()
    shift = bit_len - 11
    mant = w >> shift
    if shift > 31:
        shift = 31
        mant = 2047
    return (shift << 11) | (mant & 0x7FF)


def pack_5bit_code(code: str) -> bytes:
    """Packs lowercase ASCII 'a'..'z' string into ceil(len*5/8) bytes (LSB-first per code)."""
    bits = 0
    bit_count = 0
    out = bytearray()
    for ch in code:
        val = ord(ch) - ord("a") + 1
        assert 1 <= val <= 26, f"Non-alpha char in code: {code!r}"
        bits |= val << bit_count
        bit_count += 5
        while bit_count >= 8:
            out.append(bits & 0xFF)
            bits >>= 8
            bit_count -= 8
    if bit_count > 0:
        out.append(bits & 0xFF)
    return bytes(out)


def fnv1a_64_utf16(s: str) -> int:
    """Deterministic signed 64-bit FNV-1a over UTF-16 code units (identical to Kotlin Char loop)."""
    h = 0xCBF29CE484222325
    for ch in s:
        c = ord(ch)
        h ^= c & 0xFF
        h = (h * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
        h ^= (c >> 8) & 0xFF
        h = (h * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    if h >= (1 << 63):
        h -= (1 << 64)
    return h


def normalize_syllable(raw_syl: str) -> str:
    """Strips Unicode tone marks and normalizes ü -> v (after l/n) or u (after j/q/x/y)."""
    s = raw_syl.strip().lower()
    if not s:
        return ""
    if ";" in s:
        s = s.split(";", 1)[0]
    out = []
    for ch in s:
        if ch in "ǖǘǚǜü":
            out.append("v")
        elif "a" <= ch <= "z":
            out.append(ch)
        else:
            decomp = unicodedata.normalize("NFD", ch)
            for c in decomp:
                if unicodedata.category(c) != "Mn" and "a" <= c <= "z":
                    out.append(c)
    res = "".join(out)
    if res and res[0] in "jqxy" and "v" in res:
        res = res.replace("v", "u")
    if res == "ng" or res == "m" or res == "n":
        return ""
    return res


def is_bmp_cjk_word(word: str) -> bool:
    if not word or len(word) > 15:
        return False
    for ch in word:
        cp = ord(ch)
        if cp > 0xFFFF:
            return False
        if not (0x3400 <= cp <= 0x9FFF or 0xF900 <= cp <= 0xFAFF):
            return False
    return True


def parse_yaml_dict(path: Path) -> list[tuple[str, list[str], int]]:
    out: list[tuple[str, list[str], int]] = []
    in_body = False
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            s = line.strip()
            if not in_body:
                if s == "...":
                    in_body = True
                continue
            if not s or s.startswith("#"):
                continue
            parts = s.split("\t")
            if len(parts) < 2:
                continue
            word = parts[0].strip()
            if not is_bmp_cjk_word(word):
                continue
            raw_syls = [p for p in parts[1].strip().split(" ") if p]
            if not raw_syls or len(raw_syls) > 6 or len(raw_syls) != len(word):
                continue
            syls = [normalize_syllable(p) for p in raw_syls]
            if any(not x or len(x) > 6 or not x.isascii() or not x.isalpha() for x in syls):
                continue
            weight = 1
            if len(parts) >= 3:
                w_str = parts[2].strip().rstrip("%")
                if w_str.isdigit():
                    weight = int(w_str)
            out.append((word, syls, max(1, weight)))
    return out


def load_wanxiang_curated_abbrs(wanxiang_dir: Path) -> dict[str, list[str]]:
    """Loads curated high-frequency (abbr -> ordered list of words) from abbrev.dict.yaml."""
    res: dict[str, list[str]] = defaultdict(list)
    p = next(wanxiang_dir.rglob("abbrev.dict.yaml"), None)
    if p is None:
        return res
    in_body = False
    with p.open("r", encoding="utf-8") as f:
        for line in f:
            s = line.strip()
            if not in_body:
                if s == "...":
                    in_body = True
                continue
            if not s or s.startswith("#"):
                continue
            parts = s.split("\t")
            if len(parts) < 2:
                continue
            word = parts[0].strip()
            abbr = parts[1].strip().lower()
            if is_bmp_cjk_word(word) and 2 <= len(abbr) <= 6 and abbr.isascii() and abbr.isalpha():
                if word not in res[abbr]:
                    res[abbr].append(word)
    return res


def load_legacy_source_entries():
    entries = []
    if not SRC_GZ.exists():
        return entries
    with gzip.open(SRC_GZ, "rt", encoding="utf-8") as f:
        for line in f:
            line = line.rstrip("\r\n")
            if not line:
                continue
            parts = line.split("\t")
            if len(parts) < 2:
                continue
            word = parts[0]
            py_field = parts[1]
            weight = int(parts[2]) if len(parts) >= 3 and parts[2].isdigit() else 1
            syls = [p.lower() for p in py_field.split(" ") if p]
            if not syls or len(syls) > 6 or len(word) > 15:
                continue
            if any(len(s) > 6 or not s.isalpha() or not s.isascii() for s in syls):
                continue
            full_code = "".join(syls)
            abbr_code = "".join(s[0] for s in syls)
            entries.append((word, full_code, abbr_code, syls, weight))
    return entries


def load_wanxiang_entries(wanxiang_dir: Path, tier: str = "default"):
    """
    Loads and merges CC-BY-4.0 Wanxiang tables:
      - `zi.dict.yaml` (all clean BMP single characters, summed across tones)
      - `jichu.dict.yaml` (full 1.56M phrase table for Bigram mining, filtered by tier)
      - `diming.dict.yaml` (place names)
      - `cuoyin.dict.yaml` (common mispronunciation phrases)
      - in `full50` tier: also `duoyin.dict.yaml` (polyphone phrases) and `fangyan.dict.yaml`
    Returns `(dict_entries, all_bigram_entries, curated_abbrs)`.
    """
    full50 = (tier == "full50")
    merged_all: dict[tuple[str, tuple[str, ...]], int] = {}

    def ingest(items: list[tuple[str, list[str], int]], scale: float = 1.0) -> None:
        for word, syls, wt in items:
            key = (word, tuple(syls))
            scaled = max(1, int(round(wt * scale)))
            merged_all[key] = merged_all.get(key, 0) + scaled

    zi_path = next(wanxiang_dir.rglob("zi.dict.yaml"), None)
    jichu_path = next(wanxiang_dir.rglob("jichu.dict.yaml"), None)
    diming_path = next(wanxiang_dir.rglob("diming.dict.yaml"), None)
    cuoyin_path = next(wanxiang_dir.rglob("cuoyin.dict.yaml"), None)
    duoyin_path = next(wanxiang_dir.rglob("duoyin.dict.yaml"), None)
    fangyan_path = next(wanxiang_dir.rglob("fangyan.dict.yaml"), None)
    assert zi_path and jichu_path, f"Missing zi.dict.yaml or jichu.dict.yaml in {wanxiang_dir}"

    print(f"Parsing {zi_path.name} (tier={tier})...")
    ingest(parse_yaml_dict(zi_path), scale=1.0)
    print(f"Parsing {jichu_path.name}...")
    ingest(parse_yaml_dict(jichu_path), scale=1.0)
    if diming_path:
        dm_min = 50 if full50 else 60
        print(f"Parsing {diming_path.name} (min_wt={dm_min})...")
        ingest([x for x in parse_yaml_dict(diming_path) if x[2] >= dm_min and len(x[0]) <= 5], scale=1.0)
    if cuoyin_path:
        print(f"Parsing {cuoyin_path.name}...")
        ingest(parse_yaml_dict(cuoyin_path), scale=0.6)
    if full50 and duoyin_path:
        print(f"Parsing {duoyin_path.name}...")
        ingest(parse_yaml_dict(duoyin_path), scale=1.0)
    if full50 and fangyan_path:
        print(f"Parsing {fangyan_path.name}...")
        ingest(parse_yaml_dict(fangyan_path), scale=0.8)

    # Blend any missing common 1..2 char legacy entries at low fallback weight so zero regression
    legacy = load_legacy_source_entries()
    for word, _, _, syls, wt in legacy:
        if len(word) <= 2 and is_bmp_cjk_word(word) and len(syls) == len(word):
            key = (word, tuple(syls))
            if key not in merged_all:
                merged_all[key] = max(1, min(wt, 120))

    curated_abbrs = load_wanxiang_curated_abbrs(wanxiang_dir)
    curated_words = {w for lst in curated_abbrs.values() for w in lst}

    if full50:
        min_l2, min_l3, min_l4, min_l56 = 42, 440, 560, 950
    else:
        min_l2, min_l3, min_l4, min_l56 = 50, 560, 680, 1200

    all_bigram_entries = []
    dict_entries = []
    for (word, syl_tuple), weight in merged_all.items():
        syls = list(syl_tuple)
        full_code = "".join(syls)
        abbr_code = "".join(s[0] for s in syls)
        rec = (word, full_code, abbr_code, syls, weight)
        all_bigram_entries.append(rec)

        L = len(word)
        keep = (
            L == 1
            or (word in curated_words)
            or (L == 2 and weight >= min_l2)
            or (L == 3 and weight >= min_l3)
            or (L == 4 and weight >= min_l4)
            or (L in (5, 6) and weight >= min_l56)
        )
        if keep:
            dict_entries.append(rec)

    print(
        f"Wanxiang merged ({tier}): total_for_bigram={len(all_bigram_entries)}, "
        f"kept_for_dict={len(dict_entries)}, curated_abbr_keys={len(curated_abbrs)}"
    )
    return dict_entries, all_bigram_entries, curated_abbrs


def build_dict_binary(entries, curated_abbrs: dict[str, list[str]] | None = None):
    by_full: dict[str, list] = defaultdict(list)
    for item in entries:
        by_full[item[1]].append(item)

    # Sort entries inside every fullCode bucket by weight DESC so lookupFull() is already ranked!
    sorted_full_keys = sorted(by_full.keys())
    for code in sorted_full_keys:
        by_full[code].sort(key=lambda x: (-x[4], len(x[0]), x[0]))

    # Deduplicated UTF-16LE word pool
    word_pool_chars: list[str] = []
    word_to_off: dict[str, int] = {}
    cur_char_off = 0

    def utf16_len(s: str) -> int:
        return len(s.encode("utf-16-le")) // 2

    def intern_word(w: str) -> tuple[int, int]:
        nonlocal cur_char_off
        u_len = utf16_len(w)
        off = word_to_off.get(w)
        if off is not None:
            return off, u_len
        off = cur_char_off
        word_to_off[w] = off
        word_pool_chars.append(w)
        cur_char_off += u_len
        return off, u_len

    packed_entries: list[int] = []
    full_key_records = []
    # CRITICAL FIX: Collect ALL candidate postings per abbr (NO premature alphabetical truncation!)
    abbr_map: dict[str, list[tuple[int, str, int]]] = defaultdict(list)
    initial_map: dict[str, list[tuple[int, str, int]]] = defaultdict(list)
    char_to_py_best: dict[tuple[int, int], int] = {}

    for fk_idx, code in enumerate(sorted_full_keys):
        group = by_full[code]
        entry_start = len(packed_entries)
        for word, full_code, abbr_code, syls, weight in group:
            w_off, w_len = intern_word(word)
            if w_len > 15:
                continue
            w_f16 = encode_weight_f16(weight)
            syl_count = len(syls)
            syl_pack = syl_count & 0x7
            for k, s in enumerate(syls):
                syl_pack |= (len(s) & 0x7) << (3 + k * 3)
            assert w_off < (1 << 23), f"word pool exceeded 8.38M chars: {w_off}"
            # CKPD v3 entry packing (64-bit):
            # bits 0..22  (23b): wOff
            # bits 23..26 (4b):  wLen
            # bits 27..42 (16b): wF16
            # bits 43..63 (21b): sylPack
            packed = (
                (w_off & 0x7FFFFF)
                | ((w_len & 0xF) << 23)
                | ((w_f16 & 0xFFFF) << 27)
                | ((syl_pack & 0x1FFFFF) << 43)
            )
            e_idx = len(packed_entries)
            packed_entries.append(packed)

            if 2 <= syl_count <= 6:
                abbr_map[abbr_code].append((weight, word, e_idx))
            if syl_count == 1 and len(full_code) > 0:
                initial_map[full_code[0]].append((weight, word, e_idx))
                if len(word) == 1:
                    cp = ord(word)
                    if cp <= 0xFFFF:
                        key = (cp, fk_idx)
                        if weight > char_to_py_best.get(key, -1):
                            char_to_py_best[key] = weight

        full_key_records.append((code, entry_start, len(packed_entries) - entry_start))

    assert len(packed_entries) < (1 << 24), f"entryCount exceeded 16.7M: {len(packed_entries)}"

    # CKPD v4 5-bit packed code pool + 8-byte (<Q) fullKeys & abbrKeys
    code_pool = bytearray()
    full_key_bin = bytearray()
    for code, e_start, e_count in full_key_records:
        c_bytes = pack_5bit_code(code)
        c_off = len(code_pool)
        code_pool.extend(c_bytes)
        assert c_off < (1 << 24), f"code_pool overflow: {c_off}"
        assert len(code) < 64
        assert e_start < (1 << 21), f"e_start overflow: {e_start}"
        assert e_count < (1 << 13), f"e_count overflow: {e_count}"
        packed_fk = (
            (c_off & 0xFFFFFF)
            | ((len(code) & 0x3F) << 24)
            | ((e_start & 0x1FFFFF) << 30)
            | ((e_count & 0x1FFF) << 51)
        )
        full_key_bin.extend(struct.pack("<Q", packed_fk))

    curated_abbrs = curated_abbrs or {}
    sorted_abbr_keys = sorted(abbr_map.keys())
    abbr_key_bin = bytearray()
    abbr_postings_bin = bytearray()
    posting_cursor = 0
    for abbr in sorted_abbr_keys:
        raw_list = abbr_map[abbr]
        curated_order = curated_abbrs.get(abbr)
        if curated_order:
            curated_set_for_abbr = set(curated_order)
            # Mild 1.15x boost for curated abbreviations, always respecting real corpus frequency!
            raw_list.sort(key=lambda x: -(x[0] * (1.15 if x[1] in curated_set_for_abbr else 1.0)))
        else:
            raw_list.sort(key=lambda x: -x[0])

        # Deduplicate words inside each abbr bucket and keep up to 48 top postings!
        seen_w = set()
        postings = []
        max_per_abbr = 48 if len(abbr) <= 3 else 24
        for _, w, e_idx in raw_list:
            if w in seen_w:
                continue
            seen_w.add(w)
            postings.append(e_idx)
            if len(postings) >= max_per_abbr:
                break

        c_bytes = pack_5bit_code(abbr)
        c_off = len(code_pool)
        code_pool.extend(c_bytes)
        assert c_off < (1 << 24)
        assert len(abbr) < 32
        assert posting_cursor < (1 << 21)
        assert len(postings) < (1 << 14)
        packed_ak = (
            (c_off & 0xFFFFFF)
            | ((len(abbr) & 0x1F) << 24)
            | ((posting_cursor & 0x1FFFFF) << 29)
            | ((len(postings) & 0x3FFF) << 50)
        )
        abbr_key_bin.extend(struct.pack("<Q", packed_ak))
        for e_idx in postings:
            abbr_postings_bin.append(e_idx & 0xFF)
            abbr_postings_bin.append((e_idx >> 8) & 0xFF)
            abbr_postings_bin.append((e_idx >> 16) & 0xFF)
        posting_cursor += len(postings)

    # 26 initial single-char buckets (top 36 distinct single chars per letter)
    init_offsets_bin = bytearray()
    init_postings_bin = bytearray()
    init_cursor = 0
    for ch_ord in range(ord("a"), ord("z") + 1):
        ch = chr(ch_ord)
        cand_list = sorted(initial_map.get(ch, []), key=lambda x: -x[0])
        seen_w = set()
        picked = []
        for _, w, e_idx in cand_list:
            if len(w) == 1 and w not in seen_w:
                seen_w.add(w)
                picked.append(e_idx)
                if len(picked) >= 36:
                    break
        init_offsets_bin.extend(struct.pack("<II", init_cursor, len(picked)))
        for e_idx in picked:
            init_postings_bin.extend(struct.pack("<I", e_idx))
        init_cursor += len(picked)

    # charToPinyin sorted by (unicodeChar asc, weight desc): 6 bytes/entry (<HI)
    c2p_items = sorted(char_to_py_best.items(), key=lambda kv: (kv[0][0], -kv[1]))
    c2p_bin = bytearray()
    for (cp, fk_idx), _ in c2p_items:
        c2p_bin.extend(struct.pack("<HI", cp, fk_idx))

    word_pool_bytes = "".join(word_pool_chars).encode("utf-16-le")
    entries_bytes = struct.pack(f"<{len(packed_entries)}Q", *packed_entries)

    def align4(buf: bytearray) -> None:
        while len(buf) % 4 != 0:
            buf.append(0)

    body = bytearray()
    header_size = 64

    full_keys_off = header_size + len(body)
    body.extend(full_key_bin)
    align4(body)

    entries_off = header_size + len(body)
    body.extend(entries_bytes)
    align4(body)

    word_pool_off = header_size + len(body)
    body.extend(word_pool_bytes)
    align4(body)

    code_pool_off = header_size + len(body)
    body.extend(code_pool)
    align4(body)

    abbr_keys_off = header_size + len(body)
    body.extend(abbr_key_bin)
    align4(body)

    abbr_postings_off = header_size + len(body)
    body.extend(abbr_postings_bin)
    align4(body)

    init_offsets_off = header_size + len(body)
    body.extend(init_offsets_bin)
    align4(body)

    init_postings_off = header_size + len(body)
    body.extend(init_postings_bin)
    align4(body)

    c2p_off = header_size + len(body)
    body.extend(c2p_bin)
    align4(body)

    header = struct.pack(
        "<16I",
        0x44504B43,  # "CKPD"
        4,           # version 4 (8B fullKey/abbrKey, 23b wOff, weight-sorted abbr buckets)
        len(packed_entries),
        len(sorted_full_keys),
        full_keys_off,
        entries_off,
        word_pool_off,
        code_pool_off,
        len(sorted_abbr_keys),
        abbr_keys_off,
        abbr_postings_off,
        init_offsets_off,
        init_postings_off,
        len(c2p_items),
        c2p_off,
        0,
    )
    assert len(header) == header_size

    with open(DICT_OUT, "wb") as f:
        f.write(header)
        f.write(body)

    print(
        f"Wrote {DICT_OUT.name} (CKPD v4): {os.path.getsize(DICT_OUT)/1024/1024:.2f} MB "
        f"(entries={len(packed_entries)}, fullKeys={len(sorted_full_keys)}, "
        f"abbrKeys={len(sorted_abbr_keys)}, wordPoolChars={cur_char_off}, charToPy={len(c2p_items)})"
    )


# High-signal curated Chinese syntactic, conversational & grammar bigrams
CURATED_BIGRAMS: list[tuple[str, list[tuple[str, float]]]] = [
    ("我们", [("的", 980), ("一起", 760), ("可以", 740), ("要", 720), ("去", 710), ("先", 690), ("在", 680), ("已经", 670), ("都", 660), ("现在", 650), ("今天", 640), ("需要", 630), ("应该", 620), ("会", 600), ("来", 590), ("有", 580)]),
    ("我", [("的", 980), ("觉得", 860), ("想", 840), ("们", 830), ("在", 820), ("也", 810), ("去", 800), ("要", 790), ("是", 780), ("已经", 760), ("先", 750), ("刚", 740), ("现在", 730), ("明天", 720), ("今天", 710), ("没有", 700), ("知道", 690), ("喜欢", 680), ("可以", 670)]),
    ("你", [("的", 960), ("好", 920), ("们", 840), ("看", 820), ("在", 810), ("说", 800), ("有", 790), ("要", 780), ("可以", 770), ("知道", 760), ("觉得", 750), ("今天", 740), ("现在", 730), ("先", 720), ("帮", 710), ("去", 700), ("怎么", 690), ("吃", 680)]),
    ("他", [("的", 960), ("们", 860), ("说", 830), ("在", 820), ("是", 810), ("也", 790), ("已经", 770), ("去", 760), ("有", 750), ("觉得", 740), ("现在", 720), ("自己", 710), ("不", 700)]),
    ("她", [("的", 960), ("们", 830), ("说", 820), ("在", 810), ("是", 800), ("也", 780), ("很", 760), ("已经", 750), ("去", 740), ("有", 730), ("自己", 710)]),
    ("的", [("时候", 960), ("方案", 910), ("问题", 900), ("话", 880), ("东西", 870), ("人", 860), ("地方", 850), ("意思", 840), ("效果", 830), ("感觉", 820), ("体验", 810), ("功能", 800), ("版本", 790), ("设置", 780), ("手机", 770), ("平板", 760), ("键盘", 750), ("输入法", 740), ("朋友", 730), ("时间", 720), ("原因", 710), ("办法", 700), ("想法", 690)]),
    ("地", [("说", 940), ("看", 890), ("走", 870), ("做", 860), ("笑", 850), ("想", 840), ("问", 830), ("写", 820), ("跑", 810), ("坐", 800), ("工作", 790), ("完成", 780), ("表示", 770), ("发现", 760), ("解决", 750), ("使用", 740)]),
    ("得", [("很好", 960), ("很", 940), ("不错", 920), ("太", 900), ("真", 890), ("很快", 880), ("不行", 870), ("厉害", 860), ("挺", 850), ("更", 840), ("对", 830), ("快", 820), ("多", 810), ("好", 800), ("清楚", 790), ("舒服", 780), ("开心", 770), ("早", 760), ("晚", 750)]),
    ("做", [("得", 940), ("什么", 900), ("好", 860), ("完", 840), ("一下", 820), ("了", 810), ("饭", 800), ("作业", 790), ("工作", 780), ("不到", 770), ("出来", 760), ("起来", 750), ("设计", 740)]),
    ("写", [("得", 930), ("完", 860), ("好", 850), ("一下", 820), ("代码", 810), ("作业", 800), ("文章", 790), ("出来", 780), ("着", 760)]),
    ("说", [("得", 930), ("的", 880), ("了", 860), ("一下", 840), ("什么", 830), ("清楚", 810), ("实话", 800), ("起来", 790), ("不定", 780), ("完", 770)]),
    ("跑", [("得", 930), ("起来", 840), ("了", 820), ("步", 800), ("过去", 780), ("出来", 760)]),
    ("看", [("起来", 910), ("一下", 900), ("得", 870), ("见", 850), ("不到", 840), ("看", 830), ("电影", 820), ("视频", 810), ("书", 800), ("清楚", 790), ("完", 780), ("出来", 770), ("着", 760)]),
    ("高兴", [("地", 950), ("得", 880), ("了", 800), ("极了", 780)]),
    ("开心", [("地", 940), ("得", 870), ("了", 800), ("就好", 780)]),
    ("认真", [("地", 950), ("思考", 840), ("工作", 830), ("学习", 820), ("看", 810), ("做", 800)]),
    ("慢慢", [("地", 950), ("来", 860), ("走", 840), ("变", 820), ("习惯", 800)]),
    ("轻轻", [("地", 950), ("点", 840), ("按", 820), ("放", 800)]),
    ("迅速", [("地", 940), ("发展", 830), ("解决", 820), ("完成", 810)]),
    ("去", [("西安", 920), ("北京", 920), ("上海", 910), ("广州", 880), ("深圳", 880), ("成都", 870), ("杭州", 870), ("吃饭", 890), ("睡觉", 870), ("学校", 860), ("公司", 860), ("玩", 850), ("看", 840), ("买", 830), ("做", 820), ("找", 810), ("一下", 800)]),
    ("在", [("西安", 890), ("北京", 900), ("上海", 890), ("哪里", 880), ("这里", 870), ("家", 860), ("公司", 850), ("学校", 840), ("一起", 830), ("看", 820), ("做", 810), ("用", 800), ("外面", 790), ("网上", 780)]),
    ("今天", [("天气", 900), ("晚上", 890), ("下午", 880), ("早上", 870), ("上午", 860), ("去", 840), ("有", 830), ("要", 820), ("真", 810), ("很", 800), ("是", 790), ("怎么", 780), ("吃", 770), ("忙", 760)]),
    ("明天", [("早上", 900), ("上午", 890), ("下午", 880), ("晚上", 870), ("去", 860), ("见", 850), ("有", 840), ("要", 830), ("天气", 820), ("再", 810), ("开始", 800)]),
    ("昨天", [("晚上", 910), ("下午", 880), ("去", 850), ("看", 840), ("买", 830), ("吃", 820), ("已经", 810)]),
    ("现在", [("已经", 890), ("可以", 880), ("就", 870), ("在", 860), ("是", 850), ("有", 840), ("还", 830), ("开始", 820), ("去", 810), ("怎么", 800), ("觉得", 790)]),
    ("没有", [("问题", 940), ("时间", 900), ("办法", 890), ("关系", 880), ("想到", 860), ("必要", 850), ("意思", 840), ("人", 830), ("用", 820), ("收到", 810), ("看到", 800), ("找到", 790)]),
    ("不", [("知道", 950), ("是", 930), ("能", 920), ("会", 910), ("要", 900), ("用", 890), ("好", 880), ("行", 870), ("错", 860), ("太", 850), ("喜欢", 840), ("一样", 830), ("容易", 820), ("可能", 810), ("一定", 800), ("好意思", 790)]),
    ("非常", [("感谢", 950), ("好", 900), ("喜欢", 880), ("方便", 870), ("重要", 860), ("不错", 850), ("开心", 840), ("高兴", 830), ("舒服", 820), ("简单", 810), ("好用", 800), ("厉害", 790)]),
    ("真的", [("很", 920), ("太", 900), ("是", 890), ("好", 880), ("不错", 870), ("吗", 860), ("假", 850), ("可以", 840), ("不行", 830), ("好用", 820), ("好看", 810)]),
    ("可以", [("的", 920), ("吗", 900), ("直接", 880), ("先", 870), ("用", 860), ("一起", 850), ("看", 840), ("帮", 830), ("去", 820), ("试试", 810), ("啊", 800)]),
    ("应该", [("是", 920), ("可以", 900), ("会", 880), ("没问题", 870), ("不会", 860), ("要", 850), ("能", 840), ("已经", 830)]),
    ("已经", [("完成", 910), ("好了", 900), ("开始", 890), ("结束", 880), ("到了", 870), ("知道", 860), ("在", 850), ("买", 840), ("吃", 830), ("发", 820), ("用", 810)]),
    ("正在", [("进行", 900), ("加载", 880), ("路上", 870), ("工作", 860), ("学习", 850), ("吃饭", 840), ("看", 830), ("写", 820), ("做", 810)]),
    ("怎么", [("办", 940), ("样", 930), ("了", 910), ("回事", 900), ("用", 880), ("弄", 870), ("搞", 860), ("说", 850), ("可能", 840), ("会", 830), ("这么", 820), ("感觉", 810)]),
    ("什么", [("时候", 950), ("意思", 930), ("东西", 900), ("情况", 890), ("问题", 880), ("地方", 870), ("原因", 860), ("软件", 850), ("版本", 840), ("鬼", 820)]),
    ("为什么", [("要", 910), ("会", 900), ("不", 890), ("这么", 880), ("这样", 870), ("没有", 860), ("不能", 850)]),
    ("这个", [("问题", 930), ("方案", 910), ("时候", 900), ("功能", 890), ("东西", 880), ("版本", 870), ("地方", 860), ("软件", 850), ("效果", 840), ("键盘", 830), ("输入法", 820), ("设计", 810), ("人", 800)]),
    ("那个", [("时候", 920), ("人", 890), ("东西", 880), ("地方", 870), ("问题", 860), ("方案", 850), ("版本", 840)]),
    ("方案", [("是", 960), ("的", 910), ("可以", 880), ("需要", 860), ("比较", 850), ("实施", 830), ("设计", 820), ("不错", 810)]),
    ("解决方案", [("是", 970), ("就是", 910), ("可以", 880), ("的", 870), ("需要", 850)]),
    ("会", [("让", 930), ("有", 920), ("是", 910), ("导致", 900), ("出现", 890), ("不会", 880), ("更", 870), ("比较", 860), ("增加", 850), ("影响", 840)]),
    ("很", [("好", 940), ("多", 910), ("大", 890), ("快", 880), ("方便", 870), ("舒服", 860), ("好用", 850), ("不错", 840), ("重要", 830), ("简单", 820), ("厉害", 810), ("开心", 800), ("高", 790), ("清楚", 780)]),
    ("太", [("好了", 940), ("棒了", 910), ("厉害", 900), ("快", 880), ("慢", 870), ("贵", 860), ("难", 850), ("强", 840), ("方便", 830), ("好用", 820), ("离谱", 810)]),
    ("比较", [("好", 910), ("多", 890), ("方便", 880), ("简单", 870), ("快", 860), ("大", 850), ("舒服", 840), ("喜欢", 830), ("容易", 820), ("清楚", 810)]),
    ("有点", [("贵", 880), ("累", 870), ("慢", 860), ("卡", 850), ("难", 840), ("奇怪", 830), ("问题", 820), ("意思", 810), ("饿", 800), ("困", 790), ("多", 780)]),
    ("谢谢", [("你", 930), ("大家", 900), ("老板", 870), ("大佬", 860), ("提醒", 850), ("分享", 840), ("支持", 830), ("啦", 820)]),
    ("打开", [("设置", 920), ("微信", 900), ("浏览器", 880), ("手机", 860), ("电脑", 850), ("软件", 840), ("看一下", 830), ("开关", 820)]),
    ("发送", [("消息", 900), ("文件", 880), ("成功", 870), ("邮件", 860), ("给你", 850), ("失败", 840)]),
    ("输入", [("法", 950), ("框", 900), ("密码", 880), ("文字", 870), ("内容", 860), ("拼音", 850), ("体验", 840)]),
    ("如果", [("你", 910), ("有", 900), ("是", 890), ("没有", 880), ("可以", 870), ("需要", 860), ("我", 850), ("不", 840)]),
    ("因为", [("我", 900), ("你", 890), ("这", 880), ("有", 870), ("是", 860), ("没有", 850), ("太", 840), ("之前", 830)]),
    ("所以", [("我", 900), ("就", 890), ("才", 880), ("要", 870), ("需要", 860), ("可以", 850), ("还是", 840)]),
    ("但是", [("我", 900), ("还是", 890), ("没有", 880), ("现在", 870), ("如果", 860), ("觉得", 850), ("好像", 840)]),
    ("觉得", [("很", 910), ("不错", 900), ("可以", 890), ("还行", 880), ("挺好", 870), ("有点", 860), ("应该", 850), ("这个", 840)]),
    ("喜欢", [("这个", 890), ("看", 880), ("吃", 870), ("用", 860), ("你", 850), ("玩", 840), ("听", 830)]),
    ("希望", [("大家", 890), ("可以", 880), ("能够", 870), ("你", 860), ("以后", 850), ("早日", 840)]),
    ("一下", [("吧", 900), ("吗", 880), ("看看", 870), ("就", 860), ("好", 850), ("啊", 840), ("呢", 830)]),
    ("一起", [("去", 910), ("吃", 890), ("玩", 880), ("看", 870), ("做", 860), ("学习", 850), ("工作", 840), ("来", 830)]),
    ("一个", [("人", 920), ("问题", 900), ("方案", 890), ("功能", 880), ("地方", 870), ("朋友", 860), ("版本", 850), ("好", 840), ("新", 830)]),
    ("手机", [("和", 880), ("平板", 870), ("上", 860), ("端", 850), ("屏幕", 840), ("号", 830), ("电池", 820)]),
    ("平板", [("电脑", 920), ("和", 880), ("键盘", 870), ("模式", 860), ("上", 850), ("端", 840)]),
    ("键盘", [("布局", 900), ("手感", 890), ("快捷键", 880), ("输入", 870), ("模式", 860), ("大小", 850), ("高度", 840)]),
]


def build_bigram_binary(entries, max_vocab: int = 58_000, max_edges: int = 520_000):
    word_weight: dict[str, int] = {}
    for word, _, _, _, weight in entries:
        if weight > word_weight.get(word, 0):
            word_weight[word] = weight

    pair_score: dict[str, dict[str, float]] = defaultdict(lambda: defaultdict(float))

    for word, _, _, _, weight in entries:
        L = len(word)
        if L < 2 or weight <= 0:
            continue
        if L == 2:
            a, b = word[0], word[1]
            if weight >= 120:
                pair_score[a][b] += math.sqrt(weight) * 0.65
        else:
            best_splits = []
            for k in range(1, L):
                left = word[:k]
                right = word[k:]
                wl = word_weight.get(left, 0)
                wr = word_weight.get(right, 0)
                if wl > 0 and wr > 0:
                    balance = 1.35 if (len(left) >= 2 and len(right) >= 2) else 1.0
                    split_score = (math.log(wl + 2.0) + math.log(wr + 2.0)) * balance
                    best_splits.append((split_score, left, right))
            if best_splits:
                best_splits.sort(key=lambda x: -x[0])
                for rank, (_, left, right) in enumerate(best_splits[:2]):
                    decay = 1.0 if rank == 0 else 0.35
                    pair_score[left][right] += math.sqrt(weight) * (1.8 if len(left) >= 2 or len(right) >= 2 else 1.0) * decay

            if L >= 4:
                for k in range(1, L - 2):
                    w1 = word[:k]
                    w2 = word[k : k + 2]
                    w3 = word[k + 2 :]
                    if word_weight.get(w1, 0) > 0 and word_weight.get(w2, 0) > 0 and word_weight.get(w3, 0) > 0:
                        boost = math.sqrt(weight) * 0.55
                        pair_score[w1][w2] += boost
                        pair_score[w2][w3] += boost

    for prev_w, nexts in CURATED_BIGRAMS:
        for next_w, strength in nexts:
            pair_score[prev_w][next_w] += (strength ** 1.45) * 4.5

    candidate_edges = []
    for prev_w, next_map in pair_score.items():
        if len(prev_w) > 4:
            continue
        top_nexts = sorted(next_map.items(), key=lambda kv: -kv[1])[:24]
        total_out = sum(v for _, v in top_nexts) + 1e-6
        for rank, (next_w, raw_sc) in enumerate(top_nexts):
            if len(next_w) > 4:
                continue
            cond_prob = raw_sc / total_out
            combined = math.log(raw_sc + 1.0) * 0.72 + math.log(cond_prob + 0.01) * 1.15
            if rank < 6:
                combined += 0.45
            candidate_edges.append((combined, prev_w, next_w))

    candidate_edges.sort(key=lambda x: -x[0])

    curated_set = {(p, n) for p, lst in CURATED_BIGRAMS for n, _ in lst}
    kept_by_prev: dict[str, list[tuple[float, str]]] = defaultdict(list)
    total_kept = 0
    seen_pairs = set()

    for sc, p, n in candidate_edges:
        if (p, n) in curated_set and (p, n) not in seen_pairs:
            kept_by_prev[p].append((sc, n))
            seen_pairs.add((p, n))
            total_kept += 1

    vocab_set = set()
    for p, lst in kept_by_prev.items():
        vocab_set.add(p)
        for _, n in lst:
            vocab_set.add(n)

    # Pass 1: admit top edges while growing vocab up to max_vocab
    for sc, p, n in candidate_edges:
        if total_kept >= max_edges:
            break
        if (p, n) in seen_pairs:
            continue
        if len(kept_by_prev[p]) >= 24:
            continue
        new_words = (0 if p in vocab_set else 1) + (0 if n in vocab_set else 1)
        if len(vocab_set) + new_words > max_vocab:
            continue
        kept_by_prev[p].append((sc, n))
        seen_pairs.add((p, n))
        vocab_set.add(p)
        vocab_set.add(n)
        total_kept += 1

    # Pass 2: densify edges among the already-admitted vocab
    for sc, p, n in candidate_edges:
        if total_kept >= max_edges:
            break
        if (p, n) in seen_pairs:
            continue
        if p in vocab_set and n in vocab_set and len(kept_by_prev[p]) < 24:
            kept_by_prev[p].append((sc, n))
            seen_pairs.add((p, n))
            total_kept += 1

    sorted_vocab = sorted(vocab_set)
    assert len(sorted_vocab) <= 65535
    word_to_id = {w: idx for idx, w in enumerate(sorted_vocab)}

    all_kept_scores = [sc for lst in kept_by_prev.values() for sc, _ in lst]
    min_sc = min(all_kept_scores)
    max_sc = max(all_kept_scores)
    span_sc = max(max_sc - min_sc, 1e-6)

    def quantize_u8(sc: float) -> int:
        norm = (sc - min_sc) / span_sc
        return max(1, min(255, int(round(1 + norm * 254))))

    word_offsets = []
    word_chars = []
    cur_c = 0
    for w in sorted_vocab:
        word_offsets.append(cur_c)
        word_chars.append(w)
        cur_c += len(w.encode("utf-16-le")) // 2
    word_offsets.append(cur_c)
    word_offsets_bytes = struct.pack(f"<{len(word_offsets)}I", *word_offsets)
    word_pool_bytes = "".join(word_chars).encode("utf-16-le")

    hash_entries = [(fnv1a_64_utf16(w), idx) for idx, w in enumerate(sorted_vocab)]
    hash_entries.sort(key=lambda x: x[0])
    for i in range(1, len(hash_entries)):
        if hash_entries[i][0] == hash_entries[i - 1][0]:
            raise RuntimeError("64-bit hash collision")
    hash_table_bytes = bytearray()
    for h64, wid in hash_entries:
        hash_table_bytes.extend(struct.pack("<qH", h64, wid))

    csr_offsets = []
    edges_bytes = bytearray()
    edge_cursor = 0
    for wid, w in enumerate(sorted_vocab):
        csr_offsets.append(edge_cursor)
        outs = kept_by_prev.get(w)
        if outs:
            outs_q = sorted(
                [(quantize_u8(sc), word_to_id[nw]) for sc, nw in outs],
                key=lambda x: (-x[0], x[1]),
            )
            for q_byte, next_id in outs_q:
                edges_bytes.extend(struct.pack("<HB", next_id, q_byte))
            edge_cursor += len(outs_q)
    csr_offsets.append(edge_cursor)
    csr_offsets_bytes = struct.pack(f"<{len(csr_offsets)}I", *csr_offsets)

    def align4(buf: bytearray) -> None:
        while len(buf) % 4 != 0:
            buf.append(0)

    header_size = 40
    body = bytearray()

    word_offsets_off = header_size + len(body)
    body.extend(word_offsets_bytes)
    align4(body)

    word_pool_off = header_size + len(body)
    body.extend(word_pool_bytes)
    align4(body)

    hash_table_off = header_size + len(body)
    body.extend(hash_table_bytes)
    align4(body)

    csr_offsets_off = header_size + len(body)
    body.extend(csr_offsets_bytes)
    align4(body)

    edges_off = header_size + len(body)
    body.extend(edges_bytes)
    align4(body)

    header = struct.pack(
        "<10I",
        0x47424B43,  # "CKBG"
        1,
        len(sorted_vocab),
        edge_cursor,
        word_offsets_off,
        word_pool_off,
        hash_table_off,
        csr_offsets_off,
        edges_off,
        0,
    )
    assert len(header) == header_size

    with open(BIGRAM_OUT, "wb") as f:
        f.write(header)
        f.write(body)

    print(
        f"Wrote {BIGRAM_OUT.name} (CKBG v1): {os.path.getsize(BIGRAM_OUT)/1024/1024:.2f} MB "
        f"(vocab={len(sorted_vocab)}, edges={edge_cursor})"
    )


def repack_v3_to_v4(path: Path = DICT_OUT) -> None:
    """Losslessly repacks an existing CKPD v3 binary into CKPD v4 (12B -> 8B key tables)."""
    raw = path.read_bytes()
    hdr = struct.unpack_from("<16I", raw, 0)
    magic, version = hdr[0], hdr[1]
    if magic != 0x44504B43 or version != 3:
        raise RuntimeError(f"Expected CKPD v3 at {path}, got magic=0x{magic:08X} version={version}")
    (
        _, _, total_entries, fk_count, fk_off, entries_off, word_pool_off,
        code_pool_off, ak_count, ak_off, abbr_postings_off,
        init_offsets_off, init_postings_off, c2p_count, c2p_off, _
    ) = hdr

    fk_v4 = bytearray(fk_count * 8)
    for i in range(fk_count):
        w0, e_start, e_count = struct.unpack_from("<III", raw, fk_off + i * 12)
        c_off = w0 & 0x3FFFFFF
        c_len = (w0 >> 26) & 0x3F
        assert c_off < (1 << 24), f"fullKey codeOff overflow: {c_off}"
        assert c_len < (1 << 6), f"fullKey codeLen overflow: {c_len}"
        assert e_start < (1 << 21), f"fullKey entryStart overflow: {e_start}"
        assert e_count < (1 << 13), f"fullKey entryCount overflow: {e_count}"
        packed = c_off | (c_len << 24) | (e_start << 30) | (e_count << 51)
        struct.pack_into("<Q", fk_v4, i * 8, packed)

    ak_v4 = bytearray(ak_count * 8)
    for i in range(ak_count):
        w0, p_start, p_count = struct.unpack_from("<III", raw, ak_off + i * 12)
        c_off = w0 & 0x3FFFFFF
        c_len = (w0 >> 26) & 0x3F
        assert c_off < (1 << 24), f"abbrKey codeOff overflow: {c_off}"
        assert c_len < (1 << 5), f"abbrKey codeLen overflow: {c_len}"
        assert p_start < (1 << 21), f"abbrKey postingStart overflow: {p_start}"
        assert p_count < (1 << 14), f"abbrKey postingCount overflow: {p_count}"
        packed = c_off | (c_len << 24) | (p_start << 29) | (p_count << 50)
        struct.pack_into("<Q", ak_v4, i * 8, packed)

    def align4(buf: bytearray) -> None:
        while len(buf) % 4 != 0:
            buf.append(0)

    header_size = 64
    body = bytearray()
    new_fk_off = header_size + len(body); body.extend(fk_v4); align4(body)
    new_entries_off = header_size + len(body); body.extend(raw[entries_off:word_pool_off]); align4(body)
    new_word_pool_off = header_size + len(body); body.extend(raw[word_pool_off:code_pool_off]); align4(body)
    new_code_pool_off = header_size + len(body); body.extend(raw[code_pool_off:ak_off]); align4(body)
    new_ak_off = header_size + len(body); body.extend(ak_v4); align4(body)
    new_abbr_postings_off = header_size + len(body); body.extend(raw[abbr_postings_off:init_offsets_off]); align4(body)
    new_init_offsets_off = header_size + len(body); body.extend(raw[init_offsets_off:init_postings_off]); align4(body)
    new_init_postings_off = header_size + len(body); body.extend(raw[init_postings_off:c2p_off]); align4(body)
    new_c2p_off = header_size + len(body); body.extend(raw[c2p_off:]); align4(body)

    new_header = struct.pack(
        "<16I",
        0x44504B43, 4, total_entries, fk_count, new_fk_off, new_entries_off,
        new_word_pool_off, new_code_pool_off, ak_count, new_ak_off,
        new_abbr_postings_off, new_init_offsets_off, new_init_postings_off,
        c2p_count, new_c2p_off, 0,
    )
    tmp = path.with_suffix(".bin.tmp")
    tmp.write_bytes(new_header + body)
    os.replace(tmp, path)
    old_mb = len(raw) / (1024 * 1024)
    new_mb = path.stat().st_size / (1024 * 1024)
    print(f"Repacked {path.name} CKPD v3 -> v4: {old_mb:.3f} MB -> {new_mb:.3f} MB (saved {old_mb - new_mb:.3f} MB, entries={total_entries})")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--wanxiang-dir", type=Path, default=None)
    parser.add_argument("--tier", choices=["default", "full50"], default="default")
    parser.add_argument("--skip-bigram", action="store_true")
    parser.add_argument("--repack-v3-to-v4", action="store_true")
    args = parser.parse_args()

    if args.repack_v3_to_v4:
        repack_v3_to_v4(DICT_OUT)
        return

    ensure_source_backup()
    if args.wanxiang_dir is not None and args.wanxiang_dir.exists():
        dict_entries, bigram_entries, curated_abbrs = load_wanxiang_entries(args.wanxiang_dir, tier=args.tier)
        build_dict_binary(dict_entries, curated_abbrs=curated_abbrs)
        if not args.skip_bigram:
            build_bigram_binary(bigram_entries, max_vocab=58_000, max_edges=520_000)
    else:
        entries = load_legacy_source_entries()
        if not entries:
            raise SystemExit(
                "No dictionary source found. Raw corpora are not tracked in Git.\n"
                "Download CC-BY-4.0 `amzxyz/rime-wanxiang-data` (`dict-nightly`) locally and run:\n"
                "  py scripts/build_pinyin_mmap.py --wanxiang-dir <unpacked_dicts_dir> --tier full50"
            )
        print(f"Loaded {len(entries)} source entries from {SRC_GZ.name}")
        build_dict_binary(entries)
        if not args.skip_bigram:
            build_bigram_binary(entries)


if __name__ == "__main__":
    main()
