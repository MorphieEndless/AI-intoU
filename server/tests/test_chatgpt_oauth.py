"""OAuth contract with a simulated ChatGPT client. No relay or external traffic."""
import base64
import hashlib
from concurrent.futures import ThreadPoolExecutor
from urllib.parse import parse_qs, urlsplit

import pytest
from fastapi.testclient import TestClient

from app.config import settings
from app.core.security import issue_session_token, lookup_api_token
from app.db import session_scope
from app.models import ApiToken, ChatGPTGrant, User
from server.app import app

ORIGIN = "https://example.com"
CLIENT = "ai-intou-chatgpt"
CALLBACK = "https://chatgpt.com/connector_platform_oauth_redirect"
RESOURCE = ORIGIN + "/mcp"
VERIFIER = "v" * 64
CHALLENGE = base64.urlsafe_b64encode(hashlib.sha256(VERIFIER.encode()).digest()).decode().rstrip("=")
QUERY = dict(response_type="code", client_id=CLIENT, redirect_uri=CALLBACK, resource=RESOURCE,
             state="opaque & = +", code_challenge=CHALLENGE, code_challenge_method="S256",
             scope="mcp offline_access")


@pytest.fixture()
def client(monkeypatch):
    monkeypatch.setattr(settings, "CHATGPT_ISSUER", ORIGIN)
    with TestClient(app, base_url=ORIGIN, follow_redirects=False) as c:
        yield c


@pytest.fixture()
def agent(make_account, mint):
    return mint(make_account()["user_id"], "agent")


def rpc(c, credential=None, method="initialize", **params):
    headers = {"Authorization": "Bearer " + credential} if credential else {}
    return c.post("/mcp", headers=headers, json=dict(jsonrpc="2.0", id=1, method=method, params=params))


def consent(c, agent, origin=ORIGIN, decision="allow", **changes):
    return c.post("/oauth/authorize", params=QUERY | changes, headers={"Origin": origin},
                  data=dict(agent_token=agent, decision=decision))


def authorize(c, agent, **changes):
    r = consent(c, agent, **changes)
    assert r.status_code == 303 and r.headers["location"].startswith(CALLBACK + "?")
    q = parse_qs(urlsplit(r.headers["location"]).query)
    assert q["state"] == [QUERY["state"]] and q["iss"] == [ORIGIN]
    return q["code"][0]


def exchange(c, code, **changes):
    fields = dict(grant_type="authorization_code", code=code, client_id=CLIENT, resource=RESOURCE,
                  redirect_uri=CALLBACK, code_verifier=VERIFIER)
    return c.post("/oauth/token", data=fields | changes)


def refresh(c, token, **changes):
    fields = dict(grant_type="refresh_token", refresh_token=token, client_id=CLIENT, resource=RESOURCE)
    return c.post("/oauth/token", data=fields | changes)


def test_disabled_by_default(monkeypatch):
    monkeypatch.setattr(settings, "CHATGPT_ISSUER", "")
    with TestClient(app) as c:
        assert c.get("/.well-known/oauth-authorization-server").status_code == 404
        assert c.get("/oauth/authorize", params=QUERY).status_code == 404
        assert c.post("/oauth/token").status_code == 404
        assert "www-authenticate" not in rpc(c).headers


def test_discovery_and_consent(client):
    r = rpc(client)
    assert r.status_code == 401
    path = "/.well-known/oauth-protected-resource/mcp"
    assert ORIGIN + path in r.headers["www-authenticate"]
    meta = client.get(path).json()
    assert meta["resource"] == RESOURCE and meta["authorization_servers"] == [ORIGIN]
    auth = client.get("/.well-known/oauth-authorization-server").json()
    assert auth["issuer"] == ORIGIN and auth["code_challenge_methods_supported"] == ["S256"]
    assert auth["authorization_response_iss_parameter_supported"] is True
    assert auth["token_endpoint_auth_methods_supported"] == ["none"]
    r = client.get(auth["authorization_endpoint"], params=QUERY)
    assert r.status_code == 200 and 'type="password"' in r.text
    assert "no-store" in r.headers["cache-control"]
    denied = consent(client, "", decision="deny")
    assert parse_qs(urlsplit(denied.headers["location"]).query) == {
        "iss": [ORIGIN], "state": [QUERY["state"]], "error": ["access_denied"]}


@pytest.mark.parametrize("bad", [
    {"client_id": "other"}, {"redirect_uri": CALLBACK + ".test"}, {"resource": ORIGIN},
    {"code_challenge_method": "plain"}, {"code_challenge": "short"}, {"scope": "admin"},
    {"response_type": "token"}, {"origin": "https://attacker.test"},
])
def test_untrusted_requests_never_get_a_code(client, bad):
    r = consent(client, "", **bad)
    assert 400 <= r.status_code < 500 and "location" not in r.headers


def test_non_agent_rejected(client, make_account, mint):
    user = make_account()
    for secret in (mint(user["user_id"], "phone"), issue_session_token(user["user_id"], user["username"])):
        r = consent(client, secret)
        assert r.status_code == 400 and secret not in r.text


def test_exchange_bound_to_client_and_pkce(client, agent):
    code = authorize(client, agent)
    for bad in (dict(client_id="other"), dict(code_verifier="x"*64),
                dict(resource=ORIGIN), dict(redirect_uri=CALLBACK + "/bad")):
        assert exchange(client, code, **bad).status_code == 400
    with ThreadPoolExecutor(2) as pool:
        results = list(pool.map(lambda _: exchange(client, code), range(2)))
    assert sorted(r.status_code for r in results) == [200, 400]


def test_mcp_only_restart_and_rotation(monkeypatch, agent):
    monkeypatch.setattr(settings, "CHATGPT_ISSUER", ORIGIN)
    with TestClient(app, base_url=ORIGIN, follow_redirects=False) as client:
        code = authorize(client, agent)
        r = exchange(client, code)
        assert r.status_code == 200 and r.headers["cache-control"] == "no-store"
        t = r.json()
        access, old = t["access_token"], t["refresh_token"]
        assert agent not in r.text and access != old
        assert rpc(client, access, "tools/list").json()["result"]["tools"]
        assert rpc(client, old).status_code == rpc(client, code).status_code == 401
        for path in ("/api/tokens", "/safety/config", "/patterns"):
            assert client.get(path, headers={"Authorization": "Bearer " + access}).status_code in (401, 403)
    with TestClient(app, base_url=ORIGIN) as c:
        assert refresh(c, old, resource=ORIGIN).status_code == 400
        new = refresh(c, old).json()
        assert new["refresh_token"] != old
        assert rpc(c, new["access_token"]).status_code == 200
        assert refresh(c, old).json()["error"] == "invalid_grant"
        assert rpc(c, new["access_token"]).status_code == 401
        assert refresh(c, new["refresh_token"]).status_code == 400
        assert rpc(c, agent).status_code == 200


@pytest.mark.parametrize("change", ["revoke", "expire", "disable"])
def test_parent_lifecycle(client, agent, change, make_account, mint):
    other = mint(make_account()["user_id"], "agent")
    t = exchange(client, authorize(client, agent)).json()
    second = exchange(client, authorize(client, other)).json()
    pending = authorize(client, agent)
    with session_scope() as s:
        token = s.get(ApiToken, lookup_api_token(agent, session=s).token_id)
        if change == "disable":
            s.get(User, token.user_id).is_active = 0
        elif change == "expire":
            token.expires_at = "2000-01-01T00:00:00+00:00"
        else:
            token.revoked_at = "2026-01-01T00:00:00+00:00"
    assert exchange(client, pending).status_code == 400
    assert rpc(client, t["access_token"]).status_code == 401
    assert refresh(client, t["refresh_token"]).status_code == 400
    assert rpc(client, second["access_token"]).status_code == 200
    assert rpc(client, other).status_code == 200


def test_expiry_and_no_offline_grant(client, agent):
    code = authorize(client, agent, scope="mcp")
    t = exchange(client, code).json()
    assert t["scope"] == "mcp" and "refresh_token" not in t
    with session_scope() as s:
        grant = s.get(ChatGPTGrant, hashlib.sha256(code.encode()).hexdigest())
        assert grant.access_hash != t["access_token"] and grant.challenge is None
        grant.access_until = 0
    assert rpc(client, t["access_token"]).status_code == 401
    pending = authorize(client, agent)
    with session_scope() as s:
        s.get(ChatGPTGrant, hashlib.sha256(pending.encode()).hexdigest()).expires_at = 0
    assert exchange(client, pending).status_code == 400


def test_scoped_grant_and_parallel_refresh(client, agent):
    t = exchange(client, authorize(client, agent)).json()
    with client.websocket_connect("/ws/phone") as ws:
        ws.send_json({"type": "phone_auth", "token": t["access_token"]})
        assert ws.receive_json()["type"] == "auth_error"
    assert refresh(client, t["refresh_token"], scope="mcp admin").status_code == 400
    with ThreadPoolExecutor(2) as pool:
        results = list(pool.map(lambda _: refresh(client, t["refresh_token"]), range(2)))
    assert sorted(r.status_code for r in results) == [200, 400]
    issued = next(r.json() for r in results if r.status_code == 200)
    assert rpc(client, issued["access_token"]).status_code == 401
    assert rpc(client, agent).status_code == 200


def test_two_accounts_route_independently(client, agent, make_account, mint, monkeypatch):
    from server.mcp_tools import HANDLERS, current_user_id

    async def report_identity(**kwargs):
        return current_user_id.get()

    monkeypatch.setitem(HANDLERS, "list_devices", report_identity)
    other = mint(make_account()["user_id"], "agent")
    credentials = [(a, exchange(client, authorize(client, a)).json()) for a in (agent, other)]
    for key, t in credentials:
        r = rpc(client, t["access_token"], "tools/call", name="list_devices", arguments={})
        assert r.json()["result"]["content"][0]["text"] == lookup_api_token(key).user_id
    monkeypatch.setattr(settings, "CHATGPT_ISSUER", "")
    assert rpc(client, t["access_token"]).status_code == 401
    assert rpc(client, key).status_code == 200


def test_upgrade_from_v020_preserves_existing_tokens(tmp_path, monkeypatch):
    from alembic import command
    from app.db import alembic_config, current_revision, upgrade_to_head
    from app.domain.identity import create_user, mint_token

    db = str(tmp_path / "upgrade.db")
    monkeypatch.setattr(settings, "DB_PATH", db)
    command.upgrade(alembic_config(), "0003_invites")
    with session_scope() as s:
        owner = create_user(s, "upgrade", "one-off-migration-test")
        keys = {k: mint_token(s, owner, kind=k, name=k)[0] for k in ("agent", "phone")}
    upgrade_to_head()
    assert current_revision() == "0004_chatgpt"
    for kind, key in keys.items():
        assert lookup_api_token(key).kind == kind
    command.downgrade(alembic_config(), "0003_invites")
    assert lookup_api_token(keys["agent"]).user_id == owner.id


def test_invalid_issuer(monkeypatch):
    from app.config import validate

    for origin in ("http://example.com", ORIGIN + "/", ORIGIN + "/mcp", ORIGIN + "?x",
                   "https://name@example.com", ORIGIN + ":bad"):
        monkeypatch.setattr(settings, "CHATGPT_ISSUER", origin)
        with pytest.raises((RuntimeError, ValueError)):
            validate()


def test_scope_and_audience_rechecked(client, agent, monkeypatch):
    t = exchange(client, authorize(client, agent)).json()
    with monkeypatch.context() as changes:
        changes.setattr(settings, "CHATGPT_ISSUER", "https://other.example.com")
        assert rpc(client, t["access_token"]).status_code == 401
    with session_scope() as s:
        row = s.get(ApiToken, lookup_api_token(agent, session=s).token_id)
        row.scopes = '["status"]'
    assert rpc(client, t["access_token"]).status_code == 401
    assert refresh(client, t["refresh_token"]).status_code == 400
    assert consent(client, agent).status_code == 400
