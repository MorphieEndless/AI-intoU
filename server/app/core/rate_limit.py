"""In-memory rate limiting and progressive IP banning (single process, §1.7).

Moved out of the legacy `server/auth.py` so the new access layer (`app/api`)
can use them without importing the legacy package. `server.auth` re-exports
the same singletons, so legacy callers keep working and every caller shares
one counter.
"""
from __future__ import annotations

import asyncio
import time
from collections import defaultdict

from app.config import settings


_SWEEP_INTERVAL = 60.0  # seconds between opportunistic dict cleanups


class IPBanTracker:
    """Track failed auth attempts per IP; ban temporarily past a threshold."""

    def __init__(self):
        self._failures: dict[str, list[float]] = defaultdict(list)
        self._bans: dict[str, float] = {}  # ip → ban_expires_at timestamp
        self._last_sweep = 0.0
        self._lock = asyncio.Lock()

    def _sweep(self, now: float) -> None:
        """Drop expired failure lists and bans (at most once a minute)."""
        if now - self._last_sweep < _SWEEP_INTERVAL:
            return
        self._last_sweep = now
        window = now - 3600
        for ip in [ip for ip, ts in self._failures.items()
                   if all(t <= window for t in ts)]:
            del self._failures[ip]
        for ip in [ip for ip, exp in self._bans.items() if exp <= now]:
            del self._bans[ip]

    async def record_failure(self, ip: str):
        async with self._lock:
            now = time.time()
            self._sweep(now)
            window = now - 3600  # 1-hour sliding window
            failures = [t for t in self._failures.get(ip, ()) if t > window]
            failures.append(now)
            if len(failures) >= settings.BAN_THRESHOLD:
                self._bans[ip] = now + (settings.BAN_DURATION_MINUTES * 60)
                self._failures.pop(ip, None)
            else:
                self._failures[ip] = failures

    async def is_banned(self, ip: str) -> bool:
        async with self._lock:
            self._sweep(time.time())
            if ip not in self._bans:
                return False
            if time.time() > self._bans[ip]:
                del self._bans[ip]
                return False
            return True

    async def clear_failures(self, ip: str):
        async with self._lock:
            self._failures.pop(ip, None)

    @property
    def banned_count(self) -> int:
        now = time.time()
        return sum(1 for exp in self._bans.values() if exp > now)


class RateLimiter:
    """Sliding-window counters. Rate strings look like "5/minute"."""

    PERIODS = {"second": 1, "minute": 60, "hour": 3600, "day": 86400}

    def __init__(self):
        self._windows: dict[str, list[float]] = defaultdict(list)
        self._periods: dict[str, int] = {}  # key → window length in seconds
        self._last_sweep = 0.0
        self._lock = asyncio.Lock()

    @staticmethod
    def _parse_rate(rate_str: str) -> tuple[int, int]:
        count_str, period_str = rate_str.split("/")
        return int(count_str), RateLimiter.PERIODS[period_str]

    def _sweep(self, now: float) -> None:
        """Drop keys whose newest timestamp fell out of their window."""
        if now - self._last_sweep < _SWEEP_INTERVAL:
            return
        self._last_sweep = now
        for key in [key for key, ts in self._windows.items()
                    if key in self._periods
                    and all(t <= now - self._periods[key] for t in ts)]:
            del self._windows[key]
            self._periods.pop(key, None)

    async def check(self, key: str, rate_str: str) -> bool:
        """True if allowed (and the attempt is recorded)."""
        max_count, period = self._parse_rate(rate_str)
        async with self._lock:
            now = time.time()
            self._sweep(now)
            window_start = now - period
            entries = [t for t in self._windows.get(key, ()) if t > window_start]
            self._periods[key] = period
            if len(entries) >= max_count:
                self._windows[key] = entries
                return False
            entries.append(now)
            self._windows[key] = entries
            return True


ip_tracker = IPBanTracker()
rate_limiter = RateLimiter()
