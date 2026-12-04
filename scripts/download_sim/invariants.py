"""Strict invariant checker for AniZen download engine simulations."""

from __future__ import annotations

from typing import Dict, List

from .kernel import StorageEnvironment
from .models import (
    VALID_STATE_TRANSITIONS,
    ChaosConfig,
    ChaosProfileName,
    DownloadState,
    EpisodeResult,
    EpisodeSpec,
    InvariantViolation,
    SourceType,
    StateTransition,
)


class InvariantTracker:
    """Records live transitions/progress and evaluates all safety & liveness invariants."""

    def __init__(self, max_ram_bytes: int, max_fds: int, max_connections: int) -> None:
        self.max_ram_bytes = max_ram_bytes
        self.max_fds = max_fds
        self.max_connections = max_connections
        self.transitions: List[StateTransition] = []
        self.violations: List[InvariantViolation] = []
        self._last_state: Dict[int, DownloadState] = {}
        self._last_progress: Dict[int, int] = {}

    def record_transition(
        self,
        time_ms: int,
        episode_id: int,
        old_state: DownloadState,
        new_state: DownloadState,
        reason: str = "",
    ) -> None:
        self.transitions.append(StateTransition(time_ms, episode_id, old_state, new_state, reason))
        if old_state != new_state:
            allowed = VALID_STATE_TRANSITIONS.get(old_state, set())
            if new_state not in allowed:
                self.violations.append(
                    InvariantViolation(
                        code="INV_INVALID_STATE_TRANSITION",
                        message=f"Illegal transition {old_state.value} -> {new_state.value} ({reason})",
                        episode_id=episode_id,
                        time_ms=time_ms,
                    )
                )
        self._last_state[episode_id] = new_state

    def record_progress(self, time_ms: int, episode_id: int, downloaded_bytes: int, reset_ok: bool = False) -> None:
        prev = self._last_progress.get(episode_id, 0)
        if not reset_ok and downloaded_bytes < prev:
            self.violations.append(
                InvariantViolation(
                    code="INV_NON_MONOTONIC_PROGRESS",
                    message=f"Progress regressed from {prev} to {downloaded_bytes}",
                    episode_id=episode_id,
                    time_ms=time_ms,
                )
            )
        self._last_progress[episode_id] = downloaded_bytes

    def evaluate_final(
        self,
        specs: Dict[int, EpisodeSpec],
        results: Dict[int, EpisodeResult],
        storage: StorageEnvironment,
        peak_connections: int,
        deadlocked: bool,
        end_time_ms: int,
        chaos: ChaosConfig | None = None,
    ) -> List[InvariantViolation]:
        violations = list(self.violations)

        if deadlocked:
            violations.append(
                InvariantViolation(
                    code="INV_DEADLOCK_OR_INFINITE_SPIN",
                    message="Simulation hit max event limit or deadlocked with runnable tasks",
                    time_ms=end_time_ms,
                )
            )

        if storage.peak_ram_bytes > self.max_ram_bytes:
            violations.append(
                InvariantViolation(
                    code="INV_BOUNDED_RAM_EXCEEDED",
                    message=f"Peak RAM {storage.peak_ram_bytes} > limit {self.max_ram_bytes}",
                    time_ms=end_time_ms,
                )
            )

        if storage.peak_open_fds > self.max_fds:
            violations.append(
                InvariantViolation(
                    code="INV_BOUNDED_FDS_EXCEEDED",
                    message=f"Peak open FDs {storage.peak_open_fds} > limit {self.max_fds}",
                    time_ms=end_time_ms,
                )
            )

        if peak_connections > self.max_connections:
            violations.append(
                InvariantViolation(
                    code="INV_BOUNDED_CONNECTIONS_EXCEEDED",
                    message=f"Peak connections {peak_connections} > limit {self.max_connections}",
                    time_ms=end_time_ms,
                )
            )

        if storage.non_atomic_observations > 0:
            violations.append(
                InvariantViolation(
                    code="INV_NON_ATOMIC_VISIBILITY",
                    message=f"Observed {storage.non_atomic_observations} incomplete/invalid final file commits",
                    time_ms=end_time_ms,
                )
            )

        orphan_temps = storage.list_temp_files()
        if orphan_temps:
            violations.append(
                InvariantViolation(
                    code="INV_ORPHAN_TEMP_FILES",
                    message=f"{len(orphan_temps)} orphan .tmp/.part file(s) left after run",
                    time_ms=end_time_ms,
                )
            )

        for ep_id, spec in specs.items():
            res = results.get(ep_id)
            if res is None:
                violations.append(
                    InvariantViolation(
                        code="INV_LOST_EPISODE",
                        message=f"Episode {ep_id} missing from engine results",
                        episode_id=ep_id,
                        time_ms=end_time_ms,
                    )
                )
                continue

            if not res.cancelled and not res.deleted:
                if res.final_state not in (DownloadState.DOWNLOADED, DownloadState.ERROR):
                    violations.append(
                        InvariantViolation(
                            code="INV_LOST_OR_STUCK_EPISODE",
                            message=f"Active episode {ep_id} ended in non-terminal state {res.final_state.value}",
                            episode_id=ep_id,
                            time_ms=end_time_ms,
                        )
                    )
                elif res.final_state == DownloadState.ERROR and chaos is not None:
                    unrecoverable_disk = (
                        chaos.profile == ChaosProfileName.DISK_FULL
                        or chaos.disk_full_prob > 0.0
                    )
                    unrecoverable_torrent = (
                        spec.source_type == SourceType.TORRENT_BRIDGE and chaos.torrent_dead_swarm
                    )
                    unrecoverable_url = (not spec.refreshable_url and spec.url_ttl_ms is not None)
                    if not (unrecoverable_disk or unrecoverable_torrent or unrecoverable_url):
                        violations.append(
                            InvariantViolation(
                                code="INV_SPURIOUS_FAILURE",
                                message=f"Recoverable episode {ep_id} ({spec.source_type.value}) failed with ERROR ({res.error_reason})",
                                episode_id=ep_id,
                                time_ms=end_time_ms,
                            )
                        )

            if res.final_state == DownloadState.DOWNLOADED:
                f = res.committed_file
                if f is None or not f.complete or not f.valid_media:
                    violations.append(
                        InvariantViolation(
                            code="INV_CORRUPT_COMMIT",
                            message=f"Episode {ep_id} marked DOWNLOADED with invalid/incomplete file",
                            episode_id=ep_id,
                            time_ms=end_time_ms,
                        )
                    )
                elif spec.has_fmp4_init and not f.has_fmp4_moov:
                    violations.append(
                        InvariantViolation(
                            code="INV_CORRUPT_COMMIT",
                            message=f"Episode {ep_id} missing EXT-X-MAP fMP4 init/moov box",
                            episode_id=ep_id,
                            time_ms=end_time_ms,
                        )
                    )
                elif spec.has_explicit_iv_or_rotation and not f.decryption_valid:
                    violations.append(
                        InvariantViolation(
                            code="INV_CORRUPT_COMMIT",
                            message=f"Episode {ep_id} decrypted with wrong IV/key rotation",
                            episode_id=ep_id,
                            time_ms=end_time_ms,
                        )
                    )
                elif f.size_bytes != spec.total_size_bytes or f.checksum != spec.expected_checksum:
                    violations.append(
                        InvariantViolation(
                            code="INV_CHECKSUM_OR_SIZE_MISMATCH",
                            message=(
                                f"Episode {ep_id} committed {f.size_bytes}/{spec.total_size_bytes} bytes, "
                                f"checksum {f.checksum} != {spec.expected_checksum}"
                            ),
                            episode_id=ep_id,
                            time_ms=end_time_ms,
                        )
                    )
                elif spec.subtitle_count > 0 and f.subtitle_files < spec.subtitle_count:
                    violations.append(
                        InvariantViolation(
                            code="INV_MISSING_SUBTITLES",
                            message=f"Episode {ep_id} missing subtitles ({f.subtitle_files}/{spec.subtitle_count})",
                            episode_id=ep_id,
                            time_ms=end_time_ms,
                        )
                    )
                elif spec.has_separate_audio and not f.has_audio_muxed:
                    violations.append(
                        InvariantViolation(
                            code="INV_MISSING_SEPARATE_AUDIO",
                            message=f"Episode {ep_id} committed without muxed separate audio track",
                            episode_id=ep_id,
                            time_ms=end_time_ms,
                        )
                    )

        return violations
