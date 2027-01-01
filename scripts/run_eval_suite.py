#!/usr/bin/env python3
"""
One-click end-to-end evaluation & regression pipeline for ChisaKey.

Example:
    py scripts/run_eval_suite.py --tag v1.8.1 --with-apk app/build/outputs/apk/release/app-release.apk
    py scripts/run_eval_suite.py --tag dev_check --quick

Stages:
  1. Offline binary asset & optional APK mmap/size gate (`scripts/verify_assets.py`)
  2. Full JVM unit tests & architecture guardrails (`gradlew :app:testDebugUnitTest`, optional `:app:lintDebug`)
  3. ChisaKey benchmark runs (`b0_regress`, `zh_pinyin_v01`, `blind_v1`)
  4. Local librime 1.18.0 competitor alignment (cached by default; auto-runs missing competitors
     or all competitors when `--refresh-competitors` is passed):
       - `rime_ice`           (雾凇纯词库)
       - `rime_ice_gram`      (雾凇 + 万象语法模型)
       - `rime_wanxiang_gram` (万象 + 语法模型)
       - `cyime_rime_gram`    (CyIME 重校雾凇词频 + 万象语法模型，标准 librime 对照)
  5. Markdown summary report + regression gate verdict (`benchmark/results/eval_report_<tag>.md`)
"""

from __future__ import annotations

import argparse
import datetime
import json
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
DEFAULT_BASELINE = RESULTS_DIR / "chisa_v173_p25_blind.json"

DATASETS = (
    ("b0", "b0_regress.jsonl", "回归红线 (20)"),
    ("zh_v01", "zh_pinyin_v01.jsonl", "日常基准 (64)"),
    ("blind_v1", "blind_v1.jsonl", "大规模盲测 (2,764)"),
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
        note="CyIME 聊天重校雾凇词频 + wanxiang-lts-zh-hans.gram（标准 librime 1.18.0，不含 Android 端 t9_sentence.onnx）",
    ),
    CompetitorSpec(
        id="rime_wanxiang_gram",
        display_name="万象 Rime + gram",
        schema="wanxiang",
        shared_dir=COMPETITORS_DIR / "rime-wanxiang",
        user_dir=COMPETITORS_DIR / "rime_wanxiang_user",
        log_dir=COMPETITORS_DIR / "rime_wanxiang_log",
        result_prefix="rime_wanxiang_gram",
    ),
    CompetitorSpec(
        id="rime_ice_gram",
        display_name="雾凇 Rime + gram",
        schema="rime_ice",
        shared_dir=COMPETITORS_DIR / "rime-ice",
        user_dir=COMPETITORS_DIR / "rime_ice_gram_user",
        log_dir=COMPETITORS_DIR / "rime_ice_gram_log",
        result_prefix="rime_ice_gram",
    ),
    CompetitorSpec(
        id="rime_ice",
        display_name="雾凇 Rime（无 gram）",
        schema="rime_ice",
        shared_dir=COMPETITORS_DIR / "rime-ice",
        user_dir=COMPETITORS_DIR / "rime_ice_user",
        log_dir=COMPETITORS_DIR / "rime_ice_log",
        result_prefix="rime_ice",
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
                raise RuntimeError(
                    f"Android SDK directory from {var_name} does not exist: {val}"
                )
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
    parser.add_argument("--tag", default="latest", help="Snapshot tag, e.g. v1.8.1")
    parser.add_argument("--quick", action="store_true", help="Skip full unit test suite & zh_v01 for fast iteration")
    parser.add_argument("--with-lint", action="store_true", help="Also run :app:lintDebug")
    parser.add_argument("--with-apk", type=Path, default=None, help="Optional APK path to verify via verify_assets.py")
    parser.add_argument("--refresh-competitors", action="store_true", help="Force re-run all local librime competitors")
    parser.add_argument("--baseline", type=Path, default=DEFAULT_BASELINE, help="Baseline blind_v1 JSON for regression check")
    parser.add_argument("--max-top1-drop", type=float, default=0.003, help="Max allowed blind_v1 Top-1 drop vs baseline")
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

    # ── Stage 1: Asset & APK verification ──
    asset_cmd = [py_exe, str(SCRIPTS / "verify_assets.py")]
    if args.with_apk is not None:
        asset_cmd.extend(["--apk", str(args.with_apk)])
    ok, dt, _ = run_step("Stage 1 · 离线资产与包体校验", asset_cmd, env)
    stage_timings.append(("Asset verification", ok, dt))
    if not ok:
        gate_failures.append("verify_assets.py failed")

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
    chisa_reports: dict[str, dict] = {}
    active_datasets = [d for d in DATASETS if (not args.quick or d[0] != "zh_v01")]
    for ds_key, ds_file, ds_label in active_datasets:
        out_json = RESULTS_DIR / f"chisa_{args.tag}_{ds_key}.json"
        cmd = [
            py_exe,
            str(SCRIPTS / "bench.py"),
            "run",
            "--dataset",
            str(DATASETS_DIR / ds_file),
            "--tag",
            f"chisa_{args.tag}_{ds_key}",
            "--out",
            str(out_json),
        ]
        ok, dt, _ = run_step(f"Stage 3 · ChisaKey 跑分 [{ds_label}]", cmd, env)
        stage_timings.append((f"ChisaKey {ds_key}", ok, dt))
        if not ok:
            gate_failures.append(f"ChisaKey benchmark {ds_key} failed")
        else:
            data = load_json(out_json)
            if data is not None:
                chisa_reports[ds_key] = data

    # ── Stage 4: Local librime competitors (cached unless missing or --refresh-competitors) ──
    rime_dll = COMPETITORS_DIR / "librime" / "dist" / "lib" / "rime.dll"
    comp_reports: dict[str, dict[str, dict]] = {c.id: {} for c in COMPETITORS}
    for comp in COMPETITORS:
        for ds_key, ds_file, ds_label in active_datasets:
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

    # ── Stage 5: Regression gates & Markdown report ──
    b0 = chisa_reports.get("b0")
    if b0 is not None:
        b0_top1 = b0["metrics"]["top1_accuracy"]
        if b0_top1 + 1e-9 < args.min_b0_top1:
            gate_failures.append(f"b0_regress Top-1 {b0_top1:.4f} < {args.min_b0_top1:.4f}")

    blind = chisa_reports.get("blind_v1")
    baseline = load_json(args.baseline) if args.baseline else None
    improved_cases: list[tuple[str, str, str, int, int, str, str]] = []
    regressed_cases: list[tuple[str, str, str, int, int, str, str]] = []
    if blind is not None and baseline is not None:
        base_top1 = baseline["metrics"]["top1_accuracy"]
        cur_top1 = blind["metrics"]["top1_accuracy"]
        if base_top1 - cur_top1 > args.max_top1_drop + 1e-9:
            gate_failures.append(
                f"blind_v1 Top-1 dropped {(base_top1 - cur_top1) * 100:.2f} pp "
                f"({base_top1:.4f} -> {cur_top1:.4f}, max allowed {args.max_top1_drop * 100:.2f} pp)"
            )
        base_map = {c["id"]: c for c in baseline.get("cases", [])}
        for c in blind.get("cases", []):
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

    # Build Markdown report
    md: list[str] = [
        f"# ChisaKey 自动化评测报告（`{args.tag}`）",
        "",
        f"- **运行时间**：{now_str}（总耗时 `{total_elapsed:.1f}s`）",
        f"- **门禁结论**：`{verdict}`" + (f"（失败项：{'; '.join(gate_failures)}）" if gate_failures else "（全部通过）"),
        "",
    ]

    # Leaderboard on blind_v1
    if blind is not None:
        md.append("## 1. `blind_v1`（2,764 句大规模盲测）横向排名")
        md.append("")
        md.append("| 引擎 / 方案 | Top-1 | Top-3 | MRR | CER（越低越好） | P50 | P95 |")
        md.append("|---|---:|---:|---:|---:|---:|---:|")
        rows: list[tuple[float, str, dict]] = [(blind["metrics"]["top1_accuracy"], f"**ChisaKey (`{args.tag}`)**", blind["metrics"])]
        for comp in COMPETITORS:
            rep = comp_reports.get(comp.id, {}).get("blind_v1")
            if rep is not None:
                rows.append((rep["metrics"]["top1_accuracy"], comp.display_name, rep["metrics"]))
        rows.sort(key=lambda x: x[0], reverse=True)
        for _, label, m in rows:
            md.append(
                f"| {label} | {fmt_pct(m['top1_accuracy'])} | {fmt_pct(m['top3_hit_rate'])} | "
                f"{fmt_num(m['mrr'])} | {fmt_pct(m['cer'])} | {fmt_ms(m['p50_ms'])} | {fmt_ms(m['p95_ms'])} |"
            )
        md.append("")
        for comp in COMPETITORS:
            if comp.note and comp_reports.get(comp.id, {}).get("blind_v1") is not None:
                md.append(f"> 注：**{comp.display_name}**：{comp.note}")
        md.append("")

        # Per-category table (ChisaKey vs CyIME-Rime vs Wanxiang+gram vs Ice+gram)
        md.append("## 2. `blind_v1` 13 个子分类 Top-1 横向明细")
        md.append("")
        cols = [
            ("chisa", f"ChisaKey (`{args.tag}`)", blind),
            ("cyime_rime_gram", "CyIME-Rime+gram", comp_reports.get("cyime_rime_gram", {}).get("blind_v1")),
            ("rime_wanxiang_gram", "万象+gram", comp_reports.get("rime_wanxiang_gram", {}).get("blind_v1")),
            ("rime_ice_gram", "雾凇+gram", comp_reports.get("rime_ice_gram", {}).get("blind_v1")),
        ]
        active_cols = [(k, lbl, rep) for k, lbl, rep in cols if rep is not None]
        md.append("| 分类 | 样本数 | " + " | ".join(lbl for _, lbl, _ in active_cols) + " |")
        md.append("|---|---:|" + "|".join("---:" for _ in active_cols) + "|")
        cat_lookup = {
            k: {c["category"]: c for c in rep.get("categories", [])}
            for k, _, rep in active_cols
        }
        for c in blind.get("categories", []):
            cname = c["category"]
            cells = []
            for k, _, _ in active_cols:
                item = cat_lookup[k].get(cname)
                if item and item["total"] > 0:
                    cells.append(fmt_pct(item["top1_hits"] / item["total"]))
                else:
                    cells.append("-")
            md.append(f"| `{cname}` | {c['total']} | " + " | ".join(cells) + " |")
        md.append("")

    # Dataset summary for b0_regress & zh_v01
    md.append("## 3. 其他基准集汇总（`b0_regress` / `zh_pinyin_v01`）")
    md.append("")
    md.append("| 数据集 | 引擎 | Top-1 | Top-3 | MRR | CER | P50 |")
    md.append("|---|---|---:|---:|---:|---:|---:|")
    for ds_key, _, ds_label in active_datasets:
        if ds_key == "blind_v1":
            continue
        rep = chisa_reports.get(ds_key)
        if rep is not None:
            m = rep["metrics"]
            md.append(
                f"| {ds_label} | **ChisaKey (`{args.tag}`)** | {fmt_pct(m['top1_accuracy'])} | "
                f"{fmt_pct(m['top3_hit_rate'])} | {fmt_num(m['mrr'])} | {fmt_pct(m['cer'])} | {fmt_ms(m['p50_ms'])} |"
            )
        for comp in COMPETITORS:
            crep = comp_reports.get(comp.id, {}).get(ds_key)
            if crep is not None:
                m = crep["metrics"]
                md.append(
                    f"| {ds_label} | {comp.display_name} | {fmt_pct(m['top1_accuracy'])} | "
                    f"{fmt_pct(m['top3_hit_rate'])} | {fmt_num(m['mrr'])} | {fmt_pct(m['cer'])} | {fmt_ms(m['p50_ms'])} |"
                )
    md.append("")

    # Baseline delta section
    if blind is not None and baseline is not None:
        bm, cm = baseline["metrics"], blind["metrics"]
        md.append(f"## 4. 对比基线（`{baseline.get('tag', args.baseline.name)}`）")
        md.append("")
        md.append(
            f"- **Top-1**：`{fmt_pct(bm['top1_accuracy'])}` → `{fmt_pct(cm['top1_accuracy'])}` ({fmt_delta_pp(cm['top1_accuracy'], bm['top1_accuracy'])})"
        )
        md.append(
            f"- **Top-3**：`{fmt_pct(bm['top3_hit_rate'])}` → `{fmt_pct(cm['top3_hit_rate'])}` ({fmt_delta_pp(cm['top3_hit_rate'], bm['top3_hit_rate'])})"
        )
        md.append(
            f"- **CER**：`{fmt_pct(bm['cer'])}` → `{fmt_pct(cm['cer'])}` ({fmt_delta_pp(cm['cer'], bm['cer'])})"
        )
        md.append(
            f"- **Top-1 变化句数**：+{len(improved_cases)} 改善 / -{len(regressed_cases)} 回退"
        )
        if regressed_cases:
            md.append("")
            md.append("Top-1 回退样例（前 10 条）：")
            for cid, inp, exp, r0, r1, t0, t1 in regressed_cases[:10]:
                md.append(f"- `{cid}` `{inp}` 期望 `{exp}`：rank `{r0}→{r1}`（`{t0}` → `{t1}`）")
        md.append("")

    report_path = RESULTS_DIR / f"eval_report_{args.tag}.md"
    report_path.write_text("\n".join(md) + "\n", encoding="utf-8")

    print("\n" + "=" * 72)
    print(f"EVALUATION SUITE {verdict} ({total_elapsed:.1f}s)")
    print(f"Markdown report: {report_path}")
    if blind is not None:
        print("\nblind_v1 (2,764 cases) leaderboard:")
        for _, label, m in rows:
            plain = label.replace("**", "")
            print(
                f"  {plain:24s} Top1={m['top1_accuracy']*100:6.2f}%  "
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
