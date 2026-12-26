#!/usr/bin/env python3
"""Builds ChisaKey's offline Simplified-to-Traditional Chinese dictionary asset (s2t_dict.bin).

Sources (Apache License 2.0, https://github.com/BYVoid/OpenCC):
  - STCharacters.txt  (one-to-many character mappings)
  - STPhrases.txt     (phrase-level disambiguation mappings)
  - TWVariants.txt    (standard Traditional glyph normalization, e.g. 麪->麵, 裏->裡, 爲->為)

Output format (UTF-8 text compressed with gzip level 9, deterministic mtime=0):
  [C]
  <sc_char>\t<trad_v1>,<trad_v2>,...
  [P]
  <sc_phrase>                    # boundary guard: target == char-default(src)
  <sc_phrase>\t<i0><c0><i1><c1>  # BMP diff vs char-default (len <= 10, indices 0..9)
  <sc_phrase>\t=<trad_phrase>    # full target fallback (len > 10 or non-BMP)
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import os
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_OUT = ROOT / "app" / "src" / "main" / "assets" / "s2t_dict.bin"
OPENCC_RAW_BASE = "https://raw.githubusercontent.com/BYVoid/OpenCC/master/data/dictionary"
OPENCC_FILES = ("STCharacters.txt", "STPhrases.txt", "TWVariants.txt")
MAX_GZIP_BYTES = 260 * 1024


def load_opencc_tsv(path: Path) -> dict[str, list[str]]:
    table: dict[str, list[str]] = {}
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t", 1)
        if len(parts) != 2:
            continue
        key, vals = parts
        items = [v for v in vals.split(" ") if v]
        if key and items:
            table[key] = items
    return table


def ensure_opencc_files(opencc_dir: Path, allow_download: bool) -> None:
    opencc_dir.mkdir(parents=True, exist_ok=True)
    for name in OPENCC_FILES:
        dst = opencc_dir / name
        if dst.is_file() and dst.stat().st_size > 0:
            continue
        if not allow_download:
            raise FileNotFoundError(f"Missing OpenCC dictionary file: {dst} (pass --download to fetch)")
        url = f"{OPENCC_RAW_BASE}/{name}"
        print(f"Downloading {url} -> {dst}")
        with urllib.request.urlopen(url, timeout=30) as resp:
            dst.write_bytes(resp.read())


def build_tables(opencc_dir: Path) -> tuple[dict[str, list[str]], dict[str, str]]:
    st_chars = load_opencc_tsv(opencc_dir / "STCharacters.txt")
    st_phrases = load_opencc_tsv(opencc_dir / "STPhrases.txt")
    tw_vars = load_opencc_tsv(opencc_dir / "TWVariants.txt")

    def apply_tw(text: str) -> str:
        return "".join(tw_vars.get(ch, [ch])[0] for ch in text)

    char_map: dict[str, list[str]] = {}
    for sc, variants in st_chars.items():
        normalized: list[str] = []
        for v in variants:
            v2 = apply_tw(v)
            if v2 not in normalized:
                normalized.append(v2)
        if normalized and not (len(normalized) == 1 and normalized[0] == sc):
            char_map[sc] = normalized

    # Merge direct TWVariants entries (e.g. 着->著, 污->汙, 泄->洩, 棱->稜, 檐->簷)
    for sc, variants in tw_vars.items():
        primary = variants[0]
        if sc not in char_map and primary != sc:
            if sc in ("着", "污", "泄"):
                char_map[sc] = [primary, sc]
            else:
                char_map[sc] = [primary]

    # Put common modern variant 台 directly after 臺 for single-char selection ergonomics
    if "台" in char_map:
        char_map["台"] = ["臺", "台", "檯", "颱"]

    phrases: dict[str, str] = {}
    for sc_phrase, variants in st_phrases.items():
        if len(sc_phrase) >= 2:
            phrases[sc_phrase] = apply_tw(variants[0])

    return char_map, phrases


def encode_payload(char_map: dict[str, list[str]], phrases: dict[str, str]) -> bytes:
    char_default = {k: vs[0] for k, vs in char_map.items()}

    lines: list[str] = ["[C]"]
    for sc in sorted(char_map):
        lines.append(f"{sc}\t{','.join(char_map[sc])}")

    lines.append("[P]")
    for sc_phrase in sorted(phrases):
        target = phrases[sc_phrase]
        default_target = "".join(char_default.get(ch, ch) for ch in sc_phrase)
        if target == default_target:
            lines.append(sc_phrase)
        elif (
            len(sc_phrase) == len(target)
            and len(sc_phrase) <= 10
            and all(ord(c) <= 0xFFFF for c in sc_phrase)
            and all(ord(c) <= 0xFFFF for c in target)
        ):
            diffs = "".join(f"{i}{target[i]}" for i in range(len(sc_phrase)) if target[i] != default_target[i])
            lines.append(f"{sc_phrase}\t{diffs}")
        else:
            lines.append(f"{sc_phrase}\t={target}")

    return ("\n".join(lines) + "\n").encode("utf-8")


def decode_and_verify(gz_bytes: bytes, expected_chars: dict[str, list[str]], expected_phrases: dict[str, str]) -> None:
    text = gzip.decompress(gz_bytes).decode("utf-8")
    dec_chars: dict[str, list[str]] = {}
    dec_default: dict[str, str] = {}
    dec_phrases: dict[str, str] = {}
    section = ""
    for line in text.splitlines():
        if not line:
            continue
        if line == "[C]":
            section = "C"
            continue
        if line == "[P]":
            section = "P"
            continue
        if section == "C":
            k, v = line.split("\t", 1)
            vs = v.split(",")
            dec_chars[k] = vs
            dec_default[k] = vs[0]
        elif section == "P":
            if "\t" not in line:
                k = line
                dec_phrases[k] = "".join(dec_default.get(ch, ch) for ch in k)
            else:
                k, spec = line.split("\t", 1)
                if spec.startswith("="):
                    dec_phrases[k] = spec[1:]
                else:
                    buf = [dec_default.get(ch, ch) for ch in k]
                    for p in range(0, len(spec), 2):
                        idx = int(spec[p])
                        buf[idx] = spec[p + 1]
                    dec_phrases[k] = "".join(buf)

    assert dec_chars == expected_chars, f"Char round-trip mismatch: {len(dec_chars)} vs {len(expected_chars)}"
    assert dec_phrases == expected_phrases, f"Phrase round-trip mismatch: {len(dec_phrases)} vs {len(expected_phrases)}"

    max_len = max(len(k) for k in dec_phrases)

    def fmm(s: str) -> str:
        out: list[str] = []
        i = 0
        n = len(s)
        while i < n:
            matched = False
            for l in range(min(max_len, n - i), 1, -1):
                sub = s[i : i + l]
                if sub in dec_phrases:
                    out.append(dec_phrases[sub])
                    i += l
                    matched = True
                    break
            if not matched:
                ch = s[i]
                out.append(dec_default.get(ch, ch))
                i += 1
        return "".join(out)

    checks = {
        "拉面": "拉麵",
        "面包": "麵包",
        "前面": "前面",
        "头发": "頭髮",
        "发展": "發展",
        "干净": "乾淨",
        "干活": "幹活",
        "饼干": "餅乾",
        "皇后": "皇后",
        "后面": "後面",
        "里面": "裡面",
        "里程": "里程",
        "台湾": "臺灣",
        "台风": "颱風",
        "后台": "後臺",
        "H₂SO₄": "H₂SO₄",
        "CO₂": "CO₂",
    }
    for src, exp in checks.items():
        got = fmm(src)
        assert got == exp, f"FMM check failed for {src}: expected {exp}, got {got}"

    char_checks = {
        "面": ["面", "麵"],
        "发": ["發", "髮"],
        "后": ["後", "后"],
        "台": ["臺", "台", "檯", "颱"],
    }
    for sc, exp_vars in char_checks.items():
        got_vars = dec_chars.get(sc, [])
        assert got_vars == exp_vars, f"Char variants check failed for {sc}: expected {exp_vars}, got {got_vars}"
    assert dec_chars["干"][:3] == ["幹", "乾", "干"]
    assert dec_chars["里"][:2] == ["裡", "里"]


def main() -> int:
    parser = argparse.ArgumentParser(description="Build OpenCC-based s2t_dict.bin for ChisaKey")
    parser.add_argument(
        "--opencc-dir",
        type=Path,
        required=True,
        help="Directory containing OpenCC STCharacters.txt, STPhrases.txt, TWVariants.txt",
    )
    parser.add_argument("--download", action="store_true", help="Download missing OpenCC txt files from GitHub")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="Output .bin path")
    args = parser.parse_args()

    ensure_opencc_files(args.opencc_dir, allow_download=args.download)
    char_map, phrases = build_tables(args.opencc_dir)
    raw_bytes = encode_payload(char_map, phrases)
    gz_bytes = gzip.compress(raw_bytes, compresslevel=9, mtime=0)

    if len(gz_bytes) > MAX_GZIP_BYTES:
        print(
            f"ERROR: s2t_dict.bin gzip size {len(gz_bytes)} bytes ({len(gz_bytes)/1024:.1f} KB) "
            f"exceeds limit {MAX_GZIP_BYTES/1024:.0f} KB",
            file=sys.stderr,
        )
        return 1

    decode_and_verify(gz_bytes, char_map, phrases)

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_bytes(gz_bytes)
    sha12 = hashlib.sha256(gz_bytes).hexdigest()[:12]
    multi_chars = sum(1 for vs in char_map.values() if len(vs) > 1)
    max_phrase_len = max(len(k) for k in phrases)
    print(
        f"Built {args.out}: {len(char_map)} chars ({multi_chars} one-to-many), "
        f"{len(phrases)} phrases (max_len={max_phrase_len}), "
        f"raw={len(raw_bytes)} B, gzip={len(gz_bytes)} B ({len(gz_bytes)/1024:.1f} KB), sha256[:12]={sha12}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
