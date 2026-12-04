"""CLI runner and Monte Carlo / chaos benchmark harness for AniZen download engines."""

from __future__ import annotations

import argparse
import json
import os
import statistics
import sys
import time
from collections import Counter
from typing import Dict, List, Optional

if __package__ in (None, ""):
    _repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    if _repo_root not in sys.path:
        sys.path.insert(0, _repo_root)
    __package__ = "scripts.download_sim"

from .chaos import generate_workload
from .current_engine import CurrentEngine
from .invariants import InvariantTracker
from .kernel import NetworkEnvironment, SimKernel, StorageEnvironment
from .models import ChaosProfileName, DownloadState, SimRunReport
from .optimized_engine import OptimizedEngine


ALL_PROFILES = list(ChaosProfileName)


def run_single_simulation(engine_cls, profile: ChaosProfileName, seed: int) -> SimRunReport:
    chaos, episodes = generate_workload(profile, seed)
    max_ram = 64 * 1024 * 1024
    max_fds = 256
    max_conns = 16

    kernel = SimKernel(seed=seed)
    net = NetworkEnvironment(kernel, chaos)
    storage = StorageEnvironment(kernel, chaos, max_fds=max_fds, max_ram_bytes=max_ram)
    tracker = InvariantTracker(max_ram_bytes=max_ram, max_fds=max_fds, max_connections=max_conns)

    engine = engine_cls(kernel, net, storage, tracker, chaos, episodes)
    engine.start()
    finished_cleanly = kernel.run()
    deadlocked = not finished_cleanly

    specs = {ep.episode_id: ep for ep in episodes}
    results = engine.collect_results()
    violations = tracker.evaluate_final(
        specs=specs,
        results=results,
        storage=storage,
        peak_connections=net.peak_connections,
        deadlocked=deadlocked,
        end_time_ms=kernel.now_ms,
        chaos=chaos,
    )

    completed = sum(1 for r in results.values() if r.final_state == DownloadState.DOWNLOADED)
    failed = sum(1 for r in results.values() if r.final_state == DownloadState.ERROR)
    cancelled = sum(1 for r in results.values() if r.cancelled or r.deleted)
    lost = sum(
        1
        for r in results.values()
        if not r.cancelled and not r.deleted and r.final_state not in (DownloadState.DOWNLOADED, DownloadState.ERROR)
    )
    corrupt = sum(
        1
        for v in violations
        if v.code in ("INV_CORRUPT_COMMIT", "INV_CHECKSUM_OR_SIZE_MISMATCH", "INV_NON_ATOMIC_VISIBILITY", "INV_MISSING_SUBTITLES", "INV_MISSING_SEPARATE_AUDIO")
    )
    committed_bytes = sum(
        r.committed_file.size_bytes
        for r in results.values()
        if r.final_state == DownloadState.DOWNLOADED and r.committed_file is not None
    )

    return SimRunReport(
        engine_name=engine_cls.NAME,
        profile=profile,
        seed=seed,
        total_episodes=len(episodes),
        completed_episodes=completed,
        failed_episodes=failed,
        cancelled_episodes=cancelled,
        lost_episodes=lost,
        corrupt_commits=corrupt,
        deadlocked=deadlocked,
        wall_time_ms=kernel.now_ms,
        total_bytes_committed=committed_bytes,
        total_bytes_transferred=net.total_bytes_transferred,
        peak_ram_bytes=storage.peak_ram_bytes,
        peak_open_fds=storage.peak_open_fds,
        peak_connections=net.peak_connections,
        orphan_temp_files=len(storage.list_temp_files()),
        violations=violations,
        episode_results=results,
    )


def summarize_reports(reports: List[SimRunReport]) -> Dict[str, object]:
    if not reports:
        return {}
    wall_times = sorted(r.wall_time_ms for r in reports)
    throughputs = [r.throughput_mbps for r in reports]
    violation_counts: Counter[str] = Counter()
    for r in reports:
        for v in r.violations:
            violation_counts[v.code] += 1

    total_eps = sum(r.total_episodes for r in reports)
    completed_eps = sum(r.completed_episodes for r in reports)
    failed_eps = sum(r.failed_episodes for r in reports)
    cancelled_eps = sum(r.cancelled_episodes for r in reports)
    non_cancelled_eps = max(1, total_eps - cancelled_eps)

    p95_idx = min(len(wall_times) - 1, int(len(wall_times) * 0.95))
    return {
        "engine": reports[0].engine_name,
        "runs": len(reports),
        "invariant_pass_runs": sum(1 for r in reports if r.passed_invariants),
        "invariant_pass_rate": round(100.0 * sum(1 for r in reports if r.passed_invariants) / len(reports), 2),
        "total_episodes": total_eps,
        "completed_episodes": completed_eps,
        "completion_rate_pct": round(100.0 * completed_eps / non_cancelled_eps, 2),
        "failed_episodes": failed_eps,
        "cancelled_episodes": cancelled_eps,
        "lost_episodes": sum(r.lost_episodes for r in reports),
        "corrupt_commits": sum(r.corrupt_commits for r in reports),
        "deadlocked_runs": sum(1 for r in reports if r.deadlocked),
        "orphan_temp_files": sum(r.orphan_temp_files for r in reports),
        "wall_time_p50_ms": int(statistics.median(wall_times)),
        "wall_time_p95_ms": wall_times[p95_idx],
        "avg_throughput_mbps": round(statistics.mean(throughputs), 2),
        "peak_ram_mb": round(max(r.peak_ram_bytes for r in reports) / (1024 * 1024), 2),
        "peak_open_fds": max(r.peak_open_fds for r in reports),
        "peak_connections": max(r.peak_connections for r in reports),
        "violation_breakdown": dict(violation_counts),
    }


def _print_comparison_table(summaries: List[Dict[str, object]], elapsed_s: float) -> None:
    print(f"\n=== AniZen Download Simulation Summary ({elapsed_s:.2f}s wall) ===")
    if not summaries:
        return
    keys = [
        ("runs", "Runs"),
        ("invariant_pass_rate", "Invariant Pass %"),
        ("completion_rate_pct", "Episode Complete %"),
        ("lost_episodes", "Lost Episodes"),
        ("corrupt_commits", "Corrupt Commits"),
        ("deadlocked_runs", "Deadlocks"),
        ("orphan_temp_files", "Orphan .tmp"),
        ("wall_time_p50_ms", "Sim Time p50 (ms)"),
        ("wall_time_p95_ms", "Sim Time p95 (ms)"),
        ("avg_throughput_mbps", "Avg Goodput (Mbps)"),
        ("peak_ram_mb", "Peak RAM (MB)"),
        ("peak_open_fds", "Peak FDs"),
        ("peak_connections", "Peak Conns"),
    ]
    header = f"{'Metric':<24} | " + " | ".join(f"{s['engine']:<18}" for s in summaries)
    print(header)
    print("-" * len(header))
    for k, label in keys:
        row = f"{label:<24} | " + " | ".join(f"{str(s[k]):<18}" for s in summaries)
        print(row)
    for s in summaries:
        vb = s.get("violation_breakdown") or {}
        if vb:
            print(f"\n[{s['engine']}] Violations: {vb}")


def parse_profiles(raw: str) -> List[ChaosProfileName]:
    if raw.strip().lower() == "all":
        return list(ALL_PROFILES)
    out: List[ChaosProfileName] = []
    by_val = {p.value: p for p in ALL_PROFILES}
    for part in raw.split(","):
        key = part.strip().lower()
        if not key:
            continue
        if key not in by_val:
            raise argparse.ArgumentTypeError(f"Unknown scenario '{key}'. Valid: {', '.join(by_val.keys())}, all")
        out.append(by_val[key])
    return out


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="AniZen Download Engine Discrete-Event Simulator")
    parser.add_argument("--runs", type=int, default=1000, help="Number of simulation runs per engine (default: 1000)")
    parser.add_argument("--seed", type=int, default=42, help="Base deterministic PRNG seed (default: 42)")
    parser.add_argument(
        "--scenarios",
        type=str,
        default="all",
        help="Comma-separated scenario names or 'all'",
    )
    parser.add_argument(
        "--engine",
        choices=["current", "optimized", "both"],
        default="both",
        help="Which engine(s) to simulate",
    )
    parser.add_argument("--json", action="store_true", help="Print JSON summary report")
    parser.add_argument("--verbose", action="store_true", help="Print first few failure examples")
    parser.add_argument(
        "--fail-on-optimized-error",
        action="store_true",
        help="Exit non-zero if optimized_engine has any invariant violation",
    )
    args = parser.parse_args(argv)

    profiles = parse_profiles(args.scenarios)
    engines = []
    if args.engine in ("current", "both"):
        engines.append(CurrentEngine)
    if args.engine in ("optimized", "both"):
        engines.append(OptimizedEngine)

    t0 = time.perf_counter()
    all_summaries: List[Dict[str, object]] = []
    sample_failures: Dict[str, List[str]] = {}
    opt_failed = False

    for eng_cls in engines:
        reports: List[SimRunReport] = []
        failures_for_eng: List[str] = []
        for i in range(args.runs):
            profile = profiles[i % len(profiles)]
            run_seed = args.seed + i * 7919
            rep = run_single_simulation(eng_cls, profile, run_seed)
            reports.append(rep)
            if not rep.passed_invariants and len(failures_for_eng) < 10:
                codes = ", ".join(f"{v.code}({v.message})" for v in rep.violations[:3])
                failures_for_eng.append(f"profile={profile.value} seed={run_seed}: {codes}")
        summary = summarize_reports(reports)
        all_summaries.append(summary)
        sample_failures[eng_cls.NAME] = failures_for_eng
        if eng_cls is OptimizedEngine and summary.get("invariant_pass_runs", 0) != args.runs:
            opt_failed = True

    elapsed = time.perf_counter() - t0
    if args.json:
        print(json.dumps({"elapsed_seconds": round(elapsed, 3), "summaries": all_summaries, "sample_failures": sample_failures}, indent=2))
    else:
        _print_comparison_table(all_summaries, elapsed)
        if args.verbose:
            for name, msgs in sample_failures.items():
                if msgs:
                    print(f"\nSample invariant failures for {name}:")
                    for m in msgs:
                        print(f"  - {m}")

    if args.fail_on_optimized_error and opt_failed:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
