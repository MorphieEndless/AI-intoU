"""Trusted-proxy client IP resolution + bounded-memory rate-limit state.

IPs here are RFC 5737 documentation ranges (192.0.2.x / 198.51.100.x /
203.0.113.x), loopback or RFC 1918 — never real addresses.
"""
import asyncio
import time

import pytest
from starlette.datastructures import Headers
from starlette.requests import Request

import app.core.rate_limit as rl
from app.config import Settings, validate
from app.core.client_ip import resolve_client_ip, trusted_networks
from server import relay_hub

TRUSTED = "127.0.0.1,::1"


# ── XFF only counts from trusted peers ──────────────────────────────────

def test_untrusted_peer_xff_is_ignored():
    headers = {"x-forwarded-for": "198.51.100.1"}
    assert resolve_client_ip("203.0.113.7", headers, trusted=TRUSTED) == "203.0.113.7"
    # A peer that is not an IP at all (Starlette TestClient) is untouched.
    assert resolve_client_ip("testclient", headers, trusted=TRUSTED) == "testclient"


def test_trusted_peer_uses_rightmost_non_trusted_hop():
    headers = {"x-forwarded-for": "198.51.100.9, 203.0.113.5"}
    # The left entry is client-forgeable; the rightmost hop wins.
    assert resolve_client_ip("127.0.0.1", headers, trusted=TRUSTED) == "203.0.113.5"


def test_multi_hop_walks_past_trusted_proxies():
    trusted = "127.0.0.1,::1,10.0.0.0/8"
    headers = {"x-forwarded-for": "198.51.100.9, 203.0.113.5, 10.1.2.3"}
    assert resolve_client_ip("127.0.0.1", headers, trusted=trusted) == "203.0.113.5"


def test_all_hops_trusted_or_no_header_returns_peer():
    trusted = "127.0.0.1,10.0.0.0/8"
    assert resolve_client_ip("127.0.0.1", {"x-forwarded-for": "10.1.2.3"},
                             trusted=trusted) == "127.0.0.1"
    assert resolve_client_ip("127.0.0.1", {}, trusted=TRUSTED) == "127.0.0.1"
    assert resolve_client_ip("127.0.0.1", None, trusted=TRUSTED) == "127.0.0.1"


def test_malformed_hop_invalidates_the_chain():
    headers = {"x-forwarded-for": "198.51.100.9, garbage"}
    assert resolve_client_ip("127.0.0.1", headers, trusted=TRUSTED) == "127.0.0.1"


def test_ipv4_mapped_and_ipv6_peers_match_the_trust_list():
    headers = {"x-forwarded-for": "203.0.113.5"}
    assert resolve_client_ip("::ffff:127.0.0.1", headers, trusted=TRUSTED) == "203.0.113.5"
    assert resolve_client_ip("::1", headers, trusted=TRUSTED) == "203.0.113.5"


def test_repeated_xff_header_lines_combine():
    headers = Headers(raw=[
        (b"x-forwarded-for", b"198.51.100.9"),
        (b"x-forwarded-for", b"203.0.113.5"),
    ])
    assert resolve_client_ip("127.0.0.1", headers, trusted=TRUSTED) == "203.0.113.5"


def test_missing_peer_is_unknown():
    assert resolve_client_ip(None) == "unknown"


def test_invalid_trusted_proxies_fails_validation():
    with pytest.raises(ValueError):
        trusted_networks("not-an-ip")
    with pytest.raises(RuntimeError, match="SB_TRUSTED_PROXIES"):
        validate(Settings(TRUSTED_PROXIES="not-an-ip"))


# ── entry-point wiring ──────────────────────────────────────────────────

def _request(client_host: str, xff: str | None = None) -> Request:
    headers = [(b"x-forwarded-for", xff.encode())] if xff else []
    return Request({
        "type": "http", "method": "GET", "path": "/",
        "headers": headers, "client": (client_host, 1234),
    })


def test_deps_client_ip_honours_trusted_proxy(monkeypatch):
    from app.api import deps
    from app.config import settings

    monkeypatch.setattr(settings, "TRUSTED_PROXIES", TRUSTED)
    assert deps.client_ip(_request("127.0.0.1", "203.0.113.5")) == "203.0.113.5"
    assert deps.client_ip(_request("203.0.113.7", "198.51.100.1")) == "203.0.113.7"


def test_relay_hub_ignores_xff_from_untrusted_peer():
    headers = {"x-forwarded-for": "198.51.100.1"}
    assert relay_hub.get_ip_from_headers("203.0.113.7", headers) == "203.0.113.7"


# ── in-memory state stays bounded ───────────────────────────────────────

def test_ip_ban_tracker_sweeps_expired_failures_and_bans(monkeypatch):
    tracker = rl.IPBanTracker()
    fake_now = [time.time()]
    monkeypatch.setattr(rl.time, "time", lambda: fake_now[0])

    asyncio.run(tracker.record_failure("203.0.113.7"))
    assert "203.0.113.7" in tracker._failures

    fake_now[0] += 3600 + 61  # past the 1h window AND the 60s sweep interval
    asyncio.run(tracker.record_failure("198.51.100.9"))
    assert "203.0.113.7" not in tracker._failures
    assert "198.51.100.9" in tracker._failures

    tracker._bans["198.51.100.5"] = fake_now[0] - 1
    assert asyncio.run(tracker.is_banned("198.51.100.5")) is False
    assert "198.51.100.5" not in tracker._bans


def test_rate_limiter_sweeps_stale_windows(monkeypatch):
    limiter = rl.RateLimiter()
    fake_now = [time.time()]
    monkeypatch.setattr(rl.time, "time", lambda: fake_now[0])

    assert asyncio.run(limiter.check("k", "1/second")) is True
    assert "k" in limiter._windows

    fake_now[0] += 61
    asyncio.run(limiter.check("other", "5/minute"))
    assert "k" not in limiter._windows
    assert "k" not in limiter._periods


def test_ws_ip_slot_is_fully_released():
    relay_hub.ws_count_by_ip.clear()
    ip = "203.0.113.9"
    assert asyncio.run(relay_hub.check_ws_ip_limit(ip)) is None
    asyncio.run(relay_hub.release_ws_ip_slot(ip))
    assert ip not in relay_hub.ws_count_by_ip


def test_banned_ip_check_creates_no_counter():
    relay_hub.ws_count_by_ip.clear()
    ip = "203.0.113.10"
    relay_hub.ip_tracker._bans[ip] = time.time() + 60
    assert asyncio.run(relay_hub.check_ws_ip_limit(ip)) == "Temporarily banned"
    assert ip not in relay_hub.ws_count_by_ip
