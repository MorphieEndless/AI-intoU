"""Authenticated, exact-ID library API. No metadata route controls hardware."""
import hashlib
import json
import re
from typing import Literal
from fastapi import APIRouter, HTTPException, Request
from fastapi.responses import JSONResponse, Response
from app.schemas.patterns import (
    BUILTIN_ID, MetadataPatch, PatternPage, PatternSummary, StoredPattern, DeleteResult, LibraryArchive, ImportResult,
)
from app.api.deps import require
from .auth import rate_limiter
from .pattern_store import pattern_store

router = APIRouter(prefix="/patterns", tags=["patterns"])


async def user_id(request: Request) -> str:
    # The App manages its library with its phone token (or a session).
    # AI clients use the MCP tools; they get no REST write path, so the
    # human-only preference flags stay human-only.
    principal = await require(request, kinds=("phone",), allow_session=True)
    if not await rate_limiter.check(f"library:{principal.user_id}", "120/minute"):
        raise HTTPException(429, "Too many library requests")
    return principal.user_id


def response(model):
    return JSONResponse(model.model_dump(exclude_none=True), headers={"Cache-Control": "no-store"})


def list_etag(body: bytes, *params) -> str:
    digest = hashlib.sha256(json.dumps(params, ensure_ascii=False).encode() + b"\n" + body).hexdigest()[:32]
    return f'"{digest}"'


def etag_matches(header: str | None, etag: str) -> bool:
    if not header:
        return False
    tags = {t.strip().removeprefix("W/") for t in header.split(",")}   # CDNs may weaken tags when compressing
    return "*" in tags or etag in tags


@router.get("", response_model=PatternPage)
async def list_patterns(request: Request, offset: int = 0, limit: int = 30,
    filter: Literal["all", "liked", "favorites"] = "all", q: str = "", include_steps: bool = False):
    uid = await user_id(request)
    if offset < 0 or not 1 <= limit <= 50 or len(q) > 120:
        raise HTTPException(400, "Invalid pagination or search")
    query = q.strip().casefold()
    patterns = [p for p in pattern_store.library(uid)
        if (filter != "liked" or p.is_liked) and (filter != "favorites" or p.is_favorite)
        and (not query or query in (p.name + " " + p.description).casefold())]
    result = []
    for p in patterns[offset:offset + limit]:
        values = p.model_dump(exclude={"steps"})
        result.append(PatternSummary(**values, step_count=len(p.steps), total_ms=p.total_ms(),
            steps=p.steps if include_steps else None))
    res = response(PatternPage(patterns=result, total=len(patterns)))
    etag = list_etag(res.body, filter, q, include_steps, offset, limit)
    if etag_matches(request.headers.get("if-none-match"), etag):
        return Response(status_code=304, headers={"ETag": etag, "Cache-Control": "no-store"})
    res.headers["ETag"] = etag
    return res


def validate_id(pattern_id):
    if pattern_id != BUILTIN_ID and not re.fullmatch(r"[0-9a-f]{12}", pattern_id):
        raise HTTPException(404, "Pattern not found")


async def find(request, pattern_id):
    uid = await user_id(request)
    validate_id(pattern_id)
    p = pattern_store.get_by_id(uid, pattern_id)
    if p is None:
        raise HTTPException(404, "Pattern not found")
    return uid, p


@router.get("/{pattern_id}", response_model=StoredPattern)
async def get_pattern(request: Request, pattern_id: str):
    _, p = await find(request, pattern_id)
    return response(p)


@router.patch("/{pattern_id}", response_model=StoredPattern)
async def patch_pattern(request: Request, pattern_id: str, patch: MetadataPatch):
    uid, _ = await find(request, pattern_id)
    try:
        p = pattern_store.update_metadata(uid, pattern_id, patch.model_dump(exclude_unset=True))
    except ValueError as exc:
        raise HTTPException(409 if pattern_id == BUILTIN_ID else 422, str(exc)) from exc
    if p is None:
        raise HTTPException(404, "Pattern not found")
    return response(p)


@router.delete("/{pattern_id}", response_model=DeleteResult)
async def delete_pattern(request: Request, pattern_id: str):
    uid, _ = await find(request, pattern_id)
    try:
        if not pattern_store.delete_id(uid, pattern_id):
            raise HTTPException(404, "Pattern not found")
    except ValueError as exc:
        raise HTTPException(409, str(exc)) from exc
    return response(DeleteResult(deleted=pattern_id))


@router.post("/{pattern_id}/restore", response_model=StoredPattern)
async def restore_pattern(request: Request, pattern_id: str):
    uid = await user_id(request)
    validate_id(pattern_id)
    try:
        p = pattern_store.restore(uid, pattern_id)
    except ValueError as exc:
        raise HTTPException(409, str(exc)) from exc
    if p is None:
        raise HTTPException(404, "Pattern not found")
    return response(p)


@router.get("/transfer/archive", response_model=LibraryArchive)
async def export_archive(request: Request):
    patterns = pattern_store.library(await user_id(request))
    try:
        return response(LibraryArchive(version=1, patterns=[p.model_dump() for p in patterns]))
    except ValueError:
        raise HTTPException(422, "Library outside archive limits") from None


@router.post("/transfer/archive", response_model=ImportResult)
async def import_archive(request: Request):
    uid = await user_id(request)
    body = bytearray()
    async for chunk in request.stream():
        if len(body) + len(chunk) > 8_000_000:
            raise HTTPException(413, "Archive too large")
        body.extend(chunk)
    try:
        archive = LibraryArchive.model_validate_json(body)
    except ValueError:
        raise HTTPException(422, "Invalid library archive") from None
    try:
        return response(ImportResult(added=pattern_store.merge_archive(uid, archive)))
    except ValueError:
        raise HTTPException(409, "Waveform conflict") from None
