"""Deterministic self-tests and invariant checks for scripts/download_sim."""

from __future__ import annotations

import unittest

from .current_engine import CurrentEngine
from .invariants import InvariantTracker
from .kernel import NetworkEnvironment, SimKernel, StorageEnvironment
from .models import ChaosConfig, ChaosProfileName, DownloadState, EpisodeSpec, SourceType
from .optimized_engine import OptimizedEngine
from .runner import ALL_PROFILES, run_single_simulation


class DownloadSimTests(unittest.TestCase):
    def test_deterministic_seed_reproducibility(self) -> None:
        for profile in ALL_PROFILES:
            r1 = run_single_simulation(OptimizedEngine, profile, seed=2026)
            r2 = run_single_simulation(OptimizedEngine, profile, seed=2026)
            self.assertEqual(r1.wall_time_ms, r2.wall_time_ms)
            self.assertEqual(r1.total_bytes_committed, r2.total_bytes_committed)
            self.assertEqual(r1.total_bytes_transferred, r2.total_bytes_transferred)
            self.assertEqual(r1.completed_episodes, r2.completed_episodes)
            self.assertEqual(r1.violations, r2.violations)

    def test_optimized_passes_all_scenarios(self) -> None:
        for idx, profile in enumerate(ALL_PROFILES):
            for offset in range(10):
                seed = 100 + idx * 97 + offset
                rep = run_single_simulation(OptimizedEngine, profile, seed=seed)
                self.assertEqual(
                    rep.violations,
                    [],
                    f"OptimizedEngine failed {profile.value} seed={seed}: {rep.violations}",
                )

    def test_verifier_regression_seeds(self) -> None:
        for profile, seed in (
            (ChaosProfileName.RATE_LIMIT_429, 47556),
            (ChaosProfileName.BURST_100, 102989),
            (ChaosProfileName.URL_EXPIRY, 142584),
        ):
            rep = run_single_simulation(OptimizedEngine, profile, seed=seed)
            self.assertEqual(rep.failed_episodes, 0, f"{profile.value} seed={seed} had failures")
            self.assertEqual(rep.violations, [], f"{profile.value} seed={seed}: {rep.violations}")

    def test_saf_rename_failure_fallback(self) -> None:
        chaos = ChaosConfig(
            profile=ChaosProfileName.SAF_SLOW_RENAME,
            seed=77,
            saf_mode=True,
            saf_rename_ms=50.0,
            saf_rename_fail_prob=1.0,  # Force SAF rename failure on every episode
        )
        ep = EpisodeSpec(
            episode_id=1,
            anime_id=1,
            source_id=10,
            source_type=SourceType.DIRECT_RANGE,
            total_size_bytes=2 * 1024 * 1024,
            expected_checksum=12345678,
        )
        kernel = SimKernel(seed=77)
        net = NetworkEnvironment(kernel, chaos)
        storage = StorageEnvironment(kernel, chaos)
        tracker = InvariantTracker(max_ram_bytes=64 * 1024 * 1024, max_fds=256, max_connections=16)
        eng = OptimizedEngine(kernel, net, storage, tracker, chaos, [ep])
        eng.start()
        self.assertTrue(kernel.run())
        res = eng.collect_results()
        violations = tracker.evaluate_final({1: ep}, res, storage, net.peak_connections, False, kernel.now_ms, chaos=chaos)
        self.assertEqual(violations, [])
        self.assertEqual(res[1].final_state, DownloadState.DOWNLOADED)
        self.assertIsNotNone(res[1].committed_file)
        self.assertEqual(res[1].committed_file.checksum, 12345678)

    def test_current_engine_reproduces_real_bugs(self) -> None:
        r1 = run_single_simulation(CurrentEngine, ChaosProfileName.RANGE_IGNORE_200, seed=7961)
        self.assertFalse(r1.passed_invariants)
        self.assertGreater(r1.corrupt_commits, 0)

        r2 = run_single_simulation(CurrentEngine, ChaosProfileName.HLS_FMP4_AES_ROTATION, seed=15880)
        self.assertFalse(r2.passed_invariants)
        self.assertGreater(r2.corrupt_commits, 0)

        r3 = run_single_simulation(CurrentEngine, ChaosProfileName.URL_EXPIRY, seed=23799)
        self.assertGreater(r3.failed_episodes, 0)
        r3_opt = run_single_simulation(OptimizedEngine, ChaosProfileName.URL_EXPIRY, seed=23799)
        self.assertTrue(r3_opt.passed_invariants)
        self.assertEqual(r3_opt.completed_episodes, r3_opt.total_episodes)

        r6 = run_single_simulation(CurrentEngine, ChaosProfileName.DASH_COOKIES, seed=101)
        r6_opt = run_single_simulation(OptimizedEngine, ChaosProfileName.DASH_COOKIES, seed=101)
        self.assertGreater(r6.failed_episodes, 0)
        self.assertEqual(r6_opt.completed_episodes, r6_opt.total_episodes)


if __name__ == "__main__":
    unittest.main()
