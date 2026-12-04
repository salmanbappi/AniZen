"""Core data models, state machine definitions, and metrics for AniZen download simulation."""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import Dict, List, Optional, Set


class SourceType(str, Enum):
    DIRECT_RANGE = "direct_range"
    DIRECT_NO_RANGE = "direct_no_range"
    DIRECT_UNKNOWN_LENGTH = "direct_unknown_length"
    HLS_TS = "hls_ts"
    HLS_FMP4 = "hls_fmp4"
    HLS_AES128 = "hls_aes128"
    HLS_SEPARATE_AUDIO = "hls_separate_audio"
    DASH_MPD = "dash_mpd"
    TORRENT_BRIDGE = "torrent_bridge"
    SUBTITLE_EXTERNAL = "subtitle_external"


class DownloadState(str, Enum):
    """Matches Download.State in Download.kt:201-211."""

    NOT_DOWNLOADED = "NOT_DOWNLOADED"
    QUEUE = "QUEUE"
    DOWNLOADING = "DOWNLOADING"
    DOWNLOADED = "DOWNLOADED"
    ERROR = "ERROR"
    PAUSED = "PAUSED"
    MERGING = "MERGING"
    DECRYPTING = "DECRYPTING"
    FINALIZING = "FINALIZING"


# Legal FSM transitions for strict invariant checking.
VALID_STATE_TRANSITIONS: Dict[DownloadState, Set[DownloadState]] = {
    DownloadState.NOT_DOWNLOADED: {DownloadState.QUEUE},
    DownloadState.QUEUE: {
        DownloadState.DOWNLOADING,
        DownloadState.PAUSED,
        DownloadState.ERROR,
        DownloadState.NOT_DOWNLOADED,
    },
    DownloadState.DOWNLOADING: {
        DownloadState.DECRYPTING,
        DownloadState.MERGING,
        DownloadState.FINALIZING,
        DownloadState.DOWNLOADED,
        DownloadState.ERROR,
        DownloadState.PAUSED,
        DownloadState.QUEUE,
        DownloadState.NOT_DOWNLOADED,
    },
    DownloadState.DECRYPTING: {
        DownloadState.MERGING,
        DownloadState.FINALIZING,
        DownloadState.DOWNLOADED,
        DownloadState.ERROR,
        DownloadState.PAUSED,
        DownloadState.QUEUE,
        DownloadState.NOT_DOWNLOADED,
    },
    DownloadState.MERGING: {
        DownloadState.FINALIZING,
        DownloadState.DOWNLOADED,
        DownloadState.ERROR,
        DownloadState.PAUSED,
        DownloadState.QUEUE,
        DownloadState.NOT_DOWNLOADED,
    },
    DownloadState.FINALIZING: {
        DownloadState.DOWNLOADED,
        DownloadState.ERROR,
        DownloadState.PAUSED,
        DownloadState.QUEUE,
        DownloadState.NOT_DOWNLOADED,
    },
    DownloadState.PAUSED: {
        DownloadState.QUEUE,
        DownloadState.DOWNLOADING,
        DownloadState.NOT_DOWNLOADED,
        DownloadState.ERROR,
    },
    DownloadState.ERROR: {
        DownloadState.QUEUE,
        DownloadState.NOT_DOWNLOADED,
    },
    DownloadState.DOWNLOADED: {
        DownloadState.NOT_DOWNLOADED,
    },
}


class ChaosProfileName(str, Enum):
    NOMINAL = "nominal"
    RANGE_IGNORE_200 = "range_ignore_200"       # S1: Multi-part 200 OK range-ignore corruption
    HLS_FMP4_AES_ROTATION = "hls_fmp4_aes"      # S2: EXT-X-MAP + rotating AES-128 + explicit IV
    URL_EXPIRY = "url_expiry"                   # S3: Mid-transfer 403/410 signed URL expiry
    CAPTIVE_PORTAL_HTML = "captive_portal_html" # S4: 200 OK text/html anti-bot / portal
    JITTER_LOSS = "jitter_loss"                 # S5a: Packet loss, jitter, truncated bodies
    RATE_LIMIT_429 = "rate_limit_429"           # S5b: 429 Retry-After + host contention
    DASH_COOKIES = "dash_cookies"               # S6: DASH MPD + multi-audio + OkHttp cookies
    TORRENT_STALL = "torrent_stall"             # S7: Torrent 0-seeder stall & restart recovery
    DISK_FULL = "disk_full"                     # S8a: ENOSPC mid-download / remux
    SAF_SLOW_RENAME = "saf_slow_rename"         # S8b: SAF slow IO + non-atomic rename failure
    APP_KILL_RESTART = "app_kill_restart"       # S9: Repeated SIGKILL / DownloadStore recovery
    QUEUE_THRASH = "queue_thrash"               # S10a: Pause/resume/reorder/cancel races
    BURST_100 = "burst_100"                     # S10b: 100-episode burst concurrency/RAM/FDs
    MIXED_UNIVERSAL = "mixed_universal"         # Combined adversarial chaos across all sources


@dataclass
class SegmentSpec:
    index: int
    size_bytes: int
    checksum: int
    encrypted: bool = False
    has_explicit_iv: bool = False
    is_init: bool = False
    is_audio: bool = False
    is_subtitle: bool = False


@dataclass
class EpisodeSpec:
    episode_id: int
    anime_id: int
    source_id: int
    source_type: SourceType
    total_size_bytes: int
    segments: List[SegmentSpec] = field(default_factory=list)
    subtitle_count: int = 0
    subtitle_size_bytes: int = 0
    has_separate_audio: bool = False
    supports_range: bool = True
    server_ignores_range: bool = False  # S1: server returns 200 full body even when Range header sent
    known_content_length: bool = True
    has_fmp4_init: bool = False
    has_explicit_iv_or_rotation: bool = False
    url_ttl_ms: Optional[int] = None
    refreshable_url: bool = True
    requires_okhttp_cookies: bool = False
    requires_source_fallback_headers: bool = False
    expected_checksum: int = 0
    is_short_clip: bool = False  # < 1 MiB valid clip (DownloadValidation bug #27)


@dataclass
class ChaosConfig:
    profile: ChaosProfileName
    seed: int
    bandwidth_kbps: float = 25_000.0
    bandwidth_jitter: float = 0.15
    rtt_ms: float = 40.0
    packet_loss_prob: float = 0.0
    transient_error_prob: float = 0.0
    http_429_prob: float = 0.0
    retry_after_ms: int = 1_500
    captive_portal_prob: float = 0.0
    url_expiry_prob: float = 0.0
    url_ttl_ms: int = 4_000
    truncated_body_prob: float = 0.0
    disk_capacity_mb: float = 4096.0
    disk_full_prob: float = 0.0
    saf_mode: bool = True
    saf_write_latency_ms: float = 1.5
    saf_rename_ms: float = 120.0
    saf_rename_fail_prob: float = 0.0
    app_kill_at_ms: List[int] = field(default_factory=list)
    queue_thrash_ops: int = 0
    torrent_stall_prob: float = 0.0
    torrent_dead_swarm: bool = False
    torrent_stall_duration_ms: int = 2_000
    configured_threads_pref: int = 8  # mirrors downloadThreads() preference


@dataclass
class DiskFileRecord:
    path: str
    size_bytes: int
    checksum: int
    valid_media: bool
    is_temp: bool = False
    complete: bool = False
    created_at_ms: int = 0
    subtitle_files: int = 0
    has_audio_muxed: bool = True
    has_fmp4_moov: bool = True
    decryption_valid: bool = True


@dataclass
class StateTransition:
    time_ms: int
    episode_id: int
    old_state: DownloadState
    new_state: DownloadState
    reason: str = ""


@dataclass
class InvariantViolation:
    code: str
    message: str
    episode_id: Optional[int] = None
    time_ms: int = 0


@dataclass
class EpisodeResult:
    episode_id: int
    anime_id: int
    source_id: int
    source_type: SourceType
    final_state: DownloadState
    expected_bytes: int
    downloaded_bytes: int
    committed_file: Optional[DiskFileRecord]
    attempts: int
    url_refreshes: int
    cancelled: bool = False
    deleted: bool = False
    started_ms: Optional[int] = None
    finished_ms: Optional[int] = None
    error_reason: Optional[str] = None


@dataclass
class SimRunReport:
    engine_name: str
    profile: ChaosProfileName
    seed: int
    total_episodes: int
    completed_episodes: int
    failed_episodes: int
    cancelled_episodes: int
    lost_episodes: int
    corrupt_commits: int
    deadlocked: bool
    wall_time_ms: int
    total_bytes_committed: int
    total_bytes_transferred: int
    peak_ram_bytes: int
    peak_open_fds: int
    peak_connections: int
    orphan_temp_files: int
    violations: List[InvariantViolation] = field(default_factory=list)
    episode_results: Dict[int, EpisodeResult] = field(default_factory=dict)

    @property
    def passed_invariants(self) -> bool:
        return len(self.violations) == 0

    @property
    def throughput_mbps(self) -> float:
        if self.wall_time_ms <= 0:
            return 0.0
        return (self.total_bytes_committed * 8.0) / (self.wall_time_ms / 1000.0) / 1_000_000.0
