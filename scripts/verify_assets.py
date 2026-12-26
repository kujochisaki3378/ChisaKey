#!/usr/bin/env python3
"""Verifies ChisaKey offline binary asset integrity, format headers, and APK size/compression rules."""

from __future__ import annotations

import argparse
import hashlib
import struct
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"

MAX_TOTAL_BIN_MB = 45.5
MAX_APK_MB = 48.0

EXPECTED_GZIP_ASSETS = (
    "english_dict.bin",
    "english_bigram.bin",
    "japanese_dict.bin",
    "japanese_conn.bin",
    "japanese_single_kanji.bin",
    "radical_pinyin.bin",
    "emoji_dict.bin",
    "kaomoji_dict.bin",
    "s2t_dict.bin",
)

MAX_GZIP_ASSET_KB = {
    "s2t_dict.bin": 260.0,
}

EXPECTED_MMAP_ASSETS = {
    "pinyin_dict.bin": (b"CKPD", 4, 16.5),
    "pinyin_lm.bin": (b"CKBF", 1, 23.0),
    "pinyin_bigram.bin": (b"CKBG", 1, 2.0),
}


def sha256_short(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()[:12]


def check_assets() -> list[str]:
    errors: list[str] = []
    total_bytes = 0
    print(f"{'asset':28s} {'MB':>7s} {'format':10s} {'sha256[:12]':12s}")
    print("-" * 62)

    for name, (magic, expected_ver, max_mb) in EXPECTED_MMAP_ASSETS.items():
        p = ASSETS / name
        if not p.is_file():
            errors.append(f"missing asset: {p}")
            continue
        size = p.stat().st_size
        total_bytes += size
        mb = size / (1024 * 1024)
        with p.open("rb") as f:
            hdr = f.read(16)
        if len(hdr) < 16:
            errors.append(f"{name}: truncated header")
            continue
        actual_magic = hdr[:4]
        actual_ver = struct.unpack_from("<I", hdr, 4)[0]
        if actual_magic != magic:
            errors.append(f"{name}: expected magic {magic!r}, got {actual_magic!r}")
        if actual_ver != expected_ver:
            errors.append(f"{name}: expected version {expected_ver}, got {actual_ver}")
        if name == "pinyin_dict.bin":
            total_entries = struct.unpack_from("<I", hdr, 8)[0]
            if total_entries < 500_000:
                errors.append(f"{name}: totalEntries {total_entries} < 500000")
        if mb > max_mb:
            errors.append(f"{name}: size {mb:.3f} MB > limit {max_mb:.1f} MB")
        print(f"{name:28s} {mb:7.3f} {actual_magic.decode('ascii', 'replace')} v{actual_ver:<4d} {sha256_short(p)}")

    for name in EXPECTED_GZIP_ASSETS:
        p = ASSETS / name
        if not p.is_file():
            errors.append(f"missing asset: {p}")
            continue
        size = p.stat().st_size
        total_bytes += size
        mb = size / (1024 * 1024)
        with p.open("rb") as f:
            hdr = f.read(2)
        if hdr != b"\x1f\x8b":
            errors.append(f"{name}: expected gzip header 1f8b, got {hdr.hex()}")
        kb_limit = MAX_GZIP_ASSET_KB.get(name)
        if kb_limit is not None and (size / 1024.0) > kb_limit:
            errors.append(f"{name}: size {size / 1024.0:.1f} KB > limit {kb_limit:.1f} KB")
        print(f"{name:28s} {mb:7.3f} {'gzip':10s} {sha256_short(p)}")

    total_mb = total_bytes / (1024 * 1024)
    print("-" * 62)
    print(f"{'TOTAL':28s} {total_mb:7.3f} (limit {MAX_TOTAL_BIN_MB:.1f} MB)")
    if total_mb > MAX_TOTAL_BIN_MB:
        errors.append(f"total .bin assets {total_mb:.3f} MB > {MAX_TOTAL_BIN_MB:.1f} MB")
    return errors


def check_apk(apk_path: Path) -> list[str]:
    errors: list[str] = []
    if not apk_path.is_file():
        return [f"APK not found: {apk_path}"]
    apk_mb = apk_path.stat().st_size / (1024 * 1024)
    print(f"APK: {apk_path.name} = {apk_mb:.2f} MB (limit < {MAX_APK_MB:.1f} MB)")
    if apk_mb >= MAX_APK_MB:
        errors.append(f"APK size {apk_mb:.2f} MB >= {MAX_APK_MB:.1f} MB")
    with zipfile.ZipFile(apk_path) as z:
        bins = [i for i in z.infolist() if i.filename.startswith("assets/") and i.filename.endswith(".bin")]
        expected_bins = len(EXPECTED_MMAP_ASSETS) + len(EXPECTED_GZIP_ASSETS)
        if len(bins) != expected_bins:
            errors.append(f"expected {expected_bins} assets/*.bin in APK, got {len(bins)}")
        compressed = [i.filename for i in bins if i.compress_type != 0]
        if compressed:
            errors.append(f"compressed .bin assets break mmap: {compressed}")
        else:
            print(f"APK mmap check: {len(bins)}/{expected_bins} .bin assets uncompressed (compress_type=0)")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", type=Path, default=None)
    args = parser.parse_args()

    errors = check_assets()
    if args.apk is not None:
        errors.extend(check_apk(args.apk))

    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    print("ASSET VERIFICATION PASSED")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
