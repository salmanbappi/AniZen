# AniZen Download Engine Simulator (`scripts/download_sim`)

Deterministic discrete-event simulation suite comparing AniZen's current download engine (`current_engine.py`) against the optimized universal architecture (`optimized_engine.py`).

## Quick Start

```bash
# Run unit & determinism tests
python3 -m unittest scripts.download_sim.test_sim -v

# Compare both engines across 1,500 runs (all 15 chaos profiles)
python3 -m scripts.download_sim --runs 1500 --seed 42 --verbose

# Stress-test optimized_engine across 5,000 randomized + adversarial runs
python3 -m scripts.download_sim --engine optimized --runs 5000 --seed 12345 --fail-on-optimized-error

# Run a single chaos scenario with JSON output
python3 -m scripts.download_sim --scenarios range_ignore_200,hls_fmp4_aes --runs 200 --json
```

## CLI Flags

- `--runs N`: Number of simulation runs per engine (default: `1000`).
- `--seed S`: Base deterministic PRNG seed (default: `42`).
- `--scenarios LIST`: Comma-separated scenario names or `all`.
- `--engine {current,optimized,both}`: Engine(s) to evaluate (default: `both`).
- `--json`: Emit machine-readable JSON summary + sample failures.
- `--verbose`: Print sample invariant violations.
- `--fail-on-optimized-error`: Exit with code `1` if `optimized_engine` hits any invariant violation.

## Scenarios Covered

`nominal`, `range_ignore_200` (S1), `hls_fmp4_aes` (S2), `url_expiry` (S3), `captive_portal_html` (S4), `jitter_loss` (S5a), `rate_limit_429` (S5b), `dash_cookies` (S6), `torrent_stall` (S7), `disk_full` (S8a), `saf_slow_rename` (S8b), `app_kill_restart` (S9), `queue_thrash` (S10a), `burst_100` (S10b), `mixed_universal`.

## Files

- `models.py`: Data models, `SourceType`, `DownloadState`, legal FSM transitions, `ChaosConfig`, metrics.
- `kernel.py`: `SimKernel` (`heapq` DES), `NetworkEnvironment`, `StorageEnvironment` (SAF latency, FDs, RAM).
- `chaos.py`: Deterministic workload & adversarial fault generators (`S1`–`S10`).
- `invariants.py`: Strict checks (`INV_LOST_OR_STUCK_EPISODE`, `INV_SPURIOUS_FAILURE`, `INV_CORRUPT_COMMIT`, `INV_CHECKSUM_OR_SIZE_MISMATCH`, `INV_DEADLOCK_OR_INFINITE_SPIN`, `INV_BOUNDED_*`, `INV_NON_ATOMIC_VISIBILITY`, `INV_ORPHAN_TEMP_FILES`, `INV_INVALID_STATE_TRANSITION`, `INV_NON_MONOTONIC_PROGRESS`).
- `current_engine.py`: 1:1 behavioral model of AniZen's current download engine & audited bugs.
- `optimized_engine.py`: Universal adaptive engine fixing all audited bugs.
- `KOTLIN_MAPPING.md`: Line-level mapping of every optimization back to AniZen's Kotlin files.
