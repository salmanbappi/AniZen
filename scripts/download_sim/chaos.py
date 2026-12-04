"""Chaos profiles and deterministic scenario/workload generators (S1-S10 + nominal)."""

from __future__ import annotations

import random
from typing import List, Tuple

from .models import (
    ChaosConfig,
    ChaosProfileName,
    EpisodeSpec,
    SegmentSpec,
    SourceType,
)


def build_chaos_config(profile: ChaosProfileName, seed: int) -> ChaosConfig:
    rng = random.Random(seed)
    if profile == ChaosProfileName.NOMINAL:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=40_000.0,
            bandwidth_jitter=0.10,
            rtt_ms=30.0,
            saf_mode=True,
            saf_write_latency_ms=1.0,
            saf_rename_ms=80.0,
        )
    if profile == ChaosProfileName.RANGE_IGNORE_200:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=35_000.0,
            configured_threads_pref=8,
        )
    if profile == ChaosProfileName.HLS_FMP4_AES_ROTATION:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=28_000.0,
            packet_loss_prob=0.04,
            configured_threads_pref=8,
        )
    if profile == ChaosProfileName.URL_EXPIRY:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=16_000.0,
            url_expiry_prob=0.14,
            url_ttl_ms=1_400,
            packet_loss_prob=0.04,
        )
    if profile == ChaosProfileName.CAPTIVE_PORTAL_HTML:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=20_000.0,
            captive_portal_prob=0.18,
            truncated_body_prob=0.08,
        )
    if profile == ChaosProfileName.JITTER_LOSS:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=18_000.0,
            bandwidth_jitter=0.45,
            rtt_ms=110.0,
            packet_loss_prob=0.12,
            transient_error_prob=0.06,
            truncated_body_prob=0.05,
        )
    if profile == ChaosProfileName.RATE_LIMIT_429:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=22_000.0,
            http_429_prob=0.22,
            retry_after_ms=rng.choice([800, 1200, 2000]),
            configured_threads_pref=16,
        )
    if profile == ChaosProfileName.DASH_COOKIES:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=25_000.0,
            packet_loss_prob=0.04,
        )
    if profile == ChaosProfileName.TORRENT_STALL:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=15_000.0,
            torrent_stall_prob=0.22,
            torrent_dead_swarm=(rng.random() < 0.25),
            torrent_stall_duration_ms=1_800,
            packet_loss_prob=0.04,
        )
    if profile == ChaosProfileName.DISK_FULL:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=30_000.0,
            disk_capacity_mb=42.0,
            disk_full_prob=0.10,
        )
    if profile == ChaosProfileName.SAF_SLOW_RENAME:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=35_000.0,
            saf_mode=True,
            saf_write_latency_ms=4.5,
            saf_rename_ms=450.0,
            saf_rename_fail_prob=0.30,
            app_kill_at_ms=[rng.randint(800, 2500)],
        )
    if profile == ChaosProfileName.APP_KILL_RESTART:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=24_000.0,
            packet_loss_prob=0.05,
            app_kill_at_ms=[rng.randint(600, 1600), rng.randint(2200, 3800)],
        )
    if profile == ChaosProfileName.QUEUE_THRASH:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=25_000.0,
            packet_loss_prob=0.04,
            queue_thrash_ops=12,
        )
    if profile == ChaosProfileName.BURST_100:
        return ChaosConfig(
            profile=profile,
            seed=seed,
            bandwidth_kbps=45_000.0,
            bandwidth_jitter=0.25,
            packet_loss_prob=0.03,
            http_429_prob=0.04,
            saf_mode=True,
            configured_threads_pref=16,
        )
    # MIXED_UNIVERSAL
    return ChaosConfig(
        profile=profile,
        seed=seed,
        bandwidth_kbps=24_000.0,
        bandwidth_jitter=0.35,
        rtt_ms=75.0,
        packet_loss_prob=0.07,
        transient_error_prob=0.04,
        http_429_prob=0.06,
        retry_after_ms=900,
        captive_portal_prob=0.05,
        url_expiry_prob=0.08,
        url_ttl_ms=2_200,
        truncated_body_prob=0.04,
        saf_mode=True,
        saf_write_latency_ms=2.0,
        saf_rename_ms=160.0,
        saf_rename_fail_prob=0.10,
        app_kill_at_ms=[rng.randint(1000, 2800)] if rng.random() < 0.5 else [],
        queue_thrash_ops=4 if rng.random() < 0.5 else 0,
        torrent_stall_prob=0.10,
        configured_threads_pref=12,
    )


def _make_episode(
    rng: random.Random,
    episode_id: int,
    anime_id: int,
    source_id: int,
    source_type: SourceType,
    chaos: ChaosConfig,
) -> EpisodeSpec:
    if source_type == SourceType.SUBTITLE_EXTERNAL:
        size_bytes = rng.randint(24_000, 180_000)
        seg = SegmentSpec(index=0, size_bytes=size_bytes, checksum=(episode_id * 131 + size_bytes) & 0xFFFFFFFF, is_subtitle=True)
        return EpisodeSpec(
            episode_id=episode_id,
            anime_id=anime_id,
            source_id=source_id,
            source_type=source_type,
            total_size_bytes=size_bytes,
            segments=[seg],
            subtitle_count=1,
            subtitle_size_bytes=size_bytes,
            supports_range=False,
            known_content_length=True,
            expected_checksum=seg.checksum,
        )

    is_segmented = source_type in (
        SourceType.HLS_TS,
        SourceType.HLS_FMP4,
        SourceType.HLS_AES128,
        SourceType.HLS_SEPARATE_AUDIO,
        SourceType.DASH_MPD,
    )
    if is_segmented:
        num_segs = rng.randint(6, 14)
        segments: List[SegmentSpec] = []
        total_bytes = 0
        checksum = episode_id * 977
        has_fmp4 = source_type in (SourceType.HLS_FMP4, SourceType.DASH_MPD)
        has_iv_rot = source_type == SourceType.HLS_AES128 and (
            chaos.profile == ChaosProfileName.HLS_FMP4_AES_ROTATION or rng.random() < 0.5
        )
        if has_fmp4:
            init_sz = rng.randint(16_000, 48_000)
            init_cs = (init_sz ^ episode_id) & 0xFFFFFFFF
            segments.append(SegmentSpec(index=0, size_bytes=init_sz, checksum=init_cs, is_init=True))
            total_bytes += init_sz
            checksum = (checksum * 31 + init_cs) & 0xFFFFFFFF
        for i in range(num_segs):
            seg_sz = rng.randint(256_000, 768_000)
            seg_cs = ((i + 1) * 7919 + seg_sz + episode_id) & 0xFFFFFFFF
            segments.append(
                SegmentSpec(
                    index=len(segments),
                    size_bytes=seg_sz,
                    checksum=seg_cs,
                    encrypted=(source_type == SourceType.HLS_AES128),
                    has_explicit_iv=has_iv_rot,
                )
            )
            total_bytes += seg_sz
            checksum = (checksum * 31 + seg_cs) & 0xFFFFFFFF
        has_sep_audio = source_type in (SourceType.HLS_SEPARATE_AUDIO, SourceType.DASH_MPD)
        if has_sep_audio:
            for j in range(max(2, num_segs // 2)):
                a_sz = rng.randint(64_000, 160_000)
                a_cs = ((j + 1) * 3571 + a_sz + episode_id) & 0xFFFFFFFF
                segments.append(SegmentSpec(index=len(segments), size_bytes=a_cs ^ j if False else a_sz, checksum=a_cs, is_audio=True))
                total_bytes += a_sz
                checksum = (checksum * 31 + a_cs) & 0xFFFFFFFF
        sub_count = rng.randint(0, 2)
        return EpisodeSpec(
            episode_id=episode_id,
            anime_id=anime_id,
            source_id=source_id,
            source_type=source_type,
            total_size_bytes=total_bytes,
            segments=segments,
            subtitle_count=sub_count,
            subtitle_size_bytes=sub_count * 45_000,
            has_separate_audio=has_sep_audio,
            supports_range=False,
            known_content_length=False,
            has_fmp4_init=has_fmp4,
            has_explicit_iv_or_rotation=has_iv_rot,
            url_ttl_ms=chaos.url_ttl_ms if chaos.profile == ChaosProfileName.URL_EXPIRY else None,
            refreshable_url=True,
            requires_okhttp_cookies=(source_type == SourceType.DASH_MPD and (chaos.profile == ChaosProfileName.DASH_COOKIES or rng.random() < 0.4)),
            requires_source_fallback_headers=(rng.random() < 0.15 if chaos.profile == ChaosProfileName.MIXED_UNIVERSAL else False),
            expected_checksum=checksum,
        )

    is_short = (chaos.profile == ChaosProfileName.NOMINAL and episode_id == 1 and rng.random() < 0.25)
    total_bytes = rng.randint(350_000, 800_000) if is_short else rng.randint(3 * 1024 * 1024, 9 * 1024 * 1024)
    checksum = (episode_id * 104729 + total_bytes) & 0xFFFFFFFF
    supports_range = source_type == SourceType.DIRECT_RANGE
    ignores_range = (
        source_type == SourceType.DIRECT_RANGE
        and (chaos.profile == ChaosProfileName.RANGE_IGNORE_200 or (chaos.profile == ChaosProfileName.MIXED_UNIVERSAL and rng.random() < 0.35))
    )
    known_len = source_type != SourceType.DIRECT_UNKNOWN_LENGTH
    sub_count = rng.randint(0, 2)
    return EpisodeSpec(
        episode_id=episode_id,
        anime_id=anime_id,
        source_id=source_id,
        source_type=source_type,
        total_size_bytes=total_bytes,
        segments=[SegmentSpec(index=0, size_bytes=total_bytes, checksum=checksum)],
        subtitle_count=sub_count,
        subtitle_size_bytes=sub_count * 40_000,
        has_separate_audio=False,
        supports_range=supports_range,
        server_ignores_range=ignores_range,
        known_content_length=known_len,
        url_ttl_ms=chaos.url_ttl_ms if (chaos.profile == ChaosProfileName.URL_EXPIRY or rng.random() < 0.20) else None,
        refreshable_url=True,
        requires_source_fallback_headers=(rng.random() < 0.15 if chaos.profile == ChaosProfileName.MIXED_UNIVERSAL else False),
        expected_checksum=checksum,
        is_short_clip=is_short,
    )


def generate_workload(profile: ChaosProfileName, seed: int) -> Tuple[ChaosConfig, List[EpisodeSpec]]:
    chaos = build_chaos_config(profile, seed)
    rng = random.Random(seed ^ 0x9E3779B9)

    if profile == ChaosProfileName.BURST_100:
        count = 100
        anime_pool = [1, 2, 3, 4]
        source_pool = [10, 20, 30]
        allowed_types = [
            SourceType.DIRECT_RANGE,
            SourceType.DIRECT_NO_RANGE,
            SourceType.HLS_TS,
            SourceType.HLS_AES128,
            SourceType.HLS_SEPARATE_AUDIO,
        ]
    elif profile == ChaosProfileName.RANGE_IGNORE_200:
        count = 6
        anime_pool = [1, 2]
        source_pool = [10]
        allowed_types = [SourceType.DIRECT_RANGE]
    elif profile == ChaosProfileName.HLS_FMP4_AES_ROTATION:
        count = 6
        anime_pool = [1, 2]
        source_pool = [10, 20]
        allowed_types = [SourceType.HLS_FMP4, SourceType.HLS_AES128, SourceType.HLS_SEPARATE_AUDIO]
    elif profile == ChaosProfileName.DASH_COOKIES:
        count = 6
        anime_pool = [1, 2]
        source_pool = [10, 20]
        allowed_types = [SourceType.DASH_MPD]
    elif profile == ChaosProfileName.TORRENT_STALL:
        count = 6
        anime_pool = [1, 2]
        source_pool = [30]
        allowed_types = [SourceType.TORRENT_BRIDGE]
    elif profile == ChaosProfileName.MIXED_UNIVERSAL:
        count = 14
        anime_pool = [1, 2, 3]
        source_pool = [10, 20, 30]
        allowed_types = list(SourceType)
    elif profile == ChaosProfileName.DISK_FULL:
        count = 10
        anime_pool = [1, 2]
        source_pool = [10]
        allowed_types = [SourceType.DIRECT_RANGE, SourceType.HLS_TS]
    else:
        count = rng.randint(6, 12)
        anime_pool = [1, 2, 3]
        source_pool = [10, 20]
        allowed_types = [
            SourceType.DIRECT_RANGE,
            SourceType.DIRECT_NO_RANGE,
            SourceType.DIRECT_UNKNOWN_LENGTH,
            SourceType.HLS_TS,
            SourceType.HLS_FMP4,
            SourceType.HLS_AES128,
            SourceType.HLS_SEPARATE_AUDIO,
            SourceType.DASH_MPD,
            SourceType.SUBTITLE_EXTERNAL,
        ]

    episodes: List[EpisodeSpec] = []
    for idx in range(1, count + 1):
        anime_id = rng.choice(anime_pool)
        source_id = rng.choice(source_pool)
        st = rng.choice(allowed_types)
        episodes.append(_make_episode(rng, idx, anime_id, source_id, st, chaos))

    return chaos, episodes
