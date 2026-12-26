#!/usr/bin/env python3
"""Losslessly convert all drawable-nodpi WebP assets to transparent RGBA PNGs for AE/PR/Vegas."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path
from PIL import Image


def export_promo_pngs(src_dir: Path, out_dir: Path) -> list[Path]:
    if not src_dir.is_dir():
        raise FileNotFoundError(f"Source directory not found: {src_dir}")

    webp_files = sorted(src_dir.glob("*.webp"))
    if not webp_files:
        raise FileNotFoundError(f"No .webp files found in {src_dir}")

    out_dir.mkdir(parents=True, exist_ok=True)
    exported: list[Path] = []

    for webp_path in webp_files:
        out_path = out_dir / f"{webp_path.stem}.png"
        with Image.open(webp_path) as im:
            rgba = im.convert("RGBA")
            rgba.save(out_path, format="PNG", optimize=True)
            width, height = rgba.size
        size_kb = out_path.stat().st_size / 1024.0
        print(f"[OK] {webp_path.name} -> {out_path.name} ({width}x{height} RGBA, {size_kb:.1f} KB)")
        exported.append(out_path)

    return exported


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--src",
        type=Path,
        default=repo_root / "app" / "src" / "main" / "res" / "drawable-nodpi",
        help="Input drawable-nodpi directory containing .webp assets",
    )
    parser.add_argument(
        "--out",
        type=Path,
        default=repo_root / "captures" / "promo_assets" / "png",
        help="Output directory for lossless transparent .png files",
    )
    args = parser.parse_args()

    exported = export_promo_pngs(args.src.resolve(), args.out.resolve())
    print(f"\nExported {len(exported)} lossless RGBA PNG assets to {args.out.resolve()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
