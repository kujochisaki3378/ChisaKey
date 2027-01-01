#!/usr/bin/env python3
"""Clean-room, reproducible builder for `app/src/main/assets/radical_pinyin.bin`.

Replaces the legacy GPL-3.0 `rime-radical-pinyin` binary with 100% permissive /
public-domain / CC-BY-4.0 upstream data (zero GPL copyleft data):
  1. BabelStone `IDS.TXT` (Andrew West, Public Domain / non-copyrighted dataset,
     https://www.babelstone.co.uk/CJK/IDS.TXT, Unicode UTC L2/21-118R)
  2. `mozillazg/pinyin-data` (`pinyin.txt`, MIT License,
     https://github.com/mozillazg/pinyin-data)
  3. Single-character frequency weights read offline from ChisaKey's own
     CC-BY-4.0 `app/src/main/assets/pinyin_dict.bin` (`CKPD v4`, derived from
     `amzxyz/rime-wanxiang-data`).

Output format (deterministic gzip level 9, mtime=0, 4-column UTF-8 TSV):
  <char>\t<part1'part2...>\t<weight>\t<tone_pinyin_1/tone_pinyin_2>
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import math
import os
import re
import struct
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
DEFAULT_OUT = ASSETS / "radical_pinyin.bin"
PINYIN_DICT_BIN = ASSETS / "pinyin_dict.bin"

URL_BABELSTONE_IDS = "https://www.babelstone.co.uk/CJK/IDS.TXT"
URL_MOZILLAZG_PINYIN = "https://raw.githubusercontent.com/mozillazg/pinyin-data/master/pinyin.txt"

# IDS structural operator codepoints (U+2FF0..U+2FFF, U+31EF)
IDS_OPERATORS = set(chr(c) for c in range(0x2FF0, 0x3000)) | {"\u31EF"}

TONE_TO_PLAIN = str.maketrans(
    "āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜüêńňǹḿ",
    "aaaaeeeeiiiioooouuuuvvvvvennnm",
)

# Standard Kangxi radicals, common component variants, and basic strokes mapped
# to their conventional Chinese pinyin names used in `u`-mode radical lookup.
COMPONENT_READINGS: dict[str, tuple[str, ...]] = {
    # Basic strokes
    "一": ("heng", "yi"),
    "丨": ("shu",),
    "丿": ("pie",),
    "㇒": ("pie",),
    "丶": ("dian",),
    "乙": ("zhe", "yi"),
    "乛": ("zhe",),
    "𠃍": ("zhe",),
    "𠃌": ("zhe",),
    "乚": ("gou", "zhe"),
    "亅": ("gou",),
    "㇀": ("ti",),
    "㇏": ("na",),
    "乀": ("na",),
    "㇇": ("zhe",),
    "𠃎": ("zhe",),
    # High-frequency radical & component variants (canonical ChisaKey names aligned with RadicalComponentAliases)
    "亻": ("ren",),
    "𠆢": ("ren",),
    "氵": ("shui",),
    "氺": ("shui",),
    "扌": ("shou",),
    "龵": ("shou",),
    "忄": ("xin",),
    "⺗": ("xin",),
    "艹": ("cao",),
    "⺾": ("cao",),
    "⺿": ("cao",),
    "讠": ("yan",),
    "言": ("yan",),
    "钅": ("jin",),
    "釒": ("jin",),
    "金": ("jin",),
    "疒": ("ne", "bing"),
    "辶": ("chuo", "zou"),
    "⻌": ("chuo", "zou"),
    "阝": ("er",),
    "⻏": ("er",),
    "⻖": ("er",),
    "犭": ("quan",),
    "纟": ("si",),
    "糹": ("si",),
    "糸": ("si", "mi"),
    "灬": ("huo",),
    "宀": ("bao", "mian"),
    "冖": ("mi", "bao"),
    "⺮": ("zhu",),
    "竹": ("zhu",),
    "刂": ("dao",),
    "⺈": ("dao",),
    "彳": ("chi",),
    "冫": ("bing",),
    "衤": ("yi",),
    "礻": ("shi",),
    "饣": ("shi",),
    "飠": ("shi",),
    "𩙿": ("shi",),
    "王": ("wang",),
    "⺩": ("wang",),
    "月": ("yue",),
    "⺼": ("yue", "rou"),
    "牜": ("niu",),
    "⺧": ("niu",),
    "𤣩": ("wang",),
    "罒": ("si", "wang"),
    "⺫": ("si", "wang"),
    "冗": ("rong",),
    "夂": ("wen", "zhi"),
    "夊": ("wen", "sui"),
    "攵": ("wen", "pu"),
    "攴": ("pu", "wen"),
    "阝": ("er",),
    "廴": ("yin",),
    "广": ("guang",),
    "厂": ("chang",),
    "尸": ("shi",),
    "户": ("hu",),
    "戸": ("hu",),
    "戶": ("hu",),
    "穴": ("xue",),
    "立": ("li",),
    "目": ("mu",),
    "日": ("ri",),
    "曰": ("yue", "ri"),
    "田": ("tian",),
    "白": ("bai",),
    "石": ("shi",),
    "禾": ("he",),
    "米": ("mi",),
    "虫": ("chong",),
    "贝": ("bei",),
    "貝": ("bei",),
    "车": ("che",),
    "車": ("che",),
    "马": ("ma",),
    "馬": ("ma",),
    "鸟": ("niao",),
    "鳥": ("niao",),
    "鱼": ("yu",),
    "魚": ("yu",),
    "页": ("ye",),
    "頁": ("ye",),
    "风": ("feng",),
    "風": ("feng",),
    "门": ("men",),
    "門": ("men",),
    "见": ("jian",),
    "見": ("jian",),
    "长": ("chang",),
    "長": ("chang",),
    "韦": ("wei",),
    "韋": ("wei",),
    "欠": ("qian",),
    "斤": ("jin",),
    "方": ("fang",),
    "戈": ("ge",),
    "巾": ("jin",),
    "弓": ("gong",),
    "彡": ("shan", "pie"),
    "廾": ("gong", "nong"),
    "彐": ("ji", "xue", "shan"),
    "彑": ("ji", "xue"),
    "𫜹": ("shan", "ji"),
    "⺕": ("ji", "shan"),
    "𦥑": ("jiu",),
    "臼": ("jiu",),
    "爪": ("zhao",),
    "爫": ("zhao",),
    "⺤": ("zhao",),
    "癶": ("bo",),
    "耂": ("lao",),
    "⺹": ("lao",),
    "⻊": ("zu",),
    "足": ("zu",),
    "𧾷": ("zu",),
    "龺": ("shi", "gu"),
    "𠂇": ("zuo",),
    "𠂉": ("ren", "pie"),
    "𠂊": ("dao",),
    "𠂤": ("dui",),
    "𠃋": ("si",),
    "厶": ("si",),
    "勹": ("bao",),
    "匚": ("fang", "kuang"),
    "冂": ("jiong", "tong"),
    "凵": ("kan", "kuang"),
    "卩": ("er", "jie"),
    "㔾": ("er", "jie"),
    "匕": ("bi",),
    "卜": ("bu",),
    "十": ("shi",),
    "八": ("ba",),
    "丷": ("ba",),
    "ソ": ("ba",),
    "儿": ("er",),
    "几": ("ji",),
    "入": ("ru",),
    "人": ("ren",),
    "口": ("kou",),
    "囗": ("wei", "kou"),
    "土": ("tu",),
    "士": ("shi",),
    "大": ("da",),
    "女": ("nv",),
    "子": ("zi",),
    "寸": ("cun",),
    "小": ("xiao",),
    "⺌": ("xiao",),
    "⺍": ("xiao",),
    "尢": ("you",),
    "山": ("shan",),
    "巛": ("chuan",),
    "川": ("chuan",),
    "工": ("gong",),
    "己": ("ji",),
    "已": ("yi",),
    "巳": ("si",),
    "干": ("gan",),
    "幺": ("yao",),
    "弋": ("yi",),
    "心": ("xin",),
    "手": ("shou",),
    "支": ("zhi",),
    "文": ("wen",),
    "斗": ("dou",),
    "木": ("mu",),
    "止": ("zhi",),
    "歹": ("dai",),
    "殳": ("shu",),
    "毋": ("wu",),
    "母": ("mu",),
    "比": ("bi",),
    "毛": ("mao",),
    "氏": ("shi",),
    "气": ("qi",),
    "水": ("shui",),
    "火": ("huo",),
    "父": ("fu",),
    "爻": ("yao",),
    "爿": ("pan",),
    "丬": ("pan", "jiang"),
    "片": ("pian",),
    "牙": ("ya",),
    "牛": ("niu",),
    "犬": ("quan",),
    "玄": ("xuan",),
    "玉": ("yu",),
    "瓜": ("gua",),
    "瓦": ("wa",),
    "甘": ("gan",),
    "生": ("sheng",),
    "用": ("yong",),
    "疋": ("pi", "shu"),
    "𤴓": ("ding", "pi"),
    "𤴔": ("pi",),
    "皮": ("pi",),
    "皿": ("min",),
    "矛": ("mao",),
    "矢": ("shi",),
    "示": ("shi",),
    "禸": ("rou",),
    "网": ("wang",),
    "羊": ("yang",),
    "⺶": ("yang",),
    "⺷": ("yang",),
    "羽": ("yu",),
    "老": ("lao",),
    "而": ("er",),
    "耒": ("lei",),
    "耳": ("er",),
    "聿": ("yu",),
    "肀": ("yu",),
    "肉": ("rou",),
    "臣": ("chen",),
    "自": ("zi",),
    "至": ("zhi",),
    "舌": ("she",),
    "舛": ("chuan",),
    "舟": ("zhou",),
    "艮": ("gen",),
    "色": ("se",),
    "虍": ("hu",),
    "血": ("xue",),
    "行": ("xing",),
    "衣": ("yi",),
    "西": ("xi",),
    "覀": ("xi",),
    "角": ("jiao",),
    "谷": ("gu",),
    "豆": ("dou",),
    "豕": ("shi",),
    "豸": ("zhi",),
    "赤": ("chi",),
    "走": ("zou",),
    "身": ("shen",),
    "辛": ("xin",),
    "辰": ("chen",),
    "邑": ("yi",),
    "酉": ("you",),
    "釆": ("bian",),
    "里": ("li",),
    "阜": ("fu",),
    "隶": ("li",),
    "隹": ("zhui",),
    "雨": ("yu",),
    "⻗": ("yu",),
    "青": ("qing",),
    "非": ("fei",),
    "面": ("mian",),
    "革": ("ge",),
    "韭": ("jiu",),
    "音": ("yin",),
    "飞": ("fei",),
    "飛": ("fei",),
    "食": ("shi",),
    "首": ("shou",),
    "香": ("xiang",),
    "骨": ("gu",),
    "高": ("gao",),
    "髟": ("biao",),
    "鬥": ("dou",),
    "鬼": ("gui",),
    "卤": ("lu",),
    "鹵": ("lu",),
    "鹿": ("lu",),
    "麦": ("mai",),
    "麥": ("mai",),
    "麻": ("ma",),
    "黄": ("huang",),
    "黑": ("hei",),
    "鼎": ("ding",),
    "鼓": ("gu",),
    "鼠": ("shu",),
    "鼻": ("bi",),
    "齐": ("qi",),
    "齊": ("qi",),
    "齿": ("chi",),
    "齒": ("chi",),
    "龙": ("long",),
    "龍": ("long",),
    "龟": ("gui",),
    "龜": ("gui",),
    "钅": ("jin",),
    "龷": ("gong", "cao"),
    "𠂢": ("pai",),
    "𠂎": ("pie",),
    "𠃜": ("zhe",),
    "𢆶": ("yao",),
    "𰀪": ("pie",),
}

# Atomic radicals that should NOT be expanded further into individual strokes when appearing inside compound chars
ATOMIC_RADICALS = frozenset({
    "一", "丨", "丿", "丶", "乙", "乛", "亅", "亻", "氵", "扌", "忄", "艹", "讠", "钅",
    "疒", "辶", "阝", "犭", "纟", "灬", "宀", "冖", "⺮", "刂", "彳", "冫", "衤", "礻",
    "饣", "王", "月", "⺼", "牜", "罒", "攵", "夂", "夊", "广", "厂", "尸", "户", "穴",
    "立", "目", "日", "曰", "田", "白", "石", "禾", "米", "虫", "贝", "貝", "车", "車",
    "马", "馬", "鸟", "鳥", "鱼", "魚", "页", "頁", "风", "風", "门", "門", "见", "見",
    "长", "長", "欠", "斤", "方", "戈", "巾", "弓", "彡", "廾", "彐", "𫜹", "𦥑", "臼",
    "爪", "爫", "耂", "足", "⻊", "厶", "勹", "匚", "冂", "凵", "卩", "匕", "卜", "十",
    "八", "丷", "儿", "几", "入", "人", "口", "囗", "土", "士", "大", "女", "子", "寸",
    "小", "山", "川", "工", "己", "已", "巳", "干", "幺", "心", "手", "文", "斗", "木",
    "止", "歹", "母", "比", "毛", "氏", "气", "水", "火", "父", "片", "牙", "牛", "犬",
    "玉", "瓜", "瓦", "甘", "生", "用", "皮", "皿", "矛", "矢", "示", "羊", "羽", "耳",
    "肉", "臣", "自", "至", "舌", "舟", "艮", "色", "虍", "血", "行", "衣", "西", "覀",
    "角", "谷", "豆", "豕", "赤", "走", "身", "辛", "辰", "酉", "里", "隹", "雨", "青",
    "非", "面", "革", "音", "飞", "食", "首", "香", "骨", "高", "鬼", "鹿", "麦", "麻",
    "黄", "黑", "鼠", "鼻", "齐", "齿", "龙", "龟", "言", "金", "竹", "糸", "𤴓", "同",
    "林", "森", "炎", "焱", "淼", "品", "晶", "从", "众", "磊", "鑫", "早", "可", "丁",
    "丙", "失", "录", "勺",
})

# Compound characters whose visual decomposition users frequently expand one level further
EXPANDABLE_REPEAT_OR_COMPOUND = frozenset({
    "林", "䖵", "鍂", "沝", "炏", "𤍾", "𤆍", "𢇍", "粦", "從", "从", "晅", "𣐳",
    "朤", "皛", "奻", "𠈌", "虤", "聑", "𠬝", "𣥄", "䲜", "雥", "𦭳",
})


def fetch_cached(url: str, dst: Path, allow_download: bool) -> Path:
    if dst.is_file() and dst.stat().st_size > 0:
        return dst
    if not allow_download:
        raise FileNotFoundError(f"Missing cached file {dst} (pass --download to fetch from {url})")
    dst.parent.mkdir(parents=True, exist_ok=True)
    print(f"Downloading {url} -> {dst} ...")
    req = urllib.request.Request(url, headers={"User-Agent": "ChisaKey-RadicalBuilder/1.0"})
    with urllib.request.urlopen(req, timeout=45) as resp:
        dst.write_bytes(resp.read())
    return dst


def load_char_weights_from_ckpd(ckpd_path: Path) -> dict[str, int]:
    """Extracts single-character Wanxiang (CC-BY-4.0) frequency weights from CKPD v4."""
    data = ckpd_path.read_bytes()
    hdr = struct.unpack_from("<16I", data, 0)
    magic, ver, total_entries, _fk_cnt, _fk_off, entries_off, word_pool_off = hdr[:7]
    if magic != 0x44504B43 or ver != 4:
        raise ValueError(f"Expected CKPD v4 at {ckpd_path}, got magic={magic:#x} ver={ver}")

    def decode_f16(bits: int) -> int:
        if bits == 0:
            return 0
        exp = (bits >> 11) & 0x1F
        mant = bits & 0x7FF
        if exp == 0:
            return mant
        return (0x800 | mant) << (exp - 1)

    weights: dict[str, int] = {}
    for i in range(total_entries):
        packed = struct.unpack_from("<Q", data, entries_off + i * 8)[0]
        w_len = (packed >> 23) & 0xF
        if w_len != 1:
            continue
        w_off = packed & 0x7FFFFF
        w_f16 = (packed >> 27) & 0xFFFF
        byte_off = word_pool_off + w_off * 2
        ch = data[byte_off : byte_off + 2].decode("utf-16-le")
        raw_w = decode_f16(w_f16)
        # Scale down Wanxiang weight to balanced integer range (1..50000) matching RadicalDictIndex ln(w+1)
        scaled = max(2, min(50_000, int(round(raw_w / 12.0))))
        if scaled > weights.get(ch, 0):
            weights[ch] = scaled
    return weights


def load_mozillazg_pinyin(path: Path) -> tuple[dict[str, str], dict[str, str]]:
    """Returns (char -> 'p1/p2', char -> primary_plain_ascii_pinyin)."""
    tone_map: dict[str, str] = {}
    plain_map: dict[str, str] = {}
    line_re = re.compile(r"^U\+([0-9A-Fa-f]+):\s*([^#\r\n]+)")
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            m = line_re.match(line.strip())
            if not m:
                continue
            cp = int(m.group(1), 16)
            ch = chr(cp)
            readings = [r.strip() for r in m.group(2).split(",") if r.strip()]
            if not readings:
                continue
            # Deduplicate tone readings preserving order
            dedup: list[str] = []
            seen: set[str] = set()
            for r in readings:
                if r not in seen:
                    seen.add(r)
                    dedup.append(r)
            tone_map[ch] = "/".join(dedup[:4])
            plain = re.sub(r"[^a-z]", "", dedup[0].lower().translate(TONE_TO_PLAIN))
            if plain:
                plain_map[ch] = plain
    return tone_map, plain_map


def parse_ids_seq_tokens(raw_seq: str) -> list[str]:
    """Extracts ordered leaf component characters from a single BabelStone IDS expression."""
    # Strip leading '^' and trailing '$(regions)'; skip variants containing unencoded '{nn}' placeholders
    s = raw_seq.strip()
    if s.startswith("^"):
        s = s[1:]
    dollar = s.find("$")
    if dollar >= 0:
        s = s[:dollar]
    if "{" in s:
        return []
    tokens: list[str] = []
    for ch in s:
        if ch in IDS_OPERATORS or ch.isspace():
            continue
        tokens.append(ch)
    return tokens


def load_babelstone_ids(path: Path) -> dict[str, list[list[str]]]:
    """Parses BabelStone IDS.TXT into char -> list of preferred component token lists."""
    ids_map: dict[str, list[list[str]]] = {}
    with path.open("r", encoding="utf-8-sig") as f:
        for line in f:
            if not line or line.startswith("#"):
                continue
            cols = line.rstrip("\r\n").split("\t")
            if len(cols) < 3:
                continue
            ch = cols[1]
            if len(ch) != 1:
                continue
            g_seqs: list[list[str]] = []
            other_seqs: list[list[str]] = []
            for raw_expr in cols[2:]:
                if not raw_expr.startswith("^"):
                    continue
                is_g = "(G" in raw_expr or "G)" in raw_expr or "G" in raw_expr.split("$")[-1]
                toks = parse_ids_seq_tokens(raw_expr)
                if not toks or toks == [ch]:
                    continue
                target = g_seqs if is_g else other_seqs
                if toks not in target:
                    target.append(toks)
            combined = g_seqs + [s for s in other_seqs if s not in g_seqs]
            if combined:
                ids_map[ch] = combined[:2]
    return ids_map


def part_readings(ch: str, plain_py: dict[str, str]) -> tuple[str, ...]:
    if ch in COMPONENT_READINGS:
        return COMPONENT_READINGS[ch]
    p = plain_py.get(ch)
    if p:
        return (p,)
    return ()


def expand_tokens_recursively(
    tokens: list[str],
    ids_map: dict[str, list[list[str]]],
    plain_py: dict[str, str],
    expand_compounds: bool,
    depth: int = 0,
    visiting: frozenset[str] = frozenset(),
) -> list[str]:
    """Expands unreadable or selected compound components into readable pinyin tokens."""
    if depth >= 4:
        return tokens
    out: list[str] = []
    for tok in tokens:
        if tok in visiting:
            out.append(tok)
            continue
        has_reading = bool(part_readings(tok, plain_py))
        should_expand = (
            (not has_reading and tok in ids_map)
            or (expand_compounds and tok in EXPANDABLE_REPEAT_OR_COMPOUND and tok in ids_map)
        )
        if should_expand and (tok not in ATOMIC_RADICALS or tok in EXPANDABLE_REPEAT_OR_COMPOUND):
            sub = ids_map[tok][0]
            expanded = expand_tokens_recursively(
                sub, ids_map, plain_py, expand_compounds=expand_compounds, depth=depth + 1, visiting=visiting | {tok}
            )
            out.extend(expanded)
        else:
            out.append(tok)
    return out


def tokens_to_codes(tokens: list[str], plain_py: dict[str, str], max_variants: int = 3) -> list[str]:
    """Converts a sequence of component chars into 1..max_variants apostrophe-joined pinyin codes."""
    if not tokens or len(tokens) > 8:
        return []
    per_slot: list[tuple[str, ...]] = []
    for t in tokens:
        rds = part_readings(t, plain_py)
        if not rds:
            return []
        per_slot.append(rds[:2])

    # Primary code (first reading of every slot)
    combos: list[list[str]] = [[rds[0] for rds in per_slot]]
    # Secondary variants: vary one slot at a time to avoid combinatorial explosion
    for i, rds in enumerate(per_slot):
        if len(rds) > 1 and len(combos) < max_variants:
            alt = list(combos[0])
            alt[i] = rds[1]
            combos.append(alt)

    out: list[str] = []
    for c in combos:
        code = "'".join(c)
        if code not in out and 2 <= len(code.replace("'", "")) <= 40:
            out.append(code)
    return out


def build_records(
    ids_map: dict[str, list[list[str]]],
    tone_map: dict[str, str],
    plain_py: dict[str, str],
    weights: dict[str, int],
) -> list[tuple[str, str, int, str]]:
    records: list[tuple[str, str, int, str]] = []
    seen_pairs: set[tuple[str, str]] = set()

    def emit(ch: str, code: str, weight: int, tone_py: str) -> None:
        key = (ch, code)
        if key in seen_pairs:
            return
        seen_pairs.add(key)
        records.append((ch, code, weight, tone_py))

    # 1. Process all characters present in BabelStone IDS.TXT
    all_chars = sorted(ids_map.keys(), key=lambda c: (-weights.get(c, 1), ord(c)))
    for ch in all_chars:
        w = weights.get(ch, 1)
        tone_py = tone_map.get(ch, "")
        seqs = ids_map[ch]
        emitted_for_char = 0
        max_for_char = 4 if w >= 50 else 3

        for seq in seqs:
            # Pass A: direct / minimal expansion (keeps readable compounds like `lin` intact: 焚 -> lin'huo, 淋 -> shui'lin)
            direct_toks = expand_tokens_recursively(seq, ids_map, plain_py, expand_compounds=False)
            for code in tokens_to_codes(direct_toks, plain_py, max_variants=2):
                emit(ch, code, w, tone_py)
                emitted_for_char += 1
                if emitted_for_char >= max_for_char:
                    break

            # Pass B: expand repeat/compound components (e.g. 焚 -> mu'mu'huo, 鑫 -> jin'jin'jin, 蠿 -> ...chong'chong, 爨 -> jiu'tong'mi'lin'da'huo)
            if emitted_for_char < max_for_char:
                deep_toks = expand_tokens_recursively(seq, ids_map, plain_py, expand_compounds=True)
                if deep_toks != direct_toks:
                    for code in tokens_to_codes(deep_toks, plain_py, max_variants=2):
                        emit(ch, code, w, tone_py)
                        emitted_for_char += 1
                        if emitted_for_char >= max_for_char:
                            break
            if emitted_for_char >= max_for_char:
                break

        # Pass C: emit one extra level of structural decomposition for BMP / tone-annotated compound chars
        # (improves recall when typing finer sub-radicals while keeping gzip size compact)
        if (ord(ch) <= 0x9FFF or w >= 2 or bool(tone_py)) and emitted_for_char < max_for_char and seqs:
            one_more: list[str] = []
            changed = False
            for tok in seqs[0]:
                if tok not in ATOMIC_RADICALS and tok in ids_map:
                    one_more.extend(expand_tokens_recursively(ids_map[tok][0], ids_map, plain_py, expand_compounds=False))
                    changed = True
                else:
                    one_more.append(tok)
            if changed and len(one_more) <= 5:
                for code in tokens_to_codes(one_more, plain_py, max_variants=1):
                    emit(ch, code, w, tone_py)
                    emitted_for_char += 1
                    if emitted_for_char >= max_for_char:
                        break

    # 2. Ensure single-stroke / fundamental atomic characters themselves also exist
    for ch, rds in (("一", "heng"), ("丨", "shu"), ("丿", "pie"), ("丶", "dian"), ("乙", "zhe")):
        emit(ch, rds, weights.get(ch, 5000), tone_map.get(ch, ""))

    records.sort(key=lambda r: (-r[2], ord(r[0]), r[1]))
    return records


def write_asset(records: list[tuple[str, str, int, str]], out_path: Path) -> None:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    payload = "".join(f"{ch}\t{code}\t{w}\t{py}\n" for ch, code, w, py in records).encode("utf-8")
    with out_path.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as gz:
            gz.write(payload)


def main() -> int:
    parser = argparse.ArgumentParser(description="Clean-room builder for radical_pinyin.bin (zero GPLv3)")
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=Path(os.environ.get("TEMP", ".")) / "chisakey_clean_sources",
        help="Local cache directory for downloaded BabelStone IDS.TXT & mozillazg pinyin.txt",
    )
    parser.add_argument("--download", action="store_true", help="Download missing upstream files automatically")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="Output gzipped TSV .bin path")
    args = parser.parse_args()

    ids_path = fetch_cached(URL_BABELSTONE_IDS, args.cache_dir / "IDS.TXT", allow_download=args.download)
    py_path = fetch_cached(URL_MOZILLAZG_PINYIN, args.cache_dir / "pinyin.txt", allow_download=args.download)

    weights = load_char_weights_from_ckpd(PINYIN_DICT_BIN)
    tone_map, plain_py = load_mozillazg_pinyin(py_path)
    ids_map = load_babelstone_ids(ids_path)
    print(f"Loaded {len(ids_map):,} IDS chars, {len(tone_map):,} pinyin entries, {len(weights):,} Wanxiang char weights")

    records = build_records(ids_map, tone_map, plain_py, weights)
    write_asset(records, args.out)
    size_bytes = args.out.stat().st_size
    sha12 = hashlib.sha256(args.out.read_bytes()).hexdigest()[:12]
    print(
        f"Wrote {args.out}: {len(records):,} records, "
        f"{size_bytes:,} B ({size_bytes / (1024 * 1024):.3f} MB), sha256[:12]={sha12}"
    )

    # Sanity probe key characters
    by_ch: dict[str, list[str]] = {}
    for ch, code, _, _ in records:
        by_ch.setdefault(ch, []).append(code)
    for probe in ("林", "淋", "焚", "爨", "蠿", "河", "打", "怕", "草", "话", "铁", "病", "灵", "绿", "鑫", "淼", "焱", "𱣒"):
        print(f"  {probe} ({tone_map.get(probe, '')}) -> {by_ch.get(probe, [])}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
