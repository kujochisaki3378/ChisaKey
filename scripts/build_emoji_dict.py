#!/usr/bin/env python3
"""
Builds app/src/main/assets/emoji_dict.bin (gzipped 4-column TSV: emoji\tname\taliases\tgroup)
by merging ChisaKey's hand-curated aliases with official Unicode 15.1 emoji-test.txt and
Unicode CLDR Chinese (zh) annotations.

Reproducible, zero third-party pip installs required (uses repo's radical_pinyin.bin for
Chinese->Pinyin conversion).
"""
from __future__ import annotations

import gzip
import os
import re
import unicodedata
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
EMOJI_OUT = ASSETS / "emoji_dict.bin"
RADICAL_BIN = ASSETS / "radical_pinyin.bin"

URL_EMOJI_TEST = "https://raw.githubusercontent.com/unicode-org/unicodetools/main/unicodetools/data/emoji/15.1/emoji-test.txt"
URL_CLDR_ZH = "https://raw.githubusercontent.com/unicode-org/cldr/main/common/annotations/zh.xml"
URL_CLDR_ZH_DERIVED = "https://raw.githubusercontent.com/unicode-org/cldr/main/common/annotationsDerived/zh.xml"

SKIN_TONES = {0x1F3FB, 0x1F3FC, 0x1F3FD, 0x1F3FE, 0x1F3FF}

GROUP_MAP = {
    "Smileys & Emotion": "smileys",
    "People & Body": "people",
    "Animals & Nature": "animals",
    "Food & Drink": "food",
    "Travel & Places": "travel",
    "Activities": "activities",
    "Objects": "objects",
    "Symbols": "symbols",
    "Flags": "symbols",
}

# Keep only widely-used flags (plus white/black/pirate/checkered/rainbow/crossed flags)
# to avoid 250+ regional indicator flags drowning out everyday symbols.
POPULAR_FLAGS = {
    "🏁", "🚩", "🎌", "🏴", "🏳️", "🏳️‍🌈", "🏳️‍⚧️", "🏴‍☠️",
    "🇨🇳", "🇭🇰", "🇲🇴", "🇹🇼", "🇯🇵", "🇰🇷", "🇺🇸", "🇬🇧",
    "🇫🇷", "🇩🇪", "🇮🇹", "🇪🇸", "🇷🇺", "🇨🇦", "🇦🇺", "🇸🇬",
    "🇲🇾", "🇹🇭", "🇻🇳", "🇮🇳", "🇧🇷", "🇲🇽", "🇪🇺", "🇺🇳",
}

TONE_TABLE = str.maketrans(
    "āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜü",
    "aaaaeeeeiiiioooouuuuvvvvv",
)


def fetch_text(url: str) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": "ChisaKey-EmojiBuilder/1.0"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return resp.read().decode("utf-8")


def load_char_pinyin() -> dict[str, str]:
    """Build single-CJK-char -> tone-free pinyin map from repo's radical_pinyin.bin."""
    best: dict[str, tuple[int, str]] = {}
    with gzip.open(RADICAL_BIN, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 4:
                continue
            ch = parts[0]
            if len(ch) != 1:
                continue
            try:
                freq = int(parts[2])
            except ValueError:
                freq = 0
            py_raw = parts[3].split("/")[0].strip().lower().translate(TONE_TABLE)
            py = re.sub(r"[^a-z]", "", py_raw)
            if not py:
                continue
            prev = best.get(ch)
            if prev is None or freq > prev[0]:
                best[ch] = (freq, py)
    return {ch: py for ch, (_, py) in best.items()}


def zh_to_pinyin(text: str, char_py: dict[str, str]) -> tuple[str, str]:
    """Return (full_pinyin, initials) for CJK chars in text."""
    syllables: list[str] = []
    for ch in text:
        py = char_py.get(ch)
        if py:
            syllables.append(py)
    if not syllables:
        return "", ""
    full = "".join(syllables)
    initials = "".join(s[0] for s in syllables)
    return full, initials


def normalize_emoji_key(s: str) -> str:
    return s.replace("\ufe0f", "")


def load_existing_curated() -> dict[str, tuple[str, str, list[str]]]:
    """Preserve existing curated emoji names & slang aliases keyed by stripped emoji."""
    curated: dict[str, tuple[str, str, list[str]]] = {}
    if not EMOJI_OUT.exists():
        return curated
    with gzip.open(EMOJI_OUT, "rt", encoding="utf-8") as f:
        for line in f:
            cols = line.rstrip("\n").split("\t")
            if len(cols) < 2:
                continue
            em = cols[0].strip()
            name = cols[1].strip()
            aliases = [a.strip().lower() for a in cols[2].split(",") if a.strip()] if len(cols) >= 3 else []
            if em:
                curated[normalize_emoji_key(em)] = (em, name, aliases)
    return curated


def load_cldr_zh(xml_text: str, names: dict[str, str], keywords: dict[str, list[str]]) -> None:
    root = ET.fromstring(xml_text)
    for ann in root.findall(".//annotation"):
        cp = ann.attrib.get("cp", "")
        if not cp or not ann.text:
            continue
        key = normalize_emoji_key(cp)
        if ann.attrib.get("type") == "tts":
            names.setdefault(key, ann.text.strip())
        else:
            kws = [k.strip() for k in ann.text.split("|") if k.strip()]
            if kws:
                keywords.setdefault(key, []).extend(kws)


def parse_emoji_test(raw_text: str) -> list[tuple[str, str, str]]:
    """Return list of (emoji, group_id, en_name) in canonical Unicode order."""
    entries: list[tuple[str, str, str]] = []
    current_group = ""
    seen: set[str] = set()
    for line in raw_text.splitlines():
        if line.startswith("# group:"):
            current_group = line.split(":", 1)[1].strip()
            continue
        if not line or line.startswith("#") or "; fully-qualified" not in line:
            continue
        group_id = GROUP_MAP.get(current_group)
        if not group_id:
            continue
        lhs, rhs = line.split(";", 1)
        cps = [int(h, 16) for h in lhs.strip().split()]
        # Skip skin-tone modifier variants
        if any(cp in SKIN_TONES for cp in cps):
            continue
        em = "".join(chr(cp) for cp in cps)
        if current_group == "Flags" and em not in POPULAR_FLAGS:
            continue
        # Extract English name after "# <emoji> E<ver> <name>"
        en_name = ""
        m = re.search(r"#\s+\S+\s+E[\d.]+\s+(.+)$", rhs)
        if m:
            en_name = m.group(1).strip().lower()
        key = normalize_emoji_key(em)
        if key in seen:
            continue
        seen.add(key)
        entries.append((em, group_id, en_name))
    return entries


def build() -> None:
    char_py = load_char_pinyin()
    print(f"Loaded {len(char_py)} char->pinyin mappings from {RADICAL_BIN.name}")

    curated = load_existing_curated()
    print(f"Loaded {len(curated)} existing curated emoji entries")

    print("Downloading Unicode 15.1 emoji-test.txt & CLDR zh annotations...")
    emoji_test_raw = fetch_text(URL_EMOJI_TEST)
    cldr_zh_raw = fetch_text(URL_CLDR_ZH)
    cldr_zh_derived_raw = fetch_text(URL_CLDR_ZH_DERIVED)

    cldr_names: dict[str, str] = {}
    cldr_kws: dict[str, list[str]] = {}
    load_cldr_zh(cldr_zh_raw, cldr_names, cldr_kws)
    load_cldr_zh(cldr_zh_derived_raw, cldr_names, cldr_kws)
    print(f"Parsed {len(cldr_names)} CLDR zh names")

    unicode_entries = parse_emoji_test(emoji_test_raw)
    print(f"Filtered {len(unicode_entries)} canonical base emojis")

    out_rows: list[tuple[str, str, str, str]] = []
    seen_keys: set[str] = set()
    group_counts: dict[str, int] = {}

    for em, group_id, en_name in unicode_entries:
        key = normalize_emoji_key(em)
        seen_keys.add(key)

        cur = curated.get(key)
        cldr_name = cldr_names.get(key, "")
        # Prefer existing curated short Chinese name if available; otherwise CLDR zh name (cleaned)
        if cur and cur[1]:
            name = cur[1]
            out_em = cur[0]
        else:
            name = re.sub(r"\s+", " ", cldr_name.replace(":", " ")).strip() if cldr_name else en_name
            out_em = em

        aliases: list[str] = []
        alias_seen: set[str] = set()

        def add_alias(a: str) -> None:
            clean = re.sub(r"[^a-z0-9]", "", a.lower())
            if clean and len(clean) <= 24 and clean not in alias_seen:
                alias_seen.add(clean)
                aliases.append(clean)

        # 1. Existing hand-curated aliases FIRST (preserves primaryAlias & slang!)
        if cur:
            for a in cur[2]:
                add_alias(a)

        # 2. Primary Chinese name pinyin + initials
        if name:
            full, init = zh_to_pinyin(name, char_py)
            add_alias(full)
            if len(init) >= 2:
                add_alias(init)

        # 3. CLDR Chinese name (if different from curated name) + top 4 keywords
        if cldr_name and cldr_name != name:
            full, init = zh_to_pinyin(cldr_name, char_py)
            add_alias(full)
            if len(init) >= 2:
                add_alias(init)
        for kw in cldr_kws.get(key, [])[:4]:
            full, init = zh_to_pinyin(kw, char_py)
            add_alias(full)
            if len(init) >= 2 and len(aliases) < 10:
                add_alias(init)

        # 4. English name tokens (up to 2 concise tokens)
        if en_name:
            en_stop = {
                "with", "and", "of", "the", "in", "on", "at", "to", "by", "or", "as", "an", "be", "is",
                "face", "hand", "person", "man", "woman", "button", "sign", "flag"
            }
            en_tokens = [t for t in re.split(r"[^a-z0-9]+", en_name) if len(t) >= 3 and t not in en_stop]
            for t in en_tokens[:2]:
                add_alias(t)

        aliases = aliases[:10]
        out_rows.append((out_em, name, ",".join(aliases), group_id))
        group_counts[group_id] = group_counts.get(group_id, 0) + 1

    # Preserve any remaining curated entries not present in emoji-test.txt
    for key, (em, name, als) in curated.items():
        if key not in seen_keys:
            out_rows.append((em, name, ",".join(als[:10]), "symbols"))
            group_counts["symbols"] = group_counts.get("symbols", 0) + 1

    with gzip.open(EMOJI_OUT, "wt", encoding="utf-8", newline="\n", compresslevel=9) as f:
        for em, name, alias_str, grp in out_rows:
            f.write(f"{em}\t{name}\t{alias_str}\t{grp}\n")

    size = EMOJI_OUT.stat().st_size
    print(f"Wrote {len(out_rows)} emojis to {EMOJI_OUT} ({size:,} bytes)")
    print("Group distribution:", group_counts)


if __name__ == "__main__":
    build()
