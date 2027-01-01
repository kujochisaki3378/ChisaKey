#!/usr/bin/env python3
"""Head-to-head Rime (librime 1.18.0) benchmark runner for ChisaKey Benchmark 0.1.

Loads librime's ``rime.dll`` via ctypes, deploys/loads the target schema (default:
``rime_ice`` / 雾凇拼音), feeds each JSONL test case statelessly, and emits a
JSON report 100% compatible with ``scripts/bench.py compare``.

Pure Python 3.12 stdlib only.
"""

import argparse
import ctypes
import datetime
import json
import math
import os
import sys
import time
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parent
DEFAULT_COMPETITORS = REPO_ROOT / "benchmark" / "competitors"
DEFAULT_DLL = DEFAULT_COMPETITORS / "librime" / "dist" / "lib" / "rime.dll"
DEFAULT_SHARED_DIR = DEFAULT_COMPETITORS / "rime-ice"
DEFAULT_USER_DIR = DEFAULT_COMPETITORS / "rime_ice_user"
DEFAULT_LOG_DIR = DEFAULT_COMPETITORS / "rime_ice_log"

WARMUP_RUNS = 20
DEFAULT_MAX_CANDIDATES = 60
REPORT_TOP_CANDIDATES = 10

RimeSessionId = ctypes.c_size_t
Bool = ctypes.c_int


class RimeTraits(ctypes.Structure):
    _fields_ = [
        ("data_size", ctypes.c_int),
        ("shared_data_dir", ctypes.c_char_p),
        ("user_data_dir", ctypes.c_char_p),
        ("distribution_name", ctypes.c_char_p),
        ("distribution_code_name", ctypes.c_char_p),
        ("distribution_version", ctypes.c_char_p),
        ("app_name", ctypes.c_char_p),
        ("modules", ctypes.POINTER(ctypes.c_char_p)),
        ("min_log_level", ctypes.c_int),
        ("log_dir", ctypes.c_char_p),
        ("prebuilt_data_dir", ctypes.c_char_p),
        ("staging_dir", ctypes.c_char_p),
    ]


class RimeComposition(ctypes.Structure):
    _fields_ = [
        ("length", ctypes.c_int),
        ("cursor_pos", ctypes.c_int),
        ("sel_start", ctypes.c_int),
        ("sel_end", ctypes.c_int),
        ("preedit", ctypes.c_char_p),
    ]


class RimeCandidate(ctypes.Structure):
    _fields_ = [
        ("text", ctypes.c_char_p),
        ("comment", ctypes.c_char_p),
        ("reserved", ctypes.c_void_p),
    ]


class RimeMenu(ctypes.Structure):
    _fields_ = [
        ("page_size", ctypes.c_int),
        ("page_no", ctypes.c_int),
        ("is_last_page", Bool),
        ("highlighted_candidate_index", ctypes.c_int),
        ("num_candidates", ctypes.c_int),
        ("candidates", ctypes.POINTER(RimeCandidate)),
        ("select_keys", ctypes.c_char_p),
    ]


class RimeCommit(ctypes.Structure):
    _fields_ = [
        ("data_size", ctypes.c_int),
        ("text", ctypes.c_char_p),
    ]


class RimeContext(ctypes.Structure):
    _fields_ = [
        ("data_size", ctypes.c_int),
        ("composition", RimeComposition),
        ("menu", RimeMenu),
        ("commit_text_preview", ctypes.c_char_p),
        ("select_labels", ctypes.POINTER(ctypes.c_char_p)),
    ]


class RimeStatus(ctypes.Structure):
    _fields_ = [
        ("data_size", ctypes.c_int),
        ("schema_id", ctypes.c_char_p),
        ("schema_name", ctypes.c_char_p),
        ("is_disabled", Bool),
        ("is_composing", Bool),
        ("is_ascii_mode", Bool),
        ("is_full_shape", Bool),
        ("is_simplified", Bool),
        ("is_traditional", Bool),
        ("is_ascii_punct", Bool),
    ]


class RimeCandidateListIterator(ctypes.Structure):
    _fields_ = [
        ("ptr", ctypes.c_void_p),
        ("index", ctypes.c_int),
        ("candidate", RimeCandidate),
    ]


class RimeApi(ctypes.Structure):
    _fields_ = [
        ("data_size", ctypes.c_int),
        ("setup", ctypes.CFUNCTYPE(None, ctypes.POINTER(RimeTraits))),
        ("set_notification_handler", ctypes.c_void_p),
        ("initialize", ctypes.CFUNCTYPE(None, ctypes.POINTER(RimeTraits))),
        ("finalize", ctypes.CFUNCTYPE(None)),
        ("start_maintenance", ctypes.CFUNCTYPE(Bool, Bool)),
        ("is_maintenance_mode", ctypes.CFUNCTYPE(Bool)),
        ("join_maintenance_thread", ctypes.CFUNCTYPE(None)),
        ("deployer_initialize", ctypes.c_void_p),
        ("prebuild", ctypes.c_void_p),
        ("deploy", ctypes.c_void_p),
        ("deploy_schema", ctypes.c_void_p),
        ("deploy_config_file", ctypes.c_void_p),
        ("sync_user_data", ctypes.c_void_p),
        ("create_session", ctypes.CFUNCTYPE(RimeSessionId)),
        ("find_session", ctypes.CFUNCTYPE(Bool, RimeSessionId)),
        ("destroy_session", ctypes.CFUNCTYPE(Bool, RimeSessionId)),
        ("cleanup_stale_sessions", ctypes.CFUNCTYPE(None)),
        ("cleanup_all_sessions", ctypes.CFUNCTYPE(None)),
        ("process_key", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.c_int, ctypes.c_int)),
        ("commit_composition", ctypes.CFUNCTYPE(Bool, RimeSessionId)),
        ("clear_composition", ctypes.CFUNCTYPE(None, RimeSessionId)),
        ("get_commit", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.POINTER(RimeCommit))),
        ("free_commit", ctypes.CFUNCTYPE(Bool, ctypes.POINTER(RimeCommit))),
        ("get_context", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.POINTER(RimeContext))),
        ("free_context", ctypes.CFUNCTYPE(Bool, ctypes.POINTER(RimeContext))),
        ("get_status", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.POINTER(RimeStatus))),
        ("free_status", ctypes.CFUNCTYPE(Bool, ctypes.POINTER(RimeStatus))),
        ("set_option", ctypes.CFUNCTYPE(None, RimeSessionId, ctypes.c_char_p, Bool)),
        ("get_option", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.c_char_p)),
        ("set_property", ctypes.c_void_p),
        ("get_property", ctypes.c_void_p),
        ("get_schema_list", ctypes.c_void_p),
        ("free_schema_list", ctypes.c_void_p),
        ("get_current_schema", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.c_char_p, ctypes.c_size_t)),
        ("select_schema", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.c_char_p)),
        ("schema_open", ctypes.c_void_p),
        ("config_open", ctypes.c_void_p),
        ("config_close", ctypes.c_void_p),
        ("config_get_bool", ctypes.c_void_p),
        ("config_get_int", ctypes.c_void_p),
        ("config_get_double", ctypes.c_void_p),
        ("config_get_string", ctypes.c_void_p),
        ("config_get_cstring", ctypes.c_void_p),
        ("config_update_signature", ctypes.c_void_p),
        ("config_begin_map", ctypes.c_void_p),
        ("config_next", ctypes.c_void_p),
        ("config_end", ctypes.c_void_p),
        ("simulate_key_sequence", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.c_char_p)),
        ("register_module", ctypes.c_void_p),
        ("find_module", ctypes.c_void_p),
        ("run_task", ctypes.c_void_p),
        ("get_shared_data_dir", ctypes.c_void_p),
        ("get_user_data_dir", ctypes.c_void_p),
        ("get_sync_dir", ctypes.c_void_p),
        ("get_user_id", ctypes.c_void_p),
        ("get_user_data_sync_dir", ctypes.c_void_p),
        ("config_init", ctypes.c_void_p),
        ("config_load_string", ctypes.c_void_p),
        ("config_set_bool", ctypes.c_void_p),
        ("config_set_int", ctypes.c_void_p),
        ("config_set_double", ctypes.c_void_p),
        ("config_set_string", ctypes.c_void_p),
        ("config_get_item", ctypes.c_void_p),
        ("config_set_item", ctypes.c_void_p),
        ("config_clear", ctypes.c_void_p),
        ("config_create_list", ctypes.c_void_p),
        ("config_create_map", ctypes.c_void_p),
        ("config_list_size", ctypes.c_void_p),
        ("config_begin_list", ctypes.c_void_p),
        ("get_input", ctypes.CFUNCTYPE(ctypes.c_char_p, RimeSessionId)),
        ("get_caret_pos", ctypes.CFUNCTYPE(ctypes.c_size_t, RimeSessionId)),
        ("select_candidate", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.c_size_t)),
        ("get_version", ctypes.CFUNCTYPE(ctypes.c_char_p)),
        ("set_caret_pos", ctypes.c_void_p),
        ("select_candidate_on_current_page", ctypes.c_void_p),
        ("candidate_list_begin", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.POINTER(RimeCandidateListIterator))),
        ("candidate_list_next", ctypes.CFUNCTYPE(Bool, ctypes.POINTER(RimeCandidateListIterator))),
        ("candidate_list_end", ctypes.CFUNCTYPE(None, ctypes.POINTER(RimeCandidateListIterator))),
        ("user_config_open", ctypes.c_void_p),
        ("candidate_list_from_index", ctypes.c_void_p),
        ("get_prebuilt_data_dir", ctypes.c_void_p),
        ("get_staging_dir", ctypes.c_void_p),
        ("commit_proto", ctypes.c_void_p),
        ("context_proto", ctypes.c_void_p),
        ("status_proto", ctypes.c_void_p),
        ("get_state_label", ctypes.c_void_p),
        ("delete_candidate", ctypes.c_void_p),
        ("delete_candidate_on_current_page", ctypes.c_void_p),
        ("get_state_label_abbreviated", ctypes.c_void_p),
        ("set_input", ctypes.CFUNCTYPE(Bool, RimeSessionId, ctypes.c_char_p)),
        ("get_shared_data_dir_s", ctypes.c_void_p),
        ("get_user_data_dir_s", ctypes.c_void_p),
        ("get_prebuilt_data_dir_s", ctypes.c_void_p),
        ("get_staging_dir_s", ctypes.c_void_p),
        ("get_sync_dir_s", ctypes.c_void_p),
        ("highlight_candidate", ctypes.c_void_p),
        ("highlight_candidate_on_current_page", ctypes.c_void_p),
        ("change_page", ctypes.c_void_p),
        ("get_candidate_preview", ctypes.c_void_p),
        ("free_candidate_preview", ctypes.c_void_p),
    ]


def rime_struct_init(struct):
    struct.data_size = ctypes.sizeof(type(struct)) - ctypes.sizeof(ctypes.c_int)


def load_rime_api(dll_path: Path):
    if hasattr(os, "add_dll_directory"):
        os.add_dll_directory(str(dll_path.parent))
    lib = ctypes.CDLL(str(dll_path))
    lib.rime_get_api.restype = ctypes.POINTER(RimeApi)
    lib.rime_get_api.argtypes = []
    api_ptr = lib.rime_get_api()
    if not api_ptr:
        raise RuntimeError("rime_get_api() returned NULL")
    return lib, api_ptr.contents


class RimeEngine:
    def __init__(
        self,
        dll_path: Path,
        shared_dir: Path,
        user_dir: Path,
        log_dir: Path,
        schema: str,
        full_check: bool = False,
    ):
        user_dir.mkdir(parents=True, exist_ok=True)
        log_dir.mkdir(parents=True, exist_ok=True)
        self.lib, self.api = load_rime_api(dll_path)
        self.schema = schema
        self._keepalive = [
            str(shared_dir).encode("utf-8"),
            str(user_dir).encode("utf-8"),
            str(log_dir).encode("utf-8"),
            b"ChisaKeyBench",
            b"rime.bench",
            b"1.0",
            b"rime.bench",
        ]
        traits = RimeTraits()
        rime_struct_init(traits)
        traits.shared_data_dir = self._keepalive[0]
        traits.user_data_dir = self._keepalive[1]
        traits.distribution_name = self._keepalive[3]
        traits.distribution_code_name = self._keepalive[4]
        traits.distribution_version = self._keepalive[5]
        traits.app_name = self._keepalive[6]
        traits.min_log_level = 1  # WARNING
        traits.log_dir = self._keepalive[2]
        self.traits = traits

        self.api.setup(ctypes.byref(self.traits))
        self.api.initialize(ctypes.byref(self.traits))
        if self.api.start_maintenance(1 if full_check else 0):
            self.api.join_maintenance_thread()

        raw_ver = self.api.get_version()
        self.version = raw_ver.decode("utf-8", errors="replace") if raw_ver else "unknown"

        self.session_id = self.api.create_session()
        if not self.session_id:
            raise RuntimeError("Failed to create Rime session")
        if not self.api.select_schema(self.session_id, schema.encode("utf-8")):
            print(f"warning: select_schema({schema!r}) returned False", file=sys.stderr)
        # Ensure Chinese mode (ascii_mode = False), Simplified (simplification = False keeps zh-Hans in rime_ice)
        self.api.set_option(self.session_id, b"ascii_mode", 0)
        self.api.set_option(self.session_id, b"traditionalization", 0)

        buf = ctypes.create_string_buffer(128)
        if self.api.get_current_schema(self.session_id, buf, len(buf)):
            self.active_schema = buf.value.decode("utf-8", errors="replace")
        else:
            self.active_schema = schema

    def query(self, raw_input: str, max_candidates: int = DEFAULT_MAX_CANDIDATES) -> list[str]:
        self.api.clear_composition(self.session_id)
        if not raw_input:
            return []
        # Use set_input when available for safe ASCII/punctuation handling without brace escaping;
        # fall back to process_key per char if set_input returns False.
        encoded = raw_input.encode("utf-8")
        ok = self.api.set_input(self.session_id, encoded)
        if not ok:
            for ch in raw_input:
                code = ord(ch)
                if 0x20 <= code <= 0x7E:
                    self.api.process_key(self.session_id, code, 0)

        candidates: list[str] = []
        it = RimeCandidateListIterator()
        if self.api.candidate_list_begin(self.session_id, ctypes.byref(it)):
            try:
                while len(candidates) < max_candidates and self.api.candidate_list_next(ctypes.byref(it)):
                    if it.candidate.text:
                        candidates.append(it.candidate.text.decode("utf-8", errors="replace"))
            finally:
                self.api.candidate_list_end(ctypes.byref(it))
        else:
            ctx = RimeContext()
            rime_struct_init(ctx)
            if self.api.get_context(self.session_id, ctypes.byref(ctx)):
                try:
                    n = min(ctx.menu.num_candidates, max_candidates)
                    for i in range(n):
                        t = ctx.menu.candidates[i].text
                        if t:
                            candidates.append(t.decode("utf-8", errors="replace"))
                finally:
                    self.api.free_context(ctypes.byref(ctx))

        self.api.clear_composition(self.session_id)
        return candidates

    def close(self):
        if getattr(self, "session_id", 0):
            self.api.destroy_session(self.session_id)
            self.session_id = 0
        self.api.finalize()


def levenshtein(a: str, b: str) -> int:
    if a == b:
        return 0
    if not a:
        return len(b)
    if not b:
        return len(a)
    prev = list(range(len(b) + 1))
    cur = [0] * (len(b) + 1)
    for i, ca in enumerate(a, 1):
        cur[0] = i
        for j, cb in enumerate(b, 1):
            cost = 0 if ca == cb else 1
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
        prev, cur = cur, prev
    return prev[len(b)]


def compute_case_edit_stats(actual_top1: str, targets: list[str]) -> tuple[int, int]:
    if not targets:
        return 0, 0
    best_dist = 10**9
    best_len = 0
    for t in targets:
        d = levenshtein(actual_top1, t)
        if d < best_dist:
            best_dist = d
            best_len = len(t)
    return best_dist, best_len


def percentile(sorted_values: list[float], p: float) -> float:
    if not sorted_values:
        return 0.0
    if len(sorted_values) == 1:
        return sorted_values[0]
    clamped = max(0.0, min(100.0, p))
    rank = max(1, math.ceil(clamped / 100.0 * len(sorted_values)))
    return sorted_values[min(rank - 1, len(sorted_values) - 1)]


def parse_jsonl(path: Path) -> list[dict]:
    cases = []
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        s = line.strip()
        if not s or s.startswith("#"):
            continue
        cases.append(json.loads(s))
    return cases


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if hasattr(sys.stderr, "reconfigure"):
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")

    parser = argparse.ArgumentParser(description="Benchmark librime/rime-ice against ChisaKey JSONL datasets")
    parser.add_argument("--dataset", required=True, help="Path to JSONL dataset")
    parser.add_argument("--output", required=True, help="Path to output JSON report")
    parser.add_argument("--tag", default="rime-ice-1.18", help="Report tag")
    parser.add_argument("--schema", default="rime_ice", help="Rime schema id")
    parser.add_argument("--dll", default=str(DEFAULT_DLL), help="Path to rime.dll")
    parser.add_argument("--shared-dir", default=str(DEFAULT_SHARED_DIR), help="Rime shared_data_dir")
    parser.add_argument("--user-dir", default=str(DEFAULT_USER_DIR), help="Rime user_data_dir")
    parser.add_argument("--log-dir", default=str(DEFAULT_LOG_DIR), help="Rime log_dir")
    parser.add_argument("--max-candidates", type=int, default=DEFAULT_MAX_CANDIDATES)
    parser.add_argument("--full-check", action="store_true", help="Force full Rime deployment/rebuild")
    parser.add_argument("--limit", type=int, default=0, help="Run only first N cases (0 = all)")
    parser.add_argument("--smoke", action="store_true", help="Run 3-query smoke test and exit")
    args = parser.parse_args()

    engine = RimeEngine(
        dll_path=Path(args.dll),
        shared_dir=Path(args.shared_dir),
        user_dir=Path(args.user_dir),
        log_dir=Path(args.log_dir),
        schema=args.schema,
        full_check=args.full_check,
    )
    try:
        print(f"Rime version={engine.version} active_schema={engine.active_schema}")
        if args.smoke:
            for q in ("nihao", "beijing", "jintiantianqizhenhao", "zhongguo", "xi'an"):
                cands = engine.query(q, max_candidates=8)
                print(f"  {q} -> {cands}")
            return

        dataset_path = Path(args.dataset)
        cases = parse_jsonl(dataset_path)
        if args.limit > 0:
            cases = cases[: args.limit]
        if not cases:
            raise SystemExit(f"Empty dataset: {dataset_path}")

        for i in range(WARMUP_RUNS):
            engine.query(cases[i % len(cases)]["input"], max_candidates=args.max_candidates)

        results = []
        error_counts = {
            "none": 0,
            "ranking_error": 0,
            "typo_correction_failed": 0,
            "dict_missing": 0,
            "candidate_recall_failed": 0,
            "pinyin_match_failed": 0,
            "sentence_decode_error": 0,
            "needs_manual_review": 0,
        }
        for case in cases:
            inp = case["input"]
            expected = case["expected"]
            alts = case.get("alternatives") or []
            targets = [expected] + [a for a in alts if a and a != expected]

            t0 = time.perf_counter_ns()
            cands = engine.query(inp, max_candidates=args.max_candidates)
            latency_ms = (time.perf_counter_ns() - t0) / 1_000_000.0

            matched_rank = 0
            for idx, cand in enumerate(cands, 1):
                if cand in targets:
                    matched_rank = idx
                    break

            top1 = cands[0] if cands else ""
            edit_dist, target_len = compute_case_edit_stats(top1, targets)
            cer = (edit_dist / target_len) if target_len > 0 else 0.0

            if matched_rank == 1:
                err_cat = "none"
                detail = "Top-1 hit"
            elif matched_rank >= 2:
                err_cat = "ranking_error"
                detail = f"expected recalled at rank {matched_rank} (>=2)"
            elif not cands:
                err_cat = "pinyin_match_failed"
                detail = "empty candidate list"
            else:
                err_cat = "sentence_decode_error" if target_len >= 4 else "candidate_recall_failed"
                detail = f"not found in top {args.max_candidates} candidates"
            error_counts[err_cat] += 1

            results.append(
                {
                    "id": case["id"],
                    "category": case.get("category", "uncategorized"),
                    "input": inp,
                    "expected": expected,
                    "actual_top1": top1,
                    "top_candidates": cands[:REPORT_TOP_CANDIDATES],
                    "matched_rank": matched_rank,
                    "cer": round(cer, 6),
                    "edit_distance": edit_dist,
                    "target_length": target_len,
                    "latency_ms": round(latency_ms, 6),
                    "error_category": err_cat,
                    "diagnosis_detail": detail,
                }
            )

        total = len(results)
        top1_hits = sum(1 for r in results if r["matched_rank"] == 1)
        top3_hits = sum(1 for r in results if 1 <= r["matched_rank"] <= 3)
        mrr = sum((1.0 / r["matched_rank"]) if r["matched_rank"] > 0 else 0.0 for r in results) / total
        sum_dist = sum(r["edit_distance"] for r in results)
        sum_len = sum(r["target_length"] for r in results)
        corpus_cer = (sum_dist / sum_len) if sum_len > 0 else 0.0
        lats = sorted(r["latency_ms"] for r in results)

        by_cat: dict[str, list[dict]] = {}
        for r in results:
            by_cat.setdefault(r["category"], []).append(r)
        categories = []
        for cat in sorted(by_cat):
            grp = by_cat[cat]
            gt = len(grp)
            gd = sum(r["edit_distance"] for r in grp)
            gl = sum(r["target_length"] for r in grp)
            categories.append(
                {
                    "category": cat,
                    "total": gt,
                    "top1_hits": sum(1 for r in grp if r["matched_rank"] == 1),
                    "top3_hits": sum(1 for r in grp if 1 <= r["matched_rank"] <= 3),
                    "mrr": round(sum((1.0 / r["matched_rank"]) if r["matched_rank"] > 0 else 0.0 for r in grp) / gt, 6),
                    "cer": round((gd / gl) if gl > 0 else 0.0, 6),
                }
            )

        report = {
            "benchmark": "chisakey-benchmark-0.1",
            "engine": f"librime-{engine.version}",
            "schema": engine.active_schema,
            "tag": args.tag,
            "profile": args.schema,
            "context_mode": "stateless",
            "git_commit": "rime-ice",
            "timestamp": datetime.datetime.now().astimezone().isoformat(),
            "dataset": str(args.dataset),
            "case_count": total,
            "metrics": {
                "top1_accuracy": round(top1_hits / total, 6),
                "top3_hit_rate": round(top3_hits / total, 6),
                "mrr": round(mrr, 6),
                "cer": round(corpus_cer, 6),
                "avg_ms": round(sum(lats) / total, 6),
                "p50_ms": round(percentile(lats, 50.0), 6),
                "p95_ms": round(percentile(lats, 95.0), 6),
                "total": total,
                "top1_hits": top1_hits,
                "top3_hits": top3_hits,
            },
            "categories": categories,
            "error_counts": error_counts,
            "cases": results,
        }

        out_path = Path(args.output)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
        print(
            f"Done ({total} cases): Top-1={top1_hits/total:.4f} ({top1_hits}/{total}) "
            f"Top-3={top3_hits/total:.4f} MRR={mrr:.4f} CER={corpus_cer:.4f} "
            f"P50={percentile(lats,50):.2f}ms P95={percentile(lats,95):.2f}ms -> {out_path}"
        )
    finally:
        engine.close()


if __name__ == "__main__":
    main()
