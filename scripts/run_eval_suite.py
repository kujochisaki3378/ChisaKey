#!/usr/bin/env python3
"""
One-click end-to-end evaluation & regression pipeline for ChisaKey.

Example:
    py scripts/run_eval_suite.py --tag v1.8.2 --with-apk app/build/outputs/apk/release/app-release.apk
    py scripts/run_eval_suite.py --tag dev_check --quick

Fairness & Reporting Contract (Batch 2A / P1-1 + P1-2):
  1. Primary cross-engine leaderboard (`Clean Pinyin`) strictly compares engines
     under IDENTICAL switches:
       - `context_mode == "stateless"` (`CHISA_BENCH_IGNORE_CONTEXT=1`)
       - fuzzy & typo correction OFF (`--profile strict` for ChisaKey; stock Rime)
       - evaluated strictly on Clean Pinyin buckets (excluding `b5_fuzzy` & `b5_typo`)
  2. Robustness sub-table separately reports `b5_fuzzy` & `b5_typo` (stateless),
     showing ChisaKey (`default` fuzzy+typo ON vs `strict` OFF) alongside Rime with
     switch states explicitly disclosed.
  3. Context-Aware report is emitted in its own isolated section comparing ChisaKey
     `stateless` vs `context_aware` on cases with non-empty `context` — NEVER mixed
     into the primary cross-engine table against stateless Rime.
"""

from __future__ import annotations

import argparse
import datetime
import json
import math
import os
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"
DATASETS_DIR = ROOT / "benchmark" / "datasets"
RESULTS_DIR = ROOT / "benchmark" / "results"
COMPETITORS_DIR = ROOT / "benchmark" / "competitors"

DEFAULT_JAVA_HOME = r"C:\Program Files\Java\jdk-21.0.12"

ROBUSTNESS_CATEGORIES = frozenset({"b5_fuzzy", "b5_typo"})

DATASETS = (
    ("b0", "b0_regress.jsonl", "回归红线 (20)"),
    ("zh_v01", "zh_pinyin_v01.jsonl", "日常基准 (64)"),
    ("blind_v2", "blind_v2.jsonl", "零泄漏盲测 v2 (2,764)"),
)


@dataclass(frozen=True)
class CompetitorSpec:
    id: str
    display_name: str
    schema: str
    shared_dir: Path
    user_dir: Path
    log_dir: Path
    result_prefix: str
    note: str = ""


COMPETITORS: tuple[CompetitorSpec, ...] = (
    CompetitorSpec(
        id="cyime_rime_gram",
        display_name="CyIME-Rime + gram",
        schema="rime_ice",
        shared_dir=COMPETITORS_DIR / "cyime_rime",
        user_dir=COMPETITORS_DIR / "cyime_rime_user",
        log_dir=COMPETITORS_DIR / "cyime_rime_log",
        result_prefix="cyime_rime_gram",
        note="CyIME 重校雾凇词频 + wanxiang-lts-zh-hans.gram（librime 1.18.0，无上下文、无模糊音/纠错）",
    ),
    CompetitorSpec(
        id="rime_wanxiang_gram",
        display_name="万象 Rime + gram",
        schema="wanxiang",
        shared_dir=COMPETITORS_DIR / "rime-wanxiang",
        user_dir=COMPETITORS_DIR / "rime_wanxiang_user",
        log_dir=COMPETITORS_DIR / "rime_wanxiang_log",
        result_prefix="rime_wanxiang_gram",
        note="万象 Rime + wanxiang-lts-zh-hans.gram（librime 1.18.0，无上下文、无模糊音/纠错）",
    ),
    CompetitorSpec(
        id="rime_ice_gram",
        display_name="雾凇 Rime + gram",
        schema="rime_ice",
        shared_dir=COMPETITORS_DIR / "rime-ice",
        user_dir=COMPETITORS_DIR / "rime_ice_gram_user",
        log_dir=COMPETITORS_DIR / "rime_ice_gram_log",
        result_prefix="rime_ice_gram",
        note="雾凇 Rime + wanxiang-lts-zh-hans.gram（librime 1.18.0，无上下文、无模糊音/纠错）",
    ),
    CompetitorSpec(
        id="rime_ice",
        display_name="雾凇 Rime（无 gram）",
        schema="rime_ice",
        shared_dir=COMPETITORS_DIR / "rime-ice",
        user_dir=COMPETITORS_DIR / "rime_ice_user",
        log_dir=COMPETITORS_DIR / "rime_ice_log",
        result_prefix="rime_ice",
        note="雾凇 Rime 纯词库（librime 1.18.0，无上下文、无模糊音/纠错）",
    ),
)


def configure_stdio() -> None:
    for stream in (sys.stdout, sys.stderr):
        reconf = getattr(stream, "reconfigure", None)
        if reconf is not None:
            try:
                reconf(encoding="utf-8", errors="replace")
            except (OSError, ValueError):
                pass


def _unescape_java_properties(raw: str) -> str:
    out: list[str] = []
    i = 0
    n = len(raw)
    while i < n:
        ch = raw[i]
        if ch == "\\" and i + 1 < n:
            nxt = raw[i + 1]
            if nxt == "n":
                out.append("\n")
            elif nxt == "r":
                out.append("\r")
            elif nxt == "t":
                out.append("\t")
            else:
                out.append(nxt)
            i += 2
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def read_local_properties_sdk_dir(repo_root: Path) -> str | None:
    props_path = repo_root / "local.properties"
    if not props_path.is_file():
        return None
    try:
        lines = props_path.read_text(encoding="utf-8-sig").splitlines()
    except OSError:
        return None
    for raw_line in lines:
        line = raw_line.strip()
        if not line or line.startswith("#") or line.startswith("!"):
            continue
        if "=" in line:
            key, val = line.split("=", 1)
        elif ":" in line:
            key, val = line.split(":", 1)
        else:
            continue
        if key.strip() == "sdk.dir":
            resolved = _unescape_java_properties(val.strip())
            return resolved or None
    return None


def resolve_android_sdk(env: dict[str, str], repo_root: Path) -> tuple[str, str]:
    for var_name in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = (env.get(var_name) or "").strip()
        if val:
            if not Path(val).is_dir():
                raise RuntimeError(f"Android SDK directory from {var_name} does not exist: {val}")
            return val, var_name
    local_sdk = read_local_properties_sdk_dir(repo_root)
    if local_sdk:
        if not Path(local_sdk).is_dir():
            raise RuntimeError(
                f"Android SDK directory from local.properties (sdk.dir) does not exist: {local_sdk}"
            )
        return local_sdk, "local.properties"
    raise RuntimeError(
        "Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT, "
        f"or configure sdk.dir in {repo_root / 'local.properties'}."
    )


def gradle_wrapper_cmd() -> list[str]:
    if sys.platform.startswith("win"):
        wrapper = ROOT / "gradlew.bat"
        if not wrapper.is_file():
            raise RuntimeError(f"Gradle wrapper not found: {wrapper}")
        return ["cmd.exe", "/c", str(wrapper)]
    wrapper = ROOT / "gradlew"
    if not wrapper.is_file():
        raise RuntimeError(f"Gradle wrapper not found: {wrapper}")
    if os.access(str(wrapper), os.X_OK):
        return [str(wrapper)]
    return ["sh", str(wrapper)]


def build_env() -> dict[str, str]:
    env = os.environ.copy()
    if sys.platform.startswith("win") and not env.get("JAVA_HOME") and Path(DEFAULT_JAVA_HOME).is_dir():
        env["JAVA_HOME"] = DEFAULT_JAVA_HOME
    android_sdk, _ = resolve_android_sdk(env, ROOT)
    env["ANDROID_HOME"] = android_sdk
    env["ANDROID_SDK_ROOT"] = android_sdk
    return env


def run_step(title: str, cmd: list[str], env: dict[str, str]) -> tuple[bool, float, str]:
    print(f"\n==> [{title}]")
    print(f"    $ {' '.join(cmd)}")
    t0 = time.perf_counter()
    proc = subprocess.run(
        cmd,
        cwd=str(ROOT),
        env=env,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    elapsed = time.perf_counter() - t0
    combined = (proc.stdout or "") + ("\n" + proc.stderr if proc.stderr else "")
    tail = [ln for ln in combined.splitlines() if ln.strip()][-12:]
    for ln in tail:
        print(f"    {ln}")
    ok = proc.returncode == 0
    print(f"    -> {'PASS' if ok else 'FAIL'} ({elapsed:.1f}s)")
    return ok, elapsed, combined


def load_json(path: Path) -> dict | None:
    if not path.is_file():
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8-sig"))
    except Exception:
        return None


def load_dataset_context_ids(path: Path) -> set[str]:
    ids: set[str] = set()
    if not path.is_file():
        return ids
    for raw in path.read_text(encoding="utf-8-sig").splitlines():
        s = raw.strip()
        if not s or s.startswith("#"):
            continue
        obj = json.loads(s)
        if (obj.get("context") or "").strip():
            ids.add(str(obj["id"]))
    return ids


def percentile(sorted_values: list[float], p: float) -> float:
    if not sorted_values:
        return 0.0
    if len(sorted_values) == 1:
        return sorted_values[0]
    clamped = max(0.0, min(100.0, p))
    rank = max(1, math.ceil(clamped / 100.0 * len(sorted_values)))
    return sorted_values[min(rank - 1, len(sorted_values) - 1)]


def aggregate_cases(cases: list[dict]) -> dict:
    total = len(cases)
    if total == 0:
        return {
            "total": 0,
            "top1_hits": 0,
            "top3_hits": 0,
            "top1_accuracy": 0.0,
            "top3_hit_rate": 0.0,
            "mrr": 0.0,
            "cer": 0.0,
            "avg_ms": 0.0,
            "p50_ms": 0.0,
            "p95_ms": 0.0,
        }
    top1_hits = sum(1 for c in cases if int(c.get("matched_rank", 0)) == 1)
    top3_hits = sum(1 for c in cases if 1 <= int(c.get("matched_rank", 0)) <= 3)
    mrr = sum((1.0 / int(c["matched_rank"])) if int(c.get("matched_rank", 0)) > 0 else 0.0 for c in cases) / total
    sum_dist = sum(int(c.get("edit_distance", 0)) for c in cases)
    sum_len = sum(int(c.get("target_length", 0)) for c in cases)
    cer = (sum_dist / sum_len) if sum_len > 0 else 0.0
    lats = sorted(float(c.get("latency_ms", 0.0)) for c in cases)
    return {
        "total": total,
        "top1_hits": top1_hits,
        "top3_hits": top3_hits,
        "top1_accuracy": top1_hits / total,
        "top3_hit_rate": top3_hits / total,
        "mrr": mrr,
        "cer": cer,
        "avg_ms": sum(lats) / total,
        "p50_ms": percentile(lats, 50.0),
        "p95_ms": percentile(lats, 95.0),
    }


def filter_clean_cases(report: dict) -> list[dict]:
    return [c for c in (report.get("cases") or []) if c.get("category") not in ROBUSTNESS_CATEGORIES]


def filter_category_cases(report: dict, category: str) -> list[dict]:
    return [c for c in (report.get("cases") or []) if c.get("category") == category]


def fmt_pct(v: float | None) -> str:
    return "-" if v is None else f"{v * 100:.2f}%"


def fmt_num(v: float | None, digits: int = 4) -> str:
    return "-" if v is None else f"{v:.{digits}f}"


def fmt_ms(v: float | None) -> str:
    return "-" if v is None else f"{v:.2f} ms"


def fmt_delta_pp(after: float | None, before: float | None) -> str:
    if after is None or before is None:
        return "-"
    d = (after - before) * 100.0
    return f"{d:+.2f} pp"


def main() -> int:
    configure_stdio()
    parser = argparse.ArgumentParser(description="ChisaKey one-click automated evaluation & regression pipeline")
    parser.add_argument("--tag", default="latest", help="Snapshot tag, e.g. v1.8.2")
    parser.add_argument("--quick", action="store_true", help="Skip full unit test suite & zh_v01 for fast iteration")
    parser.add_argument("--with-lint", action="store_true", help="Also run :app:lintDebug")
    parser.add_argument("--with-apk", type=Path, default=None, help="Optional APK path to verify via verify_assets.py")
    parser.add_argument("--refresh-competitors", action="store_true", help="Force re-run all local librime competitors")
    parser.add_argument("--skip-context-report", action="store_true", help="Skip the separate Context-Aware run")
    parser.add_argument("--baseline", type=Path, default=None, help="Optional blind_v2 strict-stateless baseline JSON")
    parser.add_argument("--max-top1-drop", type=float, default=0.003, help="Max allowed Clean Pinyin Top-1 drop vs baseline")
    parser.add_argument("--min-b0-top1", type=float, default=0.95, help="Minimum required Top-1 on b0_regress")
    args = parser.parse_args()

    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    try:
        env = build_env()
    except RuntimeError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    py_exe = sys.executable
    t_all = time.perf_counter()

    gate_failures: list[str] = []
    stage_timings: list[tuple[str, bool, float]] = []

    # ── Stage 1: Asset & APK verification + blind_v2 label audit ──
    asset_cmd = [py_exe, str(SCRIPTS / "verify_assets.py")]
    if args.with_apk is not None:
        asset_cmd.extend(["--apk", str(args.with_apk)])
    ok, dt, _ = run_step("Stage 1 · 离线资产与包体校验", asset_cmd, env)
    stage_timings.append(("Asset verification", ok, dt))
    if not ok:
        gate_failures.append("verify_assets.py failed")

    audit_cmd = [py_exe, str(SCRIPTS / "audit_benchmark_labels.py"), str(DATASETS_DIR / "blind_v2.jsonl")]
    ok, dt, _ = run_step("Stage 1b · blind_v2 标签质检", audit_cmd, env)
    stage_timings.append(("blind_v2 label audit", ok, dt))
    if not ok:
        gate_failures.append("audit_benchmark_labels.py failed on blind_v2.jsonl")

    # ── Stage 2: Full JVM unit tests (+ optional lint) ──
    if not args.quick:
        gradle_cmd = gradle_wrapper_cmd() + [":app:testDebugUnitTest"]
        if args.with_lint:
            gradle_cmd.append(":app:lintDebug")
        gradle_cmd.append("--console=plain")
        ok, dt, _ = run_step("Stage 2 · 全量单元测试与架构守卫", gradle_cmd, env)
        stage_timings.append(("Unit tests" + (" + Lint" if args.with_lint else ""), ok, dt))
        if not ok:
            gate_failures.append("Gradle unit tests/lint failed")

    # ── Stage 3: ChisaKey benchmarks ──
    # Primary cross-engine comparison runs strictly stateless + strict (fuzzy/typo OFF) to match Rime.
    chisa_reports: dict[str, dict] = {}
    chisa_runs: list[tuple[str, str, str, str, str]] = [
        ("b0", "b0_regress.jsonl", "default", "stateless", "回归红线 (20 · stateless)"),
        ("blind_v2_strict_stateless", "blind_v2.jsonl", "strict", "stateless", "blind_v2 主表 (strict · stateless)"),
        ("blind_v2_default_stateless", "blind_v2.jsonl", "default", "stateless", "blind_v2 鲁棒性 (default · stateless)"),
    ]
    if not args.quick:
        chisa_runs.append(("zh_v01", "zh_pinyin_v01.jsonl", "default", "stateless", "日常基准 (64 · stateless)"))
    if not args.skip_context_report:
        chisa_runs.append(
            ("blind_v2_strict_context_aware", "blind_v2.jsonl", "strict", "context_aware", "blind_v2 上下文专项 (strict · context_aware)")
        )

    for run_key, ds_file, profile, ctx_mode, label in chisa_runs:
        out_json = RESULTS_DIR / f"chisa_{args.tag}_{run_key}.json"
        cmd = [
            py_exe,
            str(SCRIPTS / "bench.py"),
            "run",
            "--dataset",
            str(DATASETS_DIR / ds_file),
            "--profile",
            profile,
            "--context-mode",
            ctx_mode,
            "--tag",
            f"chisa_{args.tag}_{run_key}",
            "--out",
            str(out_json),
        ]
        ok, dt, _ = run_step(f"Stage 3 · ChisaKey 跑分 [{label}]", cmd, env)
        stage_timings.append((f"ChisaKey {run_key}", ok, dt))
        if not ok:
            gate_failures.append(f"ChisaKey benchmark {run_key} failed")
        else:
            data = load_json(out_json)
            if data is not None:
                chisa_reports[run_key] = data

    # ── Stage 4: Local librime competitors (stateless, cached unless missing or --refresh-competitors) ──
    rime_dll = COMPETITORS_DIR / "librime" / "dist" / "lib" / "rime.dll"
    comp_datasets = [("b0", "b0_regress.jsonl", "回归红线 (20)"), ("blind_v2", "blind_v2.jsonl", "零泄漏盲测 v2 (2,764)")]
    if not args.quick:
        comp_datasets.append(("zh_v01", "zh_pinyin_v01.jsonl", "日常基准 (64)"))

    comp_reports: dict[str, dict[str, dict]] = {c.id: {} for c in COMPETITORS}
    for comp in COMPETITORS:
        for ds_key, ds_file, ds_label in comp_datasets:
            out_json = RESULTS_DIR / f"{comp.result_prefix}_{ds_key}.json"
            need_run = args.refresh_competitors or not out_json.is_file()
            if need_run:
                if not rime_dll.is_file() or not comp.shared_dir.is_dir() or not comp.user_dir.is_dir():
                    print(f"    [skip] {comp.display_name} ({ds_key}): local Rime dir/DLL not installed")
                    continue
                first_deploy = not (comp.user_dir / "build").is_dir()
                cmd = [
                    py_exe,
                    str(SCRIPTS / "bench_rime.py"),
                    "--dataset",
                    str(DATASETS_DIR / ds_file),
                    "--output",
                    str(out_json),
                    "--tag",
                    f"{comp.result_prefix}_{ds_key}",
                    "--schema",
                    comp.schema,
                    "--shared-dir",
                    str(comp.shared_dir),
                    "--user-dir",
                    str(comp.user_dir),
                    "--log-dir",
                    str(comp.log_dir),
                ]
                if first_deploy:
                    cmd.append("--full-check")
                ok, dt, _ = run_step(f"Stage 4 · 竞品跑分 [{comp.display_name} · {ds_label}]", cmd, env)
                stage_timings.append((f"{comp.id} {ds_key}", ok, dt))
                if not ok:
                    gate_failures.append(f"Competitor {comp.id} ({ds_key}) failed")
                    continue
            loaded = load_json(out_json)
            if loaded is not None:
                comp_reports[comp.id][ds_key] = loaded

    # ── Stage 5: Regression gates & Fair Split Markdown Report ──
    b0 = chisa_reports.get("b0")
    if b0 is not None:
        b0_top1 = b0["metrics"]["top1_accuracy"]
        if b0_top1 + 1e-9 < args.min_b0_top1:
            gate_failures.append(f"b0_regress Top-1 {b0_top1:.4f} < {args.min_b0_top1:.4f}")

    chisa_strict = chisa_reports.get("blind_v2_strict_stateless")
    chisa_default = chisa_reports.get("blind_v2_default_stateless")
    chisa_ctx = chisa_reports.get("blind_v2_strict_context_aware")

    # Sanity check: enforce stateless invariant for primary cross-engine table
    if chisa_strict is not None and chisa_strict.get("context_mode") != "stateless":
        gate_failures.append(f"Primary report context_mode={chisa_strict.get('context_mode')!r} != 'stateless'")

    baseline = load_json(args.baseline) if args.baseline else None
    improved_cases: list[tuple[str, str, str, int, int, str, str]] = []
    regressed_cases: list[tuple[str, str, str, int, int, str, str]] = []
    if chisa_strict is not None and baseline is not None:
        base_clean = aggregate_cases(filter_clean_cases(baseline))
        cur_clean = aggregate_cases(filter_clean_cases(chisa_strict))
        if base_clean["top1_accuracy"] - cur_clean["top1_accuracy"] > args.max_top1_drop + 1e-9:
            gate_failures.append(
                f"blind_v2 Clean Pinyin Top-1 dropped {(base_clean['top1_accuracy'] - cur_clean['top1_accuracy']) * 100:.2f} pp"
            )
        base_map = {c["id"]: c for c in filter_clean_cases(baseline)}
        for c in filter_clean_cases(chisa_strict):
            prev = base_map.get(c["id"])
            if not prev:
                continue
            r0, r1 = prev.get("matched_rank", 0), c.get("matched_rank", 0)
            if (r0 == 1) != (r1 == 1):
                row = (c["id"], c["input"], c["expected"], r0, r1, prev.get("actual_top1", ""), c.get("actual_top1", ""))
                if r1 == 1:
                    improved_cases.append(row)
                else:
                    regressed_cases.append(row)

    total_elapsed = time.perf_counter() - t_all
    now_str = datetime.datetime.now().astimezone().strftime("%Y-%m-%d %H:%M:%S %z")
    verdict = "PASSED" if not gate_failures else "FAILED"

    md: list[str] = [
        f"# ChisaKey 公平自动化评测报告（`{args.tag}` · `blind_v2`）",
        "",
        f"- **运行时间**：{now_str}（总耗时 `{total_elapsed:.1f}s`）",
        f"- **门禁结论**：`{verdict}`" + (f"（失败项：{'; '.join(gate_failures)}）" if gate_failures else "（全部通过）"),
        "- **评测对齐口径**：主表严格限定 `context_mode=stateless`（无上下文）、关闭模糊音与按键纠错（ChisaKey `strict` vs Rime 默认），仅统计 Clean Pinyin 子集；模糊音/纠错与上下文能力分表独立披露。",
        "",
    ]

    # ── Section 1: Primary Table (Clean Pinyin, stateless, fuzzy=OFF, typo=OFF) ──
    clean_rows: list[tuple[float, str, dict]] = []
    if chisa_strict is not None:
        clean_cases = filter_clean_cases(chisa_strict)
        clean_count = len(clean_cases)
        md.append(f"## 1. 主表：Clean Pinyin 公平横向对比（`blind_v2` Clean 子集，{clean_count} 条）")
        md.append("")
        md.append("> 条件完全对齐：`context_mode = stateless`（`CHISA_BENCH_IGNORE_CONTEXT=1`），模糊音 = 关，按键纠错 = 关；不含 `b5_fuzzy` / `b5_typo`。")
        md.append("")
        md.append("| 引擎 / 方案 | 上下文 | 模糊/纠错 | Clean Top-1 | Clean Top-3 | MRR | CER（越低越好） | P50 | P95 |")
        md.append("|---|---|---|---:|---:|---:|---:|---:|---:|")

        chisa_clean_m = aggregate_cases(clean_cases)
        clean_rows.append((chisa_clean_m["top1_accuracy"], f"**ChisaKey (`{args.tag}` · `strict`)**", chisa_clean_m))
        for comp in COMPETITORS:
            rep = comp_reports.get(comp.id, {}).get("blind_v2")
            if rep is not None and rep.get("context_mode", "stateless") == "stateless":
                cm = aggregate_cases(filter_clean_cases(rep))
                clean_rows.append((cm["top1_accuracy"], comp.display_name, cm))
        clean_rows.sort(key=lambda x: x[0], reverse=True)
        for _, label, m in clean_rows:
            md.append(
                f"| {label} | `stateless` | `off` | {fmt_pct(m['top1_accuracy'])} | {fmt_pct(m['top3_hit_rate'])} | "
                f"{fmt_num(m['mrr'])} | {fmt_pct(m['cer'])} | {fmt_ms(m['p50_ms'])} | {fmt_ms(m['p95_ms'])} |"
            )
        md.append("")

        # Clean Pinyin per-category breakdown (11 categories)
        md.append("### 1.1 Clean Pinyin 子分类 Top-1 明细（11 个子桶，`stateless`）")
        md.append("")
        cols = [
            ("chisa_strict", f"ChisaKey (`strict`)", chisa_strict),
            ("cyime_rime_gram", "CyIME-Rime+gram", comp_reports.get("cyime_rime_gram", {}).get("blind_v2")),
            ("rime_wanxiang_gram", "万象+gram", comp_reports.get("rime_wanxiang_gram", {}).get("blind_v2")),
            ("rime_ice_gram", "雾凇+gram", comp_reports.get("rime_ice_gram", {}).get("blind_v2")),
            ("rime_ice", "雾凇（无gram）", comp_reports.get("rime_ice", {}).get("blind_v2")),
        ]
        active_cols = [(k, lbl, rep) for k, lbl, rep in cols if rep is not None]
        md.append("| 分类 | 样本数 | " + " | ".join(lbl for _, lbl, _ in active_cols) + " |")
        md.append("|---|---:|" + "|".join("---:" for _ in active_cols) + "|")
        cat_lookup = {
            k: {c["category"]: c for c in rep.get("categories", [])}
            for k, _, rep in active_cols
        }
        for c in chisa_strict.get("categories", []):
            cname = c["category"]
            if cname in ROBUSTNESS_CATEGORIES:
                continue
            cells = []
            for k, _, _ in active_cols:
                item = cat_lookup[k].get(cname)
                cells.append(fmt_pct(item["top1_hits"] / item["total"]) if item and item["total"] > 0 else "-")
            md.append(f"| `{cname}` | {c['total']} | " + " | ".join(cells) + " |")
        md.append("")

    # ── Section 2: Robustness Sub-table (b5_fuzzy & b5_typo) ──
    if chisa_default is not None or chisa_strict is not None:
        md.append("## 2. Robustness 子表：模糊音（`b5_fuzzy`）与键位纠错（`b5_typo`）")
        md.append("")
        md.append("> 单独列出容错子集（`stateless`），不混入 Clean Pinyin 主表；明确标注各方案模糊音与键位纠错开关状态。")
        md.append("")
        md.append("| 引擎 / 配置 | 模糊音/纠错开关 | `b5_fuzzy` Top-1 (150) | `b5_fuzzy` Top-3 | `b5_typo` Top-1 (150) | `b5_typo` Top-3 | `b5_clean_guard` Top-1 (150) |")
        md.append("|---|---|---:|---:|---:|---:|---:|")

        rob_entries: list[tuple[str, str, dict | None]] = [
            (f"**ChisaKey (`{args.tag}` · `default`)**", "模糊音开 + 纠错开", chisa_default),
            (f"ChisaKey (`{args.tag}` · `strict`)", "模糊音关 + 纠错关", chisa_strict),
        ]
        for comp in COMPETITORS:
            rob_entries.append((comp.display_name, "默认（无模糊音/无纠错）", comp_reports.get(comp.id, {}).get("blind_v2")))

        for lbl, sw_note, rep in rob_entries:
            if rep is None:
                continue
            m_fuz = aggregate_cases(filter_category_cases(rep, "b5_fuzzy"))
            m_typ = aggregate_cases(filter_category_cases(rep, "b5_typo"))
            m_grd = aggregate_cases(filter_category_cases(rep, "b5_clean_guard"))
            md.append(
                f"| {lbl} | {sw_note} | {fmt_pct(m_fuz['top1_accuracy'])} | {fmt_pct(m_fuz['top3_hit_rate'])} | "
                f"{fmt_pct(m_typ['top1_accuracy'])} | {fmt_pct(m_typ['top3_hit_rate'])} | {fmt_pct(m_grd['top1_accuracy'])} |"
            )
        md.append("")

    # ── Section 3: Separate Context-Aware Report (ChisaKey self-comparison only) ──
    if chisa_strict is not None and chisa_ctx is not None:
        ctx_ids = load_dataset_context_ids(DATASETS_DIR / "blind_v2.jsonl")
        md.append("## 3. Context-Aware 独立报表：ChisaKey 上下文能力评估")
        md.append("")
        md.append("> 仅评估 ChisaKey 自身开启 vs 关闭 `context` 的收益，**不与无上下文的 Rime 放在同一主表对比**。")
        md.append("")
        md.append("| 评估切片 | `stateless` Top-1 | `context_aware` Top-1 | Top-1 增益 | `stateless` CER | `context_aware` CER |")
        md.append("|---|---:|---:|---:|---:|---:|")

        s_clean_all = aggregate_cases(filter_clean_cases(chisa_strict))
        c_clean_all = aggregate_cases(filter_clean_cases(chisa_ctx))
        s_ctx_only = aggregate_cases([c for c in filter_clean_cases(chisa_strict) if c["id"] in ctx_ids])
        c_ctx_only = aggregate_cases([c for c in filter_clean_cases(chisa_ctx) if c["id"] in ctx_ids])

        for slice_label, ms, mc in (
            (f"含上下文 Clean 子集（{s_ctx_only['total']} 条）", s_ctx_only, c_ctx_only),
            (f"全部 Clean 子集（{s_clean_all['total']} 条）", s_clean_all, c_clean_all),
        ):
            md.append(
                f"| {slice_label} | {fmt_pct(ms['top1_accuracy'])} | {fmt_pct(mc['top1_accuracy'])} | "
                f"{fmt_delta_pp(mc['top1_accuracy'], ms['top1_accuracy'])} | {fmt_pct(ms['cer'])} | {fmt_pct(mc['cer'])} |"
            )
        md.append("")

    # ── Section 4: Other datasets (b0_regress / zh_v01) ──
    md.append("## 4. 其他基准集汇总（`b0_regress` / `zh_pinyin_v01`）")
    md.append("")
    md.append("| 数据集 | 引擎 | 上下文 | Top-1 | Top-3 | MRR | CER | P50 |")
    md.append("|---|---|---|---:|---:|---:|---:|---:|")
    for ds_key, ds_label in (("b0", "回归红线 (20)"), ("zh_v01", "日常基准 (64)")):
        rep = chisa_reports.get(ds_key)
        if rep is not None:
            m = rep["metrics"]
            md.append(
                f"| {ds_label} | **ChisaKey (`{args.tag}`)** | `{rep.get('context_mode', 'stateless')}` | "
                f"{fmt_pct(m['top1_accuracy'])} | {fmt_pct(m['top3_hit_rate'])} | {fmt_num(m['mrr'])} | "
                f"{fmt_pct(m['cer'])} | {fmt_ms(m['p50_ms'])} |"
            )
        for comp in COMPETITORS:
            crep = comp_reports.get(comp.id, {}).get(ds_key)
            if crep is not None:
                m = crep["metrics"]
                md.append(
                    f"| {ds_label} | {comp.display_name} | `{crep.get('context_mode', 'stateless')}` | "
                    f"{fmt_pct(m['top1_accuracy'])} | {fmt_pct(m['top3_hit_rate'])} | {fmt_num(m['mrr'])} | "
                    f"{fmt_pct(m['cer'])} | {fmt_ms(m['p50_ms'])} |"
                )
    md.append("")

    if chisa_strict is not None and baseline is not None:
        bm = aggregate_cases(filter_clean_cases(baseline))
        cm = aggregate_cases(filter_clean_cases(chisa_strict))
        md.append(f"## 5. 对比基线（`{baseline.get('tag', args.baseline.name)}`）")
        md.append("")
        md.append(
            f"- **Clean Top-1**：`{fmt_pct(bm['top1_accuracy'])}` → `{fmt_pct(cm['top1_accuracy'])}` ({fmt_delta_pp(cm['top1_accuracy'], bm['top1_accuracy'])})"
        )
        md.append(
            f"- **Clean CER**：`{fmt_pct(bm['cer'])}` → `{fmt_pct(cm['cer'])}` ({fmt_delta_pp(cm['cer'], bm['cer'])})"
        )
        md.append(f"- **Top-1 变化句数**：+{len(improved_cases)} 改善 / -{len(regressed_cases)} 回退")
        md.append("")

    report_path = RESULTS_DIR / f"eval_report_{args.tag}.md"
    report_path.write_text("\n".join(md) + "\n", encoding="utf-8")

    print("\n" + "=" * 72)
    print(f"EVALUATION SUITE {verdict} ({total_elapsed:.1f}s)")
    print(f"Markdown report: {report_path}")
    if clean_rows:
        print("\nblind_v2 Clean Pinyin leaderboard (stateless, fuzzy=OFF, typo=OFF):")
        for _, label, m in clean_rows:
            plain = label.replace("**", "")
            print(
                f"  {plain:28s} Top1={m['top1_accuracy']*100:6.2f}%  "
                f"Top3={m['top3_hit_rate']*100:6.2f}%  MRR={m['mrr']:.4f}  "
                f"CER={m['cer']*100:5.2f}%  P50={m['p50_ms']:5.2f}ms  P95={m['p95_ms']:5.2f}ms"
            )
    if gate_failures:
        print("\nGATE FAILURES:")
        for f in gate_failures:
            print(f"  - {f}")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
