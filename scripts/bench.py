#!/usr/bin/env python3
"""ChisaKey Benchmark 0.1 command line interface (Plan A, pure stdlib).

Subcommands
-----------
``run``
    Executes the Kotlin benchmark runner through the repository Gradle wrapper
    (``ChisaBenchmarkRunnerTest``), archives the produced report JSON and prints
    a short summary.  The Gradle invocation is hermetic on a sandboxed machine:
    ``JAVA_HOME`` / ``ANDROID_HOME`` are auto-filled, ``GRADLE_USER_HOME`` is
    redirected to ``<repo>/.guh/gradle-home`` and the local ``gradle-8.9``
    wrapper distribution is seeded from ``~/.gradle`` so no network is needed.

``compare``
    Diffs two report snapshots: metric deltas, per-category deltas, improved and
    regressed cases and the most severe error category of the ``after`` run.
    Optionally writes a Markdown report.

``summary``
    Prints a human readable summary of a single report snapshot.

The report schema is the one emitted by the Kotlin runner::

    {
      "benchmark": "chisakey-benchmark-0.1",
      "tag": "...", "profile": "...", "git_commit": "...", "timestamp": "...",
      "dataset": "...", "case_count": 120,
      "metrics": {"top1_accuracy": 0.0, "top3_hit_rate": 0.0, "mrr": 0.0,
                  "cer": 0.0, "avg_ms": 0.0, "p50_ms": 0.0, "p95_ms": 0.0,
                  "total": 0, "top1_hits": 0, "top3_hits": 0},
      "categories": [{"category": "...", "total": 0, "top1_hits": 0,
                      "top3_hits": 0, "mrr": 0.0, "cer": 0.0}],
      "error_counts": {"none": 0, "ranking_error": 0, "...": 0},
      "cases": [{"id": "...", "category": "...", "input": "...",
                 "expected": "...", "actual_top1": "...",
                 "top_candidates": ["..."], "matched_rank": 1,
                 "cer": 0.0, "edit_distance": 0, "target_length": 0,
                 "latency_ms": 0.0, "error_category": "...",
                 "diagnosis_detail": "..."}]
    }
"""

import argparse
import json
import locale
import os
import shlex
import shutil
import subprocess
import sys
import tempfile
import unicodedata
from pathlib import Path

# ---------------------------------------------------------------------------
# Constants
# ---------------------------------------------------------------------------

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parent

DEFAULT_JAVA_HOME = r"C:\Program Files\Java\jdk-21.0.12"

DEFAULT_DATASET = "benchmark/datasets/zh_pinyin_v01.jsonl"
DEFAULT_OUTPUT = "benchmark/results/latest.json"

RUNNER_TEST_CLASS = "com.padkeyext.benchmark.ChisaBenchmarkRunnerTest"
GRADLE_DIST_NAME = "gradle-8.9"
GRADLE_USER_HOME_REL = Path(".guh") / "gradle-home"

PROFILES = ("default", "strict", "fuzzy_all", "with_ext_sim")
CONTEXT_MODES = ("stateless", "context_aware")
LAYOUTS = ("qwerty26", "t9", "compact14", "compact18")
SCHEMES = ("off", "xiaohe", "ziranma", "mspy", "sogou")
ROBUSTNESS_CATEGORIES = frozenset({"b5_fuzzy", "b5_typo"})

# Metrics shown by ``compare``; the second element is the improvement
# direction ("higher" is better / "lower" is better).
COMPARE_METRICS = (
    ("top1_accuracy", "higher"),
    ("top3_hit_rate", "higher"),
    ("mrr", "higher"),
    ("cer", "lower"),
    ("avg_ms", "lower"),
    ("p50_ms", "lower"),
    ("p95_ms", "lower"),
)

# Severity order for error categories: index 0 is the most severe.
SEVERITY_ORDER = (
    "needs_manual_review",
    "sentence_decode_error",
    "pinyin_match_failed",
    "candidate_recall_failed",
    "dict_missing",
    "typo_correction_failed",
    "ranking_error",
)
SEVERITY_INDEX = {name: index for index, name in enumerate(SEVERITY_ORDER)}
NO_ERROR = "none"
NO_ERROR_SEVERITY = 100
UNKNOWN_ERROR_SEVERITY = 50

GRADLE_TAIL_LINES = 40
GRADLE_FAILURE_TAIL_LINES = 80


# ---------------------------------------------------------------------------
# Small utilities
# ---------------------------------------------------------------------------


def _reconfigure_stdio():
    """Make stdout/stderr UTF-8 safe on Windows consoles."""
    for stream in (sys.stdout, sys.stderr):
        reconfigure = getattr(stream, "reconfigure", None)
        if reconfigure is None:
            continue
        try:
            reconfigure(encoding="utf-8", errors="replace")
        except (OSError, ValueError):
            pass


def die(message, code=2):
    """Print an error to stderr and exit with ``code``."""
    print("error: " + str(message), file=sys.stderr)
    sys.exit(code)


def disp_width(text):
    """Display width of ``text`` (East Asian wide characters count as 2)."""
    width = 0
    for char in str(text):
        if unicodedata.east_asian_width(char) in ("W", "F"):
            width += 2
        else:
            width += 1
    return width


def pad(text, width, align="left"):
    text = str(text)
    missing = max(0, width - disp_width(text))
    if align == "right":
        return " " * missing + text
    if align == "center":
        left = missing // 2
        return " " * left + text + " " * (missing - left)
    return text + " " * missing


def shorten(text, max_width):
    """Shorten ``text`` to ``max_width`` display columns using an ellipsis."""
    text = "" if text is None else str(text).replace("\n", "\\n")
    if disp_width(text) <= max_width:
        return text
    if max_width <= 1:
        return text[:max_width]
    budget = max_width - 1
    out = []
    used = 0
    for char in text:
        char_width = 2 if unicodedata.east_asian_width(char) in ("W", "F") else 1
        if used + char_width > budget:
            break
        out.append(char)
        used += char_width
    return "".join(out) + "…"


def print_table(headers, rows, aligns=None):
    """Print a simple aligned text table (display-width aware)."""
    aligns = aligns or ["left"] * len(headers)
    string_rows = [[("" if cell is None else str(cell)) for cell in row] for row in rows]
    widths = [disp_width(header) for header in headers]
    for row in string_rows:
        for index, cell in enumerate(row):
            widths[index] = max(widths[index], disp_width(cell))
    print("  ".join(pad(header, widths[i], aligns[i]) for i, header in enumerate(headers)).rstrip())
    print("  ".join("-" * widths[i] for i in range(len(headers))))
    for row in string_rows:
        print("  ".join(pad(cell, widths[i], aligns[i]) for i, cell in enumerate(row)).rstrip())


def shell_join(command):
    if sys.platform.startswith("win"):
        return subprocess.list2cmdline(command)
    return " ".join(shlex.quote(part) for part in command)


def tail_lines(text, count):
    lines = (text or "").splitlines()
    if len(lines) <= count:
        return lines, len(lines)
    return lines[-count:], len(lines)


def int_or_none(value):
    if value is None or isinstance(value, bool):
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def float_or_none(value):
    if value is None or isinstance(value, bool):
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


# ---------------------------------------------------------------------------
# Report model helpers
# ---------------------------------------------------------------------------


def load_report(path_repr):
    """Load and minimally validate a benchmark report; exits on bad input."""
    path = Path(path_repr)
    if not path.is_file():
        die("report not found: " + str(path))
    try:
        raw = path.read_text(encoding="utf-8-sig")
    except OSError as exc:
        die("cannot read report " + str(path) + ": " + str(exc))
    try:
        data = json.loads(raw)
    except json.JSONDecodeError as exc:
        die("invalid JSON in " + str(path) + ": " + str(exc))
    if not isinstance(data, dict):
        die("invalid report " + str(path) + ": top level must be a JSON object")
    if not isinstance(data.get("metrics"), dict):
        die("invalid report " + str(path) + ": missing 'metrics' object")
    if not isinstance(data.get("cases", []), list):
        die("invalid report " + str(path) + ": 'cases' must be a list")
    if not isinstance(data.get("categories", []), list):
        die("invalid report " + str(path) + ": 'categories' must be a list")
    return path, data


def report_field(report, key, default="-"):
    value = report.get(key)
    if value is None or value == "":
        return default
    return str(value)


def metric_value(metrics, key):
    if not isinstance(metrics, dict):
        return None
    return float_or_none(metrics.get(key))


def fmt_metric_value(key, value):
    if value is None:
        return "-"
    if key.endswith("_ms"):
        return "%.2f ms" % value
    return "%.4f" % value


def fmt_delta(key, delta):
    if delta is None:
        return "-"
    if key.endswith("_ms"):
        return "%+.2f ms" % delta
    return "%+.4f" % delta


def fmt_relative(relative):
    if relative is None:
        return "-"
    return "%+.2f%%" % relative


def metric_verdict(key, delta, direction):
    if delta is None:
        return "-"
    if abs(delta) <= 1e-12:
        return "unchanged"
    better = delta < 0 if direction == "lower" else delta > 0
    return "better" if better else "worse"


def case_id(case):
    if not isinstance(case, dict):
        return None
    value = case.get("id")
    if value is None:
        return None
    value = str(value)
    return value if value else None


def case_rank(case):
    if not isinstance(case, dict):
        return 0
    rank = int_or_none(case.get("matched_rank"))
    return rank if rank is not None else 0


def case_error(case):
    if not isinstance(case, dict):
        return NO_ERROR
    return str(case.get("error_category") or NO_ERROR).strip().lower()


def severity_score(error_name):
    """Lower is more severe.  ``none`` is least severe; unknown sits in between."""
    name = (error_name or NO_ERROR).strip().lower()
    if name in ("", NO_ERROR):
        return NO_ERROR_SEVERITY
    return SEVERITY_INDEX.get(name, UNKNOWN_ERROR_SEVERITY)


def report_error_counts(report):
    """Return ``{error_category: count}`` from the report or derive it."""
    counts = report.get("error_counts")
    if isinstance(counts, dict) and counts:
        normalised = {}
        for name, count in counts.items():
            number = int_or_none(count)
            if number is None:
                continue
            normalised[str(name).strip().lower()] = number
        if normalised:
            return normalised
    derived = {}
    for case in report.get("cases", []) or []:
        name = case_error(case)
        derived[name] = derived.get(name, 0) + 1
    return derived


def most_severe_error(counts):
    """Pick the most severe non-zero error category from ``counts``."""
    candidates = [
        (name, count)
        for name, count in counts.items()
        if name != NO_ERROR and count > 0
    ]
    if not candidates:
        return None, 0
    candidates.sort(key=lambda item: (severity_score(item[0]), item[0]))
    return candidates[0]


def top1_miss(case):
    """A case is a top-1 miss unless the winning answer landed at rank 1."""
    return case_rank(case) != 1


def worst_cases(cases, limit=10):
    misses = [case for case in cases if isinstance(case, dict) and top1_miss(case)]
    misses.sort(key=lambda case: (severity_score(case_error(case)), str(case.get("id") or "")))
    return misses[:limit]


# ---------------------------------------------------------------------------
# run: environment preparation
# ---------------------------------------------------------------------------


def _default_java_home():
    if sys.platform.startswith("win"):
        return DEFAULT_JAVA_HOME
    return os.environ.get("JAVA_HOME") or ""


def _unescape_java_properties(raw):
    out = []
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


def _read_local_properties_sdk_dir(repo_root):
    props_path = Path(repo_root) / "local.properties"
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


def _resolve_android_sdk(env, repo_root):
    for var_name in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = (env.get(var_name) or "").strip()
        if val:
            return val, var_name
    local_sdk = _read_local_properties_sdk_dir(repo_root)
    if local_sdk:
        return local_sdk, "local.properties"
    return None, None


def seed_gradle_wrapper(gradle_user_home, user_gradle_home):
    """Copy the local gradle-8.9 wrapper distribution into ``gradle_user_home``.

    The Gradle wrapper only accepts a distribution it has itself extracted, so
    the already extracted ``gradle-8.9`` directory from ``~/.gradle`` is copied
    together with the ``.ok`` / ``.lck`` marker files.  Nothing is downloaded.
    """
    dist_root_name = GRADLE_DIST_NAME + "-bin"
    source_root = Path(user_gradle_home) / "wrapper" / "dists" / dist_root_name
    if not source_root.is_dir():
        return "skipped (" + str(source_root) + " not found)"
    destination_root = Path(gradle_user_home) / "wrapper" / "dists" / dist_root_name
    seeded = []
    for source_hash in sorted(source_root.iterdir()):
        if not source_hash.is_dir():
            continue
        source_dist = source_hash / GRADLE_DIST_NAME
        if not source_dist.is_dir():
            continue
        destination_hash = destination_root / source_hash.name
        destination_dist = destination_hash / GRADLE_DIST_NAME
        if not destination_dist.is_dir():
            destination_hash.mkdir(parents=True, exist_ok=True)
            shutil.copytree(source_dist, destination_dist)
            seeded.append(source_hash.name + "/" + GRADLE_DIST_NAME)
        for marker in sorted(source_hash.glob("*.ok")) + sorted(source_hash.glob("*.lck")):
            target = destination_hash / marker.name
            if not target.exists():
                shutil.copy2(marker, target)
    if seeded:
        return "seeded " + ", ".join(seeded)
    return "already seeded"


def git_short_commit():
    """Return ``git rev-parse --short HEAD`` or ``unknown``.

    The output is captured through a temporary file instead of a pipe so the
    lookup also works inside sandboxes that deny anonymous pipes for child
    processes (the ``unknown`` fallback is kept for machines without git).
    """
    try:
        with tempfile.TemporaryFile(mode="w+", encoding="utf-8", errors="replace") as handle:
            result = subprocess.run(
                ["git", "rev-parse", "--short", "HEAD"],
                cwd=str(REPO_ROOT),
                stdout=handle,
                stderr=subprocess.DEVNULL,
                timeout=15,
            )
            handle.seek(0)
            commit = handle.read().strip()
    except (OSError, subprocess.SubprocessError):
        return "unknown"
    if result.returncode != 0:
        return "unknown"
    return commit or "unknown"


def _resolve_dataset_path(value):
    path = Path(value)
    if path.is_absolute():
        return path.resolve()
    cwd_candidate = Path.cwd() / path
    if cwd_candidate.exists():
        return cwd_candidate.resolve()
    return (REPO_ROOT / path).resolve()


def _resolve_output_path(value):
    path = Path(value)
    if path.is_absolute():
        return path.resolve()
    return (Path.cwd() / path).resolve()


def prepare_run_environment():
    """Return ``(env, info, warnings)`` for the Gradle child process."""
    env = os.environ.copy()
    info = []
    warnings = []

    java_home = env.get("JAVA_HOME")
    if not java_home:
        java_home = _default_java_home()
        if java_home and Path(java_home).is_dir():
            env["JAVA_HOME"] = java_home
            info.append("JAVA_HOME       : " + java_home + " (auto-set)")
        elif java_home:
            warnings.append("JAVA_HOME default path does not exist: " + java_home)
    else:
        info.append("JAVA_HOME       : " + java_home + " (inherited)")

    android_home, android_src = _resolve_android_sdk(env, REPO_ROOT)
    if not android_home:
        die(
            "Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT, "
            "or configure sdk.dir in " + str(REPO_ROOT / "local.properties")
        )
    if not Path(android_home).is_dir():
        die(
            "Android SDK directory not found ("
            + str(android_src)
            + "): "
            + android_home
            + "\nSet ANDROID_HOME / ANDROID_SDK_ROOT or fix sdk.dir in "
            + str(REPO_ROOT / "local.properties")
        )
    if not env.get("ANDROID_HOME"):
        env["ANDROID_HOME"] = android_home
        info.append("ANDROID_HOME    : " + android_home + " (from " + str(android_src) + ")")
    else:
        info.append("ANDROID_HOME    : " + android_home + " (inherited)")
    if not env.get("ANDROID_SDK_ROOT"):
        env["ANDROID_SDK_ROOT"] = android_home
        info.append("ANDROID_SDK_ROOT: " + android_home + " (from " + str(android_src) + ")")
    else:
        info.append("ANDROID_SDK_ROOT: " + env["ANDROID_SDK_ROOT"] + " (inherited)")

    user_gradle_home = Path.home() / ".gradle"
    gradle_user_home = env.get("GRADLE_USER_HOME")
    if not gradle_user_home:
        home_writable = False
        try:
            user_gradle_home.mkdir(parents=True, exist_ok=True)
            probe = user_gradle_home / ".chisa_bench_write_probe"
            probe.write_text("", encoding="utf-8")
            probe.unlink()
            home_writable = True
        except OSError:
            home_writable = False

        if home_writable:
            gradle_user_home = str(user_gradle_home)
            info.append("GRADLE_USER_HOME : " + gradle_user_home + " (default user cache)")
        else:
            redirected = (REPO_ROOT / GRADLE_USER_HOME_REL).resolve()
            gradle_user_home = str(redirected)
            env["GRADLE_USER_HOME"] = gradle_user_home
            info.append("GRADLE_USER_HOME : " + gradle_user_home + " (redirected, sandbox fallback)")
            read_only_cache = user_gradle_home / "caches"
            if read_only_cache.is_dir():
                env["GRADLE_RO_DEP_CACHE"] = str(read_only_cache)
                info.append("GRADLE_RO_DEP_CACHE: " + str(read_only_cache) + " (read-only dep cache)")
            else:
                info.append("GRADLE_RO_DEP_CACHE: - (no " + str(read_only_cache) + ")")
    else:
        info.append("GRADLE_USER_HOME : " + gradle_user_home + " (inherited)")
        if env.get("GRADLE_RO_DEP_CACHE"):
            info.append("GRADLE_RO_DEP_CACHE: " + env["GRADLE_RO_DEP_CACHE"] + " (inherited)")

    # Only seed wrapper distribution when using a redirected cache (no-op on default ~/.gradle).
    if env.get("GRADLE_USER_HOME"):
        try:
            seed_result = seed_gradle_wrapper(gradle_user_home, user_gradle_home)
        except OSError as exc:
            seed_result = "skipped (cannot write to " + str(gradle_user_home) + ": " + str(exc) + ")"
        info.append("wrapper dist    : " + seed_result)
        if seed_result.startswith("skipped"):
            warnings.append("gradle-8.9 wrapper distribution was not seeded; Gradle may need network")

    return env, info, warnings


def gradle_command(offline):
    is_win = sys.platform.startswith("win")
    wrapper = REPO_ROOT / ("gradlew.bat" if is_win else "gradlew")
    if not wrapper.is_file():
        die("Gradle wrapper not found: " + str(wrapper))
    arguments = [
        "testDebugUnitTest",
        # Environment variables (tag/profile/output) are not Gradle task inputs,
        # so re-run ONLY testDebugUnitTest (fast ~10s) without recompiling upstream tasks.
        "--rerun",
        "--tests",
        RUNNER_TEST_CLASS,
        "--console=plain",
    ]
    if offline:
        arguments.append("--offline")
    if is_win:
        return ["cmd.exe", "/c", str(wrapper)] + arguments
    if os.access(str(wrapper), os.X_OK):
        return [str(wrapper)] + arguments
    return ["sh", str(wrapper)] + arguments


def print_run_metrics(report):
    metrics = report.get("metrics") or {}
    summary = (
        "tag={tag} profile={profile} context_mode={context_mode} case_count={count} "
        "top1={top1} top3={top3} mrr={mrr} cer={cer} p50={p50} p95={p95}"
    ).format(
        tag=report_field(report, "tag"),
        profile=report_field(report, "profile"),
        context_mode=report_field(report, "context_mode"),
        count=report_field(report, "case_count"),
        top1=fmt_metric_value("top1_accuracy", metric_value(metrics, "top1_accuracy")),
        top3=fmt_metric_value("top3_hit_rate", metric_value(metrics, "top3_hit_rate")),
        mrr=fmt_metric_value("mrr", metric_value(metrics, "mrr")),
        cer=fmt_metric_value("cer", metric_value(metrics, "cer")),
        p50=fmt_metric_value("p50_ms", metric_value(metrics, "p50_ms")),
        p95=fmt_metric_value("p95_ms", metric_value(metrics, "p95_ms")),
    )
    print(summary)


# ---------------------------------------------------------------------------
# run subcommand
# ---------------------------------------------------------------------------


def _open_gradle_log():
    """Open a writable log file used to capture the Gradle output.

    Capturing through an OS pipe (``subprocess.PIPE``) is not available in the
    DSH ``workspace-write`` sandbox (anonymous pipes are denied for child
    processes), so the Gradle stdout/stderr stream is redirected to a regular
    file and the tail is read back afterwards.  Falls back to ``(None, None)``
    when no writable location exists, in which case Gradle output is streamed
    live.
    """
    candidates = [
        Path(tempfile.gettempdir()) / "chisa_bench_gradle.log",
        REPO_ROOT / ".guh" / "bench-gradle.log",
    ]
    for candidate in candidates:
        try:
            candidate.parent.mkdir(parents=True, exist_ok=True)
            return candidate, candidate.open("w", encoding="utf-8", errors="replace")
        except OSError:
            continue
    return None, None


def _read_gradle_log(log_path):
    """Read the captured Gradle log back as text (tolerant of legacy codepages)."""
    if log_path is None or not Path(log_path).is_file():
        return ""
    try:
        data = Path(log_path).read_bytes()
    except OSError:
        return ""
    for encoding in ("utf-8", locale.getpreferredencoding(False) or "utf-8"):
        try:
            return data.decode(encoding)
        except UnicodeDecodeError:
            continue
    return data.decode("utf-8", "replace")


def cmd_run(args):
    dataset = _resolve_dataset_path(args.dataset)
    output = _resolve_output_path(args.out)

    if not dataset.is_file():
        die(
            "dataset not found: "
            + str(dataset)
            + "\n(hint: pass --dataset, e.g. --dataset benchmark/datasets/zh_pinyin_v01.jsonl)"
        )
    try:
        with dataset.open("r", encoding="utf-8-sig") as handle:
            if not handle.readline().strip():
                die("dataset is empty: " + str(dataset))
    except OSError as exc:
        die("cannot read dataset " + str(dataset) + ": " + str(exc))

    try:
        output.parent.mkdir(parents=True, exist_ok=True)
    except OSError as exc:
        die("cannot create output directory " + str(output.parent) + ": " + str(exc))
    if output.exists():
        # Ensure a successful Gradle run really wrote a fresh report; otherwise a
        # stale snapshot could silently pass the post-run verification below.
        try:
            output.unlink()
        except OSError as exc:
            die("cannot replace existing report " + str(output) + ": " + str(exc))

    env, info, warnings = prepare_run_environment()
    offline = bool(env.get("GRADLE_RO_DEP_CACHE"))
    commit = git_short_commit()

    context_mode = getattr(args, "context_mode", "stateless") or "stateless"
    env.update(
        {
            "CHISA_BENCH_RUN": "1",
            "CHISA_BENCH_DATASET": str(dataset),
            "CHISA_BENCH_OUTPUT": str(output),
            "CHISA_BENCH_TAG": args.tag,
            "CHISA_BENCH_PROFILE": args.profile,
            "CHISA_BENCH_IGNORE_CONTEXT": "1" if context_mode == "stateless" else "0",
            "CHISA_BENCH_GIT_COMMIT": commit,
        }
    )
    if args.layout:
        env["CHISA_BENCH_LAYOUT"] = args.layout
    if args.scheme:
        env["CHISA_BENCH_SCHEME"] = args.scheme
    if getattr(args, "ext_dict", None):
        env["CHISA_BENCH_EXT_DICT"] = args.ext_dict

    command = gradle_command(offline)

    print("ChisaKey Benchmark 0.1 - run")
    print("  repo      : " + str(REPO_ROOT))
    print("  tag       : " + args.tag)
    print("  profile   : " + args.profile)
    print("  context   : " + context_mode + (" (CHISA_BENCH_IGNORE_CONTEXT=1)" if context_mode == "stateless" else " (CHISA_BENCH_IGNORE_CONTEXT=0)"))
    print("  dataset   : " + str(dataset))
    print("  output    : " + str(output))
    print("  git commit: " + commit)
    if args.layout:
        print("  layout    : " + args.layout)
    if args.scheme:
        print("  scheme    : " + args.scheme)
    if getattr(args, "ext_dict", None):
        print("  ext_dict  : " + args.ext_dict)
    for line in info:
        print("  " + line)
    print("  mode      : " + ("offline (GRADLE_RO_DEP_CACHE set)" if offline else "online"))
    print("  command   : " + shell_join(command))
    for warning in warnings:
        print("warning: " + warning, file=sys.stderr)
    log_path, log_handle = _open_gradle_log()
    if log_path is not None:
        print("Gradle log: " + str(log_path))
    print("Running Gradle; output is captured and its tail is printed afterwards...", flush=True)

    try:
        if log_handle is not None:
            with log_handle:
                process = subprocess.run(
                    command,
                    cwd=str(REPO_ROOT),
                    env=env,
                    stdout=log_handle,
                    stderr=subprocess.STDOUT,
                )
        else:
            # No writable log location: stream Gradle output live instead.
            process = subprocess.run(command, cwd=str(REPO_ROOT), env=env)
    except KeyboardInterrupt:
        print("\ninterrupted", file=sys.stderr)
        return 130
    except OSError as exc:
        die("failed to start Gradle: " + str(exc), code=1)

    output_text = _read_gradle_log(log_path)
    if process.returncode != 0:
        tail, total = tail_lines(output_text, GRADLE_FAILURE_TAIL_LINES)
        print("\nGradle failed with exit code %d" % process.returncode)
        print("command: " + shell_join(command))
        if log_path is not None:
            print("log    : " + str(log_path))
        print("---- Gradle output (last %d of %d lines) ----" % (len(tail), total))
        if not tail:
            print("(no output captured)")
        for line in tail:
            print(line)
        print("---- end of Gradle output ----")
        return process.returncode if process.returncode > 0 else 1

    if log_path is None:
        print("\n(Gradle output was streamed live; no captured tail)")
    else:
        tail, total = tail_lines(output_text, GRADLE_TAIL_LINES)
        print("\n---- Gradle output (last %d of %d lines) ----" % (len(tail), total))
        if not tail:
            print("(no output captured)")
        for line in tail:
            print(line)
        print("---- end of Gradle output ----")

    if not output.is_file():
        die(
            "Gradle succeeded but the report was not written: " + str(output) + "\n"
            "check CHISA_BENCH_RUN/CHISA_BENCH_OUTPUT handling in the Kotlin runner",
            code=1,
        )
    try:
        report = json.loads(output.read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError) as exc:
        die("report written but cannot be parsed: " + str(output) + ": " + str(exc), code=1)
    if not isinstance(report, dict) or not isinstance(report.get("metrics"), dict):
        die("report written but does not match the benchmark schema: " + str(output), code=1)

    print("\nBenchmark report: " + str(output))
    print_run_metrics(report)
    return 0


# ---------------------------------------------------------------------------
# compare subcommand
# ---------------------------------------------------------------------------


def build_metric_rows(before_metrics, after_metrics):
    rows = []
    for key, direction in COMPARE_METRICS:
        before = metric_value(before_metrics, key)
        after = metric_value(after_metrics, key)
        delta = None if (before is None or after is None) else (after - before)
        relative = None
        if delta is not None and before is not None and abs(before) > 1e-12:
            relative = delta / before * 100.0
        rows.append(
            {
                "key": key,
                "direction": direction,
                "before": before,
                "after": after,
                "delta": delta,
                "relative": relative,
                "verdict": metric_verdict(key, delta, direction),
            }
        )
    return rows


def _category_view(category):
    total = int_or_none(category.get("total")) if isinstance(category, dict) else None
    top1_hits = int_or_none(category.get("top1_hits")) if isinstance(category, dict) else None
    top3_hits = int_or_none(category.get("top3_hits")) if isinstance(category, dict) else None
    mrr = float_or_none(category.get("mrr")) if isinstance(category, dict) else None
    top1_accuracy = None
    top3_accuracy = None
    if total and total > 0:
        if top1_hits is not None:
            top1_accuracy = top1_hits / total
        if top3_hits is not None:
            top3_accuracy = top3_hits / total
    return {
        "total": total,
        "top1_hits": top1_hits,
        "top3_hits": top3_hits,
        "top1_accuracy": top1_accuracy,
        "top3_accuracy": top3_accuracy,
        "mrr": mrr,
    }


def build_category_rows(before_report, after_report):
    before_categories = {}
    for category in before_report.get("categories") or []:
        if isinstance(category, dict) and category.get("category") is not None:
            before_categories[str(category["category"])] = category
    after_categories = {}
    for category in after_report.get("categories") or []:
        if isinstance(category, dict) and category.get("category") is not None:
            after_categories[str(category["category"])] = category

    rows = []
    for name in sorted(set(before_categories) | set(after_categories)):
        before = _category_view(before_categories.get(name)) if name in before_categories else None
        after = _category_view(after_categories.get(name)) if name in after_categories else None
        delta_top1 = None
        delta_mrr = None
        if before and after:
            if before["top1_accuracy"] is not None and after["top1_accuracy"] is not None:
                delta_top1 = after["top1_accuracy"] - before["top1_accuracy"]
            if before["mrr"] is not None and after["mrr"] is not None:
                delta_mrr = after["mrr"] - before["mrr"]
        rows.append(
            {
                "category": name,
                "before": before,
                "after": after,
                "delta_top1": delta_top1,
                "delta_mrr": delta_mrr,
            }
        )
    rows.sort(
        key=lambda row: (
            row["delta_top1"] is None,
            -(row["delta_top1"] if row["delta_top1"] is not None else 0.0),
            row["category"],
        )
    )
    return rows


def build_case_changes(before_report, after_report):
    before_by_id = {}
    for case in before_report.get("cases") or []:
        identifier = case_id(case)
        if identifier is not None:
            before_by_id[identifier] = case
    after_by_id = {}
    for case in after_report.get("cases") or []:
        identifier = case_id(case)
        if identifier is not None:
            after_by_id[identifier] = case

    improved = []
    regressed = []
    common_ids = sorted(set(before_by_id) & set(after_by_id))
    for identifier in common_ids:
        before = before_by_id[identifier]
        after = after_by_id[identifier]
        before_rank = case_rank(before)
        after_rank = case_rank(after)
        before_severity = severity_score(case_error(before))
        after_severity = severity_score(case_error(after))

        if before_rank == 0 and after_rank > 0:
            improved.append((identifier, before, after))
        elif after_severity > before_severity:
            improved.append((identifier, before, after))

        if after_rank == 0 and before_rank > 0:
            regressed.append((identifier, before, after))
        elif after_severity < before_severity:
            regressed.append((identifier, before, after))

    return {
        "improved": improved,
        "regressed": regressed,
        "common_count": len(common_ids),
        "only_before": sorted(set(before_by_id) - set(after_by_id)),
        "only_after": sorted(set(after_by_id) - set(before_by_id)),
    }


def describe_case_change(identifier, before, after):
    return (
        "[{identifier}] category={category} input={input!r} expected={expected!r} "
        "rank {before_rank}->{after_rank} error {before_error}->{after_error} "
        "top1 {before_top1!r}->{after_top1!r}"
    ).format(
        identifier=identifier,
        category=report_field(before, "category"),
        input=shorten(before.get("input"), 24),
        expected=shorten(before.get("expected"), 24),
        before_rank=case_rank(before),
        after_rank=case_rank(after),
        before_error=case_error(before),
        after_error=case_error(after),
        before_top1=shorten(before.get("actual_top1"), 18),
        after_top1=shorten(after.get("actual_top1"), 18),
    )


def _md_cell(value, max_width=None):
    text = "" if value is None else str(value)
    if max_width is not None:
        text = shorten(text, max_width)
    return text.replace("|", "\\|").replace("\n", " ").strip()


def _md_table(headers, rows):
    lines = ["| " + " | ".join(headers) + " |"]
    lines.append("| " + " | ".join(":---" for _ in headers) + " |")
    for row in rows:
        lines.append("| " + " | ".join(row) + " |")
    return lines


def write_compare_markdown(path_obj, before_path, after_path, before_report, after_report,
                           context):
    """Write the Markdown variant of the compare report."""
    metric_rows = context["metric_rows"]
    category_rows = context["category_rows"]
    changes = context["changes"]
    severe_name, severe_count = context["most_severe_error"]
    max_examples = context["max_examples"]

    lines = []
    lines.append("# ChisaKey Benchmark Compare")
    lines.append("")
    lines.append("## Run metadata")
    lines.append("")
    meta_rows = []
    for label, path_value, report in (
        ("Before", before_path, before_report),
        ("After", after_path, after_report),
    ):
        meta_rows.append(
            [
                label,
                _md_cell(path_value),
                _md_cell(report_field(report, "tag")),
                _md_cell(report_field(report, "profile")),
                _md_cell(report_field(report, "context_mode")),
                _md_cell(report_field(report, "git_commit")),
                _md_cell(report_field(report, "timestamp")),
                _md_cell(report_field(report, "case_count")),
            ]
        )
    lines.extend(
        _md_table(
            ["Run", "File", "Tag", "Profile", "Context", "Commit", "Timestamp", "Cases"],
            meta_rows,
        )
    )
    lines.append("")

    lines.append("## Metrics")
    lines.append("")
    metric_md_rows = []
    for row in metric_rows:
        metric_md_rows.append(
            [
                "`" + row["key"] + "`",
                _md_cell(fmt_metric_value(row["key"], row["before"])),
                _md_cell(fmt_metric_value(row["key"], row["after"])),
                _md_cell(fmt_delta(row["key"], row["delta"])),
                _md_cell(fmt_relative(row["relative"])),
                _md_cell(row["verdict"]),
            ]
        )
    lines.extend(_md_table(["Metric", "Before", "After", "Δ", "Δ%", "Verdict"], metric_md_rows))
    lines.append("")
    lines.append(
        "Δ = after − before. `top1_accuracy`, `top3_hit_rate` and `mrr` higher is better; "
        "`cer` and latencies lower is better."
    )
    lines.append("")

    lines.append("## Categories (sorted by Δ top-1 accuracy, descending)")
    lines.append("")
    category_md_rows = []
    for row in category_rows:
        before = row["before"] or {}
        after = row["after"] or {}
        total_text = "%s → %s" % (before.get("total", "-"), after.get("total", "-"))
        category_md_rows.append(
            [
                _md_cell(row["category"]),
                _md_cell(total_text),
                _md_cell(_fmt_optional_percent(before.get("top1_accuracy"))),
                _md_cell(_fmt_optional_percent(after.get("top1_accuracy"))),
                _md_cell(_fmt_optional_delta(row["delta_top1"])),
                _md_cell(_fmt_optional_delta(row["delta_mrr"])),
            ]
        )
    if category_md_rows:
        lines.extend(
            _md_table(
                ["Category", "Total (before → after)", "Top-1 before", "Top-1 after",
                 "Δ top-1", "Δ MRR"],
                category_md_rows,
            )
        )
    else:
        lines.append("_No per-category data in either report._")
    lines.append("")

    for title, key in (("Improved cases", "improved"), ("Regressed cases", "regressed")):
        items = changes[key]
        lines.append("## %s (%d)" % (title, len(items)))
        lines.append("")
        if not items:
            lines.append("_None._")
            lines.append("")
            continue
        limit = min(len(items), max_examples)
        example_rows = []
        for identifier, before, after in items[:limit]:
            example_rows.append(
                [
                    _md_cell(identifier),
                    _md_cell(report_field(before, "category")),
                    "`" + _md_cell(before.get("input"), 24) + "`",
                    _md_cell(before.get("expected"), 20),
                    "%s → %s" % (case_rank(before), case_rank(after)),
                    "%s → %s" % (case_error(before), case_error(after)),
                ]
            )
        lines.extend(
            _md_table(
                ["ID", "Category", "Input", "Expected", "Rank", "Error category"],
                example_rows,
            )
        )
        if limit < len(items):
            lines.append("")
            lines.append("_Showing %d of %d cases (use --max-examples to raise the limit)._"
                         % (limit, len(items)))
        lines.append("")

    lines.append("## Most severe error category (after)")
    lines.append("")
    if severe_name is None:
        lines.append("_No error categories reported in the after run._")
    else:
        lines.append(
            "- `%s` — %d case(s), severity #%d of the documented order."
            % (severe_name, severe_count, severity_score(severe_name) + 1)
        )
    lines.append("")

    try:
        Path(path_obj).write_text("\n".join(lines) + "\n", encoding="utf-8")
    except OSError as exc:
        die("cannot write Markdown report " + str(path_obj) + ": " + str(exc), code=1)


def _fmt_optional_percent(value):
    if value is None:
        return "-"
    return "%.2f%%" % (value * 100.0)


def _fmt_optional_delta(value):
    if value is None:
        return "-"
    return "%+.4f" % value


def cmd_compare(args):
    before_path, before_report = load_report(args.before)
    after_path, after_report = load_report(args.after)
    max_examples = max(0, args.max_examples)

    before_metrics = before_report.get("metrics") or {}
    after_metrics = after_report.get("metrics") or {}
    metric_rows = build_metric_rows(before_metrics, after_metrics)
    category_rows = build_category_rows(before_report, after_report)
    changes = build_case_changes(before_report, after_report)
    after_counts = report_error_counts(after_report)
    severe_name, severe_count = most_severe_error(after_counts)

    print("ChisaKey Benchmark 0.1 - compare")
    print("  before: " + str(before_path))
    print("          tag=%s profile=%s context=%s commit=%s timestamp=%s cases=%s" % (
        report_field(before_report, "tag"),
        report_field(before_report, "profile"),
        report_field(before_report, "context_mode"),
        report_field(before_report, "git_commit"),
        report_field(before_report, "timestamp"),
        report_field(before_report, "case_count"),
    ))
    print("  after : " + str(after_path))
    print("          tag=%s profile=%s context=%s commit=%s timestamp=%s cases=%s" % (
        report_field(after_report, "tag"),
        report_field(after_report, "profile"),
        report_field(after_report, "context_mode"),
        report_field(after_report, "git_commit"),
        report_field(after_report, "timestamp"),
        report_field(after_report, "case_count"),
    ))
    before_ctx = report_field(before_report, "context_mode", "unknown")
    after_ctx = report_field(after_report, "context_mode", "unknown")
    if before_ctx != after_ctx:
        print(
            "  WARNING: context_mode mismatch (%s vs %s) — do not mix stateless and context_aware in one primary table!"
            % (before_ctx, after_ctx)
        )
    print()
    if changes["only_before"] or changes["only_after"]:
        print(
            "note: compared %d common case ids (%d only in before, %d only in after)"
            % (changes["common_count"], len(changes["only_before"]), len(changes["only_after"]))
        )
        print()

    print("Metrics (delta = after - before)")
    metric_table_rows = []
    for row in metric_rows:
        metric_table_rows.append(
            [
                row["key"],
                fmt_metric_value(row["key"], row["before"]),
                fmt_metric_value(row["key"], row["after"]),
                fmt_delta(row["key"], row["delta"]),
                fmt_relative(row["relative"]),
                row["verdict"],
            ]
        )
    print_table(
        ["metric", "before", "after", "delta", "relative", "verdict"],
        metric_table_rows,
        ["left", "right", "right", "right", "right", "left"],
    )
    print()

    print("Categories (sorted by delta top1_accuracy, descending)")
    if category_rows:
        category_table_rows = []
        for row in category_rows:
            before_view = row["before"] or {}
            after_view = row["after"] or {}
            category_table_rows.append(
                [
                    row["category"],
                    "%s -> %s" % (before_view.get("total", "-"), after_view.get("total", "-")),
                    _fmt_optional_percent(before_view.get("top1_accuracy")),
                    _fmt_optional_percent(after_view.get("top1_accuracy")),
                    _fmt_optional_delta(row["delta_top1"]),
                    _fmt_optional_delta(row["delta_mrr"]),
                ]
            )
        print_table(
            ["category", "total", "top1_before", "top1_after", "d_top1", "d_mrr"],
            category_table_rows,
            ["left", "left", "right", "right", "right", "right"],
        )
    else:
        print("  (no per-category data)")
    print()

    for title, key in (("Improved cases", "improved"), ("Regressed cases", "regressed")):
        items = changes[key]
        print("%s: %d" % (title, len(items)))
        if items:
            limit = min(len(items), max_examples)
            for identifier, case_before, case_after in items[:limit]:
                print("  " + describe_case_change(identifier, case_before, case_after))
            if limit < len(items):
                print("  ... showing %d of %d (use --max-examples to raise the limit)"
                      % (limit, len(items)))
        print()

    if severe_name is None:
        print("Most severe error category (after): none (no errors)")
    else:
        print(
            "Most severe error category (after): %s (count=%d, severity #%d of %d)"
            % (severe_name, severe_count, severity_score(severe_name) + 1, len(SEVERITY_ORDER))
        )

    if args.out:
        write_compare_markdown(
            args.out,
            before_path,
            after_path,
            before_report,
            after_report,
            {
                "metric_rows": metric_rows,
                "category_rows": category_rows,
                "changes": changes,
                "most_severe_error": (severe_name, severe_count),
                "max_examples": max_examples,
            },
        )
        print("\nMarkdown report written to: " + str(Path(args.out).resolve()))
    return 0


# ---------------------------------------------------------------------------
# summary subcommand
# ---------------------------------------------------------------------------


def cmd_summary(args):
    path, report = load_report(args.result)
    metrics = report.get("metrics") or {}
    cases = [case for case in (report.get("cases") or []) if isinstance(case, dict)]
    categories = [c for c in (report.get("categories") or []) if isinstance(c, dict)]
    error_counts = report_error_counts(report)

    print("ChisaKey Benchmark 0.1 - summary")
    print()
    print("  report      : " + str(path))
    print("  benchmark   : " + report_field(report, "benchmark"))
    print("  tag         : " + report_field(report, "tag"))
    print("  profile     : " + report_field(report, "profile"))
    print("  context_mode: " + report_field(report, "context_mode"))
    print("  git_commit  : " + report_field(report, "git_commit"))
    print("  timestamp   : " + report_field(report, "timestamp"))
    print("  dataset     : " + report_field(report, "dataset"))
    print("  case_count  : " + report_field(report, "case_count"))
    print()

    total = int_or_none(metrics.get("total")) or len(cases)
    top1_hits = int_or_none(metrics.get("top1_hits"))
    top3_hits = int_or_none(metrics.get("top3_hits"))
    print("Metrics")
    print("  top1_accuracy : %s%s" % (
        fmt_metric_value("top1_accuracy", metric_value(metrics, "top1_accuracy")),
        _hits_suffix(top1_hits, total),
    ))
    print("  top3_hit_rate : %s%s" % (
        fmt_metric_value("top3_hit_rate", metric_value(metrics, "top3_hit_rate")),
        _hits_suffix(top3_hits, total),
    ))
    print("  mrr           : " + fmt_metric_value("mrr", metric_value(metrics, "mrr")))
    print("  cer           : " + fmt_metric_value("cer", metric_value(metrics, "cer")))
    for key in ("avg_ms", "p50_ms", "p95_ms"):
        print("  %-13s : %s" % (key, fmt_metric_value(key, metric_value(metrics, key))))
    print()

    print("Categories")
    if categories:
        category_rows = []
        for category in categories:
            view = _category_view(category)
            category_rows.append(
                [
                    str(category.get("category", "-")),
                    str(view["total"] if view["total"] is not None else "-"),
                    str(view["top1_hits"] if view["top1_hits"] is not None else "-"),
                    str(view["top3_hits"] if view["top3_hits"] is not None else "-"),
                    _fmt_optional_percent(view["top1_accuracy"]),
                    "%.4f" % view["mrr"] if view["mrr"] is not None else "-",
                    "%.4f" % float(category.get("cer")) if float_or_none(category.get("cer")) is not None else "-",
                ]
            )
        print_table(
            ["category", "total", "top1", "top3", "top1_acc", "mrr", "cer"],
            category_rows,
            ["left", "right", "right", "right", "right", "right", "right"],
        )
    else:
        print("  (no per-category data)")
    print()

    print("Error categories")
    if error_counts:
        ordered = sorted(
            error_counts.items(),
            key=lambda item: (item[0] == NO_ERROR, severity_score(item[0]), item[0]),
        )
        count_rows = [[name, str(count)] for name, count in ordered if count > 0]
        if count_rows:
            print_table(["category", "count"], count_rows, ["left", "right"])
        else:
            print("  (all counts are zero)")
    else:
        print("  (no error category data)")
    print()

    invariants = report.get("invariants")
    if isinstance(invariants, dict) and invariants:
        print("CI Invariants (target: 0 violations)")
        inv_rows = [[str(k), str(v)] for k, v in invariants.items()]
        print_table(["invariant", "violations"], inv_rows, ["left", "right"])
        print()

    print("Worst 10 cases (top-1 miss, sorted by error severity)")
    worst = worst_cases(cases, limit=10)
    if not worst:
        print("  (none - every case hit top-1)")
    else:
        worst_rows = []
        for index, case in enumerate(worst, 1):
            worst_rows.append(
                [
                    str(index),
                    str(case.get("id", "-")),
                    str(case.get("category", "-")),
                    shorten(case.get("input"), 18),
                    shorten(case.get("expected"), 12),
                    shorten(case.get("actual_top1"), 12),
                    str(case_rank(case)),
                    case_error(case),
                    shorten(case.get("diagnosis_detail"), 38),
                ]
            )
        print_table(
            ["#", "id", "category", "input", "expected", "top1", "rank", "error", "diagnosis"],
            worst_rows,
            ["right", "left", "left", "left", "left", "left", "right", "left", "left"],
        )
    return 0


def _hits_suffix(hits, total):
    if hits is None or total is None:
        return ""
    return "  (%d/%d hits)" % (hits, total)


# ---------------------------------------------------------------------------
# Argument parsing / entry point
# ---------------------------------------------------------------------------


def build_parser():
    parser = argparse.ArgumentParser(
        prog="bench.py",
        description="ChisaKey Benchmark 0.1 CLI (run / compare / summary).",
    )
    subparsers = parser.add_subparsers(dest="command", required=True)

    run_parser = subparsers.add_parser(
        "run",
        help="run the Kotlin benchmark runner through Gradle and archive the report",
    )
    run_parser.add_argument("--tag", required=True, help="snapshot tag, e.g. v1.7.1-beta.1")
    run_parser.add_argument(
        "--profile",
        choices=list(PROFILES),
        default="default",
        help="settings profile passed to the runner (default: default)",
    )
    run_parser.add_argument(
        "--context-mode",
        choices=list(CONTEXT_MODES),
        default="stateless",
        help="stateless sets CHISA_BENCH_IGNORE_CONTEXT=1 (default for fair cross-engine comparison); "
             "context_aware evaluates with case context",
    )
    run_parser.add_argument(
        "--dataset",
        default=DEFAULT_DATASET,
        help="JSONL dataset (default: " + DEFAULT_DATASET + ")",
    )
    run_parser.add_argument(
        "--out",
        default=DEFAULT_OUTPUT,
        help="report output path (default: " + DEFAULT_OUTPUT + ")",
    )
    run_parser.add_argument("--layout", choices=list(LAYOUTS), default=None,
                            help="optional keyboard layout override")
    run_parser.add_argument("--scheme", choices=list(SCHEMES), default=None,
                            help="optional shuangpin scheme override")
    run_parser.add_argument("--ext-dict", default=None,
                            help="optional semicolon-separated .dict.yaml/.tsv extension dicts for B7 stress test")
    run_parser.set_defaults(handler=cmd_run)

    compare_parser = subparsers.add_parser(
        "compare",
        help="compare two report snapshots and optionally write a Markdown report",
    )
    compare_parser.add_argument("before", help="baseline report JSON")
    compare_parser.add_argument("after", help="new report JSON")
    compare_parser.add_argument("--out", default=None, help="optional Markdown report path")
    compare_parser.add_argument(
        "--max-examples",
        type=int,
        default=20,
        help="maximum improved/regressed examples to print (default: 20)",
    )
    compare_parser.set_defaults(handler=cmd_compare)

    summary_parser = subparsers.add_parser(
        "summary",
        help="print a human readable summary of one report snapshot",
    )
    summary_parser.add_argument("result", help="report JSON to summarise")
    summary_parser.set_defaults(handler=cmd_summary)

    return parser


def main(argv=None):
    _reconfigure_stdio()
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return args.handler(args) or 0
    except KeyboardInterrupt:
        print("interrupted", file=sys.stderr)
        return 130


if __name__ == "__main__":
    sys.exit(main())
