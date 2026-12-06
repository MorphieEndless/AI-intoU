"""Governor per-channel tracking through the real MCP tool handlers.

The registry is faked (an acking send_to_user, an empty device list) so the
assertion target is exactly what the handlers record into the governor:
which (device, output_type, feature_index) channels exist after each call.
"""
import asyncio

import pytest

import server.mcp_tools as mcp_tools
from app.schemas.patterns import PatternStep, StoredPattern
from server.governor import Governor
from server.models import CommandAck


@pytest.fixture()
def gov(monkeypatch):
    """A fresh Governor plus a registry that always acks with no devices."""
    fresh = Governor()
    monkeypatch.setattr(mcp_tools, "governor", fresh)

    async def send_to_user(user_id, command, wait_ack=True):
        return CommandAck(success=True, message="OK")

    async def get_devices(user_id):
        return []

    monkeypatch.setattr(mcp_tools.registry, "send_to_user", send_to_user)
    monkeypatch.setattr(mcp_tools.registry, "get_devices", get_devices)
    mcp_tools.current_user_id.set("user-1")
    return fresh


def run(coro):
    return asyncio.run(coro)


def test_output_and_stop_channels(gov):
    run(mcp_tools.HANDLERS["vibrate"](device="A", intensity=1.0, duration=0))
    run(mcp_tools.HANDLERS["led"](device="B", intensity=0.01, duration=1))
    state = gov._get("user-1")
    assert state.active_outputs[("A", "vibrate", None)].intensity == 1.0
    assert state.active_outputs[("B", "led", None)].intensity == 0.01

    # A device-scoped stop drops that device's channels only.
    run(mcp_tools.HANDLERS["stop"](device="B"))
    assert set(state.active_outputs) == {("A", "vibrate", None)}
    assert state.current_intensity == 1.0

    run(mcp_tools.HANDLERS["stop"](device="all"))
    assert not state.active_outputs


def test_pattern_command_records_its_output_type(gov):
    run(mcp_tools.HANDLERS["pulse"](
        device="A", output_type="vibrate", intensity=0.5, duration=10,
    ))
    state = gov._get("user-1")
    entry = state.active_outputs[("A", "vibrate", None)]
    assert entry.intensity == 0.5 and entry.expires_at > 0


def test_play_pattern_records_custom_pattern_channel(gov, monkeypatch):
    pattern = StoredPattern(
        id="pat1", name="rolling",
        steps=[PatternStep(duration_ms=1000, vibrate=0.4, constrict=0.2)],
    )
    monkeypatch.setattr(
        mcp_tools.pattern_store, "get", lambda _uid, _name: pattern,
    )
    result = run(mcp_tools.HANDLERS["play_pattern"](
        name_or_id="rolling", device="yingti",
    ))
    assert not result.startswith("Error"), result
    state = gov._get("user-1")
    entry = state.active_outputs[("yingti", "custom_pattern", None)]
    assert entry.intensity == 0.4


def test_intensity_zero_clears_only_that_channel(gov):
    run(mcp_tools.HANDLERS["vibrate"](device="A", intensity=1.0, duration=0))
    run(mcp_tools.HANDLERS["constrict"](device="A", intensity=0.6, duration=0))
    run(mcp_tools.HANDLERS["vibrate"](device="A", intensity=0.0, duration=0))
    state = gov._get("user-1")
    assert ("A", "vibrate", None) not in state.active_outputs
    assert ("A", "constrict", None) in state.active_outputs
