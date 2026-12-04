"""Faithful 1:1 behavioral model of AniZen's current download engine.

Models exact behaviors & bugs documented by @engine-auditor (#7), @source-spec (#6),
and @verifier (#8) against Downloader.kt, DownloadStore.kt, DownloadJob.kt,
DownloadValidation.kt, Download.kt, SubtitleDownloader.kt, and TorrentServerUtils.kt.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Dict, List, Optional, Set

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
class _CurrentTask:
    spec: EpisodeSpec
    state: DownloadState = DownloadState.NOT_DOWNLOADED
    downloaded_bytes: int = 0
    written_part_bytes: int = 0
    completed_segments: Set[int] = field(default_factory=set)
    subtitles_done: int = 0
    attempts: int = 0
    url_issued_ms: int = 0
    url_refreshes: int = 0
    cancelled: bool = False
    deleted: bool = False
    started_ms: Optional[int] = None
    finished_ms: Optional[int] = None
    error_reason: Optional[str] = None
    active_conns: int = 0
    active_fds: int = 0
    active_ram: int = 0
    corrupted_payload: bool = False
    fmp4_moov_intact: bool = True
    decryption_ok: bool = True
    audio_muxed: bool = True
    final_path: str = ""
    sandbox_prefix: str = ""
    tmp_path: str = ""
    in_flight_tokens: Set[int] = field(default_factory=set)
    generation: int = 0
    torrent_mutated_to_http: bool = False
    part_retry_counts: Dict[int, int] = field(default_factory=dict)
    parts_finished: Set[int] = field(default_factory=set)
    next_dispatch_part: int = 0
    in_flight_parts: Set[int] = field(default_factory=set)


class CurrentEngine:
    """Faithful model of AniZen's current download engine (Downloader.kt + companions)."""

    NAME = "current_engine"
    WRITE_BUFFER_BYTES = 256 * 1024  # BufferPool 256 KB
    COPY_UNIFILE_RAM_BYTES = 8 * 1024 * 1024  # copyUniFile allocates 8 MiB per finalization
    MAX_RETRY_ATTEMPTS = 5  # retry(times=5)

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
        self.tasks: Dict[int, _CurrentTask] = {}
        self.queue_order: List[int] = []
        self.active_episodes: Set[int] = set()
        # DownloadStore only persists (animeId, episodeId, order, totalSegments, downloadedSegments, segmentProgress)
        # Dropping video, engineType, totalSize, partProgress, interruptedState (#7 Bug #11)
        self.persisted_store: Dict[int, Dict[str, object]] = {}
        self._store_order_counter: int = 0
        self._loop_scheduled: bool = False
        self._is_running: bool = False

        # Downloader.kt:173-174
        self.max_per_source = max(1, min(4, chaos.configured_threads_pref // 2 or 2))
        self.max_global = max(4, min(16, self.max_per_source * 4))

        for ep in episodes:
            t = _CurrentTask(
                spec=ep,
                final_path=f"/library/anime_{ep.anime_id}/ep_{ep.episode_id}.mkv",
                sandbox_prefix=f"/sandbox/ep_{ep.episode_id}",
                tmp_path=f"/sandbox/ep_{ep.episode_id}/ep.tmp",
            )
            self.tasks[ep.episode_id] = t

    def start(self) -> None:
        for ep_id, t in self.tasks.items():
            self._transition(t, DownloadState.QUEUE, "initial_enqueue")
            self.queue_order.append(ep_id)
            self._persist(t)

        for kill_ms in sorted(self.chaos.app_kill_at_ms):
            self.kernel.schedule_at(kill_ms, self._simulate_app_kill)

        if self.chaos.queue_thrash_ops > 0:
            self._schedule_queue_thrash()

        self._is_running = True
        self._schedule_loop(0)

    def _transition(self, t: _CurrentTask, new_state: DownloadState, reason: str = "") -> None:
        if t.state == new_state:
            return
        old = t.state
        t.state = new_state
        self.tracker.record_transition(self.kernel.now_ms, t.spec.episode_id, old, new_state, reason)
        self._persist(t)

    def _persist(self, t: _CurrentTask) -> None:
        if t.cancelled or t.deleted or t.state in (DownloadState.DOWNLOADED, DownloadState.NOT_DOWNLOADED):
            self.persisted_store.pop(t.spec.episode_id, None)
            return
        # DownloadStore.kt:152 scrambles order on every update()!
        self._store_order_counter += 1
        self.persisted_store[t.spec.episode_id] = {
            "order": self._store_order_counter,
            "completed_segments": set(t.completed_segments),
            "torrent_mutated_to_http": t.torrent_mutated_to_http,
            # Notice: drops partProgress, totalSize, paused/interruptedState!
        }

    def _release_resources(self, t: _CurrentTask) -> None:
        while t.active_conns > 0:
            self.net.close_connection()
            t.active_conns -= 1
        while t.active_fds > 0:
            self.storage.close_fd()
            t.active_fds -= 1
        if t.active_ram > 0:
            self.storage.free_ram(t.active_ram)
            t.active_ram = 0
        t.in_flight_parts.clear()
        self.active_episodes.discard(t.spec.episode_id)

    def _simulate_app_kill(self) -> None:
        # Process death drops in-memory tasks; Downloader.kt:1198 / 1615 / 1917 leaves partial files & loses partProgress
        for t in self.tasks.values():
            t.generation += 1
            for tok in list(t.in_flight_tokens):
                self.kernel.cancel(tok)
            t.in_flight_tokens.clear()
            self._release_resources(t)

        self.active_episodes.clear()
        self.queue_order.clear()
        self._is_running = False
        self._loop_scheduled = False

        # Restart after 300ms
        self.kernel.schedule_after(300, self._restore_from_store)

    def _restore_from_store(self) -> None:
        # Sort by scrambled order (Bug #10)
        restored = sorted(self.persisted_store.items(), key=lambda kv: int(kv[1]["order"]))  # type: ignore[arg-type]
        for ep_id, snap in restored:
            t = self.tasks[ep_id]
            if t.cancelled or t.deleted:
                continue
            # Bug #11: loses PAUSED state -> auto-resumes paused items; loses multi-part progress
            t.completed_segments = set(snap["completed_segments"])  # type: ignore[arg-type]
            t.written_part_bytes = 0  # multi-part progress lost on restart
            t.parts_finished.clear()
            if t.state != DownloadState.QUEUE:
                self._transition(t, DownloadState.QUEUE, "store_restore")
            self.queue_order.append(ep_id)
        self._is_running = True
        self._schedule_loop(0)

    def _schedule_queue_thrash(self) -> None:
        rng = self.kernel.rng
        ep_ids = list(self.tasks.keys())
        for i in range(self.chaos.queue_thrash_ops):
            at_ms = 150 + i * 180
            def _do_thrash(idx: int = i) -> None:
                target_id = rng.choice(ep_ids)
                t = self.tasks[target_id]
                op = rng.choice(["reorder", "pause_resume", "cancel"])
                if op == "reorder" and t.state == DownloadState.QUEUE:
                    if target_id in self.queue_order:
                        self.queue_order.remove(target_id)
                        self.queue_order.insert(0, target_id)
                elif op == "pause_resume" and t.state in (DownloadState.QUEUE, DownloadState.DOWNLOADING):
                    t.generation += 1
                    self._release_resources(t)
                    self._transition(t, DownloadState.PAUSED, "thrash_pause")
                    def _resume(ep: int = target_id) -> None:
                        rt = self.tasks[ep]
                        if rt.state == DownloadState.PAUSED and not rt.cancelled and not rt.deleted:
                            self._transition(rt, DownloadState.QUEUE, "thrash_resume")
                            if ep not in self.queue_order:
                                self.queue_order.append(ep)
                            if not self._is_running:
                                self._is_running = True
                            self._schedule_loop(0)
                    self.kernel.schedule_after(120, _resume)
                elif op == "cancel" and t.state in (DownloadState.QUEUE, DownloadState.DOWNLOADING, DownloadState.PAUSED):
                    cancelled_count = sum(1 for x in self.tasks.values() if x.cancelled)
                    if cancelled_count < max(1, len(self.tasks) // 6):
                        t.generation += 1
                        t.cancelled = True
                        self._release_resources(t)
                        # Bug #13: removeFromQueue does NOT clean up sandboxDir / _tmp files!
                        self._transition(t, DownloadState.NOT_DOWNLOADED, "removeFromQueue_leak")
                        if target_id in self.queue_order:
                            self.queue_order.remove(target_id)
            self.kernel.schedule_at(at_ms, _do_thrash)

    def _schedule_loop(self, delay_ms: int) -> None:
        if self._loop_scheduled:
            return
        self._loop_scheduled = True
        self.kernel.schedule_after(delay_ms, self._dispatch_loop)

    def _dispatch_loop(self) -> None:
        self._loop_scheduled = False
        if not self._is_running:
            return

        if len(self.active_episodes) >= self.max_global:
            # Downloader.kt:180 polls every 500ms when at global cap
            self._schedule_loop(500)
            return

        per_source: Dict[int, int] = {}
        for eid in self.active_episodes:
            sid = self.tasks[eid].spec.source_id
            per_source[sid] = per_source.get(sid, 0) + 1

        launched = False
        for ep_id in list(self.queue_order):
            t = self.tasks[ep_id]
            if t.state != DownloadState.QUEUE or t.cancelled or t.deleted:
                if ep_id in self.queue_order:
                    self.queue_order.remove(ep_id)
                continue
            if per_source.get(t.spec.source_id, 0) >= self.max_per_source:
                continue
            self.queue_order.remove(ep_id)
            self._start_episode(t)
            launched = True
            # Downloader.kt:229 delays 100ms after launching each download
            self._schedule_loop(100)
            break

        if not launched:
            if self.active_episodes or any(self.tasks[e].state == DownloadState.QUEUE for e in self.queue_order):
                # Downloader.kt:199 polls every 500ms waiting on active jobs
                self._schedule_loop(500)
            else:
                self._is_running = False

    def _start_episode(self, t: _CurrentTask) -> None:
        if t.started_ms is None:
            t.started_ms = self.kernel.now_ms
        t.url_issued_ms = self.kernel.now_ms
        self.active_episodes.add(t.spec.episode_id)
        self._transition(t, DownloadState.DOWNLOADING, "dispatch")

        if not self.storage.open_fd():
            self._fail_episode(t, "FD_EXHAUSTED")
            return
        t.active_fds += 1

        # Bug #19: Torrent mutates videoUrl to http://localhost on first start; after restart it's stale!
        if t.spec.source_type == SourceType.TORRENT_BRIDGE:
            if t.torrent_mutated_to_http:
                # Re-running after kill hits dead local TorrServer URL
                self._fail_episode(t, "TORRENT_DEAD_LOCALHOST_URL_AFTER_RESTART")
                return
            t.torrent_mutated_to_http = True
            self._persist(t)

        # Bug #20: HLS ignores #EXT-X-MAP init segment and explicit IV/key rotation
        if t.spec.has_fmp4_init and t.spec.source_type == SourceType.HLS_FMP4:
            t.fmp4_moov_intact = False
        if t.spec.has_explicit_iv_or_rotation and t.spec.source_type == SourceType.HLS_AES128:
            t.decryption_ok = False

        # Download subtitles early without temp staging or validation (Bug #30 / #8 note 2)
        if t.spec.subtitle_count > 0:
            self._download_subtitles_unvalidated(t)
            return

        self._dispatch_pipeline(t)

    def _download_subtitles_unvalidated(self, t: _CurrentTask) -> None:
        gen = t.generation
        sub_sz = max(4_000, t.spec.subtitle_size_bytes)
        out = self.net.simulate_http_chunk(
            source_id=t.spec.source_id,
            requested_bytes=sub_sz,
            url_issued_ms=t.url_issued_ms,
            url_ttl_ms=t.spec.url_ttl_ms,
            headers_valid=not t.spec.requires_source_fallback_headers,
        )

        def _on_sub(task: _CurrentTask = t, expected_gen: int = gen, o=out) -> None:
            if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                return
            # Bug #30: writes empty or HTML/corrupt subtitle without validation; non-fatal in Downloader.kt:610
            if o.ok and not o.is_html_error and not o.truncated:
                task.subtitles_done = task.spec.subtitle_count
            else:
                # Leaves 0-byte/HTML subtitle or skips non-fatally -> missing/corrupt subtitle!
                task.subtitles_done = 0
            self._dispatch_pipeline(task)

        tok = self.kernel.schedule_after(out.elapsed_ms, _on_sub)
        t.in_flight_tokens.add(tok)

    def _dispatch_pipeline(self, t: _CurrentTask) -> None:
        st = t.spec.source_type
        if st in (SourceType.HLS_TS, SourceType.HLS_FMP4, SourceType.HLS_AES128, SourceType.HLS_SEPARATE_AUDIO):
            self._run_hls(t)
        elif st == SourceType.DASH_MPD:
            self._run_dash_ffmpeg(t)
        else:
            self._run_direct_or_torrent(t)

    def _run_direct_or_torrent(self, t: _CurrentTask) -> None:
        gen = t.generation
        spec = t.spec
        if spec.source_type == SourceType.TORRENT_BRIDGE:
            thread_count = 1
        elif spec.known_content_length and spec.total_size_bytes > 0 and spec.supports_range:
            # Downloader.kt:141-147 uses up to configured_threads_pref (up to 64)
            thread_count = max(1, min(64, self.chaos.configured_threads_pref))
        else:
            thread_count = 1

        if thread_count > 1 and spec.known_content_length:
            # Multi-part internalDownload (Downloader.kt:1127-1196)
            part_size = spec.total_size_bytes // thread_count
            for p_idx in range(thread_count):
                if p_idx in t.parts_finished or p_idx in t.in_flight_parts:
                    continue
                req_len = (spec.total_size_bytes - p_idx * part_size) if p_idx == thread_count - 1 else part_size
                self._launch_part(t, gen, p_idx, req_len, thread_count)
        else:
            self._launch_single_stream(t, gen)

    def _launch_part(self, t: _CurrentTask, gen: int, part_idx: int, req_len: int, total_parts: int) -> None:
        if t.generation != gen or t.state != DownloadState.DOWNLOADING or t.cancelled:
            return
        t.in_flight_parts.add(part_idx)
        self.net.open_connection()
        t.active_conns += 1
        t.attempts += 1

        # BufferPool 256 KB
        buf_alloc = min(self.WRITE_BUFFER_BYTES, req_len)
        self.storage.alloc_ram(buf_alloc)
        t.active_ram += buf_alloc

        # Bug #15: multi-part sends Range but NEVER checks res.code == 206!
        # Bug: internalDownload passes fallbackHeaders=null (L1051-1064)
        out = self.net.simulate_http_chunk(
            source_id=t.spec.source_id,
            requested_bytes=req_len,
            url_issued_ms=t.url_issued_ms,
            url_ttl_ms=t.spec.url_ttl_ms,
            headers_valid=not t.spec.requires_source_fallback_headers,
            range_requested=True,
            server_ignores_range=t.spec.server_ignores_range,
            full_episode_bytes=t.spec.total_size_bytes,
        )
        io_ms = self.storage.write_latency_ms(out.bytes_received, self.WRITE_BUFFER_BYTES) if out.ok else 0

        def _on_part_done(task: _CurrentTask = t, expected_gen: int = gen, p: int = part_idx, o=out, alloc: int = buf_alloc) -> None:
            if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                return
            task.in_flight_parts.discard(p)
            if task.active_conns > 0:
                self.net.close_connection()
                task.active_conns -= 1
            if alloc > 0:
                rel = min(alloc, task.active_ram)
                self.storage.free_ram(rel)
                task.active_ram -= rel

            if not o.ok:
                # Bug #18: does NOT refresh expired 403/410 URLs; retries 5 times even on 403; ignores 429 Retry-After
                retries = task.part_retry_counts.get(p, 0) + 1
                task.part_retry_counts[p] = retries
                if retries > self.MAX_RETRY_ATTEMPTS:
                    task.generation += 1
                    for tok in list(task.in_flight_tokens):
                        self.kernel.cancel(tok)
                    task.in_flight_tokens.clear()
                    self._fail_episode(task, f"RETRY_EXHAUSTED:{o.error_reason}")
                    return
                delay = min(15_000, 1000 * (2 ** retries)) + self.kernel.rng.randint(0, 499)
                tok = self.kernel.schedule_after(delay, lambda: self._launch_part(task, expected_gen, p, req_len, total_parts))
                task.in_flight_tokens.add(tok)
                return

            # Bug: accepts 200 OK full body (range_ignored), HTML 200 OK (is_html_error), or truncated 200 OK!
            if o.is_html_error or o.truncated or o.range_ignored:
                task.corrupted_payload = True

            task.written_part_bytes += o.bytes_received
            task.downloaded_bytes = min(task.spec.total_size_bytes, task.downloaded_bytes + min(req_len, o.bytes_received))
            part_path = f"{task.sandbox_prefix}/ep.part{p}"
            if not self.storage.write_file(
                path=part_path,
                size_bytes=o.bytes_received,
                checksum=0,
                valid_media=not task.corrupted_payload,
                is_temp=True,
                complete=False,
            ):
                task.generation += 1
                self._fail_episode(task, "ENOSPC_PART_WRITE")
                return

            task.parts_finished.add(p)
            if len(task.parts_finished) == total_parts:
                # Enter MERGING (Downloader.kt:1189)
                self._transition(task, DownloadState.MERGING, "merge_parts")
                for idx in range(total_parts):
                    self.storage.delete_file(f"{task.sandbox_prefix}/ep.part{idx}")
                merged_size = task.written_part_bytes
                merged_cs = 0 if task.corrupted_payload or merged_size != task.spec.total_size_bytes else task.spec.expected_checksum
                if not self.storage.write_file(
                    path=task.tmp_path,
                    size_bytes=merged_size,
                    checksum=merged_cs,
                    valid_media=not task.corrupted_payload,
                    is_temp=True,
                    complete=True,
                ):
                    self._fail_episode(task, "ENOSPC_MERGE")
                    return
                self._finalize(task, expected_gen)

        tok = self.kernel.schedule_after(o.elapsed_ms + io_ms if (o := out) else 1, _on_part_done)
        t.in_flight_tokens.add(tok)

    def _launch_single_stream(self, t: _CurrentTask, gen: int) -> None:
        if t.generation != gen or t.state != DownloadState.DOWNLOADING or t.cancelled:
            return
        self.net.open_connection()
        t.active_conns += 1
        t.attempts += 1

        req_len = max(1, t.spec.total_size_bytes - t.downloaded_bytes)
        buf_alloc = min(self.WRITE_BUFFER_BYTES, req_len)
        self.storage.alloc_ram(buf_alloc)
        t.active_ram += buf_alloc

        is_tor = t.spec.source_type == SourceType.TORRENT_BRIDGE
        out = self.net.simulate_http_chunk(
            source_id=t.spec.source_id,
            requested_bytes=req_len,
            url_issued_ms=t.url_issued_ms,
            url_ttl_ms=t.spec.url_ttl_ms,
            headers_valid=not t.spec.requires_source_fallback_headers,
            is_torrent=is_tor,
            torrent_dead_swarm=self.chaos.torrent_dead_swarm if is_tor else False,
        )
        io_ms = self.storage.write_latency_ms(out.bytes_received, self.WRITE_BUFFER_BYTES) if out.ok else 0

        def _on_done(task: _CurrentTask = t, expected_gen: int = gen, o=out, alloc: int = buf_alloc) -> None:
            if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                return
            if task.active_conns > 0:
                self.net.close_connection()
                task.active_conns -= 1
            if alloc > 0:
                rel = min(alloc, task.active_ram)
                self.storage.free_ram(rel)
                task.active_ram -= rel

            if not o.ok:
                retries = task.part_retry_counts.get(0, 0) + 1
                task.part_retry_counts[0] = retries
                if retries > self.MAX_RETRY_ATTEMPTS:
                    self._fail_episode(task, f"RETRY_EXHAUSTED:{o.error_reason}")
                    return
                delay = min(15_000, 1000 * (2 ** retries)) + self.kernel.rng.randint(0, 499)
                tok = self.kernel.schedule_after(delay, lambda: self._launch_single_stream(task, expected_gen))
                task.in_flight_tokens.add(tok)
                return

            if o.is_html_error or o.truncated:
                task.corrupted_payload = True
            task.downloaded_bytes = min(task.spec.total_size_bytes, task.downloaded_bytes + o.bytes_received)
            written_sz = o.bytes_received
            cs = 0 if task.corrupted_payload or written_sz != task.spec.total_size_bytes else task.spec.expected_checksum
            if not self.storage.write_file(
                path=task.tmp_path,
                size_bytes=written_sz,
                checksum=cs,
                valid_media=not task.corrupted_payload,
                is_temp=True,
                complete=True,
            ):
                self._fail_episode(task, "ENOSPC_SINGLE_WRITE")
                return
            self._finalize(task, expected_gen)

        tok = self.kernel.schedule_after(out.elapsed_ms + io_ms, _on_done)
        t.in_flight_tokens.add(tok)

    def _run_hls(self, t: _CurrentTask) -> None:
        gen = t.generation
        spec = t.spec
        # HLS_SEPARATE_AUDIO: Downloader.kt:1296 ignores #EXT-X-MEDIA separate audio
        if spec.source_type == SourceType.HLS_SEPARATE_AUDIO:
            t.audio_muxed = False
        # Bug #20: skips EXT-X-MAP init segment (s.is_init)
        for seg in spec.segments:
            if seg.is_init and seg.index not in t.completed_segments:
                t.completed_segments.add(seg.index)
                t.fmp4_moov_intact = False

        # Downloader.kt:1340 spawns up to threadCount (up to 64) segment coroutines!
        thread_count = max(1, min(64, self.chaos.configured_threads_pref))
        pending = [s for s in spec.segments if s.index not in t.completed_segments and s.index not in t.in_flight_parts]
        if not pending:
            self._check_hls_done_or_next(t, gen)
            return
        for seg in pending[:thread_count]:
            self._launch_hls_segment(t, gen, seg)

    def _launch_hls_segment(self, t: _CurrentTask, gen: int, seg: SegmentSpec) -> None:
        if t.generation != gen or t.state != DownloadState.DOWNLOADING or t.cancelled:
            return
        if seg.is_init:
            # Bug #20: Downloader.kt ignores #EXT-X-MAP init segment!
            t.completed_segments.add(seg.index)
            t.fmp4_moov_intact = False
            self._check_hls_done_or_next(t, gen)
            return

        t.in_flight_parts.add(seg.index)
        self.net.open_connection()
        t.active_conns += 1
        t.attempts += 1

        # Bug #22: res.body?.bytes() buffers entire segment in heap!
        buf_alloc = seg.size_bytes
        self.storage.alloc_ram(buf_alloc)
        t.active_ram += buf_alloc

        out = self.net.simulate_http_chunk(
            source_id=t.spec.source_id,
            requested_bytes=seg.size_bytes,
            url_issued_ms=t.url_issued_ms,
            url_ttl_ms=t.spec.url_ttl_ms,
            headers_valid=not t.spec.requires_source_fallback_headers,
        )
        io_ms = self.storage.write_latency_ms(out.bytes_received, max(1, out.bytes_received)) if out.ok else 0

        def _on_seg(task: _CurrentTask = t, expected_gen: int = gen, s: SegmentSpec = seg, o=out, alloc: int = buf_alloc) -> None:
            if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                return
            task.in_flight_parts.discard(s.index)
            if task.active_conns > 0:
                self.net.close_connection()
                task.active_conns -= 1
            if alloc > 0:
                rel = min(alloc, task.active_ram)
                self.storage.free_ram(rel)
                task.active_ram -= rel

            if not o.ok:
                retries = task.part_retry_counts.get(s.index, 0) + 1
                task.part_retry_counts[s.index] = retries
                if retries > self.MAX_RETRY_ATTEMPTS:
                    task.generation += 1
                    for tok in list(task.in_flight_tokens):
                        self.kernel.cancel(tok)
                    task.in_flight_tokens.clear()
                    self._fail_episode(task, f"HLS_RETRY_EXHAUSTED:{o.error_reason}")
                    return
                # Bug #18: HLS sleeps fixed 500ms on 429 then enters exponential backoff
                delay = (500 if o.status_code == 429 else 0) + min(15_000, 1000 * (2 ** retries))
                tok = self.kernel.schedule_after(delay, lambda: self._launch_hls_segment(task, expected_gen, s))
                task.in_flight_tokens.add(tok)
                return

            if o.is_html_error or o.truncated:
                task.corrupted_payload = True
            task.completed_segments.add(s.index)
            task.written_part_bytes += o.bytes_received
            task.downloaded_bytes = min(task.spec.total_size_bytes, task.downloaded_bytes + min(s.size_bytes, o.bytes_received))
            if not self.storage.write_file(
                path=f"{task.sandbox_prefix}/seg_{s.index}.part",
                size_bytes=o.bytes_received,
                checksum=0,
                valid_media=not task.corrupted_payload,
                is_temp=True,
                complete=False,
            ):
                task.generation += 1
                self._fail_episode(task, "ENOSPC_HLS_SEG")
                return
            self._persist(task)
            self._check_hls_done_or_next(task, expected_gen)

        tok = self.kernel.schedule_after(out.elapsed_ms + io_ms, _on_seg)
        t.in_flight_tokens.add(tok)

    def _check_hls_done_or_next(self, t: _CurrentTask, gen: int) -> None:
        if len(t.completed_segments) < len(t.spec.segments):
            pending = [s for s in t.spec.segments if s.index not in t.completed_segments and s.index not in t.in_flight_parts]
            if pending:
                self._launch_hls_segment(t, gen, pending[0])
            return
        if t.in_flight_parts:
            return
        next_state = DownloadState.DECRYPTING if t.spec.source_type == SourceType.HLS_AES128 else DownloadState.MERGING
        self._transition(t, next_state, "hls_merge")
        for s in t.spec.segments:
            self.storage.delete_file(f"{t.sandbox_prefix}/seg_{s.index}.part")
        cs = 0 if (t.corrupted_payload or not t.fmp4_moov_intact or not t.decryption_ok or t.written_part_bytes != t.spec.total_size_bytes) else t.spec.expected_checksum
        if not self.storage.write_file(
            path=t.tmp_path,
            size_bytes=t.written_part_bytes,
            checksum=cs,
            valid_media=not t.corrupted_payload,
            is_temp=True,
            complete=True,
            has_audio_muxed=t.audio_muxed,
            has_fmp4_moov=t.fmp4_moov_intact,
            decryption_valid=t.decryption_ok,
        ):
            self._fail_episode(t, "ENOSPC_HLS_MERGE")
            return
        self._finalize(t, gen)

    def _run_dash_ffmpeg(self, t: _CurrentTask) -> None:
        gen = t.generation
        self.net.open_connection()
        t.active_conns += 1
        t.attempts += 1
        # Bug #24: FFmpegKit bypasses OkHttp cookies/cf_clearance for .mpd!
        headers_ok = not t.spec.requires_okhttp_cookies
        out = self.net.simulate_http_chunk(
            source_id=t.spec.source_id,
            requested_bytes=t.spec.total_size_bytes,
            url_issued_ms=t.url_issued_ms,
            url_ttl_ms=t.spec.url_ttl_ms,
            headers_valid=headers_ok,
        )

        def _on_ffmpeg(task: _CurrentTask = t, expected_gen: int = gen, o=out) -> None:
            if task.generation != expected_gen or task.state != DownloadState.DOWNLOADING or task.cancelled:
                return
            if task.active_conns > 0:
                self.net.close_connection()
                task.active_conns -= 1
            if not o.ok:
                retries = task.part_retry_counts.get(0, 0) + 1
                task.part_retry_counts[0] = retries
                if retries > self.MAX_RETRY_ATTEMPTS:
                    self._fail_episode(task, f"FFMPEG_FAILED:{o.error_reason}")
                    return
                tok = self.kernel.schedule_after(1500, lambda: self._run_dash_ffmpeg(task))
                task.in_flight_tokens.add(tok)
                return
            self._transition(task, DownloadState.MERGING, "ffmpeg_mux")
            if o.is_html_error or o.truncated:
                task.corrupted_payload = True
            task.downloaded_bytes = min(task.spec.total_size_bytes, o.bytes_received)
            cs = 0 if task.corrupted_payload or o.bytes_received != task.spec.total_size_bytes else task.spec.expected_checksum
            if not self.storage.write_file(
                path=task.tmp_path,
                size_bytes=o.bytes_received,
                checksum=cs,
                valid_media=not task.corrupted_payload,
                is_temp=True,
                complete=True,
            ):
                self._fail_episode(task, "ENOSPC_FFMPEG")
                return
            self._finalize(task, expected_gen)

        tok = self.kernel.schedule_after(out.elapsed_ms, _on_ffmpeg)
        t.in_flight_tokens.add(tok)

    def _finalize(self, t: _CurrentTask, gen: int) -> None:
        if t.generation != gen or t.cancelled:
            return
        self._transition(t, DownloadState.FINALIZING, "finalizeDownload")
        # Bug #28: copyUniFile allocates 8 MiB per concurrent finalization!
        self.storage.alloc_ram(self.COPY_UNIFILE_RAM_BYTES)
        t.active_ram += self.COPY_UNIFILE_RAM_BYTES

        rec = self.storage.files.get(t.tmp_path)
        if rec is None:
            self._fail_episode(t, "FINALIZE_MISSING_TMP")
            return
        rec.subtitle_files = t.subtitles_done
        # Bug #26: non-atomic directory replace in finalizeDownload
        ok, rename_ms = self.storage.rename_to_final(t.tmp_path, t.final_path, atomic=False)

        def _on_finalized(task: _CurrentTask = t, expected_gen: int = gen, rename_ok: bool = ok) -> None:
            if task.generation != expected_gen or task.cancelled:
                return
            task.finished_ms = self.kernel.now_ms
            self._release_resources(task)
            if not rename_ok:
                # Bug #26: if SAF rename/copy fails mid-stream, half-copied file stays at final_path and temp remains!
                self._fail_episode(task, "SAF_NON_ATOMIC_RENAME_FAILED")
                return
            # Bug #27: 1 MiB validation rejects valid short clips (< 1 MiB) from DownloadCache
            self._transition(task, DownloadState.DOWNLOADED, "finalized")
            self._schedule_loop(0)

        tok = self.kernel.schedule_after(rename_ms, _on_finalized)
        t.in_flight_tokens.add(tok)

    def _fail_episode(self, t: _CurrentTask, reason: str) -> None:
        t.error_reason = reason
        t.finished_ms = self.kernel.now_ms
        self._release_resources(t)
        # Note: current_engine often leaves sandbox/temp files behind on certain error paths (Bug #13/#23)
        if "HLS" not in reason and "FFMPEG" not in reason:
            self.storage.delete_prefix(t.sandbox_prefix)
        self._transition(t, DownloadState.ERROR, reason)
        self._schedule_loop(0)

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
