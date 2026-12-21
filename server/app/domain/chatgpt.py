"""Authorization code and rotating refresh grants for one public PKCE client."""
import base64
import hashlib
import re
import secrets
import time

import jwt
from pydantic import BaseModel
from sqlalchemy import delete, text

from app.config import settings
from app.core.security import (
    JWT_ALGORITHM, can_delegate, delegated_agent, hash_api_token, lookup_api_token,
)
from app.db import session_scope
from app.models import ChatGPTGrant

CLIENT_ID = "ai-intou-chatgpt"
REDIRECT = "https://chatgpt.com/connector_platform_oauth_redirect"
CODE_SECONDS = 120
ACCESS_SECONDS = 3600
GRANT_SECONDS = 30 * 86400


class Tokens(BaseModel):
    access_token: str
    token_type: str = "Bearer"
    expires_in: int
    scope: str
    refresh_token: str | None = None


def authorize(agent: str, challenge: str, scope: str) -> str | None:
    with session_scope() as s:
        owner = lookup_api_token(agent, session=s, touch=False)
        if not can_delegate(owner):
            return None
        now = int(time.time())
        s.execute(delete(ChatGPTGrant).where(ChatGPTGrant.expires_at <= now))
        code = secrets.token_urlsafe(32)
        s.add(ChatGPTGrant(id=hash_api_token(code), agent_id=owner.token_id,
                           resource=settings.CHATGPT_ISSUER + "/mcp", scope=scope,
                           challenge=challenge, expires_at=now + CODE_SECONDS))
        return code


def redeem(code: str, verifier: str) -> Tokens | None:
    if (not re.fullmatch(r"[A-Za-z0-9_-]{43}", code)
            or not re.fullmatch(r"[A-Za-z0-9._~-]{43,128}", verifier)):
        return None
    digest = hashlib.sha256(verifier.encode()).digest()
    challenge = base64.urlsafe_b64encode(digest).rstrip(b"=").decode()
    return _exchange(hash_api_token(code), challenge=challenge)


def refresh(token: str, scope: str | None) -> Tokens | None:
    try:
        claims = jwt.decode(token, settings.SECRET_KEY, algorithms=[JWT_ALGORITHM],
                            issuer=settings.CHATGPT_ISSUER, audience=CLIENT_ID,
                            options={"require": ["exp", "sub", "generation"]})
    except jwt.InvalidTokenError:
        return None
    if claims.get("typ") != "chatgpt_refresh":
        return None
    return _exchange(claims["sub"], generation=claims["generation"], scope=scope)


def _exchange(grant_id: str, *, challenge=None, generation=None, scope=None) -> Tokens | None:
    with session_scope() as s:
        # Serialize consumption BEFORE reading the grant, including across connections.
        s.execute(text("BEGIN IMMEDIATE"))
        grant = s.get(ChatGPTGrant, grant_id)
        now = int(time.time())
        if (not grant or grant.expires_at <= now or grant.resource != settings.CHATGPT_ISSUER + "/mcp"
                or not delegated_agent(s, grant.agent_id)):
            return None
        offline = "offline_access" in grant.scope.split()
        if challenge is not None:
            if grant.challenge is None or not secrets.compare_digest(challenge, grant.challenge):
                return None
            grant.challenge = None
            grant.expires_at = now + (GRANT_SECONDS if offline else ACCESS_SECONDS)
        else:
            if not offline or grant.challenge is not None:
                return None
            if grant.generation != generation:
                # Only a valid, previously signed refresh token can reach this branch.
                s.delete(grant)
                return None
            if scope is not None and set(scope.split()) != set(grant.scope.split()):
                return None

        access = "aiu_oauth_" + secrets.token_urlsafe(32)
        grant.access_hash = hash_api_token(access)
        grant.access_until = min(now + ACCESS_SECONDS, grant.expires_at)
        result = Tokens(access_token=access, expires_in=grant.access_until - now, scope=grant.scope)
        if offline:
            grant.generation += 1
            result.refresh_token = jwt.encode({
                "typ": "chatgpt_refresh", "sub": grant.id, "generation": grant.generation,
                "iss": settings.CHATGPT_ISSUER, "aud": CLIENT_ID, "exp": grant.expires_at,
            }, settings.SECRET_KEY, algorithm=JWT_ALGORITHM)
        return result
