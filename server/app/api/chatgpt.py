"""Optional ChatGPT OAuth facade. One public client, S256, one exact callback."""
import asyncio
from urllib.parse import urlencode

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import HTMLResponse, JSONResponse, RedirectResponse
from pydantic import BaseModel, Field, ValidationError

from app.api.deps import client_ip, guard_auth_attempt
from app.config import settings
from app.core.rate_limit import ip_tracker, rate_limiter
from app.domain import chatgpt

RESOURCE_PATH = "/.well-known/oauth-protected-resource/mcp"
SCOPES = ["mcp", "offline_access"]
NO_STORE = {"Cache-Control": "no-store", "Pragma": "no-cache"}
PAGE_HEADERS = {
    **NO_STORE, "Referrer-Policy": "same-origin",
    "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'",
}


async def enabled():
    if not settings.CHATGPT_ISSUER:
        raise HTTPException(404)


router = APIRouter(dependencies=[Depends(enabled)])


def challenge_headers() -> dict[str, str]:
    if not settings.CHATGPT_ISSUER:
        return {}
    url = settings.CHATGPT_ISSUER + RESOURCE_PATH
    return {"WWW-Authenticate": f'Bearer resource_metadata="{url}", scope="mcp offline_access"'}


class ResourceMetadata(BaseModel):
    resource: str
    authorization_servers: list[str]
    scopes_supported: list[str] = SCOPES
    bearer_methods_supported: list[str] = ["header"]


@router.get(RESOURCE_PATH)
@router.get("/.well-known/oauth-protected-resource")
async def protected_resource() -> ResourceMetadata:
    issuer = settings.CHATGPT_ISSUER
    return ResourceMetadata(resource=issuer + "/mcp", authorization_servers=[issuer])


class ServerMetadata(BaseModel):
    issuer: str
    authorization_endpoint: str
    token_endpoint: str
    response_types_supported: list[str] = ["code"]
    grant_types_supported: list[str] = ["authorization_code", "refresh_token"]
    code_challenge_methods_supported: list[str] = ["S256"]
    token_endpoint_auth_methods_supported: list[str] = ["none"]
    authorization_response_iss_parameter_supported: bool = True
    scopes_supported: list[str] = SCOPES


@router.get("/.well-known/oauth-authorization-server")
async def authorization_server() -> ServerMetadata:
    issuer = settings.CHATGPT_ISSUER
    return ServerMetadata(issuer=issuer, authorization_endpoint=issuer + "/oauth/authorize",
                          token_endpoint=issuer + "/oauth/token")


class Authorization(BaseModel):
    response_type: str
    client_id: str
    redirect_uri: str
    resource: str
    code_challenge_method: str
    code_challenge: str = Field(pattern=r"^[a-zA-Z0-9_-]{43}$")
    state: str
    scope: str = "mcp"


def error(name: str) -> JSONResponse:
    return JSONResponse({"error": name}, status_code=400, headers=NO_STORE)


def callback(state: str, **result) -> RedirectResponse:
    params = urlencode(dict(state=state, iss=settings.CHATGPT_ISSUER, **result))
    return RedirectResponse(chatgpt.REDIRECT + "?" + params, status_code=303, headers=NO_STORE)


PAGE = """<!doctype html>
<html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>樱趣 · 授权 ChatGPT</title>
<style>
body{color:#30232c;background:#fcf6f7;font:16px/1.65 system-ui;margin:8vh auto;padding:1.5rem;max-width:26rem}
h1{font-size:1.5rem} strong{color:#972d53} input,button{box-sizing:border-box;border:1px solid #cdbec4;
border-radius:.6rem;padding:.7rem;font:inherit;background:white;color:inherit}
input{width:100%;margin:.4rem 0 1rem}button:first-of-type{background:#972d53;color:white;border-color:#972d53}
</style>
<strong>AI-intoU · 樱趣</strong><h1>允许 ChatGPT 控制你的设备？</h1>
<p>授权后，ChatGPT 可以读取状态、管理预设、启动和停止实体设备。只在你本人刚刚发起连接时继续。</p>
<p>在樱趣 App 的「AI 接入」中新建专用 Token，粘贴到下方。撤销该 Token 即可阻止后续请求。{expiry}</p>
<form method="post"><label>AI Token<input name="agent_token" type="password" required autocomplete="off"></label>
<button name="decision" value="allow">授权 ChatGPT</button>
<button name="decision" value="deny" formnovalidate>取消</button></form></html>"""


@router.api_route("/oauth/authorize", methods=["GET", "POST"])
async def authorize(request: Request):
    query = request.query_params
    try:
        auth = Authorization.model_validate(dict(query))
    except ValidationError:
        return error("invalid_request")
    if (len(query.multi_items()) != len(query) or auth.client_id != chatgpt.CLIENT_ID
            or auth.redirect_uri != chatgpt.REDIRECT or auth.response_type != "code"
            or auth.resource != settings.CHATGPT_ISSUER + "/mcp" or not auth.state
            or auth.code_challenge_method != "S256"):
        return error("invalid_request")
    scopes = set(auth.scope.split())
    if "mcp" not in scopes or scopes.difference(SCOPES):
        return error("invalid_scope")
    if request.method == "GET":
        expiry = "可自动续期，最长 30 天。" if "offline_access" in scopes else "授权一小时内有效。"
        return HTMLResponse(PAGE.replace("{expiry}", expiry), headers=PAGE_HEADERS)
    if request.headers.get("origin") != settings.CHATGPT_ISSUER:
        return error("invalid_request")
    ip = await guard_auth_attempt(request)
    form = await request.form()
    if form.get("decision") == "deny":
        return callback(auth.state, error="access_denied")
    if form.get("decision") != "allow":
        return error("invalid_request")
    code = await asyncio.to_thread(chatgpt.authorize, str(form.get("agent_token", "")),
                                   auth.code_challenge, auth.scope)
    if not code:
        await ip_tracker.record_failure(ip)
        return HTMLResponse('<meta charset="utf-8">AI Token 无效、权限不足或已撤销。请返回重试。',
                            status_code=400, headers=PAGE_HEADERS)
    return callback(auth.state, code=code)


class Exchange(BaseModel):
    grant_type: str
    client_id: str
    resource: str
    redirect_uri: str = ""
    code: str = ""
    code_verifier: str = ""
    refresh_token: str = ""
    scope: str | None = None


@router.post("/oauth/token")
async def token(request: Request):
    ip = client_ip(request)
    if await ip_tracker.is_banned(ip) or not await rate_limiter.check(f"global:{ip}", settings.RATE_LIMIT_GLOBAL):
        raise HTTPException(429)
    form = await request.form()
    try:
        data = Exchange.model_validate(dict(form))
    except ValidationError:
        return error("invalid_request")
    if len(form.multi_items()) != len(form):
        return error("invalid_request")
    if data.client_id != chatgpt.CLIENT_ID or request.headers.get("authorization"):
        return error("invalid_client")
    if data.resource != settings.CHATGPT_ISSUER + "/mcp":
        return error("invalid_target")
    if data.grant_type == "authorization_code":
        if data.redirect_uri != chatgpt.REDIRECT:
            return error("invalid_grant")
        result = await asyncio.to_thread(chatgpt.redeem, data.code, data.code_verifier)
    elif data.grant_type == "refresh_token":
        result = await asyncio.to_thread(chatgpt.refresh, data.refresh_token, data.scope)
    else:
        return error("unsupported_grant_type")
    if not result:
        return error("invalid_grant")
    return JSONResponse(result.model_dump(exclude_none=True), headers=NO_STORE)
