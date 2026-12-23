#!/usr/bin/env python3
"""
Builds ChisaKey's offline English next-word prediction asset:
  app/src/main/assets/english_bigram.bin  (gzipped TSV: `<prev>\\t<next1> <next2> ...`)

Source: `wolfgarbe/SymSpell` `frequency_bigramdictionary_en_243_342.txt` (MIT License,
https://github.com/wolfgarbe/SymSpell), filtered against ChisaKey's own `english_dict.bin`
vocabulary and ranked with damped conditional PMI (`count(w1, w2) / next_total(w2)^0.32`) so
both natural grammar words (`want -> to`) and iconic collocations (`good -> morning`,
`looking -> forward`, `happy -> birthday`) surface at the top.
"""

from __future__ import annotations

import argparse
import gzip
import math
import os
import re
import urllib.request
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
EN_DICT = ASSETS / "english_dict.bin"
OUT_BIN = ASSETS / "english_bigram.bin"
SYMSPELL_URL = (
    "https://raw.githubusercontent.com/wolfgarbe/SymSpell/master/"
    "SymSpell/frequency_bigramdictionary_en_243_342.txt"
)

WORD_RE = re.compile(r"^[a-z]+$")

# Keep essential natural contractions/pronoun casing readable in predictions
DISPLAY_CASE = {
    "i": "I",
    "im": "I'm",
    "ive": "I've",
    "ill": "I'll",
    "id": "I'd",
    "dont": "don't",
    "cant": "can't",
    "wont": "won't",
    "didnt": "didn't",
    "isnt": "isn't",
    "arent": "aren't",
    "wasnt": "wasn't",
    "werent": "weren't",
    "havent": "haven't",
    "hasnt": "hasn't",
    "wouldnt": "wouldn't",
    "couldnt": "couldn't",
    "shouldnt": "shouldn't",
}

# Avoid recommending bare single-letter junk except `a` and `I`
VALID_SINGLE_NEXT = {"a", "i"}


def load_english_vocab(path: Path) -> dict[str, int]:
    vocab: dict[str, int] = {}
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            tab = line.find("\t")
            if tab <= 0:
                continue
            w = line[:tab].strip().lower()
            try:
                freq = int(line[tab + 1 :].strip())
            except ValueError:
                freq = 1
            if w and WORD_RE.match(w):
                if w not in vocab or freq > vocab[w]:
                    vocab[w] = freq
    return vocab


def fetch_source(cache_path: Path, url: str) -> Path:
    if cache_path.is_file() and cache_path.stat().st_size > 1_000_000:
        return cache_path
    cache_path.parent.mkdir(parents=True, exist_ok=True)
    print(f"Downloading {url} -> {cache_path} ...")
    req = urllib.request.Request(url, headers={"User-Agent": "ChisaKey-AssetBuilder/1.0"})
    with urllib.request.urlopen(req, timeout=45) as resp, cache_path.open("wb") as out:
        while True:
            chunk = resp.read(65536)
            if not chunk:
                break
            out.write(chunk)
    print(f"Downloaded {cache_path.stat().st_size / (1024 * 1024):.2f} MB")
    return cache_path


def build_bigrams(
    src_path: Path,
    vocab: dict[str, int],
    max_triggers: int = 18_000,
    max_next_per_trigger: int = 8,
    min_pair_count: int = 120_000,
) -> dict[str, list[str]]:
    # Pass 1: accumulate clean (w1, w2) counts + trigger totals
    by_prev: dict[str, list[tuple[str, int]]] = defaultdict(list)
    prev_total: dict[str, int] = defaultdict(int)
    next_total: dict[str, int] = defaultdict(int)

    with src_path.open("r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.strip().split()
            if len(parts) != 3:
                continue
            w1, w2 = parts[0].lower(), parts[1].lower()
            try:
                cnt = int(parts[2])
            except ValueError:
                continue
            if cnt < min_pair_count:
                continue
            if w1 == w2:
                continue
            if not (WORD_RE.match(w1) and WORD_RE.match(w2)):
                continue
            if len(w2) == 1 and w2 not in VALID_SINGLE_NEXT:
                continue
            if len(w1) == 1 and w1 not in VALID_SINGLE_NEXT:
                continue
            if w1 not in vocab or w2 not in vocab:
                continue
            # Filter ultra-obscure dictionary tail words for next-word predictions
            if vocab[w2] < 30:
                continue
            by_prev[w1].append((w2, cnt))
            prev_total[w1] += cnt
            next_total[w2] += cnt

    # Keep top `max_triggers` trigger words by total outgoing bigram mass
    top_triggers = sorted(prev_total.items(), key=lambda kv: (-kv[1], kv[0]))[:max_triggers]

    result: dict[str, list[str]] = {}
    for w1, _ in top_triggers:
        raw_edges = by_prev[w1]
        scored: list[tuple[float, str]] = []
        for w2, cnt in raw_edges:
            # Damped conditional PMI: balances natural grammar transitions (`want -> to`)
            # with high-affinity collocations (`good -> morning`, `looking -> forward`)
            denom = math.pow(max(next_total[w2], 1), 0.16)
            score = cnt / denom
            scored.append((score, w2))
        scored.sort(key=lambda x: (-x[0], x[1]))
        preds: list[str] = []
        seen: set[str] = set()
        for _, w2 in scored:
            disp = DISPLAY_CASE.get(w2, w2)
            low = disp.lower()
            if low not in seen:
                seen.add(low)
                preds.append(disp)
                if len(preds) >= max_next_per_trigger:
                    break
        if preds:
            result[w1] = preds
    return result


def write_asset(bigrams: dict[str, list[str]], out_path: Path) -> None:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    # Deterministic gzip (mtime=0) so rebuilds are reproducible
    lines = [f"{k}\t{' '.join(v)}\n" for k, v in sorted(bigrams.items())]
    payload = "".join(lines).encode("utf-8")
    with out_path.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as gz:
            gz.write(payload)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--source",
        type=Path,
        default=Path(os.environ.get("TEMP", ".")) / "chisakey_symspell_bigrams_en.txt",
        help="Path to local frequency_bigramdictionary_en_243_342.txt (downloaded automatically if absent)",
    )
    parser.add_argument("--max-triggers", type=int, default=20_000)
    parser.add_argument("--max-next", type=int, default=8)
    parser.add_argument("--min-count", type=int, default=2_000_000)
    args = parser.parse_args()

    vocab = load_english_vocab(EN_DICT)
    print(f"Loaded English vocab: {len(vocab):,} words")
    src = fetch_source(args.source, SYMSPELL_URL)
    bigrams = build_bigrams(
        src,
        vocab,
        max_triggers=args.max_triggers,
        max_next_per_trigger=args.max_next,
        min_pair_count=args.min_count,
    )
    write_asset(bigrams, OUT_BIN)
    size_kb = OUT_BIN.stat().st_size / 1024.0
    total_edges = sum(len(v) for v in bigrams.values())
    print(f"Wrote {OUT_BIN}: {len(bigrams):,} triggers, {total_edges:,} edges, {size_kb:.1f} KB ({size_kb/1024:.3f} MB)")

    for probe in ("i", "thank", "good", "looking", "happy", "machine", "open", "please", "want", "see", "let", "how"):
        print(f"  {probe:10s} -> {bigrams.get(probe, [])}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
