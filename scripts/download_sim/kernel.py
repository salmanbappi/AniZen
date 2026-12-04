"""Fast discrete-event simulation kernel and fault-injecting environment."""

from __future__ import annotations

import heapq
import random
from dataclasses import dataclass
from typing import Callable, Dict, List, Optional, Tuple

from .models import ChaosConfig, DiskFileRecord


@dataclass
class TransferOutcome:
    ok: bool
    bytes_received: int
    elapsed_ms: int
    status_code: int = 200
    is_html_error: bool = False
    truncated: bool = False
    range_ignored: bool = False
    retry_after_ms: Optional[int] = None
    error_reason: Optional[str] = None
    payload_checksum: int = 0


class SimKernel:
    """Priority-queue discrete-event simulation kernel (virtual milliseconds)."""

    __slots__ = ("now_ms", "rng", "_queue", "_seq", "_cancelled", "_max_events", "_events_processed")

    def __init__(self, seed: int, max_events: int = 100_000) -> None:
        self.now_ms: int = 0
        self.rng: random.Random = random.Random(seed)
        self._queue: List[Tuple[int, int, Callable[[], None]]] = []
        self._seq: int = 0
        self._cancelled: set[int] = set()
        self._max_events: int = max_events
        self._events_processed: int = 0

    def schedule_at(self, time_ms: int, callback: Callable[[], None]) -> int:
        if time_ms < self.now_ms:
            time_ms = self.now_ms
        self._seq += 1
        token = self._seq
        heapq.heappush(self._queue, (time_ms, token, callback))
        return token

    def schedule_after(self, delay_ms: int, callback: Callable[[], None]) -> int:
        return self.schedule_at(self.now_ms + max(0, int(delay_ms)), callback)

    def cancel(self, token: int) -> None:
        self._cancelled.add(token)

    def pending_count(self) -> int:
        return len(self._queue) - len(self._cancelled)

    def run(self, until_ms: Optional[int] = None) -> bool:
        while self._queue:
            time_ms, token, cb = heapq.heappop(self._queue)
            if token in self._cancelled:
                self._cancelled.discard(token)
                continue
            if until_ms is not None and time_ms > until_ms:
                heapq.heappush(self._queue, (time_ms, token, cb))
                self.now_ms = until_ms
                return True
            self.now_ms = time_ms
            self._events_processed += 1
            if self._events_processed > self._max_events:
                return False
            cb()
        return True


class NetworkEnvironment:
    """Models shared bandwidth, RTT, packet loss, signed URL expiry, 429s, Range-ignore, and HTML portals."""

    def __init__(self, kernel: SimKernel, chaos: ChaosConfig) -> None:
        self.kernel = kernel
        self.chaos = chaos
        self.active_connections: int = 0
        self.peak_connections: int = 0
        self.total_bytes_transferred: int = 0
        self.per_source_rate_limit_until: Dict[int, int] = {}

    def open_connection(self) -> None:
        self.active_connections += 1
        if self.active_connections > self.peak_connections:
            self.peak_connections = self.active_connections

    def close_connection(self) -> None:
        if self.active_connections > 0:
            self.active_connections -= 1

    def estimate_chunk_duration_ms(self, size_bytes: int) -> int:
        active = max(1, self.active_connections)
        base_kbps = self.chaos.bandwidth_kbps
        jitter_factor = 1.0 + self.kernel.rng.uniform(
            -self.chaos.bandwidth_jitter, self.chaos.bandwidth_jitter
        )
        effective_bps = max(50_000.0, (base_kbps * 1000.0 / 8.0) * jitter_factor / (active ** 0.85))
        transfer_ms = (size_bytes / effective_bps) * 1000.0
        rtt_ms = self.chaos.rtt_ms * self.kernel.rng.uniform(0.8, 1.4)
        return max(1, int(rtt_ms + transfer_ms))

    def simulate_http_chunk(
        self,
        source_id: int,
        requested_bytes: int,
        url_issued_ms: int,
        url_ttl_ms: Optional[int],
        headers_valid: bool,
        is_torrent: bool = False,
        range_requested: bool = False,
        server_ignores_range: bool = False,
        full_episode_bytes: int = 0,
        torrent_dead_swarm: bool = False,
        expected_payload_checksum: int = 0,
    ) -> TransferOutcome:
        rng = self.kernel.rng
        now = self.kernel.now_ms

        if not headers_valid:
            return TransferOutcome(
                ok=False,
                bytes_received=0,
                elapsed_ms=int(self.chaos.rtt_ms),
                status_code=403,
                error_reason="HTTP_403_MISSING_HEADERS_OR_COOKIES",
            )

        if url_ttl_ms is not None and (now - url_issued_ms) >= url_ttl_ms:
            return TransferOutcome(
                ok=False,
                bytes_received=0,
                elapsed_ms=int(self.chaos.rtt_ms),
                status_code=403,
                error_reason="HTTP_403_EXPIRED_URL",
            )

        if self.chaos.url_expiry_prob > 0.0 and rng.random() < self.chaos.url_expiry_prob:
            return TransferOutcome(
                ok=False,
                bytes_received=0,
                elapsed_ms=int(self.chaos.rtt_ms),
                status_code=410,
                error_reason="HTTP_410_EXPIRED_URL",
            )

        limit_until = self.per_source_rate_limit_until.get(source_id, 0)
        if now < limit_until:
            return TransferOutcome(
                ok=False,
                bytes_received=0,
                elapsed_ms=int(self.chaos.rtt_ms),
                status_code=429,
                retry_after_ms=max(200, limit_until - now),
                error_reason="HTTP_429_RATE_LIMITED",
            )

        if self.chaos.http_429_prob > 0.0 and rng.random() < self.chaos.http_429_prob:
            cooldown = self.chaos.retry_after_ms
            self.per_source_rate_limit_until[source_id] = now + cooldown
            return TransferOutcome(
                ok=False,
                bytes_received=0,
                elapsed_ms=int(self.chaos.rtt_ms),
                status_code=429,
                retry_after_ms=cooldown,
                error_reason="HTTP_429_RATE_LIMITED",
            )

        if self.chaos.captive_portal_prob > 0.0 and rng.random() < self.chaos.captive_portal_prob:
            html_bytes = min(max(512, requested_bytes), rng.randint(1024, 16384))
            self.total_bytes_transferred += html_bytes
            return TransferOutcome(
                ok=True,
                bytes_received=html_bytes,
                elapsed_ms=int(self.chaos.rtt_ms),
                status_code=200,
                is_html_error=True,
                error_reason="HTML_CAPTIVE_PORTAL_200",
            )

        if is_torrent and (torrent_dead_swarm or (self.chaos.torrent_stall_prob > 0.0 and rng.random() < self.chaos.torrent_stall_prob)):
            return TransferOutcome(
                ok=False,
                bytes_received=0,
                elapsed_ms=self.chaos.torrent_stall_duration_ms,
                status_code=504,
                error_reason="TORRENT_PIECE_TIMEOUT",
            )

        # S1: Server ignores Range header and returns 200 OK with full file body!
        if range_requested and server_ignores_range:
            body_bytes = full_episode_bytes if full_episode_bytes > 0 else requested_bytes
            elapsed = self.estimate_chunk_duration_ms(body_bytes)
            self.total_bytes_transferred += body_bytes
            return TransferOutcome(
                ok=True,
                bytes_received=body_bytes,
                elapsed_ms=elapsed,
                status_code=200,
                range_ignored=True,
            )

        elapsed = self.estimate_chunk_duration_ms(requested_bytes)

        if self.chaos.packet_loss_prob > 0.0 and rng.random() < self.chaos.packet_loss_prob:
            partial = int(requested_bytes * rng.uniform(0.05, 0.75))
            self.total_bytes_transferred += partial
            return TransferOutcome(
                ok=False,
                bytes_received=partial,
                elapsed_ms=max(1, int(elapsed * 0.6)),
                status_code=0,
                error_reason="SOCKET_TIMEOUT_OR_RESET",
            )

        if self.chaos.transient_error_prob > 0.0 and rng.random() < self.chaos.transient_error_prob:
            return TransferOutcome(
                ok=False,
                bytes_received=0,
                elapsed_ms=int(self.chaos.rtt_ms * 2),
                status_code=502,
                error_reason="HTTP_502_BAD_GATEWAY",
            )

        if self.chaos.truncated_body_prob > 0.0 and rng.random() < self.chaos.truncated_body_prob:
            partial = max(1, int(requested_bytes * rng.uniform(0.2, 0.85)))
            self.total_bytes_transferred += partial
            return TransferOutcome(
                ok=True,
                bytes_received=partial,
                elapsed_ms=elapsed,
                status_code=200 if not range_requested else 206,
                truncated=True,
                error_reason="TRUNCATED_BODY",
            )

        self.total_bytes_transferred += requested_bytes
        return TransferOutcome(
            ok=True,
            bytes_received=requested_bytes,
            elapsed_ms=elapsed,
            status_code=206 if range_requested else 200,
            payload_checksum=expected_payload_checksum,
        )


class StorageEnvironment:
    """Models Android filesystem + SAF UniFile latency, FDs, RAM buffers, and non-atomic renames."""

    def __init__(self, kernel: SimKernel, chaos: ChaosConfig, max_fds: int = 256, max_ram_bytes: int = 64 * 1024 * 1024) -> None:
        self.kernel = kernel
        self.chaos = chaos
        self.capacity_bytes = int(chaos.disk_capacity_mb * 1024 * 1024)
        self.used_bytes: int = 0
        self.files: Dict[str, DiskFileRecord] = {}
        self.open_fds: int = 0
        self.peak_open_fds: int = 0
        self.max_fds: int = max_fds
        self.ram_bytes: int = 0
        self.peak_ram_bytes: int = 0
        self.max_ram_bytes: int = max_ram_bytes
        self.fd_exhausted_events: int = 0
        self.ram_exhausted_events: int = 0
        self.non_atomic_observations: int = 0

    def alloc_ram(self, size_bytes: int) -> bool:
        self.ram_bytes += size_bytes
        if self.ram_bytes > self.peak_ram_bytes:
            self.peak_ram_bytes = self.ram_bytes
        if self.ram_bytes > self.max_ram_bytes:
            self.ram_exhausted_events += 1
            return False
        return True

    def free_ram(self, size_bytes: int) -> None:
        self.ram_bytes = max(0, self.ram_bytes - size_bytes)

    def open_fd(self) -> bool:
        self.open_fds += 1
        if self.open_fds > self.peak_open_fds:
            self.peak_open_fds = self.open_fds
        if self.open_fds > self.max_fds:
            self.fd_exhausted_events += 1
            return False
        return True

    def close_fd(self) -> None:
        if self.open_fds > 0:
            self.open_fds -= 1

    def write_latency_ms(self, bytes_written: int, buffer_size: int) -> int:
        if bytes_written <= 0:
            return 0
        syscalls = max(1, (bytes_written + buffer_size - 1) // buffer_size)
        if self.chaos.saf_mode:
            return max(1, int(syscalls * self.chaos.saf_write_latency_ms * 0.25))
        return max(1, int(syscalls * 0.05))

    def has_space(self, additional_bytes: int) -> bool:
        if self.chaos.disk_full_prob > 0.0 and self.kernel.rng.random() < self.chaos.disk_full_prob:
            return False
        return (self.used_bytes + additional_bytes) <= self.capacity_bytes

    def write_file(
        self,
        path: str,
        size_bytes: int,
        checksum: int,
        valid_media: bool,
        is_temp: bool,
        complete: bool,
        subtitle_files: int = 0,
        has_audio_muxed: bool = True,
        has_fmp4_moov: bool = True,
        decryption_valid: bool = True,
    ) -> bool:
        old = self.files.get(path)
        delta = size_bytes - (old.size_bytes if old else 0)
        if delta > 0 and not self.has_space(delta):
            return False
        self.used_bytes = max(0, self.used_bytes + delta)
        self.files[path] = DiskFileRecord(
            path=path,
            size_bytes=size_bytes,
            checksum=checksum,
            valid_media=valid_media,
            is_temp=is_temp,
            complete=complete,
            created_at_ms=self.kernel.now_ms,
            subtitle_files=subtitle_files,
            has_audio_muxed=has_audio_muxed,
            has_fmp4_moov=has_fmp4_moov,
            decryption_valid=decryption_valid,
        )
        if not is_temp and (not complete or not valid_media or not has_fmp4_moov or not decryption_valid):
            self.non_atomic_observations += 1
        return True

    def delete_file(self, path: str) -> None:
        old = self.files.pop(path, None)
        if old:
            self.used_bytes = max(0, self.used_bytes - old.size_bytes)

    def delete_prefix(self, prefix: str) -> None:
        to_del = [p for p in self.files if p.startswith(prefix)]
        for p in to_del:
            self.delete_file(p)

    def rename_to_final(self, tmp_path: str, final_path: str, atomic: bool) -> Tuple[bool, int]:
        rec = self.files.get(tmp_path)
        if rec is None:
            return False, 1
        rename_ms = int(self.chaos.saf_rename_ms) if self.chaos.saf_mode else 2
        # SAF rename can fail under SAF_SLOW_RENAME / MIXED_UNIVERSAL for BOTH engines!
        if self.chaos.saf_mode and self.chaos.saf_rename_fail_prob > 0.0 and self.kernel.rng.random() < self.chaos.saf_rename_fail_prob:
            if not atomic:
                # Non-atomic finalizeDownload deletes finalDir then copies mid-stream and leaves corrupt partial file
                partial_bytes = max(1, rec.size_bytes // 2)
                self.write_file(
                    path=final_path,
                    size_bytes=partial_bytes,
                    checksum=0,
                    valid_media=False,
                    is_temp=False,
                    complete=False,
                    subtitle_files=rec.subtitle_files,
                    has_audio_muxed=rec.has_audio_muxed,
                    has_fmp4_moov=rec.has_fmp4_moov,
                    decryption_valid=rec.decryption_valid,
                )
            # When atomic=True, failure leaves tmp_path intact and final_path untouched!
            return False, rename_ms
        if not atomic and self.chaos.saf_mode and not self.has_space(rec.size_bytes):
            return False, rename_ms
        self.files.pop(tmp_path, None)
        self.files[final_path] = DiskFileRecord(
            path=final_path,
            size_bytes=rec.size_bytes,
            checksum=rec.checksum,
            valid_media=rec.valid_media,
            is_temp=False,
            complete=rec.complete,
            created_at_ms=self.kernel.now_ms,
            subtitle_files=rec.subtitle_files,
            has_audio_muxed=rec.has_audio_muxed,
            has_fmp4_moov=rec.has_fmp4_moov,
            decryption_valid=rec.decryption_valid,
        )
        if not rec.complete or not rec.valid_media or not rec.has_fmp4_moov or not rec.decryption_valid:
            self.non_atomic_observations += 1
        return True, rename_ms

    def list_temp_files(self) -> List[DiskFileRecord]:
        return [f for f in self.files.values() if f.is_temp]

    def list_final_files(self) -> List[DiskFileRecord]:
        return [f for f in self.files.values() if not f.is_temp]
