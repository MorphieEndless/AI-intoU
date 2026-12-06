"""Trusted-proxy client IP resolution (X-Forwarded-For done safely).

Every entry point that rate-limits or bans by IP goes through
`resolve_client_ip`. The rule is simple: only peers listed in
`SB_TRUSTED_PROXIES` may speak for a client via X-Forwarded-For — anything
else can forge the header at will, so an untrusted peer's XFF is ignored
entirely and the peer address is used.

When the peer IS trusted, the answer is the rightmost non-trusted hop:
hops left of it are client-forgeable (the client may prepend anything),
hops right of it are appended by proxies we already trust.
"""
from __future__ import annotations

import functools
import ipaddress
import logging
from typing import Mapping

from app.config import settings

log = logging.getLogger("ai_intou.client_ip")

_warned_untrusted_xff = False


@functools.lru_cache(maxsize=32)
def trusted_networks(spec: str) -> tuple:
    """Parse a comma-separated list of IPs/CIDRs. Bad entries raise ValueError."""
    networks = []
    for entry in (spec or "").split(","):
        entry = entry.strip()
        if entry:
            networks.append(ipaddress.ip_network(entry, strict=False))
    return tuple(networks)


def _parse_ip(text: str):
    """An IP address normalized across the v4-mapped-v6 boundary, or None."""
    try:
        ip = ipaddress.ip_address(text.strip())
    except ValueError:
        return None
    return getattr(ip, "ipv4_mapped", None) or ip


def _is_trusted(ip, networks) -> bool:
    return any(ip in net for net in networks)


def _xff_values(headers) -> list[str]:
    """Every X-Forwarded-For header value (Starlette Headers or a plain dict)."""
    if not headers:
        return []
    if hasattr(headers, "getlist"):
        return list(headers.getlist("x-forwarded-for"))
    value = headers.get("x-forwarded-for", headers.get("X-Forwarded-For", ""))
    return [value] if value else []


def _warn_untrusted_xff(peer_ip, headers) -> None:
    """One-time hint that a reverse proxy was seen but is not configured."""
    global _warned_untrusted_xff
    if (_warned_untrusted_xff or peer_ip is None
            or not _xff_values(headers)
            or not (peer_ip.is_private or peer_ip.is_loopback)):
        return
    _warned_untrusted_xff = True
    log.warning(
        "Ignoring X-Forwarded-For from an untrusted private/loopback peer. "
        "If a reverse proxy fronts this server, add it to SB_TRUSTED_PROXIES."
    )


def resolve_client_ip(
    peer: str | None,
    headers: Mapping | None = None,
    trusted: str | None = None,
) -> str:
    """The client IP to rate-limit/ban on — never a forgeable header value.

    peer    — the socket peer (request.client.host / ws.client.host)
    headers — Starlette Headers or a plain dict of request headers
    trusted — TRUSTED_PROXIES override; defaults to the configured value
    """
    if not peer:
        return "unknown"
    spec = settings.TRUSTED_PROXIES if trusted is None else trusted
    try:
        networks = trusted_networks(spec)
    except ValueError:
        networks = ()  # fail closed: a broken trust list trusts nothing

    peer_ip = _parse_ip(peer)
    if peer_ip is None or not _is_trusted(peer_ip, networks):
        # Not a configured proxy — its XFF, if any, is client-supplied.
        _warn_untrusted_xff(peer_ip, headers)
        return peer

    chain: list[str] = []
    for value in _xff_values(headers):
        chain.extend(hop.strip() for hop in value.split(","))
    for hop in reversed(chain):
        if not hop:
            continue
        ip = _parse_ip(hop)
        if ip is None:
            # A malformed hop invalidates the chain left of it.
            return peer
        if not _is_trusted(ip, networks):
            return str(ip)
    return peer
