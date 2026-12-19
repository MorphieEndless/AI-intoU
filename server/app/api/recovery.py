"""Recovery codes are never login credentials, tokens or log fields."""
import asyncio

from fastapi import APIRouter, HTTPException, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field

from app.api.accounts import _parse, _say
from app.api.deps import guard_auth_attempt, json_body, require_admin
from app.core.rate_limit import ip_tracker, rate_limiter
from app.domain import recovery
from app.domain.identity import IdentityError
from app.infra.session_registry import registry

router = APIRouter(tags=["recovery"])


class Enrollment(BaseModel):
    model_config = ConfigDict(extra="forbid")
    password: str = Field(min_length=1, max_length=72)


class Proof(BaseModel):
    model_config = ConfigDict(extra="forbid")
    code: str = Field(min_length=6, max_length=64)


class Reset(Proof):
    username: str = Field(min_length=1, max_length=32)
    new_password: str = Field(min_length=8, max_length=72)


class Success(BaseModel):
    ok: bool = True


class Temporary(BaseModel):
    temporary_password: str


class Seed(BaseModel):
    secret: str


def private(model):
    return JSONResponse(model.model_dump(), headers={"Cache-Control": "no-store"})


@router.post("/api/admin/users/{user_id}/temporary-password", response_model=Temporary)
async def temporary(user_id: str, request: Request):
    await require_admin(request)
    password = await asyncio.to_thread(recovery.issue_temporary, user_id)
    if not password:
        raise HTTPException(400, "请选择已启用的普通用户")
    return private(Temporary(temporary_password=password))


@router.post("/api/admin/authenticator", response_model=Seed)
async def enroll(request: Request):
    admin = await require_admin(request)
    ip = await guard_auth_attempt(request)
    body = _parse(Enrollment, await json_body(request))
    secret = await asyncio.to_thread(recovery.start_enrollment, admin.user_id, body.password)
    if not secret:
        await ip_tracker.record_failure(ip)
        raise HTTPException(403, "密码错误")
    return private(Seed(secret=secret))


@router.post("/api/admin/authenticator/confirm", response_model=Success)
async def confirm(request: Request):
    admin = await require_admin(request)
    ip = await guard_auth_attempt(request)
    body = _parse(Proof, await json_body(request))
    if not await asyncio.to_thread(recovery.confirm, admin.user_id, body.code):
        await ip_tracker.record_failure(ip)
        raise HTTPException(403, "验证码错误或已过期")
    return Success()


@router.post("/auth/recover", response_model=Success)
async def recover(request: Request):
    ip = await guard_auth_attempt(request)
    body = _parse(Reset, await json_body(request))
    name = body.username.strip().lower()
    if not await rate_limiter.check(f"recover:{name}", "5/minute"):
        raise HTTPException(429, "尝试次数过多，请稍后再试")
    try:
        uid = await asyncio.to_thread(recovery.recover, name, body.code, body.new_password)
    except IdentityError as exc:
        raise HTTPException(400, _say(exc)) from None
    if not uid:
        await ip_tracker.record_failure(ip)
        raise HTTPException(401, "账号或恢复凭证无效")
    await registry.disconnect(uid, reason="Password recovery")
    return Success()
