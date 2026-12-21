# AI-intoU Server

AI-intoU 的服务端：基于 FastAPI 的远程 MCP 服务器，负责接收 AI Agent 的工具调用，再通过 WebSocket 转发给手机上的樱趣 App。

> **部署请看根目录的 [部署教程](../docs/DEPLOY.md)**，用 `bash deploy/setup-server.sh` 一键完成。本文只介绍服务端的结构和机制。

## 架构

```
MCP 客户端 ──HTTPS / JSON-RPC──▶ /mcp
                                   │
                              AI-intoU Server（FastAPI，默认 127.0.0.1:8420）
                                   │
樱趣 App   ◀──────WSS──────── /ws/phone
```

## 目录

| 路径 | 说明 |
| --- | --- |
| `server/` | 主服务：MCP 工具、relay hub、MCP 鉴权、safety governor、pattern 库 |
| `app/` | 配置、数据库模型、账号与 ChatGPT 授权、CLI |
| `alembic/` | 数据库迁移 |
| `tests/` | 不需要硬件的测试 |
| `phone/`、`termux_relay_v3.py` | 上游保留的 Python relay 客户端（经 Intiface 中转）。樱趣 App 用不到它们 |

## MCP 工具

| 工具 | 说明 |
| --- | --- |
| `list_devices` / `scan_devices` | 列出或重新扫描设备，同时显示 governor 状态 |
| `vibrate` / `constrict` | 震动；吮吸（SX589B 支持模式 1-8） |
| `rotate` / `oscillate` / `temperature` / `led` / `position` / `spray` | 扩展输出，需要设备支持 |
| `pulse` / `wave` / `escalate` | 节奏、正弦波、渐强 |
| `create_pattern` / `play_pattern` / `list_patterns` / … | 自定义波形库 |
| `stop` | 立即停止全部输出，同时取消正在运行的 pattern |
| `read_battery` / `read_sensor` | 读取电量和传感器 |

## 安全机制

- **断线急停**：服务端定时向手机发心跳，超时就下发急停并断开会话。App 端也会在断线时本地急停。
- **Safety governor**：按强度 × 时长估算负荷，过高时强制冷却。可以通过 `SB_GOVERNOR_*` 环境变量调整，见 [.env.example](.env.example)。它只是估算，**不检测体温和硬件温度**。
- **时长自动停止**、**限流**、**认证失败封禁 IP**、**多用户设备隔离**。

## 配置

完整的环境变量说明见 [.env.example](.env.example)。部署脚本默认使用的关键项：

- `SB_REGISTRATION_OPEN=false`：关闭公开注册，只能用邀请码注册（见 [MULTI-USER.md](../docs/MULTI-USER.md)）
- 常规 MCP 客户端使用 agent token（`aiu_agent_…`）；手机 relay 只接受手机 token（`aiu_phone_…`）
- `SB_DB_PATH=/data/signal_bridge.db`、`SB_PATTERNS_DIR=/data/patterns`：数据放在持久化卷里

### 可选的 ChatGPT OAuth

原有客户端继续使用 AI Token。只有通过 ChatGPT 发起的授权需要新流程。不开启时授权路由返回 404。

1. 备份数据库和配置。将 `server/.env` 的 `SB_CHATGPT_ISSUER` 设为对外提供服务的 HTTPS 源，例如 `https://example.com`，不带路径、末尾斜线或凭证。反代须放行 `/.well-known/`、`/oauth/`、`/mcp`，保留 Origin 和 Authorization，禁用授权页面及令牌响应的缓存和请求体日志。
2. 在仓库根目录运行 `bash deploy/setup-server.sh` 重建服务。启动时 Alembic 会从 `0003_invites` 升至 `0004_chatgpt`，只新增授权表，未启用 OAuth 时也会建表。不要同时套用另一条从 0003 分叉的迁移。
3. GET `https://example.com/.well-known/oauth-protected-resource/mcp` 和 `https://example.com/.well-known/oauth-authorization-server`，确认元数据都指向同一个对外地址。示例域名要换成部署域名。
4. 请工作区管理员在 ChatGPT 网页端的 Plugins 中选择 Add custom MCP server，直接配置下表。无需上传 ZIP。若实际回调地址不同或不支持无密钥的预注册客户端，请暂停接入并核对配置，不要改用匿名访问。

| 项目 | 值 |
| --- | --- |
| MCP URL | `https://example.com/mcp` |
| 认证 / 客户端注册 | OAuth / User-Defined OAuth Client（预注册公开客户端） |
| Client ID | `ai-intou-chatgpt` |
| Client secret | 留空。令牌端点使用 `none` 和 PKCE S256 |
| 回调地址 | `https://chatgpt.com/connector_platform_oauth_redirect`，精确匹配，授权响应包含 `iss` |
| Scope | `mcp offline_access`。只申请 `mcp` 时不会签发刷新令牌 |

**个人授权**　每位使用者在樱趣 App 的「AI 接入」新建专用 Token。确认浏览器打开的是本人信任的樱趣部署，仅在该站授权页面输入。不要把 Token 交给管理员、放进 URL 或发到聊天。首次验收用未连接手机的独立账号，仅列出工具或调用一次 `list_devices`。该授权允许管理预设和控制实体设备，不提供只读模式。

**撤销与续期**　授权码两分钟内只能成功兑换一次。访问令牌最长一小时，申请离线访问可轮换刷新，首次兑换后最多 30 天。重放已轮换的刷新令牌会使该次授权整体失效，需要重新连接。原 AI Token 到期、撤销或账号停用后无法继续访问或刷新。在 App 撤销专用 Token 即可切断后续访问，正在运行的设备请在本地停止。

**关闭**　清空 `SB_CHATGPT_ISSUER` 后重建服务，原客户端继续可用。关闭不会删除授权记录，如需永久失效请一并撤销对应 Token。若回退到旧版程序，先备份，使用带本迁移的代码将数据库降回 `0003_invites`，再换回旧版。降级会删除全部 ChatGPT 授权。

[OpenAI 连接说明](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt) · [OAuth 与回调要求](https://developers.openai.com/plugins/build/auth)

## 测试

```bash
python -m pip install -r requirements-server.txt httpx
python tests/verify_server.py && python tests/verify_governor.py \
  && python tests/verify_numeric_inputs.py && python tests/verify_patterns.py \
  && python tests/verify_relays.py && python -m pytest -q
```

## 来源

服务端源自 [Signal Bridge Remote](https://github.com/AletheiaVox/signal_bridge_remote)（MIT，作者 Aletheia）。在上游基础上，增加了账号 / 邀请码 / 分类 token 认证、pattern 库、吮吸输出、樱趣 App 的原生 relay 协议和部署脚本等改造。上游许可见 [THIRD_PARTY_LICENSES.md](../THIRD_PARTY_LICENSES.md)，本项目许可见 [LICENSE](../LICENSE) 与 [附加条款](../ADDITIONAL-TERMS.md)。

代码里的 `signal_bridge` 等命名是从上游继承下来的，保留它们是为了兼容已有的部署。
