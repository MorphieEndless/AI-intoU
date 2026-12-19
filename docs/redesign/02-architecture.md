# 02 — 目标架构与工程契约

> 每一轮实现会话（AI 或人类）开工前**必读本文档**。
> 与本文档冲突的代码不允许合入。变更先改文档（ADR），再改代码。

## 1. 设计铁律

1. **一个身份系统**：全系统只有一套用户与令牌模型（见 §4）。禁止再造
   平行认证、假用户、未认证后门。sole-phone fallback 永久删除，
   OAuth 模块本期移除（见 01-product.md D4）。
2. **状态只许有两个家**：持久化状态进数据库（经 SQLAlchemy 模型），
   运行时状态进内存注册表（registry / governor）。不存在第三个地方
   （禁止 JSON 文件存储业务数据、禁止配置文件里塞运行时数据）。
3. **协议即 Schema**：所有 WS 消息与 REST 请求/响应用 pydantic 模型定义，
   禁止裸 dict 在层间飞来飞去。MCP 工具参数同理。
4. **分层单向依赖**：`api / mcp / relay`（接入层）→ `domain`（业务）→
   `core / infra`（基础）。`domain` 不得 import FastAPI。
5. **行为兼容**：既有 Android App 与 MCP 客户端协议不破坏，
   除非里程碑明确列出并经 ADR 确认。
6. **安全适度**：做「值得做」的安全（见 §7），不做为安全而安全的累赘。
7. **单进程 SQLite**：不引入外部依赖（无 Redis、无 Postgres）。
8. **对外入口不暴露源站**：对外域名必须自有，并挂在 CDN / 反向代理之后，
   源站防火墙只放行 CDN 回源。**禁止**使用 `sslip.io` / `nip.io` / `xip.io` /
   `traefik.me` 这类把 IP 编码进域名的通配 DNS 服务——那等于把源站地址写在门牌上。
   同理，任何真实 IP / 域名 / 生产路径都不得进入仓库（含私有库），详见 `AGENTS.md` R1–R4。

## 2. 目标目录结构

```
server/
  app/
    main.py              # 只做装配：创建 app、挂路由、lifespan
    config.py            # pydantic-settings，启动时集中校验
    db.py                # engine / session 工厂
    cli.py               # python -m app.cli：create-user / create-token / doctor ...
    models/              # SQLAlchemy ORM 模型（一张表一个文件）
    schemas/             # pydantic：WS 消息、REST 请求/响应、MCP 参数
    core/                # security（哈希/token 生成）、rate_limit、ip_ban
    domain/              # governor、safety(deadman)、patterns（纯业务，无 FastAPI）
    infra/               # session_registry、ws 封装
    api/                 # REST 路由：auth / tokens / safety / patterns / admin
    mcp/                 # transport.py（Streamable HTTP）+ tools.py（工具定义）
    relay/               # WS 端点与消息循环
  alembic/               # 迁移脚本（启动时自动 upgrade head）
  tests/                 # 冒烟（import 全应用）+ 行为契约测试 + 模块单测
```

命名统一：代码内全部使用 **AI-intoU**（包名 `app`，MCP serverInfo 改名），
清除 `Signal Bridge Remote` 残留。

> **迁移现状（2026-09-22，M2a 落地后）**：`app/config.py`、`app/db.py`、`app/models/`、
> `app/core/`、`app/domain/`、`app/cli.py` 已就位，各自带测试。`api/`、`mcp/`、`relay/`
> 暂时仍在 legacy `server/` 包内——那是现存应用的实际入口（`uvicorn server.app:app`），
> 由 M3 / M4 迁出。并存期的依赖方向只有一个：legacy `server/*` 可以 import `app/*`，
> 反过来不允许；`server/config.py` 只是 `app/config.py` 的别名层，自己不读环境变量。

## 3. 技术选型

| 层 | 选型 | 理由 |
| --- | --- | --- |
| Web 框架 | FastAPI + Uvicorn（维持） | 现状可用，生态熟悉 |
| ORM | **SQLAlchemy 2.x**（SQLite 后端） | 标准、AI 生成质量高、支持迁移 |
| 迁移 | **Alembic**（启动时自动 upgrade） | 解决「表结构随代码漂移」问题 |
| 配置 | pydantic-settings | 启动集中校验，非法配置直接拒启动 |
| 密码 | bcrypt（维持）；token 用 SHA-256 哈希存储 | 随机 token 熵足够，无需慢哈希 |

## 4. 数据模型

```sql
users(
  id            TEXT PK,          -- uuid
  username      TEXT UNIQUE NOT NULL,
  password_hash TEXT NOT NULL,
  is_admin      INTEGER NOT NULL DEFAULT 0,   -- owner=1
  is_active     INTEGER NOT NULL DEFAULT 1,
  created_at    TEXT NOT NULL
)

api_tokens(
  id            TEXT PK,
  user_id       TEXT NOT NULL REFERENCES users(id),
  name          TEXT NOT NULL,                  -- 如 "claude-desktop"
  kind          TEXT NOT NULL CHECK(kind IN ('agent','phone','human')),
  token_hash    TEXT UNIQUE NOT NULL,           -- sha256(token)
  prefix        TEXT NOT NULL,                  -- token 前 12 字符，仅用于展示辨认
  scopes        TEXT NOT NULL DEFAULT '["control","status","config"]',
  expires_at    TEXT,                           -- NULL = 永不过期
  revoked_at    TEXT,                           -- NULL = 有效
  last_used_at  TEXT,
  created_at    TEXT NOT NULL
)

devices(
  id            TEXT PK,
  user_id       TEXT NOT NULL REFERENCES users(id),
  name          TEXT NOT NULL,
  platform      TEXT,                            -- "android" / "termux"
  created_at    TEXT NOT NULL,
  last_seen_at  TEXT
)                       -- 一对多预留；v1 运行时仍一用户一台手机在线

patterns(
  id            TEXT PK,
  user_id       TEXT NOT NULL REFERENCES users(id),
  name          TEXT NOT NULL,
  definition    TEXT NOT NULL,                   -- JSON
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
)                       -- 从 JSON 文件迁入

safety_config( ... 维持现状结构 ... )
```

OAuth 相关表**不再创建**；旧 OAuth 库文件随迁移废弃（见 01-product.md D4）。

Token 本体格式：`aiu_<kind>_<32 位 urlsafe 随机>`。
只存 `sha256` 哈希与 `prefix`；**完整 token 只在创建时展示一次**。

## 5. 认证与鉴权流程

```
请求进入
  │
  ▼
唯一认证解析器（core/security.py::resolve_principal）
  │  1. Authorization: Bearer aiu_***  → 查 api_tokens（哈希匹配、未撤销、未过期）
  │  2. 短期会话 JWT（账号密码登录签发，仅用于 Web/CLI，24h）
  │  3. 都不存在 → 401。没有第三条路。
  ▼
Principal(user_id, token_kind, scopes)
  │
  ▼
接入层检查 kind 是否匹配入口：
  · WS /ws/phone     仅接受 kind='phone'
  · POST /mcp        仅接受 kind='agent'（或会话 JWT）
  · /api/tokens 等   仅接受会话 JWT（人类操作）
scope 检查：control=发指令 / status=读状态 / config=改安全配置
```

被删除的旧机制：静态 Bearer Token、sole-phone fallback、`REQUIRE_MCP_AUTH`、
OAuth 全家桶。MCP session 表增加 TTL（默认 24h，随请求滑动续期）。

## 6. 运行时与协议

- **WS 消息**：全部 pydantic schema（`phone_auth` / `auth_ok` / `scan` /
  `device_list` / `heartbeat_pong` / `command_ack` / `phone_emergency_stop` /
  `command`），字段与现状保持一致。
- **Registry**：维持 `user_id → PhoneSession` 映射；`PhoneSession` 增加
  `device_id` 字段（可空），为未来一对多路由预留。
- **Governor**：整体保留，仅把「每用户配置合并」逻辑挪入 domain 层，
  配置读取改走 ORM。
- **MCP transport**：从 `main.py` 抽出为 `mcp/transport.py`；工具列表与
  参数契约不变。

## 7. 安全与鲁棒性（适度清单）

**做**：
- token 哈希存储、日志永不打印完整 token、token 分类互不通婚
- 启动校验：SECRET_KEY、CORS 非 `*` 配 credentials、DB 可写、迁移到 head
- **优雅停机**：收到 SIGTERM 时先向所有在线手机广播 `stop_all`，再关闭连接
- 心跳超时 + dead man's switch 维持现状
- 注册默认关闭（D5）；IP 封禁与限流维持现有参数
- CORS 默认收紧为 `SB_CORS_ORIGINS` 显式列表
- CI 增加「import 整个应用 + py_compile 全量」冒烟门禁（K1/K9 的教训）

**不做**（v1）：RBAC、审计日志、密钥轮换、2FA、数据库加密、限流外置。

## 8. 部署与使用引导（面向自部署者）

`deploy/setup-server.sh` v2 交互式向导：

```
1. 依赖检查（docker / compose 插件）→ 缺失时打印一行安装命令
2. 生成 .env：SECRET_KEY 自动生成；询问域名（可选）→ 输出 Caddy 配置模板；
   询问是否开放注册（默认关）
3. 启动容器，等待 /health 通过
4. 交互创建 owner 账号（或随机生成、仅打印一次）
5. 自动创建首个 phone token + agent token，完整值**仅打印一次**
6. 打印「下一步」：App 填什么地址/token；MCP 客户端填什么 URL/请求头
7. 自检：`docker compose exec server python -m app.cli doctor`
   （DB 连通 / 迁移版本 / token 有效 / WS 路径可达 / 心跳正常）
```

CLI 命令集：`create-user` / `reset-password` / `create-token` /
`list-tokens` / `revoke-token` / `doctor`。
文档：`docs/DEPLOY.md` 重写为「向导式」，含 Caddy 模板、常见故障决策树。

## 9. 里程碑

> 已废弃（2026-10-10）。M0–M7 的结局和后续计划见 [`docs/ROADMAP.md`](../ROADMAP.md)。

## 决策记录

| 日期 | 决策 | 理由 |
| --- | --- | --- |
| 2026-09-21 | 初版架构（铁律、目录、数据模型、里程碑 M0–M7） | 依据 01-product.md 的 D1–D6 |
| 2026-09-21 | 增设设计铁律 8：对外入口不暴露源站，禁止 sslip.io 类域名 | 客户端源码曾把源站 IP 编码进 `*.sslip.io` 域名；该主机名已从历史清除并下线 |
| 2026-09-21 | 移除 OAuth 模块，不再创建相关表；M2 同步调整 | 依据修订后的 D4：不为假想需求付维护成本，等真实用户提需求再以插件回归 |
| 2026-09-22 | M2 拆分为 M2a（身份/令牌内核，零行为变更）与 M2b（接线 + 删除旧机制 + 客户端同步） | 内核可以单独评审、单独回滚；删除动作必须与安卓侧同版上线，混在一个 PR 里就无法独立回滚 |
| 2026-09-22 | WS `/ws/phone` 严格执行 §5（仅 `kind='phone'`），安卓 App 在同一里程碑改为登录后经 `POST /api/tokens` 领取 phone token | 现状 App 的账号模式把会话 JWT 兼作中继凭证；只改服务端会当场打断在用客户端，违反铁律 5。两端同版交付，不引入过渡开关（那会是又一条平行认证路径） |
| 2026-09-22 | 配置迁入 `app/config.py`（pydantic-settings）；`server/config.py` 降为只读别名层；开发默认库路径统一为 `server/signal_bridge.db` | 落地 §3 技术选型；此前 legacy 默认路径与 M1 的 `alembic/env.py`、`app/db.py` 默认值互相矛盾（真实部署一律显式设置 `SB_DB_PATH`，Dockerfile 与 .env 都是这么做的）。附带的有意变更：非法 `SB_*` 值改为启动即拒，这正是集中校验的意义 |

### ADR 2026-09-30 — Compatibility and relay performance tranche

This tranche precedes M2b and does not claim to complete M2b–M7.

- Keep the deployed static bearer mechanism until the coordinated credential
  migration. Add `SB_STATIC_USER_ID` to the single configuration source;
  empty retains the legacy identity. D1 remains the target, not an immediate
  deletion instruction for this compatibility release.
- Move the runtime registry to `app/infra` with a legacy re-export. All socket
  cleanup and incoming state updates are tied to the exact owning session.
  Publish a replacement before closing the old connection; never hold a
  registry lock across network I/O.
- Preserve repeat 1–60 and the ten-minute cap. No new minimum waveform
  duration: the deployed implementation does not enforce one, despite its
  comment. Escalate defaults to a ten-second hold; explicit zero retains
  indefinite hold semantics.
- Relay addresses are explicit CLI inputs or `SB_RELAY_SERVER`; no deployed
  hostname is embedded as a source default.
- Android command execution uses one bounded inbox per connection. Socket
  replacement cancels its inbox before stopping outputs and reconnecting.
  Stop discards queued work with negative acknowledgements. Validation,
  heartbeat, BLE pacing and hardware watchdog remain necessary safeguards.
- Service shutdown requests the physical stop asynchronously before closing
  BLE; no main-thread `runBlocking`. History persistence batches updates and
  screen subscriptions are local. These are source-level improvements, not
  measured frame-time or physical stop guarantees.

### ADR 2026-10-06 — Waveform library compatibility slice

- Implement the approved library prototype in the existing Compose stack;
  do not import browser persistence or simulated playback into the app.
- The current credential rollout is still pre-M2b. Keep the existing REST/MCP
  principal resolver and static identity mapping unchanged. Do not provision
  synthetic accounts. MCP exposes a read-only preference tool; no MCP tool
  writes likes or favorites. REST has the same bearer authority as the existing
  phone library, not a claim of human-only credentials before M2b.
- Move live waveform persistence to SQLAlchemy tables `library_patterns` and
  `library_imports` in the configured application database. Use composite
  user/id keys to preserve legacy identifiers across users. The compatibility
  tables intentionally do not require an account foreign key while static
  principals remain supported. Keep the M1 staging `patterns` table intact.
- Create only the new compatibility tables on startup, idempotently; also
  describe them in Alembic for fresh/M1 installations. Do not run the full M1
  identity migration against a live legacy account database in this release.
  Import each legacy JSON file transactionally once; retain the original as
  rollback input, never write new JSON business data. Malformed inputs fail
  migration visibly rather than replacing a library with an empty result.
- The built-in `builtin-wave` definition is virtual and immutable. Per-user
  likes, favorites and optional note overrides persist in the same library
  table. It participates in server filtering and pagination exactly once.
- Metadata patches are typed, partial and exact-ID scoped. Deletion retains
  a private tombstone for a six-second undo window. No preference, detail,
  delete or restore request sends a hardware command.
- Curves are illustrative templates ported from the approved prototype.
  Preserve raw commands, zero-output rests, repeat timing and scale; offer
  command-value inspection. No claim of calibrated hardware power or cadence.

### ADR 2026-10-08 — M2b: invite onboarding, token split, static token removal

- M2b lands. Credentials are split by purpose: session JWT (24 h, App account
  pages only), phone token (`aiu_phone_`, relay + REST waveform library) and
  agent token (`aiu_agent_`, MCP only). Each endpoint accepts only its kinds
  and returns a specific hint when a wrong kind is presented.
- Removed: static bearer token, OAuth (claude.ai connector), the sole-phone
  MCP fallback and `SB_REQUIRE_MCP_AUTH`. All MCP requests carry a bearer.
- New `invites` table (scope extension over 01-product: owners needed a way
  to onboard small-circle users without SSH). Codes are 12-char Crockford
  base32, stored as sha256 + 4-char prefix; redemption decrements uses with a
  conditional UPDATE in the same transaction as account creation. Invitees
  are never owners.
- New `app/api` package (accounts, tokens, admin). Session validation checks
  the account is still active on every request, so disabling is immediate.
- Legacy database migration runs automatically at startup and is atomic:
  work on a backup copy, leave a `.pre-multiuser-*.bak`, write back in one
  step. Deployments must set `SB_DB_PATH` explicitly when the legacy file is
  not at the new default location.
- Agent tokens cannot use the REST waveform library; AI uses MCP tools.
- App 0.17.0: invite registration, AI access page, owner admin page (dev mode),
  three-step onboarding card.


### ADR 2026-11-07 — Library cache, repeat edit, pause/resume, floating control

- `repeat` is the only definition field a human may change (1–60, total
  ≤ 10 minutes, validated on the server and applied atomically with other
  metadata fields). Names stay AI-owned so the AI can still recognise the
  waveforms it created. The built-in example remains fully immutable.
- Pause/resume is phone-local: it is reachable from the dashboard, the
  waveform cards and the floating ball, never through the relay `dispatch`
  path, so the AI cannot pause or resume. Pausing does not send
  `phone_emergency_stop`; only the idle-state toggle (which performs a real
  stop) does. A paused pattern freezes its job timeline and stops all
  outputs; resuming re-applies the current step and finishes the remaining
  time and rounds. Paused fixed outputs keep a snapshot, and a paused timed
  command keeps its remaining duration. Any new command clears the paused
  state.
- The waveform list lives in a process-level repository keyed by
  connection/account. It is bound once on app entry, survives tab switches,
  refreshes manually or in the background after five minutes, and every
  local write updates the cache in place.
- The floating ball uses `SYSTEM_ALERT_WINDOW`, is on by default, can be
  switched off in settings, and every WindowManager failure is non-fatal.
- Host tests cover the job timeline and cache semantics; they cannot prove
  physical device behaviour, which still needs on-device verification.

### ADR v0.21–v0.23 — 便携数据、本地设备与账号恢复

- 迁移包由手机加密，仅按当前授权主体读写波形库。目标实例独立登录。
  本地统计与偏好按设备保存，导入前确认覆盖。排除账号、主机、令牌、安全配置、原始日志和私人图片。
- D3 仍限制每个账号只有一台在线中继手机。自定义 BLE 设备由用户在本机选择，
  仅在前台手动发送，不能成为 AI 的原始帧出口。
- 按新需求扩展原 §7 的范围。管理员可显式配置验证器用于恢复。
  临时密码和动态口令只可用于设置新密码，不可直接换取会话或控制设备。

### ADR v0.23 — 引导添加设备

- 入口、扫描、改名不申请主设备控制权。明确连接后，在命令锁内检查主设备空闲状态并让出蓝牙。保留前台服务与已认证连接，拒绝新的输出命令，急停仍能中止试用。
- 引导仅匹配已知的服务与写入特征组合，每次点击试发一个最低档动作。停止指令写入完成后由用户确认实际反应。离开或退到后台时先结束本机重放，再恢复主设备扫描。
- 手动选特征、查看原始数据和循环试发仅在协议调试页的高级选项中提供。
