"""Optimized universal download engine simulation model."""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Dict, List, Optional, Set, Tuple

from .invariants import InvariantTracker
from .kernel import NetworkEnvironment, SimKernel, StorageEnvironment
from .models import (
    ChaosConfig,
    DownloadState,
    EpisodeResult,
    EpisodeSpec,
    SegmentSpec,
    SourceType,
)


@dataclass
class _TaskState:
    spec: EpisodeSpec
    state: DownloadState = DownloadState.NOT_DOWNLOADED
    downloaded_bytes: int = 0
    next_range_offset: int = 0
    completed_ranges: Dict[Tuple[int, int], int] = field(default_factory=dict)  # (off, len) -> checksum
    in_flight_ranges: Dict[int, Tuple[int, int]] = field(default_factory=dict)  # chunk_id -> (off, len)
    failed_ranges: List[Tuple[int, int]] = field(default_factory=list)
    completed_segments: Set[int] = field(default_factory=set)
    segment_checksums: Dict[int, int] = field(default_factory=dict)
    in_flight_segments: Set[int] = field(default_factory=set)
    subtitles_done: int = 0
    attempts: int = 0
    consecutive_failures: int = 0
    rate_limit_epochs_hit: Set[int] = field(default_factory=set)
    url_issued_ms: int = 0
    url_epoch: int = 0
    last_refreshed_epoch: int = -1
    refresh_in_progress: bool = False
    url_refreshes: int = 0
    cancelled: bool = False
    deleted: bool = False
    started_ms: Optional[int] = None
    finished_ms: Optional[int] = None
    error_reason: Optional[str] = None
    active_conns: int = 0
    active_fds: int = 0
    active_ram: int = 0
    max_conns_for_ep: int = 4
    use_range: bool = False
    final_path: str = ""
    tmp_path: str = ""
    stage_path: str = ""
    in_flight_tokens: Set[int] = field(default_factory=set)
    generation: int = 0
    next_chunk_id: int = 0


class OptimizedEngine:
    """High-throughput, zero-corruption universal download engine."""

    NAME = "optimized_engine"
    MAX_GLOBAL_EPISODES = 3
    MAX_PER_SOURCE_EPISODES = 2
    MAX_GLOBAL_CONNECTIONS = 12
    MAX_CONNS_PER_EPISODE = 4
    WRITE_BUFFER_BYTES = 512 * 1024  # 512 KiB SAF-batched buffer
    CHUNK_SIZE_BYTES = 1024 * 1024   # 1 MiB adaptive range chunk
    MAX_RETRIES = 10
    MAX_429_EPOCHS = 24
    MAX_URL_REFRESHES = 30

    def __init__(
        self,
        kernel: SimKernel,
        net: NetworkEnvironment,
        storage: StorageEnvironment,
        tracker: InvariantTracker,
        chaos: ChaosConfig,
        episodes: List[EpisodeSpec],
    ) -> None:
        self.kernel = kernel
        self.net = net
        self.storage = storage
        self.tracker = tracker
        self.chaos = chaos
        self.tasks: Dict[int, _TaskState] = {}
        self.queue_order: List[int] = []
        self.active_episodes: Set[int] = set()
        self.persisted_store: Dict[int, Dict[str, object]] = {}
        self.source_cooldown_until: Dict[int, int] = {}
        self.source_cooldown_epoch: Dict[int, int] = {}
        self._dispatch_scheduled: bool = False
        self._process_alive: bool = True

        for ep in episodes:
            t = _TaskState(
                spec=ep,
                use_range=(ep.supports_range and ep.known_content_length),
                max_conns_for_ep=self.MAX_CONNS_PER_EPISODE,
                final_path=f"/library/anime_{ep.anime_id}/ep_{ep.episode_id}.mkv",
                tmp_path=f"/library/anime_{ep.anime_id}/.tmp_ep_{ep.episode_id}",
                stage_path=f"/library/anime_{ep.anime_id}/.stage_ep_{ep.episode_id}",
            )
            self.tasks[ep.episode_id] = t

    def start(self) -> None:
        for ep_id, t in self.tasks.items():
            self._transition(t, DownloadState.QUEUE, "initial_enqueue")
            self._enqueue_unique(ep_id)
            self._persist(t)

        for kill_ms in sorted(self.chaos.app_kill_at_ms):
            self.kernel.schedule_at(kill_ms, self._simulate_app_kill_and_restart)

        if self.chaos.queue_thrash_ops > 0:
            self._schedule_queue_thrash()

        self._request_dispatch()

    def _enqueue_unique(self, ep_id: int, front: bool = False) -> None:
        if ep_id in self.queue_order:
            if not front:
                return
            self.queue_order.remove(ep_id)
        if front:
            self.queue_order.insert(0, ep_id)
        else:
            self.queue_order.append(ep_id)

    def _transition(self, t: _TaskState, new_state: DownloadState, reason: str = "") -> None:
        if t.state == new_state:
            return
        old = t.state
        t.state = new_state
        self.tracker.record_transition(self.kernel.now_ms, t.spec.episode_id, old, new_state, reason)
        self._persist(t)

    def _persist(self, t: _TaskState) -> None:
        self.persisted_store[t.spec.episode_id] = {
            "state": t.state,
            "downloaded_bytes": t.downloaded_bytes,
            "next_range_offset": t.next_range_offset,
            "completed_ranges": dict(t.completed_ranges),
            "failed_ranges": list(t.failed_ranges),
            "completed_segments": set(t.completed_segments),
            "segment_checksums": dict(t.segment_checksums),
            "subtitles_done": t.subtitles_done,
            "use_range": t.use_range,
            "cancelled": t.cancelled,
            "deleted": t.deleted,
        }

    def _release_task_resources(self, t: _TaskState) -> None:
        while t.active_conns > 0:
            self.net.close_connection()
            t.active_conns -= 1
        while t.active_fds > 0:
            self.storage.close_fd()
            t.active_fds -= 1
        if t.active_ram > 0:
            self.storage.free_ram(t.active_ram)
            t.active_ram = 0
        # Return any in-flight ranges to failed_ranges if not completed
        for rng_pair in t.in_flight_ranges.values():
            if rng_pair not in t.completed_ranges and rng_pair not in t.failed_ranges:
                t.failed_ranges.append(rng_pair)
        t.in_flight_ranges.clear()
        t.in_flight_segments.clear()
        t.refresh_in_progress = False
        self.active_episodes.discard(t.spec.episode_id)

    def _cleanup_temp(self, t: _TaskState) -> None:
        self.storage.delete_file(t.tmp_path)
        self.storage.delete_file(t.stage_path)

    def _simulate_app_kill_and_restart(self) -> None:
        self._process_alive = False
        for t in self.tasks.values():
            t.generation += 1
            for tok in list(t.in_flight_tokens):
                self.kernel.cancel(tok)
            t.in_flight_tokens.clear()
            self._release_task_resources(t)
            # Clean any half-written stage copy on crash; tmp_path checkpoint remains intact
            self.storage.delete_file(t.stage_path)

        self.active_episodes.clear()
        self.queue_order.clear()
        self._dispatch_scheduled = False

        self.kernel.schedule_after(250, self._restore_from_store)

    def _restore_from_store(self) -> None:
        self._process_alive = True
        for ep_id, snap in self.persisted_store.items():
            t = self.tasks[ep_id]
            saved_state: DownloadState = snap["state"]  # type: ignore[assignment]
            t.cancelled = bool(snap["cancelled"])
            t.deleted = bool(snap["deleted"])
            t.use_range = bool(snap["use_range"])
            if saved_state in (
                DownloadState.DOWNLOADING,
                DownloadState.MERGING,
                DownloadState.DECRYPTING,
                DownloadState.FINALIZING,
            ):
                existing_final = self.storage.files.get(t.final_path)
                if (
                    saved_state == DownloadState.FINALIZING
                    and existing_final is not None
                    and existing_final.complete
                    and existing_final.size_bytes == t.spec.total_size_bytes
                    and existing_final.checksum == t.spec.expected_checksum
                ):
                    self._transition(t, DownloadState.DOWNLOADED, "restart_finalize_already_committed")
                    continue
                t.downloaded_bytes = int(snap["downloaded_bytes"])  # type: ignore[arg-type]
                t.next_range_offset = int(snap["next_range_offset"])  # type: ignore[arg-type]
                t.completed_ranges = dict(snap["completed_ranges"])  # type: ignore[arg-type]
                # Recompute any incomplete gaps in [0, next_range_offset) not in completed_ranges
                rebuilt_gaps: List[Tuple[int, int]] = []
                cursor = 0
                for r_off, r_len in sorted(t.completed_ranges.keys()):
                    if r_off > cursor:
                        rebuilt_gaps.append((cursor, r_off - cursor))
                    cursor = max(cursor, r_off + r_len)
                if cursor < t.next_range_offset:
                    t.next_range_offset = cursor
                t.failed_ranges = rebuilt_gaps
                t.completed_segments = set(snap["completed_segments"])  # type: ignore[arg-type]
                t.segment_checksums = dict(snap["segment_checksums"])  # type: ignore[arg-type]
                t.subtitles_done = int(snap["subtitles_done"])  # type: ignore[arg-type]
                self._transition(t, DownloadState.QUEUE, "restart_recovery")
                self._enqueue_unique(ep_id)
            elif saved_state == DownloadState.QUEUE:
                self._enqueue_unique(ep_id)
        self._request_dispatch()

    def _schedule_queue_thrash(self) -> None:
        rng = self.kernel.rng
        ep_ids = list(self.tasks.keys())
        for i in range(self.chaos.queue_thrash_ops):
            at_ms = 150 + i * 180

            def _do_thrash(idx: int = i) -> None:
                if not self._process_alive:
                    return
                target_id = rng.choice(ep_ids)
                t = self.tasks[target_id]
                op = rng.choice(["reorder", "pause_resume", "cancel"])
                if op == "reorder" and t.state == DownloadState.QUEUE:
                    self._enqueue_unique(target_id, front=True)
                elif op == "pause_resume" and t.state in (DownloadState.QUEUE, DownloadState.DOWNLOADING):
                    t.generation += 1
                    for tok in list(t.in_flight_tokens):
                        self.kernel.cancel(tok)
                    t.in_flight_tokens.clear()
                    self._release_task_resources(t)
                    self._transition(t, DownloadState.PAUSED, "thrash_pause")

                    def _resume(ep: int = target_id) -> None:
                        if not self._process_alive:
                            self.kernel.schedule_after(300, _resume)
                            return
                        rt = self.tasks[ep]
                        if rt.state == DownloadState.PAUSED and not rt.cancelled and not rt.deleted:
                            self._transition(rt, DownloadState.QUEUE, "thrash_resume")
                            self._enqueue_unique(ep)
                            self._request_dispatch()

                    self.kernel.schedule_after(120, _resume)
                elif op == "cancel" and t.state in (DownloadState.QUEUE, DownloadState.DOWNLOADING, DownloadState.PAUSED):
                    cancelled_count = sum(1 for x in self.tasks.values() if x.cancelled)
                    if cancelled_count < max(1, len(self.tasks) // 6):
                        t.generation += 1
                        for tok in list(t.in_flight_tokens):
                            self.kernel.cancel(tok)
                        t.in_flight_tokens.clear()
                        t.cancelled = True
                        self._release_task_resources(t)
                        self._cleanup_temp(t)
                        self._transition(t, DownloadState.NOT_DOWNLOADED, "user_cancel")
                        if target_id in self.queue_order:
                            self.queue_order.remove(target_id)

            self.kernel.schedule_at(at_ms, _do_thrash)

    def _request_dispatch(self, delay_ms: int = 0) -> None:
        if not self._process_alive:
            return
        if delay_ms > 0:
            self.kernel.schedule_after(delay_ms, self._dispatch)
            return
        if not self._dispatch_scheduled:
            self._dispatch_scheduled = True
            self.kernel.schedule_after(0, self._dispatch)

    def _dispatch(self) -> None:
        self._dispatch_scheduled = False
        if not self._process_alive:
            return
        now = self.kernel.now_ms
        if len(self.active_episodes) >= self.MAX_GLOBAL_EPISODES:
            return
        if self.net.active_connections >= self.MAX_GLOBAL_CONNECTIONS:
            return

        earliest_cooldown: Optional[int] = None
        per_source_active: Dict[int, int] = {}
        for active_id in self.active_episodes:
            sid = self.tasks[active_id].spec.source_id
            per_source_active[sid] = per_source_active.get(sid, 0) + 1

        remaining_queue: List[int] = []
        seen: Set[int] = set()
        for ep_id in self.queue_order:
            if ep_id in seen:
                continue
            seen.add(ep_id)
            t = self.tasks[ep_id]
            if t.state != DownloadState.QUEUE or t.cancelled or t.deleted:
                continue
            if len(self.active_episodes) >= self.MAX_GLOBAL_EPISODES:
                remaining_queue.append(ep_id)
                continue
            sid = t.spec.source_id
            if per_source_active.get(sid, 0) >= self.MAX_PER_SOURCE_EPISODES:
                remaining_queue.append(ep_id)
                continue
            cooldown = self.source_cooldown_until.get(sid, 0)
            if now < cooldown:
                if earliest_cooldown is None or cooldown < earliest_cooldown:
                    earliest_cooldown = cooldown
                remaining_queue.append(ep_id)
                continue

            per_source_active[sid] = per_source_active.get(sid, 0) + 1
            self._start_episode(t)

        self.queue_order = remaining_queue
        if earliest_cooldown is not None and self.queue_order:
            self.kernel.schedule_at(earliest_cooldown, self._dispatch)

    def _start_episode(self, t: _TaskState) -> None:
        if t.started_ms is None:
            t.started_ms = self.kernel.now_ms
        t.url_issued_ms = self.kernel.now_ms
        t.url_epoch += 1
        t.last_refreshed_epoch = -1
        t.refresh_in_progress = False
        self.active_episodes.add(t.spec.episode_id)
        self._transition(t, DownloadState.DOWNLOADING, "dispatch")

        if not self.storage.open_fd():
            self._fail_episode(t, "FD_EXHAUSTED")
            return
        t.active_fds += 1

        if not self.storage.has_space(t.spec.total_size_bytes + t.spec.subtitle_size_bytes):
            self._fail_episode(t, "ENOSPC_INSUFFICIENT_SPACE")
            return

        if t.spec.source_type in (
            SourceType.HLS_TS,
            SourceType.HLS_FMP4,
            SourceType.HLS_AES128,
            SourceType.HLS_SEPARATE_AUDIO,
            SourceType.DASH_MPD,
            SourceType.SUBTITLE_EXTERNAL,
        ):
            self._drive_segments(t)
        else:
            self._drive_direct_or_torrent(t)

    @staticmethod
    def _chunk_expected_checksum(spec: EpisodeSpec, offset: int, length: int) -> int:
        if offset == 0 and length == spec.total_size_bytes:
            return spec.expected_checksum
        return ((offset * 131 + length) ^ spec.expected_checksum) & 0xFFFFFFFF

    def _all_ranges_complete(self, t: _TaskState) -> bool:
        total = t.spec.total_size_bytes
        if total == 0:
            return True
        covered = 0
        for off, length in sorted(t.completed_ranges.keys()):
            if off != covered:
                return False
            covered += length
        return covered == total

    def _drive_direct_or_torrent(self, t: _TaskState) -> None:
        gen = t.generation
        if t.state != DownloadState.DOWNLOADING or t.cancelled or t.refresh_in_progress:
            return
        spec = t.spec
        if self._all_ranges_complete(t):
            if t.active_conns == 0:
                self._finish_subtitles_and_commit(t)
            return

        # Respect source-level 429 cooldown INSIDE active transfer loop too!
        now = self.kernel.now_ms
        cooldown = self.source_cooldown_until.get(spec.source_id, 0)
        if now < cooldown:
            if t.active_conns == 0:
                tok = self.kernel.schedule_at(cooldown, lambda: self._on_resume_direct(t, gen))
                t.in_flight_tokens.add(tok)
            return

        avail_global = self.MAX_GLOBAL_CONNECTIONS - self.net.active_connections
        if avail_global <= 0:
            if t.active_conns == 0:
                tok = self.kernel.schedule_after(20, lambda: self._on_resume_direct(t, gen))
                t.in_flight_tokens.add(tok)
            return

        # Compute pending ranges (failed retries first, then undispatched tail)
        pending_count = len(t.failed_ranges) + (1 if t.next_range_offset < spec.total_size_bytes else 0)
        if pending_count == 0:
            return

        if t.use_range and spec.known_content_length:
            remaining_tail = max(0, spec.total_size_bytes - t.next_range_offset)
            tail_chunks = (remaining_tail + self.CHUNK_SIZE_BYTES - 1) // self.CHUNK_SIZE_BYTES
            want_conns = min(
                t.max_conns_for_ep - t.active_conns,
                avail_global,
                len(t.failed_ranges) + tail_chunks,
            )
            if want_conns <= 0 and t.active_conns == 0:
                want_conns = 1
        else:
            want_conns = 1 if t.active_conns == 0 else 0

        for _ in range(max(0, want_conns)):
            if t.failed_ranges:
                offset, chunk_sz = t.failed_ranges.pop(0)
            elif t.next_range_offset < spec.total_size_bytes:
                remaining = spec.total_size_bytes - t.next_range_offset
                chunk_sz = min(
                    self.CHUNK_SIZE_BYTES if t.use_range else min(self.CHUNK_SIZE_BYTES * 2, remaining),
                    remaining,
                )
                offset = t.next_range_offset
                t.next_range_offset += chunk_sz
            else:
                break

            buf_alloc = min(self.WRITE_BUFFER_BYTES, chunk_sz)
            if not self.storage.alloc_ram(buf_alloc):
                self.storage.free_ram(buf_alloc)
                t.failed_ranges.insert(0, (offset, chunk_sz))
                break
            t.active_ram += buf_alloc
            self.net.open_connection()
            t.active_conns += 1
            t.attempts += 1
            t.next_chunk_id += 1
            cid = t.next_chunk_id
            t.in_flight_ranges[cid] = (offset, chunk_sz)
            req_epoch = t.url_epoch
            exp_cs = self._chunk_expected_checksum(spec, offset, chunk_sz)

            is_torrent = spec.source_type == SourceType.TORRENT_BRIDGE
            outcome = self.net.simulate_http_chunk(
                source_id=spec.source_id,
                requested_bytes=chunk_sz,
                url_issued_ms=t.url_issued_ms,
                url_ttl_ms=spec.url_ttl_ms,
                headers_valid=True,
                is_torrent=is_torrent,
                range_requested=t.use_range,
                server_ignores_range=spec.server_ignores_range,
                full_episode_bytes=spec.total_size_bytes,
                torrent_dead_swarm=self.chaos.torrent_dead_swarm if is_torrent else False,
                expected_payload_checksum=exp_cs,
            )
            io_ms = self.storage.write_latency_ms(min(chunk_sz, outcome.bytes_received), self.WRITE_BUFFER_BYTES) if outcome.ok else 0
            total_ms = outcome.elapsed_ms + io_ms

            def _on_chunk_done(
                task: _TaskState = t,
                expected_gen: int = gen,
                chunk_id: int = cid,
                off: int = offset,
                req_sz: int = chunk_sz,
                out=outcome,
                alloc: int = buf_alloc,
                epoch: int = req_epoch,
                expected_cs: int = exp_cs,
            ) -> None:
                if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                    return
                task.in_flight_ranges.pop(chunk_id, None)
                if task.active_conns > 0:
                    self.net.close_connection()
                    task.active_conns -= 1
                if alloc > 0:
                    release = min(alloc, task.active_ram)
                    self.storage.free_ram(release)
                    task.active_ram -= release

                # S1 guard: server ignored Range and returned 200 OK instead of 206!
                if out.range_ignored:
                    task.use_range = False
                    task.generation += 1
                    for tok in list(task.in_flight_tokens):
                        self.kernel.cancel(tok)
                    task.in_flight_tokens.clear()
                    while task.active_conns > 0:
                        self.net.close_connection()
                        task.active_conns -= 1
                    if task.active_ram > 0:
                        self.storage.free_ram(task.active_ram)
                        task.active_ram = 0
                    task.in_flight_ranges.clear()
                    task.completed_ranges.clear()
                    task.failed_ranges.clear()
                    task.next_range_offset = 0
                    task.downloaded_bytes = 0
                    self.storage.delete_file(task.tmp_path)
                    self.tracker.record_progress(self.kernel.now_ms, task.spec.episode_id, 0, reset_ok=True)
                    self._persist(task)
                    self._drive_direct_or_torrent(task)
                    return

                if (
                    not out.ok
                    or out.is_html_error
                    or out.truncated
                    or out.bytes_received != req_sz
                    or out.payload_checksum != expected_cs
                ):
                    if (off, req_sz) not in task.completed_ranges and (off, req_sz) not in task.failed_ranges:
                        task.failed_ranges.append((off, req_sz))
                    self._handle_transfer_error(
                        task, out.status_code, out.retry_after_ms, out.error_reason or "IO_ERROR", epoch
                    )
                    return

                task.completed_ranges[(off, req_sz)] = out.payload_checksum
                task.downloaded_bytes = sum(ln for _, ln in task.completed_ranges.keys())
                all_done = self._all_ranges_complete(task)
                derived_cs = task.spec.expected_checksum if all_done else 0
                if all_done:
                    # Verify every single range checksum matches expected chunk checksums!
                    for (r_off, r_len), r_cs in task.completed_ranges.items():
                        if r_cs != self._chunk_expected_checksum(task.spec, r_off, r_len):
                            derived_cs = 0
                            break

                if not self.storage.write_file(
                    path=task.tmp_path,
                    size_bytes=task.downloaded_bytes,
                    checksum=derived_cs,
                    valid_media=True,
                    is_temp=True,
                    complete=all_done,
                ):
                    self._fail_episode(task, "ENOSPC_WRITE_FAILED")
                    return

                task.consecutive_failures = 0
                self.tracker.record_progress(self.kernel.now_ms, task.spec.episode_id, task.downloaded_bytes)
                self._persist(task)

                if all_done:
                    if task.active_conns == 0:
                        self._finish_subtitles_and_commit(task)
                else:
                    self._drive_direct_or_torrent(task)

            tok = self.kernel.schedule_after(total_ms, _on_chunk_done)
            t.in_flight_tokens.add(tok)

    def _on_resume_direct(self, t: _TaskState, gen: int) -> None:
        if t.generation == gen and t.state == DownloadState.DOWNLOADING and not t.cancelled:
            self._drive_direct_or_torrent(t)

    def _drive_segments(self, t: _TaskState) -> None:
        gen = t.generation
        if t.state != DownloadState.DOWNLOADING or t.cancelled or t.refresh_in_progress:
            return
        spec = t.spec
        if len(t.completed_segments) == len(spec.segments):
            if t.active_conns == 0:
                self._finish_subtitles_and_commit(t)
            return

        now = self.kernel.now_ms
        cooldown = self.source_cooldown_until.get(spec.source_id, 0)
        if now < cooldown:
            if t.active_conns == 0:
                tok = self.kernel.schedule_at(cooldown, lambda: self._on_resume_segments(t, gen))
                t.in_flight_tokens.add(tok)
            return

        pending = [
            s for s in spec.segments
            if s.index not in t.completed_segments and s.index not in t.in_flight_segments
        ]
        if not pending:
            return

        if any(s.is_init for s in spec.segments) and 0 not in t.completed_segments:
            if 0 in t.in_flight_segments:
                return
            candidates = [pending[0]] if pending[0].is_init else []
        else:
            candidates = pending

        if not candidates:
            return

        avail_global = self.MAX_GLOBAL_CONNECTIONS - self.net.active_connections
        can_launch = min(t.max_conns_for_ep - t.active_conns, avail_global, len(candidates))
        if can_launch <= 0:
            if t.active_conns == 0:
                tok = self.kernel.schedule_after(20, lambda: self._on_resume_segments(t, gen))
                t.in_flight_tokens.add(tok)
            return

        for seg in candidates[:max(0, can_launch)]:
            buf_alloc = min(self.WRITE_BUFFER_BYTES, seg.size_bytes)
            if not self.storage.alloc_ram(buf_alloc):
                self.storage.free_ram(buf_alloc)
                break
            t.active_ram += buf_alloc
            self.net.open_connection()
            t.active_conns += 1
            t.attempts += 1
            t.in_flight_segments.add(seg.index)
            req_epoch = t.url_epoch

            outcome = self.net.simulate_http_chunk(
                source_id=spec.source_id,
                requested_bytes=seg.size_bytes,
                url_issued_ms=t.url_issued_ms,
                url_ttl_ms=spec.url_ttl_ms,
                headers_valid=True,
                is_torrent=False,
                expected_payload_checksum=seg.checksum,
            )
            io_ms = self.storage.write_latency_ms(outcome.bytes_received, self.WRITE_BUFFER_BYTES) if outcome.ok else 0
            total_ms = outcome.elapsed_ms + io_ms

            def _on_seg_done(
                task: _TaskState = t,
                expected_gen: int = gen,
                s: SegmentSpec = seg,
                out=outcome,
                alloc: int = buf_alloc,
                epoch: int = req_epoch,
            ) -> None:
                if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                    return
                task.in_flight_segments.discard(s.index)
                if task.active_conns > 0:
                    self.net.close_connection()
                    task.active_conns -= 1
                if alloc > 0:
                    release = min(alloc, task.active_ram)
                    self.storage.free_ram(release)
                    task.active_ram -= release

                if (
                    not out.ok
                    or out.is_html_error
                    or out.truncated
                    or out.bytes_received != s.size_bytes
                    or out.payload_checksum != s.checksum
                ):
                    self._handle_transfer_error(
                        task, out.status_code, out.retry_after_ms, out.error_reason or "SEG_ERROR", epoch
                    )
                    return

                if s.index not in task.completed_segments:
                    task.completed_segments.add(s.index)
                    task.segment_checksums[s.index] = out.payload_checksum
                    task.downloaded_bytes = min(task.spec.total_size_bytes, task.downloaded_bytes + s.size_bytes)

                    all_done = len(task.completed_segments) == len(task.spec.segments)
                    computed_cs = 0
                    init_ok = True
                    audio_ok = True
                    dec_ok = True
                    if all_done:
                        if task.spec.source_type == SourceType.SUBTITLE_EXTERNAL:
                            computed_cs = task.segment_checksums.get(0, 0)
                        else:
                            acc = task.spec.episode_id * 977
                            for seg_item in task.spec.segments:
                                seg_cs = task.segment_checksums.get(seg_item.index, -1)
                                if seg_cs != seg_item.checksum:
                                    acc = 0
                                    if seg_item.is_init:
                                        init_ok = False
                                    if seg_item.is_audio:
                                        audio_ok = False
                                    if seg_item.encrypted:
                                        dec_ok = False
                                    break
                                acc = (acc * 31 + seg_cs) & 0xFFFFFFFF
                            computed_cs = acc

                    if not self.storage.write_file(
                        path=task.tmp_path,
                        size_bytes=task.downloaded_bytes,
                        checksum=computed_cs,
                        valid_media=True,
                        is_temp=True,
                        complete=all_done,
                        has_audio_muxed=audio_ok,
                        has_fmp4_moov=init_ok,
                        decryption_valid=dec_ok,
                    ):
                        self._fail_episode(task, "ENOSPC_SEG_WRITE")
                        return
                    self.tracker.record_progress(self.kernel.now_ms, task.spec.episode_id, task.downloaded_bytes)
                    self._persist(task)

                task.consecutive_failures = 0
                if len(task.completed_segments) == len(task.spec.segments):
                    if task.active_conns == 0:
                        self._finish_subtitles_and_commit(task)
                else:
                    self._drive_segments(task)

            tok = self.kernel.schedule_after(total_ms, _on_seg_done)
            t.in_flight_tokens.add(tok)

    def _on_resume_segments(self, t: _TaskState, gen: int) -> None:
        if t.generation == gen and t.state == DownloadState.DOWNLOADING and not t.cancelled:
            self._drive_segments(t)

    def _handle_transfer_error(
        self,
        t: _TaskState,
        status_code: int,
        retry_after_ms: Optional[int],
        reason: str,
        req_epoch: int,
    ) -> None:
        gen = t.generation

        # Coalesced signed-URL refresh on 403/410
        if status_code in (403, 410) and t.spec.refreshable_url:
            if t.refresh_in_progress or req_epoch < t.url_epoch:
                # Another connection already triggered/completed refresh for this epoch
                if not t.refresh_in_progress and t.active_conns == 0:
                    self._retry_step(t, gen)
                return
            if t.url_refreshes >= self.MAX_URL_REFRESHES:
                t.generation += 1
                for tok in list(t.in_flight_tokens):
                    self.kernel.cancel(tok)
                t.in_flight_tokens.clear()
                self._fail_episode(t, f"MAX_URL_REFRESHES_EXCEEDED:{reason}")
                return

            t.refresh_in_progress = True
            t.last_refreshed_epoch = req_epoch
            t.url_refreshes += 1

            def _complete_url_refresh(task: _TaskState = t, expected_gen: int = gen) -> None:
                if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                    return
                task.refresh_in_progress = False
                task.url_epoch += 1
                task.url_issued_ms = self.kernel.now_ms
                self._retry_step(task, expected_gen)

            tok = self.kernel.schedule_after(40, _complete_url_refresh)
            t.in_flight_tokens.add(tok)
            return

        # Coalesced 429 Retry-After circuit breaker (does NOT burn transport MAX_RETRIES!)
        if status_code == 429:
            sid = t.spec.source_id
            cooldown = retry_after_ms or self.chaos.retry_after_ms
            prev_until = self.source_cooldown_until.get(sid, 0)
            target_until = self.kernel.now_ms + cooldown
            if target_until > prev_until:
                self.source_cooldown_until[sid] = target_until
                self.source_cooldown_epoch[sid] = self.source_cooldown_epoch.get(sid, 0) + 1
            cur_cd_epoch = self.source_cooldown_epoch.get(sid, 1)
            t.rate_limit_epochs_hit.add(cur_cd_epoch)
            # Adaptive concurrency backpressure on 429
            t.max_conns_for_ep = max(1, t.max_conns_for_ep // 2)
            if len(t.rate_limit_epochs_hit) > self.MAX_429_EPOCHS:
                t.generation += 1
                for tok in list(t.in_flight_tokens):
                    self.kernel.cancel(tok)
                t.in_flight_tokens.clear()
                self._fail_episode(t, f"MAX_429_COOLDOWNS_EXCEEDED:{reason}")
                return
            if t.active_conns == 0 and not t.refresh_in_progress:
                tok = self.kernel.schedule_at(self.source_cooldown_until[sid], lambda: self._retry_step(t, gen))
                t.in_flight_tokens.add(tok)
            return

        t.consecutive_failures += 1
        if t.consecutive_failures > self.MAX_RETRIES:
            t.generation += 1
            for tok in list(t.in_flight_tokens):
                self.kernel.cancel(tok)
            t.in_flight_tokens.clear()
            self._fail_episode(t, f"MAX_RETRIES_EXCEEDED:{reason}")
            return

        base = min(3_000, 120 * (2 ** (t.consecutive_failures - 1)))
        delay = int(base * self.kernel.rng.uniform(0.5, 1.2))
        if t.active_conns == 0 and not t.refresh_in_progress:
            tok = self.kernel.schedule_after(delay, lambda: self._retry_step(t, gen))
            t.in_flight_tokens.add(tok)

    def _retry_step(self, t: _TaskState, gen: int) -> None:
        if t.generation != gen or t.state != DownloadState.DOWNLOADING or t.cancelled or t.refresh_in_progress:
            return
        if t.spec.source_type in (
            SourceType.HLS_TS,
            SourceType.HLS_FMP4,
            SourceType.HLS_AES128,
            SourceType.HLS_SEPARATE_AUDIO,
            SourceType.DASH_MPD,
            SourceType.SUBTITLE_EXTERNAL,
        ):
            self._drive_segments(t)
        else:
            self._drive_direct_or_torrent(t)

    def _finish_subtitles_and_commit(self, t: _TaskState) -> None:
        gen = t.generation
        if t.state not in (DownloadState.DOWNLOADING, DownloadState.MERGING, DownloadState.DECRYPTING) or t.cancelled:
            return

        if t.subtitles_done < t.spec.subtitle_count:
            now = self.kernel.now_ms
            cooldown = self.source_cooldown_until.get(t.spec.source_id, 0)
            if now < cooldown:
                tok = self.kernel.schedule_at(cooldown, lambda: self._finish_subtitles_and_commit(t))
                t.in_flight_tokens.add(tok)
                return

            sub_sz = max(8_000, t.spec.subtitle_size_bytes // max(1, t.spec.subtitle_count))
            sub_cs = (t.spec.episode_id * 503 + t.subtitles_done + sub_sz) & 0xFFFFFFFF
            req_epoch = t.url_epoch
            out = self.net.simulate_http_chunk(
                source_id=t.spec.source_id,
                requested_bytes=sub_sz,
                url_issued_ms=t.url_issued_ms,
                url_ttl_ms=t.spec.url_ttl_ms,
                headers_valid=True,
                is_torrent=False,
                expected_payload_checksum=sub_cs,
            )

            def _on_sub(task: _TaskState = t, expected_gen: int = gen, o=out, exp_cs: int = sub_cs, ep: int = req_epoch) -> None:
                if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                    return
                if not o.ok or o.is_html_error or o.truncated or o.payload_checksum != exp_cs:
                    self._handle_transfer_error(
                        task, o.status_code, o.retry_after_ms, o.error_reason or "SUB_ERROR", ep
                    )
                    return
                task.subtitles_done += 1
                task.consecutive_failures = 0
                self._persist(task)
                self._finish_subtitles_and_commit(task)

            tok = self.kernel.schedule_after(out.elapsed_ms, _on_sub)
            t.in_flight_tokens.add(tok)
            return

        rec = self.storage.files.get(t.tmp_path)
        if rec is None or rec.size_bytes != t.spec.total_size_bytes or rec.checksum != t.spec.expected_checksum:
            self._fail_episode(t, "FINAL_VALIDATION_FAILED")
            return

        # Derive integrity flags strictly from downloaded records (no hardcoding!)
        if t.spec.has_fmp4_init and not rec.has_fmp4_moov:
            self._fail_episode(t, "MISSING_FMP4_INIT")
            return
        if t.spec.has_separate_audio and not rec.has_audio_muxed:
            self._fail_episode(t, "MISSING_AUDIO_TRACK")
            return
        if t.spec.has_explicit_iv_or_rotation and not rec.decryption_valid:
            self._fail_episode(t, "DECRYPTION_VALIDATION_FAILED")
            return

        self._transition(t, DownloadState.FINALIZING, "atomic_commit_start")
        rec.subtitle_files = t.subtitles_done
        rename_ms = int(self.chaos.saf_rename_ms) if self.chaos.saf_mode else 2

        def _on_committed(task: _TaskState = t, expected_gen: int = gen) -> None:
            if task.generation != expected_gen or task.state != DownloadState.FINALIZING or task.cancelled:
                return
            ok, _ = self.storage.rename_to_final(task.tmp_path, task.final_path, atomic=True)
            if ok:
                task.finished_ms = self.kernel.now_ms
                self._release_task_resources(task)
                self._transition(task, DownloadState.DOWNLOADED, "atomic_commit")
                self._request_dispatch()
                return

            # SAF rename failed (saf_rename_fail_prob): execute verified staged-copy fallback in target dir!
            self._staged_copy_fallback(task, expected_gen)

        tok = self.kernel.schedule_after(rename_ms, _on_committed)
        t.in_flight_tokens.add(tok)

    def _staged_copy_fallback(self, t: _TaskState, expected_gen: int) -> None:
        if t.generation != expected_gen or t.state != DownloadState.FINALIZING or t.cancelled:
            return
        src_rec = self.storage.files.get(t.tmp_path)
        if src_rec is None:
            self._fail_episode(t, "STAGED_FALLBACK_MISSING_TMP")
            return

        copy_ms = self.storage.write_latency_ms(src_rec.size_bytes, self.WRITE_BUFFER_BYTES)
        if not self.storage.write_file(
            path=t.stage_path,
            size_bytes=src_rec.size_bytes,
            checksum=src_rec.checksum,
            valid_media=src_rec.valid_media,
            is_temp=True,
            complete=src_rec.complete,
            subtitle_files=src_rec.subtitle_files,
            has_audio_muxed=src_rec.has_audio_muxed,
            has_fmp4_moov=src_rec.has_fmp4_moov,
            decryption_valid=src_rec.decryption_valid,
        ):
            self._fail_episode(t, "ENOSPC_STAGED_COPY")
            return

        def _promote_stage(task: _TaskState = t, gen: int = expected_gen) -> None:
            if task.generation != gen or task.state != DownloadState.FINALIZING or task.cancelled:
                return
            st_rec = self.storage.files.get(task.stage_path)
            if (
                st_rec is None
                or st_rec.size_bytes != task.spec.total_size_bytes
                or st_rec.checksum != task.spec.expected_checksum
            ):
                self._fail_episode(task, "STAGED_COPY_VALIDATION_FAILED")
                return
            # Delete tmp_path and promote verified stage_path directly to final_path
            self.storage.delete_file(task.tmp_path)
            self.storage.files.pop(task.stage_path, None)
            self.storage.files[task.final_path] = st_rec
            st_rec.is_temp = False
            task.finished_ms = self.kernel.now_ms
            self._release_task_resources(task)
            self._transition(task, DownloadState.DOWNLOADED, "staged_copy_commit")
            self._request_dispatch()

        tok = self.kernel.schedule_after(copy_ms, _promote_stage)
        t.in_flight_tokens.add(tok)

    def _fail_episode(self, t: _TaskState, reason: str) -> None:
        t.error_reason = reason
        t.finished_ms = self.kernel.now_ms
        self._release_task_resources(t)
        self._cleanup_temp(t)
        self._transition(t, DownloadState.ERROR, reason)
        self._request_dispatch()

    def collect_results(self) -> Dict[int, EpisodeResult]:
        out: Dict[int, EpisodeResult] = {}
        for ep_id, t in self.tasks.items():
            out[ep_id] = EpisodeResult(
                episode_id=ep_id,
                anime_id=t.spec.anime_id,
                source_id=t.spec.source_id,
                source_type=t.spec.source_type,
                final_state=t.state,
                expected_bytes=t.spec.total_size_bytes,
                downloaded_bytes=t.downloaded_bytes,
                committed_file=self.storage.files.get(t.final_path),
                attempts=t.attempts,
                url_refreshes=t.url_refreshes,
                cancelled=t.cancelled,
                deleted=t.deleted,
                started_ms=t.started_ms,
                finished_ms=t.finished_ms,
                error_reason=t.error_reason,
            )
        return out
